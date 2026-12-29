import 'dart:async';
import 'dart:math' show max;

import 'package:flutter/material.dart';
import 'package:latlong2/latlong.dart' show LatLng;
import '../../../core/constants/app_colors.dart';
import '../../../core/constants/app_spacing.dart';
import '../../../core/constants/app_text_styles.dart';
import '../../../core/constants/api_constants.dart';
import '../../../core/services/api_service.dart';
import '../../../core/services/location_service.dart';
import '../../../core/services/order_chat.dart';
import '../../../core/services/trip_route.dart';
import '../../../core/services/websocket_service.dart';
import '../../../core/utils/dates.dart';
import '../../../core/utils/distance_calculator.dart';
import '../../../core/utils/money.dart';
import '../../../core/utils/order_status.dart';
import '../../../core/utils/vehicle.dart';
import '../../../shared/mixins/refresh_after_gap.dart';
import '../../../shared/widgets/app_button.dart';
import '../../../shared/widgets/app_skeleton_card.dart';
import '../../../shared/widgets/app_error_state.dart';
import '../../../shared/widgets/app_toast.dart';
import '../../../shared/widgets/call_button.dart';
import '../../../shared/widgets/glass_card.dart';
import '../../../shared/widgets/order_card.dart';
import '../../../shared/widgets/order_contents.dart';
import '../../../shared/widgets/price.dart';
import '../../../shared/widgets/profile_avatar.dart';
import '../../../shared/widgets/report_problem_button.dart';
import '../../../shared/widgets/status_badge.dart';
import '../../../shared/widgets/tappable.dart';
import '../../../shared/widgets/wrap_row.dart';
import '../../chat/chat_button.dart';
import '../../chat/chat_screen.dart';
import '../widgets/driver_sheet.dart';
import '../widgets/order_journey.dart';
import '../widgets/privacy_sheet.dart';
import 'live_tracking_screen.dart';
import 'review_order_screen.dart';

class CustomerOrderTrackingScreen extends StatefulWidget {
  final int orderId;
  final String trackingCode;

  const CustomerOrderTrackingScreen({
    super.key,
    required this.orderId,
    required this.trackingCode,
  });

  static final _open = <int, Route<dynamic>>{};

  /// Where this order is already on screen. A tapped notification goes back
  /// there: a second screen for the same order would take over its updates.
  static Route<dynamic>? openFor(int orderId) {
    final route = _open[orderId];
    return route != null && route.isActive ? route : null;
  }

  @override
  State<CustomerOrderTrackingScreen> createState() =>
      _CustomerOrderTrackingScreenState();
}

class _CustomerOrderTrackingScreenState
    extends State<CustomerOrderTrackingScreen> with RefreshAfterGap {
  Map<String, dynamic>? _order;
  bool _isLoading = true;
  String? _error;
  String _currentStatus = 'PENDING';

  // The driver's profile, the time of arrival and the open reviews. The screen
  // works without it.
  Map<String, dynamic>? _overview;
  late final OrderChat _chat = OrderChat(widget.orderId);

  // The time of arrival moves on while the order does.
  static const _overviewEvery = Duration(minutes: 1);
  Timer? _overviewTimer;

  // The review opens by itself once, and only shortly after the delivery.
  // Later there is a button for it.
  static const _asksForReview = Duration(hours: 24);
  bool _askedForReview = false;

  // Loads can overlap; an older answer must not replace a newer one.
  int _loads = 0;
  int _shownLoad = 0;
  Route<dynamic>? _route;

  // For the live map, which opens on top of this screen: only one listener
  // can hear an order's messages, so this screen passes them on.
  final _driverPosition = ValueNotifier<DriverPosition?>(null);
  final _onTheWay = ValueNotifier<bool>(false);

  // Recipient-location confirmation — only reachable for an O2O order
  // whose offlineCustomerPhone matches this logged-in user's own phone
  // (enforced server-side; see OrderService.confirmRecipientLocation).
  // Mirrors PublicTrackingScreen's identical "share my location" flow
  // for the authenticated path, reached via the "incoming delivery" push
  // notification instead of a public tracking link.
  bool _isSharingLocation = false;
  bool _locationShared = false;
  bool _locationFlagged = false;

  // Skeleton placeholders shown while the initial order fetch is in
  // flight, echoing the eventual status-hero / progress-steps /
  // order-details card layout below instead of a single centered spinner.
  static const List<double> _loadingSkeletonHeights = [220, 260, 140, 100];

  // FIX: rides used to show delivery wording — a MOBILITY order
  // displayed "Preparing" and "Ready", which makes no sense for a
  // passenger trip (nothing is being prepared, and the customer IS
  // the cargo). Rides also never pass through PREPARING or
  // READY_FOR_PICKUP at all, so those steps sat permanently grey
  // in the timeline, making the ride look stuck.
  //
  // Labels, icons AND the step list are now chosen by order type.
  bool get _isRide => _order?['orderType'] == 'MOBILITY';

  Map<String, String> get _statusLabels => _isRide
      ? const {
          'PENDING': 'Ride Requested',
          'ACCEPTED': 'Driver Assigned',
          'PICKED_UP': 'On the Way',
          'DELIVERED': 'Arrived',
          'DISPUTED': 'Under Review',
        }
      : const {
          'PENDING': 'Order Placed',
          'ACCEPTED': 'Driver Assigned',
          'PREPARING': 'Preparing',
          'READY_FOR_PICKUP': 'Ready',
          'PICKED_UP': 'On the Way',
          'DELIVERED': 'Delivered',
          'DISPUTED': 'Under Review',
        };

  @override
  void initState() {
    super.initState();
    _loadOrder();
    _subscribeToUpdates();
    ChatRequests.instance.orderId.addListener(_openRequestedChat);
    _chat.addListener(_openRequestedChat);
    _overviewTimer = Timer.periodic(_overviewEvery, (_) {
      if (!_driverIsComing) return;
      _loadOverview();
      _chat.load();
    });
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    _route = ModalRoute.of(context);
    if (_route != null && _route!.isActive) {
      CustomerOrderTrackingScreen._open[widget.orderId] = _route!;
    }
  }

  @override
  void refreshAfterGap() {
    _loadOrder(quiet: true);
    if (_onTheWay.value) _refreshDriverPosition();
  }

  @override
  void dispose() {
    if (CustomerOrderTrackingScreen._open[widget.orderId] == _route) {
      CustomerOrderTrackingScreen._open.remove(widget.orderId);
    }
    WebSocketService.instance
        .unsubscribe(ApiConstants.orderTopic(widget.orderId), _onUpdate);
    WebSocketService.instance.unsubscribe(
        ApiConstants.driverPositionTopic(widget.orderId), _setDriverPosition);
    ChatRequests.instance.orderId.removeListener(_openRequestedChat);
    _overviewTimer?.cancel();
    _chat.dispose();
    _driverPosition.dispose();
    _onTheWay.dispose();
    super.dispose();
  }

  // [quiet]: the order on screen stays there while the new one is loading.
  Future<void> _loadOrder({bool quiet = false}) async {
    if (!mounted) return;
    final load = ++_loads;
    if (!quiet || _order == null) setState(() => _isLoading = true);
    try {
      final res = await ApiService.instance
          .get('${ApiConstants.orders}/${widget.orderId}');
      if (!mounted || load < _shownLoad) return;
      _shownLoad = load;
      final data = res.data as Map<String, dynamic>;
      setState(() {
        _order = data;
        _error = null;
        _currentStatus = data['status'] as String? ?? 'PENDING';
      });
      _onTheWay.value = _currentStatus == 'PICKED_UP';
      _followDriver();
      await _loadOverview();
      _maybeAskForReview();
    } catch (e) {
      // A later refresh that fails keeps the order that is on the screen.
      if (mounted) setState(() => _error = ApiService.getErrorMessage(e));
    } finally {
      if (mounted) setState(() => _isLoading = false);
    }
  }

  Future<void> _loadOverview() async {
    try {
      final res = await ApiService.instance
          .get(ApiConstants.orderOverview(widget.orderId));
      if (!mounted) return;
      setState(() => _overview = res.data as Map<String, dynamic>);
    } catch (_) {
      // What was there stays.
    }
  }

  // ─── Chat ─────────────────────────────────────────
  void _followDriver() {
    if (_driverIsComing && _order?['driver'] is Map) {
      _chat.load();
      // For the place of the vehicle on the way.
      if (_onTheWay.value && _driverPosition.value == null) {
        // The order was loaded just now: doing it again would never end.
        _refreshDriverPosition(reloadOrder: false);
      }
    } else {
      _chat.close();
    }
  }

  // A tapped notification. The chat must know first whether it is open.
  void _openRequestedChat() {
    if (!mounted || !_chat.isLoaded) return;
    if (!ChatRequests.instance.take(widget.orderId) || !_chat.isOpen) return;
    // It can come while the screen is being built.
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted) return;
      openChat(
        context,
        chat: _chat,
        trackingCode: widget.trackingCode,
        quickReplies: customerQuickReplies,
        photoUrl: _driver?['photoUrl'] as String?,
        phone: _driverPhone,
      );
    });
    WidgetsBinding.instance.ensureVisualUpdate();
  }

  void _subscribeToUpdates() async {
    await WebSocketService.instance.connect();
    // The screen can be disposed while connect() is still in flight —
    // dispose()'s unsubscribe() call already ran by then and found
    // nothing registered yet, so subscribing now would register a
    // subscription no future dispose() call will ever clean up,
    // leaking it (and the closure's reference to this State) for as
    // long as the socket stays connected.
    if (!mounted) return;
    WebSocketService.instance.subscribeToOrder(widget.orderId, _onUpdate);
    WebSocketService.instance
        .subscribeToDriverPosition(widget.orderId, _setDriverPosition);
  }

  void _onUpdate(Map<String, dynamic> data) {
    if (!mounted) return;
    if (data['type'] == 'NO_DRIVERS_AVAILABLE') {
      AppToast.info(
          context,
          data['message'] as String? ??
              'No driver has accepted yet. Your order stays open.');
      return;
    }
    final status = data['status'] as String?;
    if (status != null) {
      setState(() => _currentStatus = status);
      _loadOrder(quiet: true);
    }
  }

  // ─── Live map ─────────────────────────────────────
  void _setDriverPosition(Map<String, dynamic> data) {
    final lat = data['lat'], lng = data['lng'];
    if (!mounted || lat is! num || lng is! num) return;
    final age = Duration(seconds: (data['ageSeconds'] as num? ?? 0).toInt());
    _driverPosition.value = DriverPosition(
        LatLng(lat.toDouble(), lng.toDouble()), DateTime.now().subtract(age));
  }

  Future<void> _refreshDriverPosition({bool reloadOrder = true}) async {
    try {
      final res = await ApiService.instance
          .get(ApiConstants.driverPosition(widget.orderId));
      if (!mounted) return;
      if (res.data is Map<String, dynamic>) {
        _setDriverPosition(res.data as Map<String, dynamic>);
      } else if (reloadOrder) {
        // Nothing to show: perhaps the order was delivered while this phone
        // was not connected.
        _loadOrder();
      }
    } catch (_) {
      // The map keeps the last position and says how old it is.
    }
  }

  LatLng? _point(String lat, String lng) {
    final a = _order?[lat], b = _order?[lng];
    return a is num && b is num ? LatLng(a.toDouble(), b.toDouble()) : null;
  }

  void _openLiveMap() {
    final order = _order;
    if (order == null) return;
    final fromStore = order['hasStore'] == true;
    Navigator.push(
      context,
      MaterialPageRoute(
        builder: (_) => LiveTrackingScreen(
          orderId: widget.orderId,
          pickup: _point('pickupLat', 'pickupLng'),
          destination: _point('deliveryLat', 'deliveryLng'),
          pickupLabel: fromStore ? 'Store' : 'Pickup',
          pickupIcon:
              fromStore ? Icons.storefront_rounded : Icons.trip_origin_rounded,
          destinationLabel: fromStore ? 'Your address' : 'Destination',
          driver: order['driver'] as Map?,
          position: _driverPosition,
          onTheWay: _onTheWay,
          onRefresh: _refreshDriverPosition,
          contact: _contact(),
        ),
      ),
    );
  }

  // ─── Reviews ──────────────────────────────────────
  bool get _reviewStore => _overview?['reviewStore'] == true;
  bool get _reviewDriver => _overview?['reviewDriver'] == true;
  bool get _canReview => _isDelivered && (_reviewStore || _reviewDriver);

  void _maybeAskForReview() {
    if (!mounted || _askedForReview || !_canReview) return;
    final delivered = localTime(_order?['deliveredAt']);
    if (delivered == null ||
        DateTime.now().difference(delivered) > _asksForReview) {
      return;
    }
    _askedForReview = true;
    // First they see that it was delivered. Not over another page.
    Future.delayed(const Duration(milliseconds: 900), () {
      if (mounted && (ModalRoute.of(context)?.isCurrent ?? false)) _review();
    });
  }

  Future<void> _review() async {
    if (!_canReview) return;
    await Navigator.push(
      context,
      MaterialPageRoute<void>(
        fullscreenDialog: true,
        builder: (_) => ReviewOrderScreen(
          orderId: widget.orderId,
          storeName: _order?['storeName'] as String?,
          driver: _overview?['driver'] as Map<String, dynamic>?,
          reviewStore: _reviewStore,
          reviewDriver: _reviewDriver,
        ),
      ),
    );
    if (mounted) _loadOverview();
  }

  // ─── The customer's number ────────────────────────
  Future<void> _sharePhone(bool shared) async {
    void show(bool value) =>
        setState(() => _overview = {...?_overview, 'phoneShared': value});
    show(shared);
    try {
      await ApiService.instance.patch(ApiConstants.sharePhone(widget.orderId),
          data: {'shared': shared});
    } catch (e) {
      if (!mounted) return;
      show(!shared);
      AppToast.error(context, ApiService.getErrorMessage(e));
    }
  }

  // Same flow as PublicTrackingScreen._shareLocation, against the
  // authenticated endpoint instead of the public tracking-link one —
  // same response shape (message/deliveryFee/grandTotal/distanceFlagged)
  // from the backend's shared buildLocationConfirmationResponse, so the
  // flagged/success handling mirrors it exactly.
  Future<void> _confirmMyLocation() async {
    setState(() => _isSharingLocation = true);
    try {
      final position = await LocationService.instance.getCurrentPosition();
      if (position == null) {
        if (mounted) {
          AppToast.error(context, noLocationMessage);
        }
        return;
      }

      final res = await ApiService.instance.patch(
        ApiConstants.confirmMyLocation(widget.orderId),
        data: {
          'lat': position.latitude,
          'lng': position.longitude,
        },
      );

      if (!mounted) return;
      final data = res.data as Map<String, dynamic>;
      final flagged = data['distanceFlagged'] == true;
      setState(() {
        _locationFlagged = flagged;
        _locationShared = !flagged;
        if (_order != null) {
          _order!['deliveryFee'] = data['deliveryFee'];
          _order!['grandTotal'] = data['grandTotal'];
        }
      });
      if (flagged) {
        AppToast.warning(
          context,
          (data['message'] as String?) ??
              "We received your location, but it's outside our delivery "
                  'area — our team will review it.',
        );
      } else {
        AppToast.success(context, 'Location shared! Delivery fee updated.');
      }
    } catch (e) {
      if (mounted) AppToast.error(context, ApiService.getErrorMessage(e));
    } finally {
      if (mounted) setState(() => _isSharingLocation = false);
    }
  }

  // ─── What is shown ────────────────────────────────
  bool get _isDelivered => _currentStatus == 'DELIVERED';
  bool get _isCancelled => _currentStatus == 'CANCELLED';
  bool get _hasStore => _order?['hasStore'] != false && !_isRide;

  bool get _driverIsComing => const {
        'ACCEPTED',
        'PREPARING',
        'READY_FOR_PICKUP',
        'PICKED_UP',
      }.contains(_currentStatus);

  Map? get _driver => _order?['driver'] as Map?;

  /// The server sends it only until the order has ended.
  String? get _driverPhone {
    final phone = _driver?['phone'];
    return _driverIsComing && phone is String && phone.isNotEmpty
        ? phone
        : null;
  }

  String get _driverName =>
      (_driver?['fullName'] as String?)?.split(' ').first ?? 'Your driver';

  String get _headline => switch (_currentStatus) {
        'PENDING' => 'Looking for a driver',
        'ACCEPTED' => _isRide
            ? '$_driverName is coming to you'
            : _hasStore
                ? '$_driverName goes to the store'
                : '$_driverName goes to the pickup',
        'PREPARING' => 'The store is preparing it',
        'READY_FOR_PICKUP' => 'Ready, $_driverName collects it',
        'PICKED_UP' =>
          _isRide ? 'You are on the way' : '$_driverName is on the way to you',
        'DELIVERED' => _isRide ? 'You have arrived!' : 'Order Delivered!',
        'CANCELLED' => _isRide ? 'Ride cancelled' : 'Order cancelled',
        'DISPUTED' => 'Under Review',
        _ => _currentStatus,
      };

  String? get _explanation => switch (_currentStatus) {
        'PENDING' => _order?['storeStartedAt'] == null
            ? 'We ask the drivers who are closest. You can cancel until one '
                'accepts.'
            : 'Your order is made. We ask other drivers to bring it.',
        'CANCELLED' => _order?['cancelReason'] == null
            ? null
            : 'Reason: ${_order!['cancelReason']}',
        'DISPUTED' => 'Our team looks at the problem and will contact you.',
        'DELIVERED' => 'Thank you for ordering with Faster.',
        _ => null,
      };

  /// How far along the road: the first half is the way to the pickup.
  double get _progress {
    switch (_currentStatus) {
      case 'ACCEPTED':
        return _hasStore ? 0.14 : 0.25;
      case 'PREPARING':
        return 0.28;
      case 'READY_FOR_PICKUP':
        return 0.40;
      case 'PICKED_UP':
        final here = _driverPosition.value?.point;
        final from = _point('pickupLat', 'pickupLng');
        final to = _point('deliveryLat', 'deliveryLng');
        if (here == null || from == null || to == null) return 0.55;
        final whole = _kilometers(from, to);
        final left = _kilometers(here, to);
        return whole <= 0 ? 0.55 : 0.5 + 0.42 * (1 - left / max(whole, left));
      case 'DELIVERED':
        return 1;
      default:
        return 0;
    }
  }

  static double _kilometers(LatLng a, LatLng b) =>
      DistanceCalculator.kilometersBetween(
          a.latitude, a.longitude, b.latitude, b.longitude);

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      backgroundColor: AppColors.background,
      body: SafeArea(
        child: Column(children: [
          _header(),
          Expanded(
            child: _isLoading
                ? ListView.separated(
                    padding: const EdgeInsets.all(AppSpacing.xl),
                    itemCount: _loadingSkeletonHeights.length,
                    separatorBuilder: (_, __) => const SizedBox(height: 20),
                    itemBuilder: (_, i) =>
                        AppSkeletonCard(height: _loadingSkeletonHeights[i]),
                  )
                : _order == null
                    ? AppErrorState(
                        message: _error ?? 'Something went wrong',
                        onRetry: _loadOrder)
                    : _content(_order!),
          ),
        ]),
      ),
    );
  }

  Widget _header() {
    Widget button(String label, IconData icon, VoidCallback onTap) => Tappable(
          label: label,
          onTap: onTap,
          child: Container(
            padding: const EdgeInsets.all(12),
            decoration: BoxDecoration(
              color: AppColors.glassWhite,
              borderRadius: BorderRadius.circular(12),
              border: Border.all(color: AppColors.glassBorder),
            ),
            child: Icon(icon, color: AppColors.textPrimary, size: 20),
          ),
        );
    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 12, 16, 8),
      child: Row(children: [
        button('Back', Icons.arrow_back_rounded, () => Navigator.pop(context)),
        const SizedBox(width: 14),
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                  _order?['storeName'] as String? ??
                      (_isRide ? 'Your ride' : 'Your order'),
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: AppTextStyles.headlineSmall),
              Text(widget.trackingCode,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: AppTextStyles.bodyMedium
                      .copyWith(color: AppColors.primary)),
            ],
          ),
        ),
        const SizedBox(width: 8),
        button('Refresh', Icons.refresh_rounded, _loadOrder),
      ]),
    );
  }

  Widget _content(Map<String, dynamic> order) {
    const gap = SizedBox(height: AppSpacing.lg);
    final phoneShared = _overview?['phoneShared'];
    return SingleChildScrollView(
      padding: const EdgeInsets.fromLTRB(16, 8, 16, 24),
      child: Center(
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 640),
          child: Column(children: [
            _statusCard(order),
            gap,
            ..._shareLocation(order),
            if (_driver != null) ...[_driverCard(_driver!), gap],
            if (_canReview) ...[_reviewCard(), gap],
            if (phoneShared is bool && !_isCancelled) ...[
              _phoneCard(phoneShared),
              gap,
            ],
            _moneyCard(order),
            gap,
            if (orderSteps(order).contains(_currentStatus)) ...[
              _timeline(order),
              gap,
            ],
            _placesCard(order),
            Wrap(alignment: WrapAlignment.center, children: [
              TextButton.icon(
                onPressed: () => showPrivacySheet(context,
                    byPhone:
                        _hasStore && order['offlineCustomerPhone'] != null),
                icon: const Icon(Icons.verified_user_outlined, size: 18),
                label: const Text('Your privacy'),
              ),
              if (canReportProblem(order))
                ReportProblemButton(
                    orderId: widget.orderId, onReported: _loadOrder),
            ]),
          ]),
        ),
      ),
    );
  }

  // ─── Where it is ──────────────────────────────────
  Widget _statusCard(Map<String, dynamic> order) {
    final color = StatusBadge.colorOf(_currentStatus);
    final arrival = _arrival();
    return GlassCard(
      borderColor: color.withValues(alpha: 0.45),
      padding: const EdgeInsets.all(20),
      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        WrapRow(children: [
          StatusBadge(status: _currentStatus, isRide: _isRide),
          if (_order?['createdAt'] case final String created)
            Text(moment(localTime(created) ?? DateTime.now()),
                style: AppTextStyles.bodySmall),
        ]),
        const SizedBox(height: AppSpacing.md),
        Semantics(
          liveRegion: true,
          child: Text(_headline, style: AppTextStyles.headlineLarge),
        ),
        if (_explanation case final text?)
          Padding(
            padding: const EdgeInsets.only(top: 4),
            child: Text(text, style: AppTextStyles.bodyMedium),
          ),
        if (arrival != null) ...[
          const SizedBox(height: AppSpacing.md),
          Text(
              _isRide && _currentStatus != 'PICKED_UP'
                  ? 'Your driver arrives'
                  : 'Arrives',
              style: AppTextStyles.caption),
          Text(arrival,
              style: AppTextStyles.displayMedium
                  .copyWith(color: AppColors.accent)),
        ],
        if (!_isCancelled && _currentStatus != 'DISPUTED') ...[
          const SizedBox(height: AppSpacing.sm),
          ValueListenableBuilder(
            valueListenable: _driverPosition,
            builder: (_, __, ___) => OrderJourney(
              progress: _progress,
              startIcon: OrderCard.iconOf(order),
              endIcon: _isRide ? Icons.flag_rounded : Icons.home_rounded,
              vehicleIcon: _driver == null
                  ? null
                  : vehicleIcon(_driver!['vehicleType'] as String?),
              isActive: !_isDelivered,
            ),
          ),
        ],
        if (_currentStatus == 'PICKED_UP') ...[
          const SizedBox(height: AppSpacing.md),
          AppButton(
            label: 'Track your driver live',
            icon: Icons.map_rounded,
            onPressed: _openLiveMap,
          ),
        ],
      ]),
    );
  }

  /// "15:10 - 15:20", as long as that is not over already.
  String? _arrival() {
    final from = localTime(_overview?['arrivalFrom']);
    final to = localTime(_overview?['arrivalTo']);
    if (!_driverIsComing || from == null || to == null) return null;
    return to.isBefore(DateTime.now()) ? null : '${clock(from)} - ${clock(to)}';
  }

  // ─── Confirm my location ──────────────────────────
  // Only for an O2O order addressed to this logged-in user's own phone (see
  // OrderService.confirmRecipientLocation): an order from this customer's own
  // cart has no offlineCustomerPhone.
  List<Widget> _shareLocation(Map<String, dynamic> order) {
    if (_locationShared) {
      return [
        GlassCard(
          padding: const EdgeInsets.all(14),
          borderColor: AppColors.accent.withValues(alpha: 0.4),
          child: Row(children: [
            const Icon(Icons.check_circle_rounded,
                color: AppColors.accent, size: 18),
            const SizedBox(width: 8),
            Text('Location shared', style: AppTextStyles.bodyMedium),
          ]),
        ),
        const SizedBox(height: AppSpacing.lg),
      ];
    }
    if (order['offlineCustomerPhone'] == null ||
        order['deliveryLat'] != null ||
        !canChangePlace(_currentStatus)) {
      return const [];
    }
    return [
      if (_locationFlagged) ...[
        GlassCard(
          padding: const EdgeInsets.all(14),
          borderColor: AppColors.warning.withValues(alpha: 0.5),
          child: Row(children: [
            const Icon(Icons.info_outline_rounded,
                color: AppColors.warning, size: 18),
            const SizedBox(width: 8),
            Expanded(
              child: Text(
                'That location looked outside our delivery area, so our team '
                'will review it. You can try sharing again below.',
                style: AppTextStyles.bodyMedium,
              ),
            ),
          ]),
        ),
        const SizedBox(height: 12),
      ],
      GlassCard(
        padding: const EdgeInsets.all(16),
        child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          Row(children: [
            const Icon(Icons.location_on_outlined,
                color: AppColors.primary, size: 20),
            const SizedBox(width: 8),
            Expanded(
              child: Text('Share your exact location',
                  style: AppTextStyles.headlineSmall),
            ),
          ]),
          const SizedBox(height: 8),
          Text(
            'This helps us calculate the correct delivery fee and helps your '
            'driver find you faster.',
            style: AppTextStyles.bodyMedium,
          ),
          const SizedBox(height: 14),
          AppButton(
            label: _locationFlagged ? 'Try Sharing Again' : 'Share My Location',
            icon: Icons.my_location_rounded,
            isLoading: _isSharingLocation,
            onPressed: _confirmMyLocation,
          ),
        ]),
      ),
      const SizedBox(height: AppSpacing.lg),
    ];
  }

  // ─── Who brings it ────────────────────────────────
  Widget _driverCard(Map driver) {
    final profile = _overview?['driver'] as Map<String, dynamic>?;
    final details = vehicleText(driver['vehicleType'], driver['vehiclePlate']);
    final ratings = profile?['ratingCount'] as int? ?? 0;
    final phone = _driverPhone;
    final who = Row(children: [
      ProfileAvatar(
        photoUrl: driver['photoUrl'] as String?,
        icon: Icons.delivery_dining_rounded,
        color: AppColors.driverColor,
      ),
      const SizedBox(width: 12),
      Expanded(
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(driver['fullName'] as String? ?? 'Driver',
                style: AppTextStyles.labelLarge),
            if (ratings > 0)
              Row(mainAxisSize: MainAxisSize.min, children: [
                const Icon(Icons.star_rounded,
                    size: 15, color: AppColors.warning),
                const SizedBox(width: 2),
                Flexible(
                  child: Text(
                      '${(profile!['averageRating'] as num).toStringAsFixed(1)}'
                      ' ($ratings)',
                      style: AppTextStyles.bodySmall),
                ),
              ]),
            if (details.isNotEmpty)
              Text(details, style: AppTextStyles.bodySmall),
            if (profile != null)
              Text('See profile',
                  style: AppTextStyles.bodySmall
                      .copyWith(color: AppColors.primary)),
          ],
        ),
      ),
    ]);
    return GlassCard(
      padding: const EdgeInsets.all(14),
      child: Row(children: [
        Expanded(
          child: profile == null
              ? who
              : Tappable(
                  onTap: () => showDriverSheet(
                    context,
                    driver: {...profile, 'phone': phone},
                    chat: _chat,
                    trackingCode: widget.trackingCode,
                  ),
                  child: who,
                ),
        ),
        const SizedBox(width: 8),
        _contact(),
      ]),
    );
  }

  Widget _contact() {
    final phone = _driverPhone;
    return Row(mainAxisSize: MainAxisSize.min, children: [
      ChatButton(
        chat: _chat,
        label: 'Chat with your driver',
        trackingCode: widget.trackingCode,
        quickReplies: customerQuickReplies,
        photoUrl: _driver?['photoUrl'] as String?,
        phone: phone,
      ),
      if (phone != null) ...[
        const SizedBox(width: 8),
        CallButton(phone: phone, label: 'Call your driver'),
      ],
    ]);
  }

  Widget _phoneCard(bool shared) => GlassCard(
        padding: const EdgeInsets.fromLTRB(16, 10, 8, 10),
        child: MergeSemantics(
          child: Row(children: [
            Icon(
                shared
                    ? Icons.phone_enabled_rounded
                    : Icons.phone_locked_rounded,
                color: shared ? AppColors.warning : AppColors.accent,
                size: 22),
            const SizedBox(width: 12),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text('Share my number', style: AppTextStyles.labelLarge),
                  Text(
                      shared
                          ? 'The driver can call you.'
                          : 'Your number is hidden. The driver uses the chat.',
                      style: AppTextStyles.bodySmall),
                ],
              ),
            ),
            Switch(value: shared, onChanged: _sharePhone),
          ]),
        ),
      );

  Widget _reviewCard() => GlassCard(
        borderColor: AppColors.warning.withValues(alpha: 0.5),
        child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          Text('How was it?', style: AppTextStyles.headlineSmall),
          const SizedBox(height: 4),
          Text('Two taps help the store, the driver and other customers.',
              style: AppTextStyles.bodyMedium),
          const SizedBox(height: 14),
          AppButton(
            label: 'Write a review',
            icon: Icons.star_rounded,
            onPressed: _review,
          ),
        ]),
      );

  // ─── What it costs ────────────────────────────────
  Widget _moneyCard(Map<String, dynamic> order) {
    final fee = order['deliveryFee'] as num?;
    final total = order['grandTotal'] as num? ?? 0;
    final rate = order['exchangeRate'] as num?;
    final goods = _isRide ? 0 : order['totalPrice'] as num? ?? 0;
    // With a free-delivery offer the store pays the fee, or a part of it.
    final feeOff =
        fee == null ? 0 : max(0, ((goods + fee - total) * 100).round()) / 100;

    Widget line(String label, num usd, {num? was, bool isTotal = false}) =>
        Padding(
          padding: const EdgeInsets.only(top: 10),
          child: WrapRow(children: [
            Text(label,
                style: isTotal
                    ? AppTextStyles.labelLarge
                    : AppTextStyles.bodyMedium),
            Price(usd,
                was: was,
                order: order,
                align: CrossAxisAlignment.end,
                style:
                    isTotal ? AppTextStyles.price : AppTextStyles.labelLarge),
          ]),
        );

    return GlassCard(
      padding: const EdgeInsets.all(18),
      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        Text(_isRide ? 'Your fare' : 'Your order',
            style: AppTextStyles.headlineSmall),
        OrderContents(order: order),
        if (goods > 0) line(_hasStore ? 'Items' : 'Value of the parcel', goods),
        if (fee != null && !_isRide) line('Delivery', fee - feeOff, was: fee),
        const Padding(
          padding: EdgeInsets.only(top: 12),
          child: Divider(color: AppColors.glassBorder, height: 1),
        ),
        line('Total', total, isTotal: true),
        if (!_isCancelled) ...[
          const SizedBox(height: 14),
          Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
            const Icon(Icons.payments_rounded,
                size: 18, color: AppColors.accent),
            const SizedBox(width: 8),
            Expanded(
              child: Text(
                rate == null
                    ? 'Cash to the driver.'
                    : 'Cash to the driver, in dollars or in LBP. '
                        'Rate of this order: ${rateText(rate)}.',
                style: AppTextStyles.bodySmall,
              ),
            ),
          ]),
        ],
      ]),
    );
  }

  // ─── Its steps, with their times ──────────────────
  Widget _timeline(Map<String, dynamic> order) {
    final steps = orderSteps(order);
    final now = steps.indexOf(_currentStatus);
    const times = {
      'PENDING': 'createdAt',
      'ACCEPTED': 'acceptedAt',
      'PREPARING': 'storeStartedAt',
      'PICKED_UP': 'pickedUpAt',
      'DELIVERED': 'deliveredAt',
    };
    return GlassCard(
      padding: const EdgeInsets.all(18),
      child: Column(children: [
        for (var i = 0; i < steps.length; i++)
          _step(
            _statusLabels[steps[i]] ?? steps[i],
            i <= now ? localTime(order[times[steps[i]]]) : null,
            isDone: i <= now,
            isNow: i == now,
            isLast: i == steps.length - 1,
          ),
      ]),
    );
  }

  Widget _step(String label, DateTime? time,
      {required bool isDone, required bool isNow, required bool isLast}) {
    final color = isDone ? AppColors.accent : AppColors.glassBorder;
    return IntrinsicHeight(
      child: Row(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
        SizedBox(
          width: 22,
          child: Column(children: [
            Container(
              width: isNow ? 16 : 10,
              height: isNow ? 16 : 10,
              margin: EdgeInsets.only(top: isNow ? 2 : 5),
              decoration: BoxDecoration(
                shape: BoxShape.circle,
                color: isDone ? color : Colors.transparent,
                border: Border.all(color: color, width: 2),
                boxShadow: isNow
                    ? [
                        BoxShadow(
                            color: color.withValues(alpha: 0.6), blurRadius: 10)
                      ]
                    : null,
              ),
            ),
            if (!isLast)
              Expanded(
                child: Container(
                  width: 2,
                  margin: const EdgeInsets.only(top: 4),
                  color: isDone && !isNow ? color : AppColors.glassBorder,
                ),
              ),
          ]),
        ),
        const SizedBox(width: 12),
        Expanded(
          child: Padding(
            padding: EdgeInsets.only(bottom: isLast ? 0 : 16),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(label,
                    style: AppTextStyles.labelLarge.copyWith(
                        color: isDone
                            ? AppColors.textPrimary
                            : AppColors.textHint)),
                if (isNow && !isLast)
                  Text('Current status',
                      style: AppTextStyles.caption
                          .copyWith(color: AppColors.accent)),
              ],
            ),
          ),
        ),
        if (time != null) Text(clock(time), style: AppTextStyles.bodyMedium),
      ]),
    );
  }

  // ─── From where to where ──────────────────────────
  Widget _placesCard(Map<String, dynamic> order) {
    Widget row(IconData icon, String label, Object? text) =>
        text is! String || text.trim().isEmpty
            ? const SizedBox.shrink()
            : Padding(
                padding: const EdgeInsets.symmetric(vertical: 8),
                child: Row(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Icon(icon, size: 20, color: AppColors.primary),
                    const SizedBox(width: 12),
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(label, style: AppTextStyles.caption),
                          Text(text, style: AppTextStyles.bodyMedium),
                        ],
                      ),
                    ),
                  ],
                ),
              );
    final to = order['deliveryAddress'] ?? order['offlineCustomerLandmark'];
    if (order['pickupAddress'] == null && to == null) {
      return const SizedBox.shrink();
    }
    return GlassCard(
      padding: const EdgeInsets.symmetric(horizontal: 18, vertical: 10),
      child: Column(children: [
        row(OrderCard.iconOf(order), _hasStore ? 'From the store' : 'From',
            order['pickupAddress']),
        row(_isRide ? Icons.flag_rounded : Icons.home_rounded,
            _isRide ? 'To' : 'Delivered to', to),
      ]),
    );
  }
}

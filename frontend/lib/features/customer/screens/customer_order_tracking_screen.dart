import 'package:animate_do/animate_do.dart';
import 'package:flutter/material.dart';
import 'package:latlong2/latlong.dart';
import '../../../core/constants/app_colors.dart';
import '../../../core/constants/app_motion.dart';
import '../../../core/constants/app_text_styles.dart';
import '../../../core/constants/api_constants.dart';
import '../../../core/services/api_service.dart';
import '../../../core/services/location_service.dart';
import '../../../core/services/trip_route.dart';
import '../../../core/services/websocket_service.dart';
import '../../../shared/mixins/refresh_after_gap.dart';
import '../../../shared/widgets/app_button.dart';
import '../../../shared/widgets/app_skeleton_card.dart';
import '../../../shared/widgets/app_error_state.dart';
import '../../../shared/widgets/app_toast.dart';
import '../../../shared/widgets/call_button.dart';
import '../../../shared/widgets/glass_card.dart';
import '../../../shared/widgets/profile_avatar.dart';
import '../../../shared/widgets/report_problem_button.dart';
import '../../../shared/widgets/status_badge.dart';
import '../../../shared/widgets/tappable.dart';
import '../widgets/order_feedback_sheet.dart';
import '../../../core/utils/money.dart';
import '../../../core/utils/order_status.dart';
import 'live_tracking_screen.dart';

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
  // NEW — guards against showing the feedback prompt more
  // than once per screen session (e.g. on WebSocket
  // reconnect re-delivering the same DELIVERED status).
  bool _feedbackPromptShown = false;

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

  List<String> get _statusSteps => _isRide
      ? const [
          'PENDING',
          'ACCEPTED',
          'PICKED_UP',
          'DELIVERED',
        ]
      : const [
          'PENDING',
          'ACCEPTED',
          'PREPARING',
          'READY_FOR_PICKUP',
          'PICKED_UP',
          'DELIVERED',
        ];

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

  Map<String, IconData> get _statusIcons => _isRide
      ? const {
          'PENDING': Icons.hail_rounded,
          'ACCEPTED': Icons.person_pin_circle_outlined,
          'PICKED_UP': Icons.directions_car_outlined,
          'DELIVERED': Icons.flag_outlined,
        }
      : const {
          'PENDING': Icons.receipt_outlined,
          'ACCEPTED': Icons.delivery_dining_outlined,
          'PREPARING': Icons.restaurant_menu_outlined,
          'READY_FOR_PICKUP': Icons.inventory_2_outlined,
          'PICKED_UP': Icons.directions_bike_outlined,
          'DELIVERED': Icons.check_circle_outlined,
        };

  @override
  void initState() {
    super.initState();
    _loadOrder();
    _subscribeToUpdates();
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
      _maybeShowFeedbackPrompt();
    } catch (e) {
      // A later refresh that fails keeps the order that is on the screen.
      if (mounted) setState(() => _error = ApiService.getErrorMessage(e));
    } finally {
      if (mounted) setState(() => _isLoading = false);
    }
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
      // Reload full order data on update — this also
      // re-checks and shows the feedback prompt via
      // _maybeShowFeedbackPrompt() at the end of _loadOrder()
      _loadOrder();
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

  Future<void> _refreshDriverPosition() async {
    try {
      final res = await ApiService.instance
          .get(ApiConstants.driverPosition(widget.orderId));
      if (!mounted) return;
      if (res.data is Map<String, dynamic>) {
        _setDriverPosition(res.data as Map<String, dynamic>);
      } else {
        // Nothing to show: perhaps the order was delivered while this phone
        // was not connected.
        _loadOrder();
      }
    } catch (_) {
      // The map keeps the last position and says how old it is.
    }
  }

  void _openLiveMap() {
    final order = _order;
    if (order == null) return;
    LatLng? point(String lat, String lng) => order[lat] is num &&
            order[lng] is num
        ? LatLng((order[lat] as num).toDouble(), (order[lng] as num).toDouble())
        : null;
    final fromStore = order['hasStore'] == true;
    Navigator.push(
      context,
      MaterialPageRoute(
        builder: (_) => LiveTrackingScreen(
          orderId: widget.orderId,
          pickup: point('pickupLat', 'pickupLng'),
          destination: point('deliveryLat', 'deliveryLng'),
          pickupLabel: fromStore ? 'Store' : 'Pickup',
          pickupIcon:
              fromStore ? Icons.storefront_rounded : Icons.trip_origin_rounded,
          destinationLabel: fromStore ? 'Your address' : 'Destination',
          driver: order['driver'] as Map?,
          position: _driverPosition,
          onTheWay: _onTheWay,
          onRefresh: _refreshDriverPosition,
        ),
      ),
    );
  }

  // ─── NEW — auto-show feedback prompt on delivery ──
  // Fires once the order's status is DELIVERED, whether
  // that's because the screen loaded with an already-
  // delivered order, or because the WebSocket just pushed
  // that status live while the customer was watching.
  // Guarded by _feedbackPromptShown so it can never appear
  // twice in the same screen session (e.g. a WebSocket
  // reconnect re-delivering the same status update).
  void _maybeShowFeedbackPrompt() {
    if (_currentStatus != 'DELIVERED') return;
    if (_feedbackPromptShown) return;
    if (!mounted) return;

    _feedbackPromptShown = true;

    // Small delay so the "Delivered" status animation/badge
    // is visible for a moment before the sheet slides up —
    // feels less jarring than an instant modal.
    Future.delayed(const Duration(milliseconds: 600), () {
      if (!mounted) return;
      showOrderFeedbackSheet(context, orderId: widget.orderId);
    });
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

  @override
  Widget build(BuildContext context) {
    final currentIdx = _statusSteps.indexOf(_currentStatus);
    final isDelivered = _currentStatus == 'DELIVERED';
    final isCancelled = _currentStatus == 'CANCELLED';

    return Scaffold(
      backgroundColor: AppColors.background,
      body: SafeArea(
        child: Column(
          children: [
            // Header
            Padding(
              padding: const EdgeInsets.fromLTRB(24, 16, 24, 8),
              child: Row(children: [
                Tappable(
                  label: 'Back',
                  onTap: () => Navigator.pop(context),
                  child: Container(
                    padding: const EdgeInsets.all(10),
                    decoration: BoxDecoration(
                      color: AppColors.glassWhite,
                      borderRadius: BorderRadius.circular(12),
                      border: Border.all(color: AppColors.glassBorder),
                    ),
                    child: const Icon(Icons.arrow_back_rounded,
                        color: AppColors.textPrimary, size: 20),
                  ),
                ),
                const SizedBox(width: 14),
                Expanded(
                    child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text('Track Order', style: AppTextStyles.headlineMedium),
                    Text(
                      widget.trackingCode,
                      style: AppTextStyles.bodyMedium
                          .copyWith(color: AppColors.primary),
                    ),
                  ],
                )),
                Tappable(
                  label: 'Refresh',
                  onTap: _loadOrder,
                  child: Container(
                    padding: const EdgeInsets.all(10),
                    decoration: BoxDecoration(
                      color: AppColors.glassWhite,
                      borderRadius: BorderRadius.circular(12),
                      border: Border.all(color: AppColors.glassBorder),
                    ),
                    child: const Icon(Icons.refresh_rounded,
                        color: AppColors.textPrimary, size: 20),
                  ),
                ),
              ]),
            ),

            Expanded(
              child: _isLoading
                  ? ListView.separated(
                      padding: const EdgeInsets.all(24),
                      itemCount: _loadingSkeletonHeights.length,
                      separatorBuilder: (_, __) => const SizedBox(height: 20),
                      itemBuilder: (_, i) =>
                          AppSkeletonCard(height: _loadingSkeletonHeights[i]),
                    )
                  : _order == null && _error != null
                      ? AppErrorState(message: _error!, onRetry: _loadOrder)
                      : SingleChildScrollView(
                          padding: const EdgeInsets.all(24),
                          child: Column(children: [
                            // ─── Status hero ─────────
                            GlassCard(
                              padding: const EdgeInsets.all(24),
                              child: Column(children: [
                                AnimatedContainer(
                                  duration: const Duration(milliseconds: 400),
                                  width: 80,
                                  height: 80,
                                  decoration: BoxDecoration(
                                    shape: BoxShape.circle,
                                    color: isDelivered
                                        ? AppColors.accent
                                            .withValues(alpha: 0.15)
                                        : isCancelled
                                            ? AppColors.error
                                                .withValues(alpha: 0.15)
                                            : AppColors.primary
                                                .withValues(alpha: 0.15),
                                    border: Border.all(
                                      color: isDelivered
                                          ? AppColors.accent
                                          : isCancelled
                                              ? AppColors.error
                                              : AppColors.primary,
                                      width: 2,
                                    ),
                                    boxShadow: [
                                      BoxShadow(
                                        color: (isDelivered
                                                ? AppColors.accent
                                                : AppColors.primary)
                                            .withValues(alpha: 0.3),
                                        blurRadius: 20,
                                      ),
                                    ],
                                  ),
                                  child: Icon(
                                    _statusIcons[_currentStatus] ??
                                        Icons.local_shipping,
                                    color: isDelivered
                                        ? AppColors.accent
                                        : isCancelled
                                            ? AppColors.error
                                            : AppColors.primary,
                                    size: 36,
                                  ),
                                ),
                                const SizedBox(height: 16),
                                Text(
                                  _statusLabels[_currentStatus] ??
                                      _currentStatus,
                                  style: AppTextStyles.headlineLarge,
                                ),
                                if (isCancelled &&
                                    _order?['cancelReason'] != null)
                                  Padding(
                                    padding: const EdgeInsets.only(top: 4),
                                    child: Text(
                                      'Reason: ${_order!['cancelReason']}',
                                      style: AppTextStyles.bodyMedium,
                                      textAlign: TextAlign.center,
                                    ),
                                  ),
                                const SizedBox(height: 4),
                                StatusBadge(
                                  status: _currentStatus,
                                  isRide: _isRide,
                                ),
                                if (_order != null &&
                                    _currentStatus == 'PICKED_UP') ...[
                                  const SizedBox(height: 20),
                                  AppButton(
                                    label: 'Track your driver live',
                                    icon: Icons.map_rounded,
                                    onPressed: _openLiveMap,
                                  ),
                                ],
                              ]),
                            ),

                            const SizedBox(height: 20),

                            // ─── Progress steps ───────
                            if (currentIdx >= 0)
                              GlassCard(
                                padding: const EdgeInsets.all(20),
                                child: Column(
                                  children: List.generate(
                                    _statusSteps.length,
                                    (i) => _buildAnimatedStep(
                                      i,
                                      currentIdx,
                                    ),
                                  ),
                                ),
                              ),

                            const SizedBox(height: 20),

                            // ─── Confirm my location ───
                            // Only for an O2O order addressed to this
                            // logged-in user's own phone (see
                            // OrderService.confirmRecipientLocation) — a
                            // regular order placed through this customer's
                            // own cart has no offlineCustomerPhone, so this
                            // section stays hidden for the common case.
                            if (_order != null &&
                                _order!['offlineCustomerPhone'] != null &&
                                _order!['deliveryLat'] == null &&
                                !_locationShared &&
                                canChangePlace(_currentStatus)) ...[
                              if (_locationFlagged) ...[
                                GlassCard(
                                  padding: const EdgeInsets.all(14),
                                  borderColor:
                                      AppColors.warning.withValues(alpha: 0.5),
                                  child: Row(children: [
                                    const Icon(Icons.info_outline_rounded,
                                        color: AppColors.warning, size: 18),
                                    const SizedBox(width: 8),
                                    Expanded(
                                      child: Text(
                                        'That location looked outside our '
                                        'delivery area, so our team will '
                                        'review it. You can try sharing again '
                                        'below.',
                                        style: AppTextStyles.bodyMedium,
                                      ),
                                    ),
                                  ]),
                                ),
                                const SizedBox(height: 12),
                              ],
                              GlassCard(
                                padding: const EdgeInsets.all(16),
                                child: Column(
                                  crossAxisAlignment: CrossAxisAlignment.start,
                                  children: [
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
                                      'This helps us calculate the correct '
                                      'delivery fee and helps your driver find '
                                      'you faster.',
                                      style: AppTextStyles.bodyMedium,
                                    ),
                                    const SizedBox(height: 14),
                                    AppButton(
                                      label: _locationFlagged
                                          ? 'Try Sharing Again'
                                          : 'Share My Location',
                                      icon: Icons.my_location_rounded,
                                      isLoading: _isSharingLocation,
                                      onPressed: _confirmMyLocation,
                                    ),
                                  ],
                                ),
                              ),
                              const SizedBox(height: 20),
                            ] else if (_locationShared) ...[
                              GlassCard(
                                padding: const EdgeInsets.all(14),
                                borderColor:
                                    AppColors.accent.withValues(alpha: 0.4),
                                child: Row(children: [
                                  const Icon(Icons.check_circle_rounded,
                                      color: AppColors.accent, size: 18),
                                  const SizedBox(width: 8),
                                  Text('Location shared',
                                      style: AppTextStyles.bodyMedium),
                                ]),
                              ),
                              const SizedBox(height: 20),
                            ],

                            // ─── Driver (once assigned) ──
                            if (_order?['driver'] is Map) ...[
                              _driverCard(_order!['driver'] as Map),
                              const SizedBox(height: 20),
                            ],

                            // ─── Order details ────────
                            if (_order != null)
                              GlassCard(
                                padding: const EdgeInsets.all(20),
                                child: Column(
                                  crossAxisAlignment: CrossAxisAlignment.start,
                                  children: [
                                    Text('Order Details',
                                        style: AppTextStyles.headlineSmall),
                                    const SizedBox(height: 12),
                                    _detailRow('Tracking', widget.trackingCode,
                                        AppColors.primary),
                                    _detailRow(
                                        'Total',
                                        money(_order!['grandTotal'] ?? 0),
                                        AppColors.accent),
                                    if (_order!['deliveryAddress'] != null)
                                      _detailRow(
                                          'Delivery',
                                          _order!['deliveryAddress'].toString(),
                                          AppColors.textPrimary),
                                    if (_order!['customerNotes'] != null &&
                                        (_order!['customerNotes'] as String)
                                            .isNotEmpty)
                                      _detailRow(
                                          'Notes',
                                          _order!['customerNotes'].toString(),
                                          AppColors.textHint),
                                  ],
                                ),
                              ),

                            if (_order != null && canReportProblem(_order!))
                              ReportProblemButton(
                                orderId: widget.orderId,
                                onReported: _loadOrder,
                              ),

                            if (isDelivered) ...[
                              const SizedBox(height: 20),
                              GlassCard(
                                color: AppColors.accent,
                                padding: const EdgeInsets.all(20),
                                child: Column(children: [
                                  const Icon(Icons.check_circle,
                                      color: AppColors.accent, size: 36),
                                  const SizedBox(height: 12),
                                  Text('Order Delivered!',
                                      style: AppTextStyles.headlineMedium
                                          .copyWith(color: AppColors.accent)),
                                  const SizedBox(height: 8),
                                  Text(
                                    'Thank you for ordering with Faster.',
                                    style: AppTextStyles.bodyMedium,
                                    textAlign: TextAlign.center,
                                  ),
                                ]),
                              ),
                            ],
                          ]),
                        ),
            ),
          ],
        ),
      ),
    );
  }

  // Wraps a status-timeline step in a staggered fade/slide entrance,
  // skipped entirely under the platform's reduced-motion setting.
  Widget _driverCard(Map driver) {
    final plate = driver['vehiclePlate'] as String?;
    final vehicle = driver['vehicleType'] as String?;
    final details =
        [vehicle, plate].where((v) => v != null && v.isNotEmpty).join(' • ');
    return GlassCard(
      padding: const EdgeInsets.all(16),
      child: Row(children: [
        ProfileAvatar(
          photoUrl: driver['photoUrl'] as String?,
          icon: Icons.delivery_dining_rounded,
          color: AppColors.driverColor,
        ),
        const SizedBox(width: 14),
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text('Your driver', style: AppTextStyles.caption),
              Text(driver['fullName'] as String? ?? 'Driver',
                  style: AppTextStyles.headlineSmall),
              if (details.isNotEmpty)
                Text(details, style: AppTextStyles.bodyMedium),
            ],
          ),
        ),
        if (driver['phone'] case final String phone
            when _driverIsComing && phone.isNotEmpty) ...[
          const SizedBox(width: 12),
          CallButton(phone: phone, label: 'Call your driver'),
        ],
      ]),
    );
  }

  bool get _driverIsComing => const {
        'ACCEPTED',
        'PREPARING',
        'READY_FOR_PICKUP',
        'PICKED_UP',
      }.contains(_currentStatus);

  Widget _buildAnimatedStep(int index, int currentIndex) {
    final step = _buildStep(index, currentIndex);
    if (AppMotion.reduceMotion(context)) return step;
    return FadeInUp(
      duration: AppMotion.listEntranceDuration,
      delay: Duration(
          milliseconds: index * AppMotion.listStaggerDelay.inMilliseconds),
      child: step,
    );
  }

  Widget _buildStep(int index, int currentIndex) {
    final status = _statusSteps[index];
    final label = _statusLabels[status] ?? status;
    final icon = _statusIcons[status] ?? Icons.radio_button_unchecked;
    final isDone = index <= currentIndex;
    final isCurrent = index == currentIndex;
    final isLast = index == _statusSteps.length - 1;

    return Row(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Column(children: [
          AnimatedContainer(
            duration: const Duration(milliseconds: 300),
            width: 36,
            height: 36,
            decoration: BoxDecoration(
              shape: BoxShape.circle,
              color: isDone ? AppColors.accent : AppColors.glassWhite,
              border: Border.all(
                color: isDone ? AppColors.accent : AppColors.glassBorder,
                width: isCurrent ? 2 : 1,
              ),
              boxShadow: isCurrent
                  ? [
                      BoxShadow(
                        color: AppColors.accent.withValues(alpha: 0.4),
                        blurRadius: 10,
                      ),
                    ]
                  : null,
            ),
            child: Icon(
              isDone ? Icons.check_rounded : icon,
              color: isDone ? AppColors.background : AppColors.textHint,
              size: 18,
            ),
          ),
          if (!isLast)
            AnimatedContainer(
              duration: const Duration(milliseconds: 300),
              width: 2,
              height: 32,
              color: index < currentIndex
                  ? AppColors.accent
                  : AppColors.glassBorder,
            ),
        ]),
        const SizedBox(width: 14),
        Expanded(
            child: Padding(
          padding: const EdgeInsets.only(top: 8),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                label,
                style: AppTextStyles.labelLarge.copyWith(
                  color: isDone ? AppColors.textPrimary : AppColors.textHint,
                ),
              ),
              if (isCurrent)
                Text(
                  'Current status',
                  style:
                      AppTextStyles.caption.copyWith(color: AppColors.accent),
                ),
            ],
          ),
        )),
      ],
    );
  }

  Widget _detailRow(String label, String value, Color color) {
    return Padding(
      padding: const EdgeInsets.only(bottom: 10),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          SizedBox(
            width: 70,
            child: Text(label,
                style:
                    AppTextStyles.caption.copyWith(color: AppColors.textHint)),
          ),
          Expanded(
            child: Text(value,
                style: AppTextStyles.bodyMedium.copyWith(color: color)),
          ),
        ],
      ),
    );
  }
}

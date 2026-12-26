import 'dart:async';
import 'package:animate_do/animate_do.dart';
import 'package:flutter/foundation.dart' show kIsWeb;
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_bloc/flutter_bloc.dart';
import 'package:latlong2/latlong.dart' show LatLng;
import '../../../core/constants/app_colors.dart';
import '../../../core/constants/app_motion.dart';
import '../../../core/constants/app_text_styles.dart';
import '../../../core/services/api_service.dart';
import '../../../core/services/driver_offers.dart';
import '../../../core/services/location_service.dart';
import '../../../core/services/websocket_service.dart';
import '../../../core/services/trip_route.dart';
import '../../../core/constants/api_constants.dart';
import '../widgets/driver_trip_view.dart';
import '../../../shared/mixins/refresh_after_gap.dart';
import '../../../shared/widgets/app_empty_state.dart';
import '../../../shared/widgets/app_error_state.dart';
import '../../../shared/widgets/app_skeleton_card.dart';
import '../../../shared/widgets/glass_card.dart';
import '../../../shared/widgets/status_badge.dart';
import '../../../shared/widgets/app_button.dart';
import '../../../shared/widgets/app_toast.dart';
import '../../../shared/widgets/call_button.dart';
import '../../../shared/widgets/notification_bell_button.dart';
import '../../../shared/widgets/order_contents.dart';
import '../../../shared/widgets/paged_list.dart';
import '../../../shared/widgets/report_problem_button.dart';
import '../../../shared/widgets/wrap_row.dart';
import '../../../shared/widgets/tappable.dart';
import '../../auth/bloc/auth_bloc.dart';
import '../../auth/bloc/auth_event.dart';
import '../../auth/screens/account_screen.dart';
import '../../../core/utils/money.dart';

class _StatusStage {
  final String next;
  final String nextLabel;
  final IconData nextIcon;
  final String successMsg;

  const _StatusStage({
    required this.next,
    required this.nextLabel,
    required this.nextIcon,
    required this.successMsg,
  });
}

const _pickUp = _StatusStage(
  next: 'PICKED_UP',
  nextLabel: 'Picked Up',
  nextIcon: Icons.delivery_dining,
  successMsg: 'Picked up — on the way!',
);
const _deliver = _StatusStage(
  next: 'DELIVERED',
  nextLabel: 'Mark Delivered',
  nextIcon: Icons.check_circle_outline,
  successMsg: 'Delivered! Commission recorded.',
);
const _leave = _StatusStage(
  next: 'CANCELLED',
  nextLabel: 'Give it back',
  nextIcon: Icons.undo_rounded,
  successMsg: 'Order given back. We are looking for another driver.',
);

// The driver's next step. On a store order the store says when it is
// preparing and when it is ready; until it starts, the driver has nothing to
// press. Rides and parcels have no store.
_StatusStage? _nextStage(Map<String, dynamic> order) =>
    switch (order['status']) {
      'ACCEPTED' => order['hasStore'] == true ? null : _pickUp,
      'PREPARING' || 'READY_FOR_PICKUP' => _pickUp,
      'PICKED_UP' => _deliver,
      _ => null,
    };

class DriverDashboardScreen extends StatefulWidget {
  const DriverDashboardScreen({super.key});

  @override
  State<DriverDashboardScreen> createState() => _DriverDashboardScreenState();
}

class _DriverDashboardScreenState extends State<DriverDashboardScreen>
    with RefreshAfterGap {
  int _currentIndex = 0;
  bool _isOnline = false;
  String _currentMode = 'PACKAGE';
  final _orderList = PagedList(ApiConstants.driverOrders);
  List<dynamic> get _orders => _orderList.items;
  Map? _summary;
  Map<String, dynamic>? _debtInfo;
  Map<String, dynamic>? _activeOrder;
  bool _isLoading = false;
  bool _loadFailed = false;

  // Loads can overlap; an older answer must not replace a newer one.
  int _loads = 0;
  int _shownLoad = 0;
  bool _isTogglingStatus = false;
  bool _isUpdatingOrder = false;
  bool _isAcceptingOrder = false;

  // ─── Critical flags to prevent race conditions ────
  // Prevents GPS stream and WS callbacks from firing
  // while logout or status toggle is in progress
  bool _isLoggingOut = false;
  bool _disposed = false;

  // WebSocket + GPS
  StreamSubscription? _locationSub;
  bool _streamIsForDelivery = false;

  // The GPS stream only emits when the driver moves, but the server drops
  // a driver it has not heard from for a while. Re-sending the last
  // position keeps a parked driver available for orders.
  static const Duration _locationHeartbeat = Duration(seconds: 60);
  Timer? _heartbeatTimer;
  ({double lat, double lng})? _lastLocation;

  // At road speed the phone reports more than once a second. The driver's own
  // map shows all of it; the server gets one position every few seconds.
  static const Duration _sendEvery = Duration(seconds: 3);
  DateTime _sentAt = DateTime(0);
  Timer? _sendTimer;

  // Where this driver is, for the trip map.
  final _position = ValueNotifier<DriverPosition?>(null);

  // The active order's map covers the dashboard.
  bool _mapOpen = false;
  int? _driverId;

  // Offers waiting for an answer. The first is on screen; the server sends
  // each one only once, so a new offer must not replace it.
  final List<Map<String, dynamic>> _offers = [];

  // Number of skeleton rows shown while the recent-orders list is loading —
  // a typical phone screen's worth, independent of how many orders will
  // actually come back.
  static const int _recentOrdersSkeletonCount = 4;

  // Only the first few visible order cards get a staggered entrance
  // animation; a long list beyond that would just mean a long wait for
  // the last items to appear.
  static const int _maxAnimatedOrderCards = 5;

  @override
  void initState() {
    super.initState();
    DriverOffers.instance.pending.addListener(_showPendingOffer);
    WidgetsBinding.instance.addPostFrameCallback((_) => _showPendingOffer());
    // Single init — fetch driverId then load everything
    _initDriver();
  }

  @override
  void dispose() {
    _disposed = true;
    DriverOffers.instance.pending.removeListener(_showPendingOffer);
    // Stop GPS stream first (prevents more API calls)
    _stopLocationStream();
    // Then disconnect WebSocket
    WebSocketService.instance.disconnect();
    _position.dispose();
    super.dispose();
  }

  // ─── INIT — single entry point ────────────────────
  // Fetches driverId from status, then loads data,
  // and reconnects WS if session was already online
  Future<void> _initDriver() async {
    try {
      await _loadStatus();
    } catch (_) {
      // Asked again before going online.
    }

    // Load orders and debt in parallel
    await _loadData();
  }

  // Without the driver's id no offer can reach this screen.
  Future<void> _loadStatus() async {
    final res = await ApiService.instance.get(ApiConstants.driverStatus);
    final data = res.data as Map<String, dynamic>?;
    if (data == null || _disposed) return;

    final id = data['driverId'] as int?;
    final wasOnline = data['isOnline'] as bool? ?? false;
    final mode = data['mode'] as String? ?? 'PACKAGE';

    if (mounted) {
      setState(() {
        _driverId = id;
        _isOnline = wasOnline;
        _currentMode = mode == 'OFFLINE' ? 'PACKAGE' : mode;
      });
    }

    // Reconnect if session was already online (e.g. page refresh)
    if (wasOnline && id != null) {
      _connectWebSocket();
      _startLocationStream();
    }
  }

  // ─── LOAD DATA ────────────────────────────────────
  // While the driver was in Google Maps the store may have gone a step on.
  @override
  void refreshAfterGap() {
    if (!_isLoggingOut) _loadData();
  }

  Future<void> _loadData() async {
    if (_disposed || !mounted) return;
    final load = ++_loads;
    setState(() {
      _isLoading = true;
      _loadFailed = false;
    });
    try {
      final (_, debt, summary) = await (
        _orderList.refresh(),
        ApiService.instance.get(ApiConstants.myDebt),
        loadOrderSummary(),
      ).wait;
      if (_disposed || !mounted || load < _shownLoad) return;
      _shownLoad = load;

      setState(() {
        _debtInfo = debt.data as Map<String, dynamic>?;
        _summary = summary;
        _activeOrder = _orders.cast<Map<String, dynamic>?>().firstWhere(
              (o) =>
                  o?['status'] == 'ACCEPTED' ||
                  o?['status'] == 'PREPARING' ||
                  o?['status'] == 'READY_FOR_PICKUP' ||
                  o?['status'] == 'PICKED_UP',
              orElse: () => null,
            );
        if (_activeOrder == null) _mapOpen = false;
      });
      // While an order is carried the GPS also works with the phone locked,
      // and only then.
      if (_locationSub != null && _streamIsForDelivery != _isDelivering) {
        _startLocationStream();
      }
    } catch (_) {
      // Recorded rather than rethrown: an empty list after a failed load
      // shows AppErrorState with a retry instead of the empty state.
      _loadFailed = true;
    }
    if (mounted && !_disposed) setState(() => _isLoading = false);
  }

  // ─── WEBSOCKET ────────────────────────────────────
  void _connectWebSocket() async {
    await WebSocketService.instance.connect();
    if (_driverId != null && !_disposed) {
      WebSocketService.instance.subscribeToDriver(
        _driverId!,
        _onDriverMessage,
      );
    }
  }

  void _onDriverMessage(Map<String, dynamic> data) {
    // Critical: ignore all messages during logout or after dispose
    if (_isLoggingOut || _disposed || !mounted) return;

    final type = data['type'] as String?;
    if (type == 'NEW_ORDER') {
      _showOffer(data);
    } else if (type == 'BLOCKED') {
      setState(() => _isOnline = false);
      _stopLocationStream();
      WebSocketService.instance.disconnect();
      _showError(data['message'] as String? ??
          'Account paused. Pay your balance to continue.');
    } else if (type == 'ACCOUNT_REACTIVATED') {
      // FIX: LedgerService sends this on /topic/driver/{id} when an
      // admin settles the driver's debt in full, but this handler had
      // no case for it — an already-open dashboard stayed stuck showing
      // "Account Paused" with Go-Online disabled until the driver
      // happened to manually refresh, even though the debt was just
      // cleared. _loadData() re-fetches _debtInfo, which drives that UI.
      _loadData();
      _showSuccess(
          data['message'] as String? ?? 'Your account is active again.');
    } else if (type == 'PARTIAL_PAYMENT_RECEIVED' ||
        type == 'COMMISSION_RECORDED') {
      // Also previously silently dropped — refresh the debt/earnings
      // figures this screen shows without implying the account is
      // unblocked (only ACCOUNT_REACTIVATED means that).
      _loadData();
    } else if (type == 'ORDER_CANCELLED') {
      // Normal news, not an app failure.
      _loadData();
      if (mounted) {
        AppToast.warning(
            context, data['message'] as String? ?? 'Your order was cancelled.');
      }
    } else if (type == 'ORDER_TAKEN' || type == 'OFFER_WITHDRAWN') {
      _withdrawOffer(data);
    } else if (type == 'ORDER_UPDATE') {
      _loadData();
    }
  }

  // ─── NEW ORDER OFFERS ─────────────────────────────
  // Come over the WebSocket while the app is open, or from a tapped
  // notification, where every value is a string.
  void _showOffer(Map<String, dynamic> offer, {bool first = false}) {
    final orderId = _offerOrderId(offer);
    if (orderId == null) return;
    setState(() {
      final at = _offers.indexWhere((o) => _offerOrderId(o) == orderId);
      if (at >= 0 && !first) {
        _offers[at] = offer;
        return;
      }
      if (at >= 0) _offers.removeAt(at);
      _offers.insert(first ? 0 : _offers.length, offer);
    });
    if (!kIsWeb) HapticFeedback.heavyImpact();
  }

  void _showPendingOffer() {
    if (!mounted || _isLoggingOut) return;
    if (DriverOffers.instance.pending.value == null) return;
    _showOffer(DriverOffers.instance.take()!, first: true);
  }

  static int? _offerOrderId(Map<String, dynamic> offer) =>
      int.tryParse('${offer['orderId']}');

  // Another driver was faster, or the order was cancelled: the offer
  // disappears instead of failing when tapped.
  void _withdrawOffer(Map<String, dynamic> data) {
    final orderId = _offerOrderId(data);
    final at = _offers.indexWhere((o) => _offerOrderId(o) == orderId);
    if (orderId == null || at < 0) return;
    setState(() => _offers.removeAt(at));
    if (at > 0) return; // it was not on screen yet
    AppToast.info(context,
        data['message'] as String? ?? 'This order is no longer available.');
  }

  // ─── GPS STREAM ───────────────────────────────────
  bool get _isDelivering => _activeOrder?['status'] == 'PICKED_UP';

  void _startLocationStream() {
    _locationSub?.cancel();
    _streamIsForDelivery = _isDelivering;
    _locationSub = LocationService.instance
        .getLiveLocationStream(delivering: _streamIsForDelivery)
        .listen((position) => _onGps(position.latitude, position.longitude),
            // A GPS error must not end the session: the heartbeat keeps
            // the driver available at their last known position.
            onError: (_) {});

    _heartbeatTimer?.cancel();
    _heartbeatTimer =
        Timer.periodic(_locationHeartbeat, (_) => _sendHeartbeat());
  }

  Future<void> _sendHeartbeat() async {
    var location = _lastLocation;
    if (location == null) {
      final position = await LocationService.instance.getCurrentPosition();
      if (position == null) return;
      location = (lat: position.latitude, lng: position.longitude);
    }
    // Cancelled while waiting for GPS (went offline or logged out).
    if (_heartbeatTimer == null) return;
    await _sendLocation(location.lat, location.lng);
  }

  void _onGps(double lat, double lng) {
    if (_isLoggingOut || _disposed) return;
    _setPosition(lat, lng);
    final wait = _sendEvery - DateTime.now().difference(_sentAt);
    if (wait <= Duration.zero) {
      _sendLocation(lat, lng);
    } else {
      // The newest position still goes out, also when the driver stops here.
      _sendTimer ??= Timer(wait, () {
        _sendTimer = null;
        final last = _lastLocation;
        if (last != null) _sendLocation(last.lat, last.lng);
      });
    }
  }

  void _setPosition(double lat, double lng) {
    _lastLocation = (lat: lat, lng: lng);
    _position.value = DriverPosition(LatLng(lat, lng), DateTime.now());
  }

  Future<void> _sendLocation(double lat, double lng) async {
    // Guard: don't send GPS if logging out or disposed
    if (_isLoggingOut || _disposed) return;
    _lastLocation = (lat: lat, lng: lng);
    _sentAt = DateTime.now();

    // PRIMARY: Send GPS via WebSocket (no auth overhead per packet)
    // This is the main channel — fast, lightweight, real-time.
    if (WebSocketService.instance.isConnected) {
      WebSocketService.instance.sendDriverLocation(lat, lng);
      return;
    }

    // FALLBACK: Only use REST if WebSocket is disconnected
    // e.g. during reconnect window after network drop
    try {
      await ApiService.instance.post(
        ApiConstants.driverLocation,
        data: {'lat': lat, 'lng': lng},
      );
    } catch (_) {
      // Silently ignore — location will resume when WS reconnects
    }
  }

  void _stopLocationStream() {
    _locationSub?.cancel();
    _locationSub = null;
    _heartbeatTimer?.cancel();
    _heartbeatTimer = null;
    _sendTimer?.cancel();
    _sendTimer = null;
    _lastLocation = null;
    _position.value = null;
  }

  // ─── TOGGLE ONLINE / OFFLINE ──────────────────────
  // Correct order of operations:
  // GOING OFFLINE: call API → stop GPS → disconnect WS → update UI
  // GOING ONLINE:  call API → connect WS → start GPS → update UI
  Future<void> _toggleOnlineStatus() async {
    if (_isTogglingStatus || _isLoggingOut || !mounted) return;

    setState(() => _isTogglingStatus = true);
    if (!kIsWeb) HapticFeedback.heavyImpact();

    try {
      if (_isOnline) {
        // ── GOING OFFLINE ───────────────────────────
        // Step 1: Ask the backend. With an open order it refuses, and the
        // customer must still see the driver on the map.
        await ApiService.instance.post(ApiConstants.driverOffline);

        // Step 2: Stop GPS
        _stopLocationStream();

        // Step 3: Disconnect WebSocket
        WebSocketService.instance.disconnect();

        // Step 4: Update UI
        if (mounted && !_disposed) {
          setState(() {
            _isOnline = false;
            _offers.clear();
          });
        }
      } else {
        // ── GOING ONLINE ────────────────────────────
        // Step 1: Get GPS location
        final position = await LocationService.instance.getCurrentPosition();
        if (position == null) {
          // Orders are matched by distance, so a made-up position would
          // offer this driver orders they are nowhere near.
          if (mounted && !_disposed) {
            _showError('Turn on location access to go online.');
          }
          return;
        }
        final lat = position.latitude;
        final lng = position.longitude;

        // The call at the start failed: online without the id would mean
        // waiting for offers that never appear.
        if (_driverId == null) {
          final mode = _currentMode;
          await _loadStatus();
          _currentMode = mode;
        }

        // Step 2: Tell backend driver is online
        await ApiService.instance.post(
          ApiConstants.driverOnline,
          data: {'mode': _currentMode, 'lat': lat, 'lng': lng},
        );
        _setPosition(lat, lng);

        // Step 3: Connect WebSocket
        _connectWebSocket();

        // Step 4: Start GPS stream
        _startLocationStream();

        // Step 5: Update UI
        if (mounted && !_disposed) {
          setState(() => _isOnline = true);
        }
      }
    } catch (e) {
      // On error: ensure consistent state
      if (!_isOnline) _stopLocationStream();
      if (mounted && !_disposed) {
        _showError(ApiService.getErrorMessage(e));
      }
    } finally {
      if (mounted && !_disposed) {
        setState(() => _isTogglingStatus = false);
      }
    }
  }

  // ─── SAFE LOGOUT ──────────────────────────────────
  // Goes offline first, then clears session
  Future<void> _handleLogout() async {
    if (_isLoggingOut) return;
    _isLoggingOut = true;

    // Step 1: Stop GPS immediately
    _stopLocationStream();

    // Step 2: Go offline in backend (best effort — don't await failure)
    if (_isOnline) {
      try {
        await ApiService.instance
            .post(ApiConstants.driverOffline)
            .timeout(const Duration(seconds: 3));
      } catch (_) {}
    }

    // Step 3: Disconnect WebSocket
    WebSocketService.instance.disconnect();

    // Step 4: Clear UI state
    if (mounted && !_disposed) {
      setState(() {
        _isOnline = false;
        _offers.clear();
      });
    }

    // Step 5: Clear auth session → AppRouter navigates to Login
    if (mounted && !_disposed) {
      context.read<AuthBloc>().add(LogoutRequested());
    }
  }

  // ─── SWITCH MODE ──────────────────────────────────
  Future<void> _switchMode(String newMode) async {
    if (_isOnline) {
      // Can't switch mode while online — go offline first
      _showError('Go offline first to change your mode');
      return;
    }
    setState(() => _currentMode = newMode);
  }

  // ─── ACCEPT ORDER ─────────────────────────────────
  Future<void> _acceptOrder(int orderId) async {
    // FIX (review 2026-11-01): unlike every other action button on
    // this screen (_isUpdatingOrder, _isPlacingOrder on the cart
    // screen), this had no re-entrancy guard — only _disposed/mounted
    // were checked. A fast double-tap could fire two accept requests
    // for the same order before the first response/rebuild removed
    // the button.
    if (_disposed || !mounted || _isAcceptingOrder) return;
    setState(() {
      _isAcceptingOrder = true;
      _offers.removeWhere((o) => _offerOrderId(o) == orderId);
    });
    try {
      await ApiService.instance.post(ApiConstants.orderAccept(orderId));
      // Busy now. If accepting failed, the next offer is shown instead.
      _offers.clear();
      await _loadData();
      if (_activeOrder?['id'] == orderId) _openMap();
      if (mounted) _showSuccess('Order accepted!');
    } catch (e) {
      if (mounted) _showError(ApiService.getErrorMessage(e));
    } finally {
      if (mounted && !_disposed) setState(() => _isAcceptingOrder = false);
    }
  }

  // ─── TRIP MAP ─────────────────────────────────────
  Future<void> _openMap() async {
    if (_disposed || !mounted) return;
    setState(() => _mapOpen = true);
    if (_position.value != null) return;
    // Offline, or no GPS update yet since the app was opened.
    final here = await LocationService.instance.getCurrentPosition();
    if (here == null || _disposed || _position.value != null) return;
    _position.value =
        DriverPosition(LatLng(here.latitude, here.longitude), DateTime.now());
  }

  // ─── UPDATE ORDER STATUS ──────────────────────────
  Future<void> _updateOrderStatus(int orderId, _StatusStage stage) async {
    if (_disposed || !mounted) return;
    setState(() => _isUpdatingOrder = true);
    try {
      await ApiService.instance.patch(
        ApiConstants.orderStatus(orderId),
        data: {'status': stage.next},
      );
      await _loadData();
      if (mounted) _showSuccess(stage.successMsg);
    } catch (e) {
      if (mounted) _showError(ApiService.getErrorMessage(e));
    } finally {
      if (mounted && !_disposed) setState(() => _isUpdatingOrder = false);
    }
  }

  // ─── GIVE AN ORDER BACK ───────────────────────────
  // The search for a driver starts again on the server.
  Future<void> _leaveOrder(int orderId) async {
    final sure = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: AppColors.surface,
        title:
            Text('Give this order back?', style: AppTextStyles.headlineMedium),
        content: Text('We will look for another driver.',
            style: AppTextStyles.bodyMedium),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx, false),
            child: const Text('Keep it'),
          ),
          TextButton(
            onPressed: () => Navigator.pop(ctx, true),
            child: const Text('Give it back',
                style: TextStyle(color: AppColors.error)),
          ),
        ],
      ),
    );
    if (sure != true) return;
    await _updateOrderStatus(orderId, _leave);
  }

  // ─── BUILD ────────────────────────────────────────
  @override
  Widget build(BuildContext context) {
    final trip = _mapOpen ? _activeOrder : null;
    return PopScope(
      canPop: trip == null,
      onPopInvokedWithResult: (popped, _) {
        if (!popped) setState(() => _mapOpen = false);
      },
      child: Scaffold(
        backgroundColor: AppColors.background,
        body: Stack(children: [
          Offstage(
            offstage: trip != null,
            child: IndexedStack(
              index: _currentIndex,
              children: [
                _buildHomeTab(),
                _buildOrdersTab(),
                _buildEarningsTab(),
              ],
            ),
          ),
          if (trip != null) _buildTripView(trip),
          if (_offers.isNotEmpty && !_isAcceptingOrder)
            _buildIncomingOrderOverlay(),
        ]),
        bottomNavigationBar: trip == null ? _buildBottomNav() : null,
      ),
    );
  }

  // ═══════════════════════════════════════════════════
  // HOME TAB
  // ═══════════════════════════════════════════════════
  Widget _buildHomeTab() {
    final debt = (_debtInfo?['currentDebt'] as num?)?.toDouble() ?? 0.0;
    final isBlocked = _debtInfo?['isBlocked'] as bool? ?? false;

    return SafeArea(
      child: RefreshIndicator(
        onRefresh: _loadData,
        color: AppColors.primary,
        child: SingleChildScrollView(
          physics: const AlwaysScrollableScrollPhysics(),
          padding: const EdgeInsets.all(24),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              // ─── Header ──────────────────────────
              Row(
                mainAxisAlignment: MainAxisAlignment.spaceBetween,
                children: [
                  Expanded(
                      child: Text('Mission Control',
                          style: AppTextStyles.displayMedium)),
                  Row(children: [
                    const NotificationBellButton(),
                    const SizedBox(width: 8),
                    AccountButton(
                      onLogout: _handleLogout,
                    ),
                  ]),
                ],
              ),

              const SizedBox(height: 20),

              // Blocked banner
              if (isBlocked)
                Container(
                  margin: const EdgeInsets.only(bottom: 16),
                  padding: const EdgeInsets.all(16),
                  decoration: BoxDecoration(
                    color: AppColors.error.withValues(alpha: 0.1),
                    borderRadius: BorderRadius.circular(16),
                    border: Border.all(
                        color: AppColors.error.withValues(alpha: 0.4)),
                  ),
                  child: Row(children: [
                    const Icon(Icons.block_rounded,
                        color: AppColors.error, size: 24),
                    const SizedBox(width: 12),
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text('Account Paused',
                              style: AppTextStyles.headlineSmall
                                  .copyWith(color: AppColors.error)),
                          Text(
                              _debtInfo?['message'] as String? ??
                                  'Please contact support.',
                              style: AppTextStyles.bodyMedium),
                        ],
                      ),
                    ),
                  ]),
                ),

              // Active order card
              if (_activeOrder != null) ...[
                _buildActiveOrderCard(_activeOrder!),
                const SizedBox(height: 20),
              ],

              // ─── Online/Offline toggle ────────────
              GlassCard(
                padding: const EdgeInsets.all(20),
                child: Column(children: [
                  Row(
                    mainAxisAlignment: MainAxisAlignment.spaceBetween,
                    children: [
                      Expanded(
                          child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            _isOnline ? 'You are Online' : 'You are Offline',
                            style: AppTextStyles.headlineMedium,
                          ),
                          Text(
                            _isOnline
                                ? 'Mode: $_currentMode'
                                : 'Go online to receive orders',
                            style: AppTextStyles.bodyMedium,
                          ),
                        ],
                      )),
                      AnimatedContainer(
                        duration: const Duration(milliseconds: 500),
                        width: 52,
                        height: 52,
                        decoration: BoxDecoration(
                          shape: BoxShape.circle,
                          color:
                              _isOnline ? AppColors.accent : AppColors.textHint,
                          boxShadow: _isOnline
                              ? [
                                  BoxShadow(
                                    color:
                                        AppColors.accent.withValues(alpha: 0.4),
                                    blurRadius: 20,
                                    spreadRadius: 4,
                                  ),
                                ]
                              : null,
                        ),
                        child: Icon(
                          _isOnline
                              ? Icons.wifi_rounded
                              : Icons.wifi_off_rounded,
                          color: AppColors.background,
                          size: 26,
                        ),
                      ),
                    ],
                  ),

                  const SizedBox(height: 16),

                  // Mode selector (offline only)
                  if (!_isOnline)
                    Row(
                      children: ['PACKAGE', 'PEOPLE', 'HYBRID'].map((mode) {
                        final isSel = _currentMode == mode;
                        final icon = mode == 'PACKAGE'
                            ? Icons.inventory_2_rounded
                            : mode == 'PEOPLE'
                                ? Icons.people_rounded
                                : Icons.bolt_rounded;
                        return Expanded(
                          child: Tappable(
                            selected: isSel,
                            onTap: () => _switchMode(mode),
                            child: AnimatedContainer(
                              duration: const Duration(milliseconds: 200),
                              margin: const EdgeInsets.symmetric(horizontal: 4),
                              padding: const EdgeInsets.symmetric(vertical: 10),
                              decoration: BoxDecoration(
                                color: isSel
                                    ? AppColors.primary.withValues(alpha: 0.15)
                                    : AppColors.glassWhite,
                                borderRadius: BorderRadius.circular(10),
                                border: Border.all(
                                  color: isSel
                                      ? AppColors.primary
                                      : AppColors.glassBorder,
                                ),
                              ),
                              child: Column(children: [
                                Icon(icon,
                                    size: 18,
                                    color: isSel
                                        ? AppColors.primary
                                        : AppColors.textHint),
                                const SizedBox(height: 2),
                                Text(mode,
                                    textAlign: TextAlign.center,
                                    style: AppTextStyles.caption.copyWith(
                                        color: isSel
                                            ? AppColors.primary
                                            : AppColors.textHint,
                                        fontSize: 9)),
                              ]),
                            ),
                          ),
                        );
                      }).toList(),
                    ),

                  const SizedBox(height: 16),

                  // The toggle button
                  _isTogglingStatus
                      ? Container(
                          width: double.infinity,
                          height: 52,
                          decoration: BoxDecoration(
                            color:
                                (_isOnline ? AppColors.error : AppColors.accent)
                                    .withValues(alpha: 0.3),
                            borderRadius: BorderRadius.circular(14),
                          ),
                          child: const Center(
                            child: SizedBox(
                              width: 24,
                              height: 24,
                              child: CircularProgressIndicator(
                                  color: Colors.white, strokeWidth: 2),
                            ),
                          ),
                        )
                      : SizedBox(
                          width: double.infinity,
                          height: 52,
                          child: ElevatedButton.icon(
                            onPressed: isBlocked ? null : _toggleOnlineStatus,
                            icon: Icon(_isOnline
                                ? Icons.wifi_off_rounded
                                : Icons.wifi_rounded),
                            label: Text(
                              _isOnline
                                  ? 'Go Offline'
                                  : 'Go Online — $_currentMode',
                              style: AppTextStyles.labelLarge
                                  .copyWith(color: AppColors.background),
                            ),
                            style: ElevatedButton.styleFrom(
                              backgroundColor: _isOnline
                                  ? AppColors.error
                                  : AppColors.accent,
                              foregroundColor: AppColors.background,
                              disabledBackgroundColor: AppColors.textHint,
                              shape: RoundedRectangleBorder(
                                borderRadius: BorderRadius.circular(14),
                              ),
                              elevation: 0,
                            ),
                          ),
                        ),
                ]),
              ),

              const SizedBox(height: 20),

              // Commission debt card
              GlassCard(
                padding: const EdgeInsets.all(16),
                child: Row(
                  mainAxisAlignment: MainAxisAlignment.spaceBetween,
                  children: [
                    Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text('Commission Due',
                              style: AppTextStyles.bodyMedium),
                          Text(money(debt), style: AppTextStyles.price),
                        ]),
                    SizedBox(
                      width: 44,
                      height: 44,
                      child: CircularProgressIndicator(
                        value: (debt / 20.0).clamp(0.0, 1.0),
                        backgroundColor: AppColors.glassWhite,
                        color: debt > 15 ? AppColors.error : AppColors.accent,
                        strokeWidth: 4,
                      ),
                    ),
                  ],
                ),
              ),

              const SizedBox(height: 24),

              Text('Recent Orders', style: AppTextStyles.headlineMedium),
              const SizedBox(height: 16),

              // Skeletons only on a first load; a refresh (e.g. on a
              // WebSocket update) updates the existing list in place.
              if (_isLoading && _orders.isEmpty)
                ListView.separated(
                  shrinkWrap: true,
                  physics: const NeverScrollableScrollPhysics(),
                  itemCount: _recentOrdersSkeletonCount,
                  separatorBuilder: (_, __) => const SizedBox(height: 12),
                  itemBuilder: (_, __) => const AppSkeletonCard(),
                )
              else if (_orders.isEmpty && _loadFailed)
                AppErrorState(
                  message: "Couldn't load orders",
                  onRetry: _loadData,
                )
              else if (_orders.isEmpty)
                const AppEmptyState(
                  icon: Icons.local_shipping_outlined,
                  message: 'No rides yet',
                )
              else
                ListView.separated(
                  shrinkWrap: true,
                  physics: const NeverScrollableScrollPhysics(),
                  itemCount: _orders.take(5).length,
                  separatorBuilder: (_, __) => const SizedBox(height: 12),
                  itemBuilder: (context, i) =>
                      _buildRecentOrderItem(context, i),
                ),
            ],
          ),
        ),
      ),
    );
  }

  // Wraps the first few recent-order cards in a staggered fade/slide
  // entrance, skipped entirely under the platform's reduced-motion setting.
  Widget _buildRecentOrderItem(BuildContext context, int index) {
    final card = _recentOrderCard(_orders[index] as Map<String, dynamic>);
    if (index >= _maxAnimatedOrderCards || AppMotion.reduceMotion(context)) {
      return card;
    }
    return FadeInUp(
      duration: AppMotion.listEntranceDuration,
      delay: Duration(
          milliseconds: index * AppMotion.listStaggerDelay.inMilliseconds),
      child: card,
    );
  }

  Widget _recentOrderCard(Map<String, dynamic> order) {
    return GlassCard(
      padding: const EdgeInsets.all(14),
      child: Row(children: [
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(order['trackingCode'] ?? '',
                  style: AppTextStyles.labelLarge
                      .copyWith(color: AppColors.primary)),
              const SizedBox(height: 4),
              Text(
                order['deliveryAddress'] ??
                    order['offlineCustomerLandmark'] ??
                    'No address',
                style: AppTextStyles.bodyMedium,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
              ),
            ],
          ),
        ),
        Column(crossAxisAlignment: CrossAxisAlignment.end, children: [
          StatusBadge(
            status: order['status'] ?? '',
            isRide: order['orderType'] == 'MOBILITY',
          ),
          const SizedBox(height: 4),
          Text(money(order['grandTotal'] ?? 0),
              style: AppTextStyles.priceSmall),
        ]),
      ]),
    );
  }

  // ═══════════════════════════════════════════════════
  // ACTIVE ORDER CARD
  // ═══════════════════════════════════════════════════
  Widget _buildActiveOrderCard(Map<String, dynamic> order) {
    final status = order['status'] as String? ?? '';
    final hasStore = order['hasStore'] == true;
    final note = _orderNote(order);
    final contact = orderContact(order);
    final tracking = order['trackingCode'] as String? ?? '';
    final address = order['deliveryAddress'] ??
        order['offlineCustomerLandmark'] ??
        'No address';
    final total = order['grandTotal'] ?? 0;
    final fee = order['deliveryFee'] ?? 0;
    final payStore = (order['driverPaysMerchant'] as num?) ?? 0;

    return GlassCard(
      borderColor: AppColors.accent.withValues(alpha: 0.5),
      padding: const EdgeInsets.all(16),
      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        WrapRow(children: [
          Container(
            padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
            decoration: BoxDecoration(
              color: AppColors.accent.withValues(alpha: 0.15),
              borderRadius: BorderRadius.circular(8),
            ),
            child: Text('ACTIVE ORDER',
                style: AppTextStyles.caption.copyWith(
                    color: AppColors.accent,
                    fontWeight: FontWeight.w800,
                    letterSpacing: 1)),
          ),
          StatusBadge(status: status),
        ]),
        const SizedBox(height: 12),
        Text(tracking,
            style: AppTextStyles.labelLarge.copyWith(color: AppColors.primary)),
        const SizedBox(height: 4),
        Text(address.toString(),
            style: AppTextStyles.bodyMedium,
            maxLines: 2,
            overflow: TextOverflow.ellipsis),
        OrderContents(order: order),
        const SizedBox(height: 12),
        Wrap(spacing: 24, runSpacing: 8, children: [
          // With a free-delivery offer this is less than the items cost:
          // the store covers the driver's fee.
          if (payStore > 0)
            Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
              Text('Pay store', style: AppTextStyles.caption),
              Text(money(payStore), style: AppTextStyles.price),
            ]),
          Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
            Text('Collect', style: AppTextStyles.caption),
            Text(money(total), style: AppTextStyles.price),
          ]),
          Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
            Text('Your fee', style: AppTextStyles.caption),
            Text(money(fee),
                style: AppTextStyles.price.copyWith(color: AppColors.primary)),
          ]),
        ]),
        if (contact != null) ...[
          const SizedBox(height: 12),
          Row(children: [
            Expanded(
              child: Text('Call ${contact.name}: ${contact.phone}',
                  style: AppTextStyles.bodyMedium),
            ),
            CallButton(phone: contact.phone, label: 'Call ${contact.name}'),
          ]),
        ],
        const SizedBox(height: 16),
        _buildStatusProgress(status, hasStore: hasStore),
        const SizedBox(height: 16),
        if (note != null) ...[
          Text(note.text,
              style: AppTextStyles.bodyMedium
                  .copyWith(color: note.warning ? AppColors.warning : null)),
          const SizedBox(height: 12),
        ],
        AppButton(
          label: 'Open map',
          icon: Icons.map_rounded,
          color: AppColors.glassWhite,
          textColor: AppColors.textPrimary,
          onPressed: _openMap,
        ),
        if (_nextStepButton(order) case final button?) ...[
          const SizedBox(height: 12),
          button,
        ],
        if (status != 'PICKED_UP') ...[
          const SizedBox(height: 4),
          Center(
            child: TextButton(
              onPressed: _isUpdatingOrder
                  ? null
                  : () => _leaveOrder(order['id'] as int),
              child: const Text("I can't do this order"),
            ),
          ),
        ] else ...[
          const SizedBox(height: 4),
          Center(
            child: ReportProblemButton(
                orderId: order['id'] as int, onReported: _loadData),
          ),
        ],
      ]),
    );
  }

  Widget _buildTripView(Map<String, dynamic> order) {
    final note = _orderNote(order);
    return DriverTripView(
      key: ValueKey('trip-${order['id']}'),
      order: order,
      position: _position,
      note: note?.text,
      noteIsWarning: note?.warning ?? false,
      nextStep: _nextStepButton(order),
      onClose: () => setState(() => _mapOpen = false),
    );
  }

  Widget? _nextStepButton(Map<String, dynamic> order) {
    final stage = _nextStage(order);
    if (stage == null) return null;
    return AppButton(
      label: stage.nextLabel,
      icon: stage.nextIcon,
      color:
          order['status'] == 'PICKED_UP' ? AppColors.accent : AppColors.primary,
      textColor: AppColors.background,
      isLoading: _isUpdatingOrder,
      onPressed: () => _updateOrderStatus(order['id'] as int, stage),
    );
  }

  ({String text, bool warning})? _orderNote(Map<String, dynamic> order) {
    final status = order['status'];
    if (status == 'PICKED_UP' && !_isOnline) {
      return (
        text: 'You are offline, so the customer cannot follow you on the map. '
            'Please go online.',
        warning: true,
      );
    }
    final news = order['hasStore'] == true ? _storeNews[status] : null;
    return news == null ? null : (text: news, warning: false);
  }

  static const _storeNews = {
    'ACCEPTED': 'Go to the store. It has not started preparing yet.',
    'PREPARING': 'The store is preparing this order.',
    'READY_FOR_PICKUP': 'The order is ready. You can collect it.',
  };

  Widget _buildStatusProgress(String current, {required bool hasStore}) {
    final steps = [
      'ACCEPTED',
      if (hasStore) ...['PREPARING', 'READY_FOR_PICKUP'],
      'PICKED_UP',
      'DELIVERED'
    ];
    final labels = [
      'Accepted',
      if (hasStore) ...['Prep', 'Ready'],
      'Picked',
      'Done'
    ];
    final currentIdx = steps.indexOf(current);

    return Row(
      children: List.generate(steps.length, (i) {
        final done = i <= currentIdx;
        final isCurrent = i == currentIdx;
        return Expanded(
          child: Row(children: [
            Expanded(
                child: Column(children: [
              AnimatedContainer(
                duration: const Duration(milliseconds: 300),
                width: 26,
                height: 26,
                decoration: BoxDecoration(
                    shape: BoxShape.circle,
                    color: done ? AppColors.accent : AppColors.glassWhite,
                    border: Border.all(
                        color: done ? AppColors.accent : AppColors.glassBorder,
                        width: isCurrent ? 2 : 1),
                    boxShadow: isCurrent
                        ? [
                            BoxShadow(
                                color: AppColors.accent.withValues(alpha: 0.4),
                                blurRadius: 8)
                          ]
                        : null),
                child: done
                    ? const Icon(Icons.check_rounded,
                        color: AppColors.background, size: 13)
                    : null,
              ),
              const SizedBox(height: 4),
              Text(labels[i],
                  style: AppTextStyles.caption.copyWith(
                      color: done ? AppColors.accent : AppColors.textHint,
                      fontSize: 8),
                  textAlign: TextAlign.center,
                  // One line: a narrow screen split "Accepted" in two.
                  maxLines: 1,
                  softWrap: false,
                  overflow: TextOverflow.visible),
            ])),
            if (i < steps.length - 1)
              Expanded(
                  child: Container(
                      height: 2,
                      margin: const EdgeInsets.only(bottom: 16),
                      color: i < currentIdx
                          ? AppColors.accent
                          : AppColors.glassBorder)),
          ]),
        );
      }),
    );
  }

  // ═══════════════════════════════════════════════════
  // INCOMING ORDER OVERLAY
  // ═══════════════════════════════════════════════════
  Widget _buildIncomingOrderOverlay() {
    final order = _offers.first;
    final orderId = _offerOrderId(order)!;
    final total = order['grandTotal'] ?? order['totalPrice'] ?? 0;
    final fee = order['deliveryFee'] ?? 0;
    final address = order['deliveryAddress'] ??
        order['offlineCustomerLandmark'] ??
        'No address';
    final pickup = pickupText(order);
    final tracking = order['trackingCode'] ?? '';

    return GestureDetector(
      onTap: () {},
      child: Container(
        color: AppColors.background.withValues(alpha: 0.95),
        child: SafeArea(
          child: Padding(
            padding: const EdgeInsets.all(24),
            child: Column(
              mainAxisAlignment: MainAxisAlignment.center,
              children: [
                Container(
                  width: 80,
                  height: 80,
                  decoration: BoxDecoration(
                    shape: BoxShape.circle,
                    color: AppColors.accent.withValues(alpha: 0.15),
                    border: Border.all(color: AppColors.accent, width: 2),
                    boxShadow: [
                      BoxShadow(
                          color: AppColors.accent.withValues(alpha: 0.4),
                          blurRadius: 24,
                          spreadRadius: 4)
                    ],
                  ),
                  child: const Icon(Icons.delivery_dining,
                      color: AppColors.accent, size: 40),
                ),
                const SizedBox(height: 20),
                Text('New Order!',
                    style: AppTextStyles.displayMedium
                        .copyWith(color: AppColors.accent)),
                const SizedBox(height: 4),
                Text(tracking.toString(),
                    style: AppTextStyles.bodyMedium
                        .copyWith(color: AppColors.primary)),
                const SizedBox(height: 24),
                GlassCard(
                  padding: const EdgeInsets.all(20),
                  child: Column(children: [
                    _orderDetailRow(Icons.store_outlined, 'Pickup', pickup,
                        AppColors.primary),
                    const SizedBox(height: 12),
                    _orderDetailRow(Icons.location_on_outlined, 'Delivery',
                        address.toString(), AppColors.accent),
                    const Divider(color: AppColors.glassBorder, height: 24),
                    Row(
                        mainAxisAlignment: MainAxisAlignment.spaceBetween,
                        children: [
                          Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                Text('Collect from customer',
                                    style: AppTextStyles.caption),
                                Text(money(total), style: AppTextStyles.price),
                              ]),
                          Column(
                              crossAxisAlignment: CrossAxisAlignment.end,
                              children: [
                                Text('Your fee', style: AppTextStyles.caption),
                                Text(money(fee),
                                    style: AppTextStyles.price
                                        .copyWith(color: AppColors.primary)),
                              ]),
                        ]),
                  ]),
                ),
                const SizedBox(height: 24),
                AppButton(
                  label: 'Accept Order',
                  icon: Icons.check_rounded,
                  color: AppColors.accent,
                  textColor: AppColors.background,
                  isLoading: _isAcceptingOrder,
                  onPressed: () => _acceptOrder(orderId),
                ),
                const SizedBox(height: 12),
                Tappable(
                  onTap: () => setState(() => _offers.removeAt(0)),
                  child: Container(
                    width: double.infinity,
                    padding: const EdgeInsets.all(16),
                    alignment: Alignment.center,
                    child: Text('Skip this order',
                        style: AppTextStyles.labelLarge
                            .copyWith(color: AppColors.textHint)),
                  ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }

  Widget _orderDetailRow(
      IconData icon, String label, String value, Color color) {
    return Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
      Container(
        padding: const EdgeInsets.all(6),
        decoration: BoxDecoration(
            color: color.withValues(alpha: 0.1),
            borderRadius: BorderRadius.circular(8)),
        child: Icon(icon, color: color, size: 16),
      ),
      const SizedBox(width: 10),
      Expanded(
          child:
              Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        Text(label, style: AppTextStyles.caption),
        Text(value,
            style: AppTextStyles.bodyMedium,
            maxLines: 2,
            overflow: TextOverflow.ellipsis),
      ])),
    ]);
  }

  // ═══════════════════════════════════════════════════
  // ORDERS TAB
  // ═══════════════════════════════════════════════════
  Widget _buildOrdersTab() {
    return SafeArea(
      child: Padding(
        padding: const EdgeInsets.all(24),
        child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          Row(children: [
            Text('My Orders', style: AppTextStyles.displayMedium),
            const Spacer(),
            Tappable(
              label: 'Refresh',
              onTap: _loadData,
              child: Container(
                  padding: const EdgeInsets.all(10),
                  decoration: BoxDecoration(
                      color: AppColors.glassWhite,
                      borderRadius: BorderRadius.circular(12),
                      border: Border.all(color: AppColors.glassBorder)),
                  child: const Icon(Icons.refresh_rounded,
                      color: AppColors.textPrimary, size: 20)),
            ),
          ]),
          const SizedBox(height: 24),
          Expanded(
            child: _orders.isEmpty
                ? (_loadFailed
                    ? AppErrorState(
                        message: "Couldn't load orders",
                        onRetry: _loadData,
                      )
                    : Center(
                        child: Text('No orders yet',
                            style: AppTextStyles.bodyMedium)))
                : RefreshIndicator(
                    onRefresh: _loadData,
                    color: AppColors.primary,
                    child: ListView.separated(
                      itemCount: _orders.length + (_orderList.hasMore ? 1 : 0),
                      separatorBuilder: (_, __) => const SizedBox(height: 12),
                      itemBuilder: (_, i) {
                        if (i == _orders.length) {
                          return ShowOlderButton(
                              list: _orderList,
                              onLoaded: () => setState(() {}));
                        }
                        final order = _orders[i] as Map<String, dynamic>;
                        return GlassCard(
                          padding: const EdgeInsets.all(16),
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              WrapRow(children: [
                                Text(order['trackingCode'] ?? '',
                                    style: AppTextStyles.labelLarge
                                        .copyWith(color: AppColors.primary)),
                                StatusBadge(
                                  status: order['status'] ?? '',
                                  isRide: order['orderType'] == 'MOBILITY',
                                ),
                              ]),
                              const SizedBox(height: 8),
                              Text('Pickup: ${order['pickupAddress'] ?? 'N/A'}',
                                  style: AppTextStyles.bodyMedium,
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis),
                              Text(
                                  'Delivery: ${order['deliveryAddress'] ?? 'N/A'}',
                                  style: AppTextStyles.bodyMedium,
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis),
                              const SizedBox(height: 8),
                              WrapRow(children: [
                                Text(
                                    'Collect: ${money(order['grandTotal'] ?? 0)}',
                                    style: AppTextStyles.price),
                                Text(
                                    'Your fee: ${money(order['deliveryFee'] ?? 0)}',
                                    style: AppTextStyles.bodyMedium),
                                Text(
                                    'Commission: ${money(order['commissionAmount'] ?? 0)}',
                                    style: AppTextStyles.bodyMedium
                                        .copyWith(color: AppColors.error)),
                              ]),
                            ],
                          ),
                        );
                      },
                    ),
                  ),
          ),
        ]),
      ),
    );
  }

  // ═══════════════════════════════════════════════════
  // EARNINGS TAB
  // ═══════════════════════════════════════════════════
  Widget _buildEarningsTab() {
    final debt = (_debtInfo?['currentDebt'] as num?)?.toDouble() ?? 0.0;
    // Added up by the server: only the newest orders are here.
    final delivered = _orders.where((o) => o['status'] == 'DELIVERED');
    final totalDeliveries = _summary?['delivered'] as int? ?? delivered.length;
    final totalEarned = _summary?['deliveryFees'] as num? ??
        delivered.fold<double>(
            0, (s, o) => s + ((o['deliveryFee'] as num?)?.toDouble() ?? 0.0));

    return SafeArea(
      child: SingleChildScrollView(
        padding: const EdgeInsets.all(24),
        child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          Text('My Earnings', style: AppTextStyles.displayMedium),
          const SizedBox(height: 24),
          Row(children: [
            Expanded(
              child: GlassCard(
                padding: const EdgeInsets.all(16),
                child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      const Icon(Icons.check_circle_outline,
                          color: AppColors.accent, size: 22),
                      const SizedBox(height: 8),
                      Text('$totalDeliveries',
                          style: AppTextStyles.headlineLarge
                              .copyWith(color: AppColors.accent)),
                      Text('Deliveries', style: AppTextStyles.bodyMedium),
                    ]),
              ),
            ),
            const SizedBox(width: 12),
            Expanded(
              child: GlassCard(
                padding: const EdgeInsets.all(16),
                child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      const Icon(Icons.attach_money_rounded,
                          color: AppColors.primary, size: 22),
                      const SizedBox(height: 8),
                      Text(money(totalEarned),
                          style: AppTextStyles.headlineLarge
                              .copyWith(color: AppColors.primary)),
                      Text('Fees Collected', style: AppTextStyles.bodyMedium),
                    ]),
              ),
            ),
          ]),
          const SizedBox(height: 20),
          GlassCard(
            padding: const EdgeInsets.all(20),
            child: Column(children: [
              WrapRow(children: [
                Text('Commission Due', style: AppTextStyles.headlineSmall),
                Text(money(debt),
                    style: AppTextStyles.price.copyWith(
                        color: debt > 15 ? AppColors.error : AppColors.accent)),
              ]),
              const SizedBox(height: 12),
              ClipRRect(
                borderRadius: BorderRadius.circular(8),
                child: LinearProgressIndicator(
                  value: (debt / 20.0).clamp(0.0, 1.0),
                  backgroundColor: AppColors.glassWhite,
                  color: debt > 15 ? AppColors.error : AppColors.accent,
                  minHeight: 8,
                ),
              ),
              const SizedBox(height: 8),
              Text('${money(debt)} accumulated',
                  style: AppTextStyles.bodyMedium),
              if (debt > 0) ...[
                const SizedBox(height: 12),
                const Divider(color: AppColors.glassBorder),
                const SizedBox(height: 12),
                Text(
                    'Pay via OMT or WishMoney,\nthen contact admin to reactivate.',
                    style: AppTextStyles.bodyMedium,
                    textAlign: TextAlign.center),
              ],
            ]),
          ),
        ]),
      ),
    );
  }

  // ─── BOTTOM NAV ───────────────────────────────────
  Widget _buildBottomNav() {
    return Container(
      decoration: const BoxDecoration(
          color: AppColors.surface,
          border: Border(top: BorderSide(color: AppColors.glassBorder))),
      child: BottomNavigationBar(
        currentIndex: _currentIndex,
        onTap: (i) => setState(() => _currentIndex = i),
        items: const [
          BottomNavigationBarItem(
              icon: Icon(Icons.home_outlined),
              activeIcon: Icon(Icons.home),
              label: 'Home'),
          BottomNavigationBarItem(
              icon: Icon(Icons.receipt_long_outlined),
              activeIcon: Icon(Icons.receipt_long),
              label: 'Orders'),
          BottomNavigationBarItem(
              icon: Icon(Icons.account_balance_wallet_outlined),
              activeIcon: Icon(Icons.account_balance_wallet),
              label: 'Earnings'),
        ],
      ),
    );
  }

  // ─── HELPERS ──────────────────────────────────────
  void _showSuccess(String msg) {
    if (!mounted) return;
    AppToast.success(context, msg);
  }

  void _showError(String msg) {
    if (!mounted) return;
    AppToast.error(context, msg);
  }
}

import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:latlong2/latlong.dart' show LatLng;
import 'package:url_launcher/url_launcher.dart';
import '../../../core/constants/app_colors.dart';
import '../../../core/constants/app_text_styles.dart';
import '../../../core/services/trip_route.dart';
import '../../../core/utils/money.dart';
import '../../../shared/widgets/app_toast.dart';
import '../../../shared/widgets/call_button.dart';
import '../../../shared/widgets/status_badge.dart';
import '../../../shared/widgets/trip_map.dart';

/// Where to collect an order or an offer: the store's name and address.
/// Orders of a store without an address say just "Store".
String pickupText(Map<String, dynamic> order) {
  final parts = [order['storeName'], order['pickupAddress']]
      .whereType<String>()
      .where((text) => text.isNotEmpty && text != 'Store');
  return parts.isEmpty ? 'Store location' : parts.join(', ');
}

/// Whom the driver calls about the next stop: the sender of a parcel until it
/// is collected, then whoever gets the order.
({String name, String phone})? orderContact(Map<String, dynamic> order) {
  final customer = order['customerPhone'],
      recipient = order['offlineCustomerPhone'];
  final atSender =
      order['hasStore'] != true && DriverTripView.goesToPickup(order);
  final phone = atSender ? customer ?? recipient : recipient ?? customer;
  if (phone is! String || phone.isEmpty) return null;
  final name = phone == customer ? order['customerName'] as String? : null;
  return (name: name ?? 'the recipient', phone: phone);
}

/// The driver's working screen for one order: the road to the pickup and on to
/// the customer, with the button for the next step.
class DriverTripView extends StatefulWidget {
  final Map<String, dynamic> order;
  final ValueListenable<DriverPosition?> position;

  /// Shown above the button, e.g. what the store is doing.
  final String? note;
  final bool noteIsWarning;

  /// Null while the driver has to wait for the store.
  final Widget? nextStep;
  final VoidCallback onClose;

  /// Null when the customer has no app to write to.
  final Widget? chatButton;

  const DriverTripView({
    super.key,
    required this.order,
    required this.position,
    required this.onClose,
    this.nextStep,
    this.chatButton,
    this.note,
    this.noteIsWarning = false,
  });

  static bool goesToPickup(Map<String, dynamic> order) =>
      order['status'] != 'PICKED_UP';

  @override
  State<DriverTripView> createState() => _DriverTripViewState();
}

class _DriverTripViewState extends State<DriverTripView> {
  late final TripRoute _route = TripRoute(
    orderId: widget.order['id'] as int,
    position: widget.position,
    toPickup: DriverTripView.goesToPickup(widget.order),
  );

  bool get _toPickup => DriverTripView.goesToPickup(widget.order);
  bool get _hasStore => widget.order['hasStore'] == true;
  bool get _isRide => widget.order['orderType'] == 'MOBILITY';

  LatLng? get _pickup => _point('pickupLat', 'pickupLng');
  LatLng? get _dropoff => _point('deliveryLat', 'deliveryLng');
  LatLng? get _target => _toPickup ? _pickup : _dropoff;

  LatLng? _point(String lat, String lng) {
    final a = widget.order[lat], b = widget.order[lng];
    return a is num && b is num ? LatLng(a.toDouble(), b.toDouble()) : null;
  }

  @override
  void initState() {
    super.initState();
    _route.load();
  }

  @override
  void didUpdateWidget(DriverTripView old) {
    super.didUpdateWidget(old);
    if (_route.toPickup != _toPickup) {
      // It redraws the map, which must not happen in the middle of a build.
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (mounted) _route.toPickup = _toPickup;
      });
    }
  }

  @override
  void dispose() {
    _route.dispose();
    super.dispose();
  }

  // Spoken directions: the driver's own navigation app does that best.
  Future<void> _navigate(LatLng to) async {
    final opened = await launchUrl(
      Uri.https('www.google.com', '/maps/dir/', {
        'api': '1',
        'destination': '${to.latitude},${to.longitude}',
        'travelmode': 'driving',
      }),
      mode: LaunchMode.externalApplication,
    ).catchError((_) => false);
    if (!opened && mounted) {
      AppToast.error(context, 'Could not open Google Maps.');
    }
  }

  @override
  Widget build(BuildContext context) {
    return ColoredBox(
      color: AppColors.background,
      child: SafeArea(
        child: Column(children: [
          _header(),
          Expanded(
            child: TripMap(
              route: _route,
              pickup: _pickup,
              destination: _dropoff,
              pickupLabel: _hasStore ? 'Store' : 'Pickup',
              destinationLabel: _isRide ? 'Destination' : 'Customer',
              driverLabel: 'You',
              pickupIcon: _hasStore
                  ? Icons.storefront_rounded
                  : Icons.trip_origin_rounded,
              vehicleType:
                  (widget.order['driver'] as Map?)?['vehicleType'] as String?,
            ),
          ),
          _panel(),
        ]),
      ),
    );
  }

  Widget _header() {
    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 12, 16, 12),
      child: Row(children: [
        IconButton(
          tooltip: 'Close the map',
          onPressed: widget.onClose,
          style: IconButton.styleFrom(
            backgroundColor: AppColors.glassWhite,
            shape: RoundedRectangleBorder(
              borderRadius: BorderRadius.circular(12),
              side: const BorderSide(color: AppColors.glassBorder),
            ),
          ),
          icon: const Icon(Icons.arrow_back_rounded,
              color: AppColors.textPrimary, size: 20),
        ),
        const SizedBox(width: 14),
        Expanded(
          child: Text(widget.order['trackingCode'] as String? ?? '',
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style:
                  AppTextStyles.labelLarge.copyWith(color: AppColors.primary)),
        ),
        const SizedBox(width: 8),
        StatusBadge(
            status: widget.order['status'] as String? ?? '', isRide: _isRide),
      ]),
    );
  }

  String get _title => _toPickup
      ? (_hasStore ? 'Go to the store' : 'Go to the pickup')
      : (_isRide ? 'Drive to the destination' : 'Go to the customer');

  Widget _panel() {
    final order = widget.order;
    final target = _target;
    final contact = orderContact(order);
    final address = _toPickup
        ? (_hasStore ? pickupText(order) : order['pickupAddress'])
        : order['deliveryAddress'] ?? order['offlineCustomerLandmark'];
    final payStore = (order['driverPaysMerchant'] as num?) ?? 0;
    final amount = _toPickup
        ? (payStore > 0 ? 'Pay the store ${dollarsOrPounds(payStore, order['exchangeRate'])}' : null)
        : 'Collect ${dollarsOrPounds(order['grandTotal'], order['exchangeRate'])}';

    return Container(
      width: double.infinity,
      padding: const EdgeInsets.fromLTRB(20, 16, 20, 16),
      decoration: const BoxDecoration(
        color: AppColors.surface,
        borderRadius: BorderRadius.vertical(top: Radius.circular(20)),
      ),
      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(_title, style: AppTextStyles.headlineSmall),
                if (address is String && address.isNotEmpty)
                  Text(address,
                      maxLines: 2,
                      overflow: TextOverflow.ellipsis,
                      style: AppTextStyles.bodyMedium),
                const SizedBox(height: 6),
                ListenableBuilder(
                  listenable: _route,
                  builder: (_, __) => Text(
                    target == null
                        ? 'This address has no exact place on the map.'
                        : distanceLeft(
                                _route, widget.position.value?.point, target) ??
                            'Waiting for your location...',
                    style: AppTextStyles.labelLarge.copyWith(
                        color: target == null
                            ? AppColors.warning
                            : AppColors.accent),
                  ),
                ),
                if (amount != null) ...[
                  const SizedBox(height: 6),
                  Text(amount, style: AppTextStyles.labelLarge),
                ],
              ],
            ),
          ),
          if (target != null ||
              contact != null ||
              widget.chatButton != null) ...[
            const SizedBox(width: 12),
            Column(children: [
              if (target != null) _navigateButton(target),
              if (widget.chatButton != null) ...[
                const SizedBox(height: 8),
                widget.chatButton!,
              ],
              if (contact != null) ...[
                const SizedBox(height: 8),
                CallButton(phone: contact.phone, label: 'Call ${contact.name}'),
              ],
            ]),
          ],
        ]),
        if (widget.note != null) ...[
          const SizedBox(height: 8),
          Text(widget.note!,
              style: AppTextStyles.bodyMedium.copyWith(
                  color: widget.noteIsWarning ? AppColors.warning : null)),
        ],
        if (widget.nextStep != null) ...[
          const SizedBox(height: 14),
          widget.nextStep!,
        ],
      ]),
    );
  }

  Widget _navigateButton(LatLng target) {
    return Semantics(
      button: true,
      label: 'Navigate with Google Maps',
      excludeSemantics: true,
      onTap: () => _navigate(target),
      child: InkWell(
        onTap: () => _navigate(target),
        borderRadius: BorderRadius.circular(16),
        child: Column(children: [
          Container(
            width: 52,
            height: 52,
            decoration: const BoxDecoration(
                color: AppColors.primary, shape: BoxShape.circle),
            child: const Icon(Icons.navigation_rounded,
                color: AppColors.background, size: 26),
          ),
          const SizedBox(height: 4),
          Text('Navigate', style: AppTextStyles.caption),
        ]),
      ),
    );
  }
}

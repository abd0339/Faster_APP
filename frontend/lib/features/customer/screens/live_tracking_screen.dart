import 'dart:async';
import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:latlong2/latlong.dart' show LatLng;
import '../../../core/constants/app_colors.dart';
import '../../../core/constants/app_text_styles.dart';
import '../../../core/services/trip_route.dart';
import '../../../shared/widgets/profile_avatar.dart';
import '../../../shared/widgets/trip_map.dart';

/// The driver moving on a map, on the way to the customer.
///
/// Opened on top of the order's tracking screen, which hears the updates and
/// hands them over in [position]. Closes itself when [onTheWay] ends.
class LiveTrackingScreen extends StatefulWidget {
  final int orderId;
  final LatLng? pickup;
  final LatLng? destination;
  final String pickupLabel;
  final String destinationLabel;
  final IconData pickupIcon;
  final Map? driver;

  /// Buttons to reach the driver.
  final Widget? contact;
  final ValueListenable<DriverPosition?> position;
  final ValueListenable<bool> onTheWay;

  /// Asks the server where the driver is: when the map opens, and whenever
  /// nothing was heard for a while (a lost connection).
  final Future<void> Function() onRefresh;

  const LiveTrackingScreen({
    super.key,
    required this.orderId,
    required this.pickup,
    required this.destination,
    required this.position,
    required this.onTheWay,
    required this.onRefresh,
    this.pickupLabel = 'Store',
    this.destinationLabel = 'Your address',
    this.pickupIcon = Icons.storefront_rounded,
    this.driver,
    this.contact,
  });

  @override
  State<LiveTrackingScreen> createState() => _LiveTrackingScreenState();
}

class _LiveTrackingScreenState extends State<LiveTrackingScreen> {
  static const _refreshEvery = Duration(seconds: 20);

  // A parked driver's phone still reports once a minute, so anything older
  // means it cannot be reached.
  static const _oldAfter = Duration(seconds: 90);

  late final TripRoute _route =
      TripRoute(orderId: widget.orderId, position: widget.position);
  Timer? _refreshTimer;

  @override
  void initState() {
    super.initState();
    widget.onTheWay.addListener(_onStatus);
    _refreshTimer = Timer.periodic(_refreshEvery, (_) {
      final last = widget.position.value;
      if (last == null || DateTime.now().difference(last.at) >= _refreshEvery) {
        widget.onRefresh();
      }
      setState(() {}); // "3 min ago" moves on
    });
    _route.load();
    widget.onRefresh();
  }

  @override
  void dispose() {
    widget.onTheWay.removeListener(_onStatus);
    _refreshTimer?.cancel();
    _route.dispose();
    super.dispose();
  }

  void _onStatus() {
    if (widget.onTheWay.value || !mounted) return;
    final route = ModalRoute.of(context);
    if (route != null && route.isCurrent) Navigator.of(context).pop();
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      backgroundColor: AppColors.background,
      body: SafeArea(
        child: Column(children: [
          _header(),
          Expanded(
            child: TripMap(
              route: _route,
              pickup: widget.pickup,
              destination: widget.destination,
              pickupLabel: widget.pickupLabel,
              destinationLabel: widget.destinationLabel,
              driverLabel: 'Driver',
              pickupIcon: widget.pickupIcon,
              vehicleType: widget.driver?['vehicleType'] as String?,
            ),
          ),
          ListenableBuilder(
            listenable: _route,
            builder: (_, __) => _driverPanel(),
          ),
        ]),
      ),
    );
  }

  Widget _header() {
    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 12, 16, 12),
      child: Row(children: [
        IconButton(
          tooltip: 'Back',
          onPressed: () => Navigator.pop(context),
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
          child: Text('Live tracking', style: AppTextStyles.headlineMedium),
        ),
      ]),
    );
  }

  Widget _driverPanel() {
    final driver = widget.driver;
    final details = [driver?['vehicleType'], driver?['vehiclePlate']]
        .where((v) => v is String && v.isNotEmpty)
        .join(' • ');
    return Container(
      width: double.infinity,
      padding: const EdgeInsets.all(20),
      decoration: const BoxDecoration(
        color: AppColors.surface,
        borderRadius: BorderRadius.vertical(top: Radius.circular(20)),
      ),
      child: Row(children: [
        ProfileAvatar(
          photoUrl: driver?['photoUrl'] as String?,
          icon: Icons.delivery_dining_rounded,
          color: AppColors.driverColor,
        ),
        const SizedBox(width: 14),
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(driver?['fullName'] as String? ?? 'Your driver',
                  style: AppTextStyles.headlineSmall),
              if (details.isNotEmpty)
                Text(details, style: AppTextStyles.bodyMedium),
              const SizedBox(height: 4),
              Text(
                _whereabouts(),
                style: AppTextStyles.labelLarge.copyWith(
                    color: _isOld ? AppColors.warning : AppColors.accent),
              ),
            ],
          ),
        ),
        if (widget.contact != null) widget.contact!,
      ]),
    );
  }

  Duration? get _age {
    final at = widget.position.value?.at;
    return at == null ? null : DateTime.now().difference(at);
  }

  bool get _isOld => _age == null || _age! > _oldAfter;

  String _whereabouts() {
    final here = widget.position.value?.point;
    if (here == null) return "Waiting for the driver's location...";
    if (_isOld) {
      final minutes = _age!.inSeconds ~/ 60;
      return 'Last seen ${minutes < 1 ? 1 : minutes} min ago';
    }
    return distanceLeft(_route, here, widget.destination) ?? 'On the way';
  }
}

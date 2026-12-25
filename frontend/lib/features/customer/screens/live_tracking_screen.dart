import 'dart:async';
import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter_map/flutter_map.dart';
import 'package:latlong2/latlong.dart' show LatLng;
import '../../../core/constants/app_colors.dart';
import '../../../core/constants/app_motion.dart';
import '../../../core/constants/app_text_styles.dart';
import '../../../core/utils/distance_calculator.dart';
import '../../../shared/widgets/osm_map.dart';
import '../../../shared/widgets/profile_avatar.dart';

/// Where a driver was, and when that was by this phone's clock.
class DriverPosition {
  final LatLng point;
  final DateTime at;

  const DriverPosition(this.point, this.at);
}

/// The driver moving on a map, from the store to the customer.
///
/// Opened on top of the order's tracking screen, which hears the updates and
/// hands them over in [position]. Closes itself when [onTheWay] ends.
class LiveTrackingScreen extends StatefulWidget {
  final LatLng? pickup;
  final LatLng? destination;
  final String pickupLabel;
  final String destinationLabel;
  final IconData pickupIcon;
  final Map? driver;
  final ValueListenable<DriverPosition?> position;
  final ValueListenable<bool> onTheWay;

  /// Asks the server where the driver is: when the map opens, and whenever
  /// nothing was heard for a while (a lost connection).
  final Future<void> Function() onRefresh;

  const LiveTrackingScreen({
    super.key,
    required this.pickup,
    required this.destination,
    required this.position,
    required this.onTheWay,
    required this.onRefresh,
    this.pickupLabel = 'Store',
    this.destinationLabel = 'Your address',
    this.pickupIcon = Icons.storefront_rounded,
    this.driver,
  });

  @override
  State<LiveTrackingScreen> createState() => _LiveTrackingScreenState();
}

class _LiveTrackingScreenState extends State<LiveTrackingScreen>
    with SingleTickerProviderStateMixin {
  static const _beirut = LatLng(33.8938, 35.5018);
  static const _refreshEvery = Duration(seconds: 20);

  // A parked driver's phone still reports once a minute, so anything older
  // means it cannot be reached.
  static const _oldAfter = Duration(seconds: 90);

  final MapController _map = MapController();
  late final AnimationController _move = AnimationController(
    vsync: this,
    duration: const Duration(milliseconds: 900),
  );
  Timer? _refreshTimer;

  // The marker glides from one reported point to the next.
  LatLng? _from;
  LatLng? _to;

  // Until the customer moves the map themself.
  bool _keepInView = true;

  @override
  void initState() {
    super.initState();
    _to = widget.position.value?.point;
    widget.position.addListener(_onPosition);
    widget.onTheWay.addListener(_onStatus);
    _refreshTimer = Timer.periodic(_refreshEvery, (_) {
      final last = widget.position.value;
      if (last == null || DateTime.now().difference(last.at) >= _refreshEvery) {
        widget.onRefresh();
      }
      setState(() {}); // "3 min ago" moves on
    });
    widget.onRefresh();
  }

  @override
  void dispose() {
    widget.position.removeListener(_onPosition);
    widget.onTheWay.removeListener(_onStatus);
    _refreshTimer?.cancel();
    _move.dispose();
    _map.dispose();
    super.dispose();
  }

  void _onStatus() {
    if (widget.onTheWay.value || !mounted) return;
    final route = ModalRoute.of(context);
    if (route != null && route.isCurrent) Navigator.of(context).pop();
  }

  void _onPosition() {
    final next = widget.position.value?.point;
    if (next == null || !mounted) return;
    setState(() {
      _from = _shown;
      _to = next;
    });
    if (_from == null || AppMotion.reduceMotion(context)) {
      _move.value = 1;
    } else {
      _move.forward(from: 0);
    }
    if (_keepInView) _showAll();
  }

  LatLng? get _shown {
    final from = _from, to = _to;
    if (from == null || to == null) return to;
    final t = Curves.easeInOut.transform(_move.value);
    return LatLng(from.latitude + (to.latitude - from.latitude) * t,
        from.longitude + (to.longitude - from.longitude) * t);
  }

  CameraFit? get _everything {
    final points = [widget.pickup, _to, widget.destination]
        .whereType<LatLng>()
        .toList();
    if (points.isEmpty) return null;
    return CameraFit.coordinates(
      coordinates: points,
      // Room for the pins and their labels, which stand above the points.
      padding: const EdgeInsets.fromLTRB(56, 88, 56, 48),
      maxZoom: 16,
    );
  }

  void _showAll() {
    final fit = _everything;
    if (fit != null) _map.fitCamera(fit);
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      backgroundColor: AppColors.background,
      body: SafeArea(
        child: Column(children: [
          _header(),
          Expanded(
            child: Stack(children: [
              FlutterMap(
                mapController: _map,
                options: MapOptions(
                  initialCenter: _beirut,
                  initialZoom: 13,
                  initialCameraFit: _everything,
                  minZoom: 4,
                  maxZoom: 19,
                  interactionOptions: const InteractionOptions(
                    flags: InteractiveFlag.all & ~InteractiveFlag.rotate,
                  ),
                  onPositionChanged: (_, byHand) {
                    if (byHand) _keepInView = false;
                  },
                ),
                children: [
                  const OsmTiles(),
                  AnimatedBuilder(
                    animation: _move,
                    builder: (_, __) => _route(_shown),
                  ),
                  AnimatedBuilder(
                    animation: _move,
                    builder: (_, __) => MarkerLayer(markers: _markers(_shown)),
                  ),
                ],
              ),
              const OsmAttribution(),
              Positioned(
                right: 12,
                bottom: 28,
                child: FloatingActionButton.small(
                  heroTag: null,
                  tooltip: 'Show the whole trip',
                  backgroundColor: AppColors.surface,
                  foregroundColor: AppColors.primary,
                  onPressed: () {
                    _keepInView = true;
                    _showAll();
                  },
                  child: const Icon(Icons.center_focus_strong_rounded),
                ),
              ),
            ]),
          ),
          _driverPanel(),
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

  // Straight lines: the way behind the driver in grey, the rest dotted.
  Widget _route(LatLng? driver) {
    final pickup = widget.pickup, destination = widget.destination;
    final start = driver ?? pickup;
    return PolylineLayer(polylines: [
      if (pickup != null && driver != null)
        Polyline(
          points: [pickup, driver],
          strokeWidth: 4,
          color: Colors.blueGrey.withValues(alpha: 0.6),
        ),
      if (start != null && destination != null)
        Polyline(
          points: [start, destination],
          strokeWidth: 6,
          color: AppColors.customerColor,
          isDotted: true,
        ),
    ]);
  }

  List<Marker> _markers(LatLng? driver) => [
        if (widget.pickup != null)
          _pin(widget.pickup!, widget.pickupLabel, widget.pickupIcon,
              AppColors.background, AppColors.primary),
        if (widget.destination != null)
          _pin(widget.destination!, widget.destinationLabel,
              Icons.home_rounded, Colors.white, AppColors.customerColor),
        if (driver != null)
          _pin(driver, 'Driver', _vehicleIcon, AppColors.background,
              AppColors.driverColor,
              size: 46),
      ];

  // The middle of the circle is the exact place.
  Marker _pin(LatLng point, String label, IconData icon, Color iconColor,
      Color color,
      {double size = 36}) {
    return Marker(
      key: ValueKey('pin-$label'),
      point: point,
      width: 120,
      height: size + 40,
      child: Column(mainAxisAlignment: MainAxisAlignment.center, children: [
        Container(
          height: 18,
          padding: const EdgeInsets.symmetric(horizontal: 6),
          decoration: BoxDecoration(
            color: AppColors.background,
            borderRadius: BorderRadius.circular(6),
          ),
          child: Text(label,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              textScaler: TextScaler.noScaling,
              style: AppTextStyles.caption
                  .copyWith(color: AppColors.textPrimary, fontSize: 11)),
        ),
        const SizedBox(height: 2),
        Container(
          width: size,
          height: size,
          decoration: BoxDecoration(
            color: color,
            shape: BoxShape.circle,
            border: Border.all(color: AppColors.background, width: 2.5),
            boxShadow: const [
              BoxShadow(color: Colors.black38, blurRadius: 6),
            ],
          ),
          child: Icon(icon, color: iconColor, size: size * 0.56),
        ),
        const SizedBox(height: 20), // balances the label
      ]),
    );
  }

  IconData get _vehicleIcon =>
      switch ('${widget.driver?['vehicleType']}'.toUpperCase()) {
        'CAR' => Icons.directions_car_rounded,
        'TOKTOK' => Icons.electric_rickshaw_rounded,
        'VAN' => Icons.local_shipping_rounded,
        _ => Icons.two_wheeler_rounded,
      };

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
    final to = widget.destination;
    final away = to == null ? null : _distance(here, to);
    if (_isOld) {
      final minutes = _age!.inSeconds ~/ 60;
      final seen = 'Last seen ${minutes < 1 ? 1 : minutes} min ago';
      return away == null ? seen : '$seen, $away away';
    }
    return away == null ? 'On the way' : 'About $away away';
  }

  static String _distance(LatLng a, LatLng b) {
    final km = DistanceCalculator.kilometersBetween(
        a.latitude, a.longitude, b.latitude, b.longitude);
    if (km > 0.9) return '${km.toStringAsFixed(1)} km';
    return '${(km * 10).ceil().clamp(1, 9)}00 m';
  }
}

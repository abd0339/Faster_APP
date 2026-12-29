import 'dart:math';
import 'package:flutter/material.dart';
import 'package:flutter_map/flutter_map.dart';
import 'package:latlong2/latlong.dart' show LatLng;
import '../../core/constants/app_colors.dart';
import '../../core/constants/app_motion.dart';
import '../../core/constants/app_text_styles.dart';
import '../../core/services/trip_route.dart';
import '../../core/utils/distance_calculator.dart';
import 'osm_map.dart';

/// How far a driver at [here] still has to go: by road with the time, or in a
/// straight line without road data. Null when it is not known.
String? distanceLeft(TripRoute route, LatLng? here, LatLng? to) {
  final road = route.ahead;
  if (road != null && here != null) {
    final minutes = max(1, (road.seconds / 60).ceil());
    return 'About $minutes min away • ${_distance(road.meters / 1000)}';
  }
  if (here == null || to == null) return null;
  return 'About ${_distance(DistanceCalculator.kilometersBetween(here.latitude, here.longitude, to.latitude, to.longitude))} away';
}

String _distance(double km) => km > 0.9
    ? '${km.toStringAsFixed(1)} km'
    : '${(km * 10).ceil().clamp(1, 9)}00 m';

/// The pickup, the customer and the driver moving between them along the road.
class TripMap extends StatefulWidget {
  final TripRoute route;
  final LatLng? pickup;
  final LatLng? destination;
  final String pickupLabel;
  final String destinationLabel;
  final String driverLabel;
  final IconData pickupIcon;
  final String? vehicleType;

  const TripMap({
    super.key,
    required this.route,
    required this.pickup,
    required this.destination,
    required this.pickupLabel,
    required this.destinationLabel,
    required this.driverLabel,
    required this.pickupIcon,
    this.vehicleType,
  });

  @override
  State<TripMap> createState() => _TripMapState();
}

class _TripMapState extends State<TripMap>
    with SingleTickerProviderStateMixin {
  static const _beirut = LatLng(33.8938, 35.5018);

  // A shorter step is GPS noise and says nothing about the direction.
  static const _headingStepKm = 0.008;

  final MapController _map = MapController();
  late final AnimationController _move = AnimationController(
    vsync: this,
    duration: const Duration(milliseconds: 900),
  );

  // The marker glides from one reported point to the next.
  LatLng? _from;
  LatLng? _to;
  double? _heading;

  // Until the user moves the map themself.
  bool _keepInView = true;

  @override
  void initState() {
    super.initState();
    _to = _reported;
    widget.route.addListener(_onRoute);
  }

  @override
  void dispose() {
    widget.route.removeListener(_onRoute);
    _move.dispose();
    _map.dispose();
    super.dispose();
  }

  LatLng? get _reported {
    final point = widget.route.position.value?.point;
    return point == null ? null : widget.route.onRoad(point);
  }

  // The driver moved, or the road changed.
  void _onRoute() {
    if (!mounted) return;
    final next = _reported;
    if (next != null && next != _to) {
      final from = _shown;
      _from = from;
      _to = next;
      if (from == null || AppMotion.reduceMotion(context)) {
        _move.value = 1;
      } else {
        _move.forward(from: 0);
      }
      if (from != null &&
          DistanceCalculator.kilometersBetween(from.latitude, from.longitude,
                  next.latitude, next.longitude) >
              _headingStepKm) {
        _heading = atan2(
            (next.longitude - from.longitude) * cos(next.latitude * pi / 180),
            next.latitude - from.latitude);
      }
    }
    setState(() {});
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
    final points = [
      // Behind the driver once the order is picked up.
      if (widget.route.toPickup || _to == null) widget.pickup,
      _to,
      widget.destination,
      ...?widget.route.ahead?.points,
      ...?widget.route.later?.points,
    ].whereType<LatLng>().toList();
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
    return Stack(children: [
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
            builder: (_, __) => PolylineLayer(polylines: _lines(_shown)),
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
    ]);
  }

  // The road the driver is on in full colour, the part after the pickup
  // lighter. Dotted straight lines where there is no road data.
  List<Polyline> _lines(LatLng? driver) {
    final route = widget.route;
    final pickup = widget.pickup, destination = widget.destination;
    final target = route.toPickup ? pickup : destination;
    final start = driver ?? (route.toPickup ? null : pickup);
    return [
      if (route.toPickup)
        if (route.later case final later?)
          Polyline(
            points: later.points,
            strokeWidth: 5,
            color: AppColors.customerColor.withValues(alpha: 0.55),
          )
        else if (pickup != null && destination != null)
          _straight(pickup, destination, AppColors.customerColor),
      if (route.ahead case final ahead?)
        Polyline(
          points: ahead.points,
          strokeWidth: 6,
          color: route.toPickup
              ? const Color(0xFF0077FF) // the brand blue is too pale on a map
              : AppColors.customerColor,
          borderStrokeWidth: 1.5,
          borderColor: Colors.white,
        )
      else if (start != null && target != null)
        _straight(start, target,
            route.toPickup ? const Color(0xFF0077FF) : AppColors.customerColor),
    ];
  }

  Polyline _straight(LatLng from, LatLng to, Color color) => Polyline(
      points: [from, to], strokeWidth: 6, color: color, isDotted: true);

  List<Marker> _markers(LatLng? driver) => [
        if (widget.pickup != null)
          _pin(widget.pickup!, widget.pickupLabel, widget.pickupIcon,
              AppColors.background, AppColors.primary),
        if (widget.destination != null)
          _pin(widget.destination!, widget.destinationLabel,
              Icons.home_rounded, Colors.white, AppColors.customerColor),
        if (driver != null)
          _pin(driver, widget.driverLabel, vehicleIcon(widget.vehicleType), AppColors.background,
              AppColors.driverColor,
              size: 46, heading: _heading),
      ];

  // The middle of the circle is the exact place.
  Marker _pin(LatLng point, String label, IconData icon, Color iconColor,
      Color color,
      {double size = 36, double? heading}) {
    return Marker(
      key: ValueKey('pin-$label'),
      point: point,
      width: 120,
      height: size + 56,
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
        SizedBox(
          width: size + 20,
          height: size + 20,
          child: Stack(alignment: Alignment.center, children: [
            // Points where the driver is going.
            if (heading != null)
              Transform.rotate(
                angle: heading,
                child: Align(
                  alignment: const Alignment(0, -2.1),
                  child: Icon(Icons.arrow_drop_up_rounded,
                      color: color,
                      size: 42,
                      shadows: const [
                        Shadow(color: AppColors.background, blurRadius: 3)
                      ]),
                ),
              ),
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
          ]),
        ),
        const SizedBox(height: 18), // balances the label
      ]),
    );
  }
}

/// The picture of a driver's vehicle.
IconData vehicleIcon(String? type) => switch (type?.toUpperCase()) {
    'CAR' => Icons.directions_car_rounded,
    'TOKTOK' => Icons.electric_rickshaw_rounded,
    'VAN' => Icons.local_shipping_rounded,
    _ => Icons.two_wheeler_rounded,
  };

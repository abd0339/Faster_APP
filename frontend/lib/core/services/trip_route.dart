import 'dart:math';
import 'package:flutter/foundation.dart';
import 'package:latlong2/latlong.dart' show LatLng;
import '../constants/api_constants.dart';
import 'api_service.dart';

/// Where a driver was, and when that was by this phone's clock.
class DriverPosition {
  final LatLng point;
  final DateTime at;

  const DriverPosition(this.point, this.at);
}

/// The place on a leg nearest to a driver.
typedef OnRoad = ({LatLng point, int segment, double metersOff});

/// One stretch of road, to the pickup or to the customer.
class RoadLeg {
  final bool toPickup;
  final List<LatLng> points;
  final int meters;
  final int seconds;

  const RoadLeg({
    required this.toPickup,
    required this.points,
    required this.meters,
    required this.seconds,
  });

  static RoadLeg? fromJson(Map json) {
    final points = decodePolyline(json['points'] as String? ?? '');
    if (points.length < 2) return null;
    return RoadLeg(
      toPickup: json['to'] == 'PICKUP',
      points: points,
      meters: (json['meters'] as num? ?? 0).toInt(),
      seconds: (json['seconds'] as num? ?? 0).toInt(),
    );
  }

  // GPS between buildings is often 20 to 30 m wrong, so closer than this a
  // driver counts as being on the road.
  static const closeMeters = 40.0;
  static const offRoadMeters = 80.0;

  /// Where on this leg somebody at [place] is. [passed] is how far they had
  /// already come: the road behind it is not looked at.
  ///
  /// It is the first stretch near them, not the nearest of all: where a road
  /// has a U-turn, the way back runs right beside the way there.
  OnRoad nearest(LatLng place, {OnRoad? passed}) =>
      _firstWithin(closeMeters, place, passed) ??
      _firstWithin(offRoadMeters, place, passed) ??
      _firstWithin(double.infinity, place, passed)!;

  OnRoad? _firstWithin(double limit, LatLng place, OnRoad? passed) {
    // Flat geometry around the place: exact enough for a few kilometres.
    final metersPerLng = _metersPerLat * cos(place.latitude * pi / 180);
    final start = passed?.segment ?? 0;
    OnRoad? best;
    for (var i = start; i < points.length - 1; i++) {
      final a = i == start && passed != null ? passed.point : points[i];
      final b = points[i + 1];
      final ax = (a.longitude - place.longitude) * metersPerLng;
      final ay = (a.latitude - place.latitude) * _metersPerLat;
      final dx = (b.longitude - a.longitude) * metersPerLng;
      final dy = (b.latitude - a.latitude) * _metersPerLat;
      final length = dx * dx + dy * dy;
      final t =
          length == 0 ? 0.0 : (-(ax * dx + ay * dy) / length).clamp(0.0, 1.0);
      final off = sqrt(pow(ax + t * dx, 2) + pow(ay + t * dy, 2));
      if (off > limit) {
        if (best != null) break; // the stretch ends here
        continue;
      }
      if (best == null || off < best.metersOff) {
        best = (
          point: LatLng(a.latitude + (b.latitude - a.latitude) * t,
              a.longitude + (b.longitude - a.longitude) * t),
          segment: i,
          metersOff: off,
        );
      }
    }
    return best;
  }

  /// What is left of the leg for a driver at [from].
  RoadLeg after(OnRoad from) {
    final left = [from.point, ...points.skip(from.segment + 1)];
    final whole = _length(points);
    final part = whole == 0 ? 0.0 : _length(left) / whole;
    return RoadLeg(
      toPickup: toPickup,
      points: left,
      meters: (meters * part).round(),
      seconds: (seconds * part).round(),
    );
  }

  static const _metersPerLat = 111320.0;

  static double _length(List<LatLng> points) {
    var sum = 0.0;
    for (var i = 0; i < points.length - 1; i++) {
      final a = points[i], b = points[i + 1];
      final x = (b.longitude - a.longitude) * cos(a.latitude * pi / 180);
      final y = b.latitude - a.latitude;
      sum += sqrt(x * x + y * y) * _metersPerLat;
    }
    return sum;
  }
}

/// Reads an encoded polyline with 5 decimals.
List<LatLng> decodePolyline(String text) {
  final points = <LatLng>[];
  var at = 0, lat = 0, lng = 0;
  int? next() {
    var value = 0, shift = 0;
    while (at < text.length) {
      final bits = text.codeUnitAt(at++) - 63;
      // Not with <<: on the web that works on 32 bits only.
      value += (bits & 31) * pow(2, shift).toInt();
      shift += 5;
      if (bits < 32) return value.isOdd ? -(value + 1) ~/ 2 : value ~/ 2;
    }
    return null; // cut off
  }

  while (at < text.length) {
    final dLat = next(), dLng = next();
    if (dLat == null || dLng == null) break;
    lat += dLat;
    lng += dLng;
    points.add(LatLng(lat / 1e5, lng / 1e5));
  }
  return points;
}

/// The road ahead of a moving driver.
///
/// Asks the server once, then shortens the road on the phone as the driver
/// moves along it. It asks again only when the driver left the road, and not
/// more often than every [askEvery].
class TripRoute extends ChangeNotifier {
  final int orderId;
  final ValueListenable<DriverPosition?> position;
  final Duration askEvery;

  TripRoute({
    required this.orderId,
    required this.position,
    this.askEvery = const Duration(seconds: 15),
    bool toPickup = false,
  }) : _toPickup = toPickup {
    position.addListener(_onPosition);
  }

  List<RoadLeg> _legs = const [];

  // How far along the current leg the driver has come.
  OnRoad? _passed;
  RoadLeg? _ahead;
  bool _asking = false;
  bool _askAgain = false;
  bool _disposed = false;
  DateTime? _askedAt;
  bool _toPickup;

  /// Whether the driver is on the way to the pickup; changing it asks for
  /// the new road.
  bool get toPickup => _toPickup;
  set toPickup(bool value) {
    if (value == _toPickup) return;
    _toPickup = value;
    _passed = null;
    _legs = _legs.where((l) => l.toPickup == value).toList();
    _update();
    load();
  }

  /// From the driver to where they are going now. Null without road data.
  RoadLeg? get ahead => _ahead;

  /// From the pickup to the customer, while the driver is not there yet.
  RoadLeg? get later => _toPickup ? _leg(false) : null;

  Future<void> load() async {
    if (_asking) {
      _askAgain = true;
      return;
    }
    _asking = true;
    _askedAt = DateTime.now();
    try {
      final res = await ApiService.instance.get(ApiConstants.orderRoute(orderId));
      final legs = (res.data as Map)['legs'] as List;
      _legs = legs.map((l) => RoadLeg.fromJson(l as Map)).nonNulls.toList();
      _passed = null;
    } catch (_) {
      // Keep what we have; without a road the map draws a straight line.
    }
    _asking = false;
    if (_disposed) return;
    if (_askAgain) {
      _askAgain = false;
      return load();
    }
    _update();
  }

  /// [place], moved onto the road when it is only a GPS error away from it.
  LatLng onRoad(LatLng place) {
    final near = _nearest(place);
    return near == null || near.metersOff > RoadLeg.closeMeters
        ? place
        : near.point;
  }

  void _onPosition() {
    _update();
    final here = position.value?.point;
    if (here == null) return;
    final off = _nearest(here)?.metersOff ?? double.infinity;
    final asked = _askedAt;
    if (off > RoadLeg.offRoadMeters &&
        (asked == null || DateTime.now().difference(asked) >= askEvery)) {
      load();
    }
  }

  void _update() {
    final here = position.value?.point;
    final near = here == null ? null : _nearest(here);
    if (near != null && near.metersOff <= RoadLeg.closeMeters) _passed = near;
    final leg = _leg(_toPickup);
    _ahead = near == null ? leg : leg?.after(near);
    notifyListeners();
  }

  OnRoad? _nearest(LatLng place) =>
      _leg(_toPickup)?.nearest(place, passed: _passed);

  RoadLeg? _leg(bool toPickup) =>
      _legs.where((l) => l.toPickup == toPickup).firstOrNull;

  @override
  void dispose() {
    _disposed = true;
    position.removeListener(_onPosition);
    super.dispose();
  }
}

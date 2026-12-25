import 'dart:convert';
import 'dart:io';
import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:latlong2/latlong.dart' show LatLng;
import 'package:faster_app/core/constants/api_constants.dart';
import 'package:faster_app/core/services/trip_route.dart';

import '../../helpers/fake_http.dart';

// A real answer of OSRM in Achrafieh: 87 points, 1982.6 m, 171 s.
const _real = r'{`zmEul{wEQ\cAhCUE{@WmCaAmAs@GMCKAK@IDEFCD?H?FFHTJVDBB@BDDDFDB'
    r'@FBjALL@PDJBHFBBFHDF@D@JFTMbBEx@e@rLGtAC^DvA@FBFDJBDJNXXZVVTDDLNLNHLBF'
    r'DHFNHPDPDRHd@Dh@Jf@Px@Pz@nAdEn@nBt@tBv@zBf@hBFl@@pAAl@?DBfBN`CiBWMtACj@'
    r'CHCHEDGBs@Jk@H\yFAK';

// 1 km north, then 1 km east (about).
const _a = LatLng(33.900, 35.500);
const _b = LatLng(33.909, 35.500);
const _c = LatLng(33.909, 35.511);
const _leg = RoadLeg(
    toPickup: false, points: [_a, _b, _c], meters: 2000, seconds: 200);

String _encode(List<LatLng> points) {
  final out = StringBuffer();
  void number(int value) {
    var v = value < 0 ? ~(value << 1) : value << 1;
    while (v >= 32) {
      out.writeCharCode((32 | (v & 31)) + 63);
      v >>= 5;
    }
    out.writeCharCode(v + 63);
  }

  var lat = 0, lng = 0;
  for (final p in points) {
    final a = (p.latitude * 1e5).round(), b = (p.longitude * 1e5).round();
    number(a - lat);
    number(b - lng);
    lat = a;
    lng = b;
  }
  return out.toString();
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  test('reads the road shape the server sends', () {
    final points = decodePolyline(_real);
    expect(points, hasLength(87));
    expect(points.first, const LatLng(33.88958, 35.53499));
    expect(points[10], const LatLng(33.89158, 35.53513));
    expect(points.last.latitude, closeTo(33.888865, 0.00002));
    expect(points.last.longitude, closeTo(35.522932, 0.00002));
  });

  // 1 km north, a U-turn, and 900 m back south on the other side of the
  // highway, 18 m away. GPS is easily 11 m wrong.
  test('a U-turn ahead does not make the trip look almost over', () {
    const lat = 33.9, m = 1 / 111320;
    const east = 35.57, west = 35.5698;
    const leg = RoadLeg(
      toPickup: false,
      points: [
        LatLng(lat, east),
        LatLng(lat + 1000 * m, east),
        LatLng(lat + 1000 * m, west),
        LatLng(lat + 100 * m, west),
      ],
      meters: 1918,
      seconds: 192,
    );

    var passed = leg.nearest(const LatLng(lat, east));
    var left = leg.meters;
    // Up on the east side, back on the west side, always seen on the wrong one.
    for (var driven = 0; driven <= 1900; driven += 50) {
      final north = driven <= 1000;
      final place = LatLng(lat + (north ? driven : 2000 - driven) * m,
          north ? east - 0.00012 : west + 0.00012);
      passed = leg.nearest(place, passed: passed);
      final now = leg.after(passed).meters;
      expect(now, closeTo(1918 - driven, 60), reason: 'after $driven m');
      expect(now, lessThanOrEqualTo(left), reason: 'after $driven m');
      left = now;
    }
  });

  test('a cut off or empty shape does not crash', () {
    expect(decodePolyline(''), isEmpty);
    expect(decodePolyline(_real.substring(0, 21)).length, greaterThan(2));
    expect(RoadLeg.fromJson({'to': 'DROPOFF'}), isNull);
  });

  test('the road gets shorter as the driver moves along it', () {
    final near = _leg.nearest(const LatLng(33.9045, 35.5001)); // half way up
    expect(near.metersOff, closeTo(9, 1));
    expect(near.point.longitude, 35.500);
    final left = _leg.after(near);
    expect(left.points, [near.point, _b, _c]);
    expect(left.meters, closeTo(1505, 15));
    expect(left.seconds, closeTo(150, 2));

    expect(_leg.after(_leg.nearest(_c)).meters, 0);
  });

  group('a moving driver', () {
    late ValueNotifier<DriverPosition?> position;
    late int asked;
    late bool serverWorks;

    setUp(() {
      position = ValueNotifier(null);
      asked = 0;
      serverWorks = true;
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(
              const MethodChannel('plugins.it_nomads.com/flutter_secure_storage'),
              (_) async => null);
      HttpOverrides.global = TestHttpOverrides(RoutingHttpClient((url) async {
        if (url.path != ApiConstants.orderRoute(7)) {
          throw const SocketException('Connection refused');
        }
        asked++;
        if (!serverWorks) throw const SocketException('Connection refused');
        return FakeHttpClientRequest(FakeHttpClientResponse(jsonEncode({
          'legs': [
            {'to': 'PICKUP', 'points': _encode([_a, _b]), 'meters': 1000, 'seconds': 100},
            {'to': 'DROPOFF', 'points': _encode([_b, _c]), 'meters': 1000, 'seconds': 120},
          ],
        })));
      }));
    });

    void move(LatLng to) =>
        position.value = DriverPosition(to, DateTime.now());

    test('asks for the road once, and again only after leaving it', () async {
      final route = TripRoute(orderId: 7, position: position, toPickup: true);
      await route.load();
      expect(asked, 1);
      expect(route.ahead!.meters, 1000);
      expect(route.later!.meters, 1000);

      move(const LatLng(33.9045, 35.5001));
      expect(route.ahead!.meters, closeTo(500, 5));
      expect(route.onRoad(position.value!.point).longitude, 35.5);
      expect(asked, 1);

      // Far from the road, but it was asked for a moment ago.
      const elsewhere = LatLng(33.9045, 35.5030);
      move(elsewhere);
      expect(route.onRoad(elsewhere), elsewhere);
      expect(asked, 1);
      route.dispose();
    });

    test('left the road: a new one is asked for', () async {
      final route = TripRoute(
          orderId: 7,
          position: position,
          toPickup: true,
          askEvery: Duration.zero);
      await route.load();
      move(const LatLng(33.9045, 35.5030));
      expect(asked, 1);
      await Future<void>.delayed(const Duration(milliseconds: 50));
      expect(asked, 2);
      route.dispose();
    });

    test('after the pickup the way to the customer comes first', () async {
      final route = TripRoute(orderId: 7, position: position, toPickup: true);
      await route.load();
      route.toPickup = false;
      expect(route.ahead!.toPickup, isFalse);
      expect(route.later, isNull);
      await Future<void>.delayed(const Duration(milliseconds: 50));
      expect(asked, 2);
      route.dispose();
    });

    test('without an answer there is no road, and nothing breaks', () async {
      serverWorks = false;
      final route = TripRoute(orderId: 7, position: position);
      await route.load();
      move(_a);
      expect(route.ahead, isNull);
      expect(route.onRoad(_a), _a);
      route.dispose();
    });
  });
}

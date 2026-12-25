import 'dart:io';
import 'package:flutter/material.dart';
import 'package:flutter_map/flutter_map.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:latlong2/latlong.dart' show LatLng;
import 'package:faster_app/features/customer/screens/live_tracking_screen.dart';

import '../../../helpers/fake_http.dart';

const _store = LatLng(33.8980, 35.5690);
const _home = LatLng(33.8938, 35.5018);

void main() {
  late ValueNotifier<DriverPosition?> position;
  late ValueNotifier<bool> onTheWay;
  late int refreshes;

  setUpAll(() {
    // No map pictures in tests.
    HttpOverrides.global = TestHttpOverrides(RoutingHttpClient(
        (_) => Future.error(const SocketException('Connection refused'))));
  });

  setUp(() {
    position = ValueNotifier(null);
    onTheWay = ValueNotifier(true);
    refreshes = 0;
  });

  Future<void> open(WidgetTester tester,
      {LatLng? store = _store, LatLng? home = _home}) async {
    await tester.pumpWidget(MaterialApp(
      home: Builder(
        builder: (context) => TextButton(
          onPressed: () => Navigator.push(
            context,
            MaterialPageRoute(
              builder: (_) => LiveTrackingScreen(
                pickup: store,
                destination: home,
                position: position,
                onTheWay: onTheWay,
                onRefresh: () async => refreshes++,
                driver: const {
                  'fullName': 'Review Driver',
                  'vehicleType': 'MOTO',
                  'vehiclePlate': 'B 123',
                },
              ),
            ),
          ),
          child: const Text('open'),
        ),
      ),
    ));
    await tester.tap(find.text('open'));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 500));
  }

  LatLng driverPin(WidgetTester tester) => tester
      .widget<MarkerLayer>(find.byType(MarkerLayer))
      .markers
      .singleWhere((m) => m.key == const ValueKey('pin-Driver'))
      .point;

  testWidgets('shows the store, the address and the moving driver',
      (tester) async {
    await open(tester);
    expect(refreshes, 1);
    expect(find.text('Store'), findsOneWidget);
    expect(find.text('Your address'), findsOneWidget);
    expect(find.text('Driver'), findsNothing);
    expect(find.textContaining('Waiting for the driver'), findsOneWidget);

    position.value = DriverPosition(_store, DateTime.now());
    await tester.pump();
    expect(find.text('Driver'), findsOneWidget);
    expect(find.byIcon(Icons.two_wheeler_rounded), findsOneWidget);
    expect(find.text('About 6.2 km away'), findsOneWidget);

    // Glides to the next point instead of jumping.
    const halfway = LatLng(33.8960, 35.5350);
    position.value = DriverPosition(halfway, DateTime.now());
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 450));
    expect(driverPin(tester).longitude, greaterThan(35.5350));
    expect(driverPin(tester).longitude, lessThan(35.5690));
    await tester.pump(const Duration(milliseconds: 500));
    expect(driverPin(tester), halfway);
    expect(tester.takeException(), isNull);
  });

  testWidgets('says how old the last position is, and asks again',
      (tester) async {
    position.value = DriverPosition(
        _home, DateTime.now().subtract(const Duration(minutes: 5)));
    await open(tester);
    expect(find.text('Last seen 5 min ago, 100 m away'), findsOneWidget);
    await tester.pump(const Duration(seconds: 21));
    expect(refreshes, 2);
  });

  testWidgets('works without a store or an address on the map',
      (tester) async {
    await open(tester, store: null, home: null);
    expect(tester.takeException(), isNull);
    position.value = DriverPosition(_store, DateTime.now());
    await tester.pump(const Duration(seconds: 1));
    expect(find.text('On the way'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets('closes when the order is delivered', (tester) async {
    await open(tester);
    onTheWay.value = false;
    await tester.pump();
    await tester.pump(const Duration(seconds: 1));
    expect(find.byType(LiveTrackingScreen), findsNothing);
    expect(find.text('open'), findsOneWidget);
  });
}

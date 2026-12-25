import 'dart:io';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:latlong2/latlong.dart' show LatLng;
import 'package:faster_app/core/services/trip_route.dart';
import 'package:faster_app/features/driver/widgets/driver_trip_view.dart';
import 'package:faster_app/shared/widgets/app_button.dart';
import 'package:faster_app/shared/widgets/trip_map.dart';

import '../../../helpers/fake_http.dart';

const _launcher = MethodChannel('plugins.flutter.io/url_launcher');

void main() {
  final messenger = TestWidgetsFlutterBinding.ensureInitialized()
      .defaultBinaryMessenger;

  setUpAll(() {
    HttpOverrides.global = TestHttpOverrides(RoutingHttpClient(
        (_) => Future.error(const SocketException('Connection refused'))));
    messenger.setMockMethodCallHandler(
        const MethodChannel('plugins.it_nomads.com/flutter_secure_storage'),
        (_) async => null);
  });

  Map<String, dynamic> order(String status) => {
        'id': 7,
        'trackingCode': 'FST-52X3HT8U8T',
        'status': status,
        'hasStore': true,
        'grandTotal': 7.19,
        'driverPaysMerchant': 4,
        'storeName': 'Faster Demo Bakery',
        'pickupAddress': 'A long street name, Beirut',
        'pickupLat': 33.8980,
        'pickupLng': 35.5690,
        'deliveryAddress': 'Sassine Square, Achrafieh',
        'deliveryLat': 33.8886,
        'deliveryLng': 35.5230,
      };

  Future<void> show(WidgetTester tester, String status) async {
    await tester.pumpWidget(MaterialApp(
      home: Scaffold(
        body: DriverTripView(
          order: order(status),
          position: ValueNotifier(
              DriverPosition(const LatLng(33.8980, 35.5690), DateTime.now())),
          note: 'The store is preparing this order.',
          nextStep: AppButton(
              label: 'Picked Up', icon: Icons.check, onPressed: () {}),
          onClose: () {},
        ),
      ),
    ));
    await tester.pump(const Duration(milliseconds: 100));
  }

  testWidgets('fits a small phone and leaves room for the map',
      (tester) async {
    tester.view.physicalSize = const Size(320, 568);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    await show(tester, 'PREPARING');
    expect(tester.takeException(), isNull);
    // The test font is about twice as wide as the real one: more lines.
    expect(tester.getSize(find.byType(TripMap)).height, greaterThan(100));
  });

  testWidgets('without road data it shows the straight distance',
      (tester) async {
    await show(tester, 'PICKED_UP');
    expect(find.text('Go to the customer'), findsOneWidget);
    expect(find.text('About 4.4 km away'), findsOneWidget);
    expect(find.text('Collect \$7.19'), findsOneWidget);
  });

  test('names the store, also when it has no address', () {
    expect(pickupText(order('ACCEPTED')),
        'Faster Demo Bakery, A long street name, Beirut');
    expect(pickupText({'storeName': 'Bakery', 'pickupAddress': 'Store'}),
        'Bakery');
    expect(pickupText({'storeName': '', 'pickupAddress': 'Hamra'}), 'Hamra');
    expect(pickupText({'pickupAddress': 'Store'}), 'Store location');
  });

  testWidgets('Navigate opens Google Maps to the next stop', (tester) async {
    final opened = <String>[];
    messenger.setMockMethodCallHandler(_launcher, (call) async {
      if (call.method == 'launch') {
        opened.add((call.arguments as Map)['url'] as String);
      }
      return true;
    });
    addTearDown(() => messenger.setMockMethodCallHandler(_launcher, null));

    await show(tester, 'ACCEPTED');
    await tester.tap(find.text('Navigate'));
    await tester.pump();
    await show(tester, 'PICKED_UP');
    await tester.tap(find.text('Navigate'));
    await tester.pump();
    expect(opened, hasLength(2));
    expect(opened.first, contains('destination=33.898%2C35.569'));
    expect(opened.last, contains('destination=33.8886%2C35.523'));
  });
}

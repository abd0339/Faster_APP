import 'package:faster_app/core/services/websocket_service.dart';
import 'package:faster_app/features/driver/screens/driver_dashboard_screen.dart';
import 'package:faster_app/shared/widgets/app_toast.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import '../../../helpers/fake_api.dart';

void main() {
  const gps = MethodChannel('flutter.baseflow.com/geolocator');
  late FakeApi api;
  setUpAll(() => api = FakeApi.install());

  setUp(() {
    api.reset();
    mockSecureStorage();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
            gps,
            (call) async => switch (call.method) {
                  'isLocationServiceEnabled' => true,
                  'checkPermission' || 'requestPermission' => 3,
                  'getCurrentPosition' => {
                      'latitude': 34.43,
                      'longitude': 35.84,
                      'timestamp': 0,
                      'accuracy': 5.0,
                    },
                  _ => null,
                });
    api.on('GET /api/orders/driver', []);
    api.on('GET /api/ledger/my/debt', <String, dynamic>{});
    api.on('POST /api/driver/online', <String, dynamic>{});
    api.on('POST /api/driver/location', <String, dynamic>{});
  });
  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(gps, null);
    AppToast.debugReset();
  });

  Future<void> open(WidgetTester tester) async {
    tester.view.physicalSize = const Size(1200, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(const MaterialApp(home: DriverDashboardScreen()));
    await pumpFor(tester, const Duration(milliseconds: 500));
  }

  Future<void> goOnline(WidgetTester tester) async {
    await tester.ensureVisible(find.textContaining('Go Online'));
    await tester.tap(find.textContaining('Go Online'));
    await pumpFor(tester, const Duration(seconds: 1));
  }

  // The driver was online, but the app never listened for offers.
  testWidgets('a driver whose first call failed still gets offers',
      (tester) async {
    api.on('GET /api/driver/status', {'message': 'x'}, status: 500);
    await open(tester);
    api.on('GET /api/driver/status',
        {'driverId': 3, 'isOnline': false, 'mode': 'PACKAGE'});
    await goOnline(tester);
    expect(find.text('You are Online'), findsOneWidget);

    WebSocketService.instance.debugDeliver('/topic/driver/3', {
      'type': 'NEW_ORDER',
      'orderId': 42,
      'trackingCode': 'FST-TEST',
      'deliveryFee': 1.56,
      'pickupAddress': 'Hamra',
      'deliveryAddress': 'Downtown',
    });
    await pumpFor(tester, const Duration(milliseconds: 500));
    expect(find.text('Accept Order'), findsOneWidget);
  });

  testWidgets('a driver the server does not know stays offline',
      (tester) async {
    api.on('GET /api/driver/status', {'message': 'Try again'}, status: 500);
    await open(tester);
    await goOnline(tester);

    expect(find.text('You are Offline'), findsOneWidget);
    expect(api.sent('POST /api/driver/online'), isEmpty);
    expect(find.byIcon(Icons.cancel_rounded), findsOneWidget);
    await tester.pump(AppToast.displayDuration);
    await tester.pump();
  });

  void withOrder(String status) {
    api.on('GET /api/driver/status',
        {'driverId': 3, 'isOnline': true, 'mode': 'PACKAGE'});
    api.on('GET /api/orders/driver', [
      {
        'id': 42,
        'trackingCode': 'FST-TEST',
        'status': status,
        'hasStore': false,
        'grandTotal': 12.5,
        'deliveryFee': 1.5,
        'deliveryAddress': 'Hamra',
      }
    ]);
  }

  // The app stopped sending the position although the driver was still online.
  testWidgets('with an open order the driver stays online and on the map',
      (tester) async {
    withOrder('PICKED_UP');
    api.on('POST /api/driver/offline',
        {'message': 'Finish your current order before you go offline.'},
        status: 422);
    await open(tester);
    await tester.ensureVisible(find.text('Go Offline'));
    await tester.tap(find.text('Go Offline'));
    await pumpFor(tester, const Duration(seconds: 1));

    expect(find.text('Finish your current order before you go offline.'),
        findsOneWidget);
    expect(find.text('You are Online'), findsOneWidget);
    final before = api.sent('POST /api/driver/location').length;
    await tester.pump(const Duration(seconds: 61));
    await pumpFor(tester, const Duration(seconds: 1));
    expect(api.sent('POST /api/driver/location').length, greaterThan(before));
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('a driver who cannot come can give the order back',
      (tester) async {
    withOrder('ACCEPTED');
    api.on('PATCH /api/orders/42/status', <String, dynamic>{});
    await open(tester);
    final leave = find.text("I can't do this order");
    await tester.ensureVisible(leave);
    await tester.tap(leave);
    await pumpFor(tester, const Duration(milliseconds: 500));
    await tester.tap(find.text('Keep it'));
    await pumpFor(tester, const Duration(milliseconds: 500));
    expect(api.sent('PATCH /api/orders/42/status'), isEmpty);

    await tester.tap(leave);
    await pumpFor(tester, const Duration(milliseconds: 500));
    api.on('GET /api/orders/driver', []);
    await tester.tap(find.text('Give it back'));
    await pumpFor(tester, const Duration(seconds: 1));
    expect(api.sent('PATCH /api/orders/42/status').single.body,
        {'status': 'CANCELLED'});
    expect(leave, findsNothing);
    await tester.pump(AppToast.displayDuration);
    await tester.pump();
    await tester.pumpWidget(const SizedBox());
  });

  // The app holds the newest 50 orders, not all of them.
  testWidgets('earnings come from the server, not from the loaded orders',
      (tester) async {
    api.on('GET /api/driver/status',
        {'isOnline': false, 'verificationStatus': 'APPROVED'});
    api.on('GET /api/orders/driver', [
      {
        'id': 900,
        'trackingCode': 'FST-NEW',
        'status': 'DELIVERED',
        'deliveryFee': 3.0,
        'commissionAmount': 0.6,
      }
    ]);
    api.on('GET /api/orders/summary',
        {'active': 0, 'delivered': 812, 'deliveryFees': 2150.5});
    await open(tester);
    // "Fee: $0.60" looked like the pay for the order.
    await tester.tap(find.text('Orders').last);
    await pumpFor(tester, const Duration(milliseconds: 500));
    expect(find.text('Your fee'), findsWidgets);
    expect(find.text(r'$3.00'), findsWidgets);
    expect(find.text('Commission'), findsOneWidget);
    expect(find.text(r'$0.60'), findsOneWidget);

    await tester.tap(find.text('Earnings').last);
    await pumpFor(tester, const Duration(milliseconds: 500));
    expect(find.text('812'), findsOneWidget);
    expect(find.text(r'$2150.50'), findsOneWidget);
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('but not once it has been collected', (tester) async {
    withOrder('PICKED_UP');
    await open(tester);
    expect(find.text('Mark Delivered'), findsOneWidget);
    expect(find.text("I can't do this order"), findsNothing);
    await tester.pumpWidget(const SizedBox());
  });
}

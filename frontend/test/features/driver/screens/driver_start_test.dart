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
}

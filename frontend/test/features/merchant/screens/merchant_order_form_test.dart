import 'package:faster_app/features/merchant/screens/merchant_dashboard_screen.dart';
import 'package:faster_app/shared/widgets/app_toast.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../../../helpers/fake_api.dart';

void main() {
  late FakeApi api;
  setUpAll(() => api = FakeApi.install());

  setUp(() {
    api.reset();
    mockSecureStorage();
    api.on('GET /api/orders/merchant', []);
    api.on('GET /api/places/autocomplete', {
      'predictions': [
        {'description': 'Byblos Castle', 'place_id': 'castle'},
      ]
    });
    api.on('GET /api/places/details', {
      'result': {
        'geometry': {
          'location': {'lat': 34.12, 'lng': 35.65}
        }
      }
    });
    api.on('POST /api/orders', {'message': 'stop here'}, status: 422);
  });
  tearDown(AppToast.debugReset);

  Future<void> settle(WidgetTester tester, [int ms = 700]) async {
    for (var t = 0; t < ms; t += 50) {
      await tester.pump(const Duration(milliseconds: 50));
    }
  }

  Finder field(String label) => find.widgetWithText(TextField, label);

  Future<void> openForm(WidgetTester tester) async {
    tester.view.physicalSize = const Size(1200, 4000);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(const MaterialApp(home: MerchantDashboardScreen()));
    await settle(tester, 1000);
    await tester.tap(find.text('New Order'));
    await settle(tester);
  }

  Future<Map> fillAndSend(WidgetTester tester) async {
    await tester.enterText(
        find.byWidgetPredicate(
            (w) => w is TextField && w.keyboardType == TextInputType.phone),
        '70123456');
    await tester.enterText(field('Delivery Address'), 'Byblos');
    await settle(tester);
    await tester.tap(find
        .byWidgetPredicate((w) => w is Text && w.data == 'Byblos Castle')
        .last);
    await settle(tester);
    await tester.enterText(field('Order price (\$)'), '12');
    await tester.ensureVisible(find.text('Create Order'));
    await tester.tap(find.text('Create Order'));
    await settle(tester);
    final body = api.sent('POST /api/orders').single.body as Map;
    await tester.pump(AppToast.displayDuration);
    await settle(tester);
    return body;
  }

  // The form dropped the point, so every such order cost the minimum fee.
  testWidgets('the chosen delivery place is sent', (tester) async {
    await openForm(tester);
    final body = await fillAndSend(tester);
    expect(body['offlineLandmark'], 'Byblos Castle');
    expect(body['deliveryLat'], 34.12);
    expect(body['deliveryLng'], 35.65);
  });

  // It started where the phone was, for example at the owner's home.
  testWidgets('an order starts at the store', (tester) async {
    api.on('GET /api/merchant/location', {
      'storeLatitude': 34.1,
      'storeLongitude': 35.6,
      'storeAddress': 'Main Street, Byblos',
    });
    await openForm(tester);
    expect(find.text('Main Street, Byblos'), findsOneWidget);
    final body = await fillAndSend(tester);
    expect(body['pickupAddress'], 'Main Street, Byblos');
    expect(body['pickupLat'], 34.1);
    expect(body['pickupLng'], 35.6);
  });

  // Web addresses end up in logs.
  testWidgets('the phone of a customer is looked up in the body',
      (tester) async {
    api.on('POST /api/merchant/customer/lookup',
        {'found': true, 'phone': '+96170123456'});
    await openForm(tester);
    await tester.enterText(
        find.byWidgetPredicate(
            (w) => w is TextField && w.keyboardType == TextInputType.phone),
        '70123456');
    await tester.tap(find.byIcon(Icons.search_rounded));
    await settle(tester);
    final sent = api.sent('POST /api/merchant/customer/lookup').single;
    expect(sent.body, {'phone': '+96170123456'});
    expect(sent.uri.query, isEmpty);
  });

  // This form asked for a phone number without having a field for it.
  testWidgets('a manual order can be sent', (tester) async {
    await openForm(tester);
    await tester.tap(find.text('Manual'));
    await settle(tester);
    final body = await fillAndSend(tester);
    expect(body['offlineCustomerPhone'], '+96170123456');
    expect(body['offlineLandmark'], 'Byblos Castle');
    expect(body['deliveryLat'], 34.12);
  });
}

import 'package:faster_app/core/services/websocket_service.dart';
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
    api.on('GET /api/users/me', {'id': 7, 'fullName': 'Bakery'});
    api.on('GET /api/orders/merchant', <dynamic>[]);
  });
  tearDown(AppToast.debugReset);

  Map<String, dynamic> debt(double due, double today) => {
        'currentDebt': due,
        'today': today,
        'ratePercent': '10%',
        'paymentMethods': ['OMT', 'Whish'],
      };

  Future<void> open(WidgetTester tester) async {
    tester.view.physicalSize = const Size(1200, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(const MaterialApp(home: MerchantDashboardScreen()));
    await pumpFor(tester, const Duration(seconds: 1));
  }

  Future<void> end(WidgetTester tester) async {
    await tester.pump(AppToast.displayDuration);
    await tester.pumpWidget(const SizedBox());
    WebSocketService.instance.disconnect();
  }

  testWidgets('a store sees what it owes and that a payment has arrived',
      (tester) async {
    api.on('GET /api/ledger/my/debt', debt(12.5, 0.8));
    await open(tester);
    expect(find.text('Commission Due'), findsOneWidget);
    expect(find.text(r'$12.50'), findsOneWidget);
    expect(find.text(r'Today so far: $0.80. It is added tonight.'),
        findsOneWidget);
    expect(find.text('Pay with OMT or Whish. We confirm it here.'),
        findsOneWidget);

    api.on('GET /api/ledger/my/debt', debt(0, 0));
    WebSocketService.instance.debugDeliver('/topic/merchant/7', {
      'type': 'PAYMENT_RECEIVED',
      'message': r'Payment of $12.50 received. Thank you.'
    });
    await pumpFor(tester, const Duration(seconds: 1));
    expect(
        find.text(r'Payment of $12.50 received. Thank you.'), findsOneWidget);
    expect(find.textContaining('Nothing to pay now. Faster gets 10%'),
        findsOneWidget);
    await end(tester);
  });

  testWidgets('without an answer there is no wrong zero', (tester) async {
    api.on('GET /api/ledger/my/debt', {'message': 'x'}, status: 500);
    await open(tester);
    expect(find.text('Commission Due'), findsNothing);
    await end(tester);
  });

  testWidgets('orders of phone customers can be told apart', (tester) async {
    api.on('GET /api/ledger/my/debt', debt(0, 0));
    api.on('GET /api/orders/merchant', [
      {
        'id': 1,
        'trackingCode': 'FST-1',
        'status': 'PENDING',
        'totalPrice': 5.0,
        'grandTotal': 7.0,
        'exchangeRate': 90000,
        'offlineCustomerPhone': '+96170000009',
        'createdAt': DateTime.now().toUtc().toIso8601String(),
      },
      {
        'id': 2,
        'trackingCode': 'FST-2',
        'status': 'PENDING',
        'totalPrice': 5.0,
        'grandTotal': 7.0,
        'exchangeRate': null,
        'createdAt': DateTime.now().toUtc().toIso8601String(),
      },
    ]);
    await open(tester);
    expect(find.textContaining('Phone order · '), findsOneWidget);
    expect(find.text('+96170000009'), findsOneWidget);
    expect(find.text('630,000 LBP'), findsOneWidget);
    await end(tester);
  });
}

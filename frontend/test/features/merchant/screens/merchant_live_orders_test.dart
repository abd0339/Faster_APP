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
    api.on('GET /api/orders/merchant', []);
  });
  tearDown(AppToast.debugReset);

  // A tablet on the counter: nobody touches it, and no order appeared.
  testWidgets('a store whose first call failed still hears new orders',
      (tester) async {
    tester.view.physicalSize = const Size(1200, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    api.on('GET /api/users/me', {'message': 'x'}, status: 500);
    await tester.pumpWidget(const MaterialApp(home: MerchantDashboardScreen()));
    await pumpFor(tester, const Duration(seconds: 1));

    api.on('GET /api/users/me', {'id': 5});
    await pumpFor(tester, const Duration(seconds: 11));
    WebSocketService.instance.debugDeliver(
        '/topic/merchant/5', {'type': 'NEW_ORDER', 'contents': '2x Falafel'});
    await tester.pump();

    expect(find.text('New order: 2x Falafel'), findsOneWidget);
    await tester.pump(AppToast.displayDuration);
    await tester.pump();
  });

  testWidgets('older orders open on request, and all of them are counted',
      (tester) async {
    tester.view.physicalSize = const Size(1200, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    api.on('GET /api/users/me', {'id': 5});
    api.on('GET /api/orders/summary', {'active': 3, 'delivered': 777});
    api.onCall('GET /api/orders/merchant', (call) {
      final before = int.parse(call.uri.queryParameters['before'] ?? '61');
      return (
        200,
        [
          for (var id = before - 1; id > 0 && id >= before - 50; id--)
            {'id': id, 'trackingCode': 'FST-$id', 'status': 'DELIVERED'}
        ]
      );
    });
    await tester.pumpWidget(const MaterialApp(home: MerchantDashboardScreen()));
    await pumpFor(tester, const Duration(seconds: 1));
    expect(find.text('777'), findsOneWidget);

    await tester.tap(find.text('Orders').last);
    await pumpFor(tester, const Duration(milliseconds: 500));
    await tester.scrollUntilVisible(find.text('Show older'), 800,
        scrollable: find.byType(Scrollable).last);
    await tester.tap(find.text('Show older'));
    await pumpFor(tester, const Duration(milliseconds: 500));
    await tester.scrollUntilVisible(find.text('FST-1'), 800,
        scrollable: find.byType(Scrollable).last);
    expect(find.text('Show older'), findsNothing);
    await tester.pumpWidget(const SizedBox());
  });
}

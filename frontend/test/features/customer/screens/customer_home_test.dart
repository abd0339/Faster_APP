import 'package:faster_app/core/services/websocket_service.dart';
import 'package:faster_app/features/auth/bloc/auth_bloc.dart';
import 'package:faster_app/features/customer/screens/customer_dashboard_screen.dart';
import 'package:faster_app/features/customer/screens/customer_order_tracking_screen.dart';
import 'package:faster_app/shared/widgets/app_toast.dart';
import 'package:faster_app/shared/widgets/order_card.dart';
import 'package:flutter/material.dart';
import 'package:flutter_bloc/flutter_bloc.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../../../helpers/fake_api.dart';

/// Orders under way on the customer's home tab.
void main() {
  late FakeApi api;
  setUpAll(() => api = FakeApi.install());
  setUp(() {
    api.reset();
    mockSecureStorage();
    SharedPreferences.setMockInitialValues({});
  });
  tearDown(AppToast.debugReset);

  Map<String, dynamic> order(int id, String status) => {
        'id': id,
        'trackingCode': 'FST-$id',
        'status': status,
        'orderType': 'LOGISTICS',
        'hasStore': true,
        'storeName': 'Bakery $id',
        'grandTotal': 7.0,
        'deliveryAddress': 'Hamra',
      };

  Future<void> settle(WidgetTester tester) =>
      pumpFor(tester, const Duration(milliseconds: 700));

  Future<void> open(WidgetTester tester, List<Object> orders) async {
    tester.view.physicalSize = const Size(420, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    api.on('GET /api/orders/customer', orders);
    api.on('GET /api/store/browse', <String, dynamic>{});
    await tester.pumpWidget(BlocProvider(
      create: (_) => AuthBloc(),
      child: const MaterialApp(home: CustomerDashboardScreen()),
    ));
    await settle(tester);
  }

  Future<void> end(WidgetTester tester) async {
    await tester.pump(AppToast.displayDuration);
    await tester.pumpWidget(const SizedBox());
    await settle(tester);
  }

  testWidgets('shows only what is under way, and follows it', (tester) async {
    await open(tester,
        [order(5, 'PREPARING'), order(4, 'DELIVERED'), order(3, 'CANCELLED')]);
    expect(find.byType(OrderCard), findsOneWidget);
    expect(find.text('Bakery 5'), findsOneWidget);
    expect(find.text('Preparing'), findsOneWidget);

    api.on('GET /api/orders/customer', [order(5, 'PICKED_UP')]);
    WebSocketService.instance.debugDeliver(
        '/topic/order/5', {'type': 'STATUS_UPDATE', 'status': 'PICKED_UP'});
    await settle(tester);
    expect(find.text('Preparing'), findsNothing);
    expect(find.text('On the way'), findsOneWidget);

    api.on('GET /api/orders/customer', [order(5, 'DELIVERED')]);
    WebSocketService.instance.debugDeliver(
        '/topic/order/5', {'type': 'STATUS_UPDATE', 'status': 'DELIVERED'});
    await settle(tester);
    expect(find.byType(OrderCard), findsNothing);

    // Nobody listens to a finished order.
    final before = api.sent('GET /api/orders/customer').length;
    WebSocketService.instance.debugDeliver('/topic/order/5', {});
    await settle(tester);
    expect(api.sent('GET /api/orders/customer').length, before);
    await end(tester);
  });

  testWidgets('more than two are behind a button', (tester) async {
    await open(tester, [for (var id = 1; id <= 3; id++) order(id, 'PENDING')]);
    expect(find.byType(OrderCard), findsNWidgets(2));
    await tester.tap(find.text('See all 3 orders under way'));
    await settle(tester);
    expect(find.text('My Orders'), findsOneWidget);
    expect(find.byType(OrderCard), findsNWidgets(3));
    await end(tester);
  });

  testWidgets('its own screen hears the order while it is open',
      (tester) async {
    await open(tester, [order(5, 'PREPARING')]);
    api.on('GET /api/orders/5', order(5, 'PREPARING'));
    await tester.tap(find.text('Bakery 5'));
    await settle(tester);
    expect(find.byType(CustomerOrderTrackingScreen), findsOneWidget);

    // Back from the lock screen: the home below must not take over.
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
    await settle(tester);
    final before = api.sent('GET /api/orders/5').length;
    WebSocketService.instance.debugDeliver(
        '/topic/order/5', {'type': 'STATUS_UPDATE', 'status': 'PICKED_UP'});
    await settle(tester);
    expect(api.sent('GET /api/orders/5').length, greaterThan(before));

    api.on('GET /api/orders/customer', [order(5, 'PICKED_UP')]);
    await tester.tap(find.byIcon(Icons.arrow_back_rounded));
    await settle(tester);
    expect(find.text('On the way'), findsOneWidget);
    // And now it listens again.
    api.on('GET /api/orders/customer', [order(5, 'DELIVERED')]);
    WebSocketService.instance.debugDeliver(
        '/topic/order/5', {'type': 'STATUS_UPDATE', 'status': 'DELIVERED'});
    await settle(tester);
    expect(find.byType(OrderCard), findsNothing);
    await end(tester);
  });
}

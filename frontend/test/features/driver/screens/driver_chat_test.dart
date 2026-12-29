import 'package:faster_app/core/router/app_router.dart';
import 'package:faster_app/core/services/order_chat.dart';
import 'package:faster_app/core/services/websocket_service.dart';
import 'package:faster_app/features/chat/chat_screen.dart';
import 'package:faster_app/features/driver/screens/driver_dashboard_screen.dart';
import 'package:faster_app/shared/widgets/app_toast.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../../../helpers/chat_answers.dart';
import '../../../helpers/fake_api.dart';

void main() {
  late FakeApi api;
  setUpAll(() => api = FakeApi.install());

  Map<String, dynamic> order([Map<String, dynamic>? more]) => {
        'id': 42,
        'trackingCode': 'FST-1',
        'status': 'ACCEPTED',
        'hasStore': true,
        'storeName': 'Bakery',
        'grandTotal': 7.0,
        'driverPaysMerchant': 5.0,
        'deliveryFee': 2.0,
        'exchangeRate': 90000,
        'deliveryAddress': 'Hamra',
        'customerName': 'Rana',
        ...?more,
      };

  setUp(() {
    api.reset();
    mockSecureStorage();
    ChatRequests.instance.orderId.value = null;
    api.on('GET /api/driver/status', {
      'driverId': 3,
      'isOnline': false,
      'mode': 'PACKAGE',
      'verificationStatus': 'APPROVED'
    });
    api.on('GET /api/orders/driver', [order()]);
    api.on('GET /api/orders/summary', <String, dynamic>{});
    api.on('GET /api/ledger/my/debt', <String, dynamic>{});
    api.on(
        'GET /api/orders/42/chat',
        chatJson(
            otherName: 'Rana',
            messages: [chatMessageJson(1, 'Third floor')],
            unread: 1));
    api.on('POST /api/orders/42/chat/read', <String, dynamic>{});
  });
  tearDown(AppToast.debugReset);

  Future<void> settle(WidgetTester tester, [int ms = 700]) =>
      pumpFor(tester, Duration(milliseconds: ms));

  Future<void> open(WidgetTester tester) async {
    tester.view.physicalSize = const Size(1200, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(MaterialApp(
        navigatorKey: navigatorKey, home: const DriverDashboardScreen()));
    await settle(tester);
  }

  Future<void> end(WidgetTester tester) async {
    await tester.pump(AppToast.displayDuration);
    await tester.pumpWidget(const SizedBox());
    WebSocketService.instance.disconnect();
  }

  testWidgets('the card shows both places of the order', (tester) async {
    api.on('GET /api/orders/driver', [
      order({'pickupAddress': 'Verdun Street'})
    ]);
    await open(tester);
    expect(find.text('Bakery, Verdun Street'), findsOneWidget);
    expect(find.text('Hamra'), findsWidgets);
    await end(tester);

    api.on('GET /api/orders/driver', [
      order({
        'hasStore': false,
        'storeName': null,
        'pickupAddress': 'Sassine Square',
      })
    ]);
    await open(tester);
    expect(find.text('Sassine Square'), findsOneWidget);
    await end(tester);
  });

  testWidgets('the number is hidden until the customer shares it',
      (tester) async {
    await open(tester);
    expect(find.text('Rana'), findsOneWidget);
    expect(find.text('The number is hidden. Use the chat.'), findsOneWidget);
    expect(find.byTooltip('Call Rana'), findsNothing);
    expect(find.byTooltip('Chat with Rana, 1 new'), findsOneWidget);

    api.on('GET /api/orders/driver', [
      order({'customerPhone': '+96170000001'})
    ]);
    WebSocketService.instance.debugDeliver('/topic/driver/3', {
      'type': 'ORDER_UPDATE',
      'message': 'The customer has shared their number'
    });
    await settle(tester);
    expect(find.text('The customer has shared their number'), findsOneWidget);
    expect(find.byTooltip('Call Rana'), findsOneWidget);
    expect(find.text('The number is hidden. Use the chat.'), findsNothing);
    await end(tester);
  });

  testWidgets('sees what to pay and to collect in both currencies',
      (tester) async {
    await open(tester);
    expect(find.text('450,000 LBP'), findsOneWidget); // to the store
    // Also in the list of orders below.
    expect(find.text('630,000 LBP'), findsNWidgets(2)); // from the customer
    expect(find.text('180,000 LBP'), findsNWidgets(2)); // the fee
    expect(find.text(r'Cash in $ or LBP. $1 = 90,000 LBP'), findsOneWidget);
    await end(tester);
  });

  testWidgets('a customer without the app is called, there is no chat',
      (tester) async {
    api.on('GET /api/orders/driver', [
      order({
        'customerName': null,
        'offlineCustomerPhone': '+96170000009',
      })
    ]);
    await open(tester);
    expect(find.byTooltip('Call the recipient'), findsOneWidget);
    expect(find.byIcon(Icons.chat_bubble_outline_rounded), findsNothing);
    expect(api.sent('GET /api/orders/42/chat'), isEmpty);
    await end(tester);
  });

  testWidgets('a tapped notification opens the chat', (tester) async {
    await open(tester);
    handleNotificationNavigation(
        navigatorKey.currentContext!, {'type': 'driver_chat', 'orderId': '42'});
    await settle(tester);
    expect(find.byType(ChatScreen), findsOneWidget);
    expect(find.text('Third floor'), findsOneWidget);
    await end(tester);
  });

  testWidgets('the open chat closes when the order is taken away',
      (tester) async {
    await open(tester);
    await tester.tap(find.byTooltip('Chat with Rana, 1 new'));
    await settle(tester);
    expect(find.text('Third floor'), findsOneWidget);

    api.on('GET /api/orders/driver', <dynamic>[]);
    WebSocketService.instance
        .debugDeliver('/topic/driver/3', {'type': 'ORDER_CANCELLED'});
    await settle(tester);
    expect(find.text('This chat is closed'), findsOneWidget);
    expect(find.text('Third floor'), findsNothing);
    await end(tester);
  });
}

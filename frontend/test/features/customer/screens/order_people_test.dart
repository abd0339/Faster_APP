import 'package:faster_app/core/router/app_router.dart';
import 'package:faster_app/core/services/order_chat.dart';
import 'package:faster_app/core/services/websocket_service.dart';
import 'package:faster_app/features/chat/chat_screen.dart';
import 'package:faster_app/features/customer/screens/customer_order_tracking_screen.dart';
import 'package:faster_app/features/customer/screens/review_order_screen.dart';
import 'package:faster_app/shared/widgets/app_toast.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../../../helpers/chat_answers.dart';
import '../../../helpers/fake_api.dart';

/// The order screen: the driver, the chat, the money and the reviews.
void main() {
  const path = '/api/orders/42';
  late FakeApi api;
  setUpAll(() => api = FakeApi.install());

  String utc(Duration fromNow) =>
      DateTime.now().toUtc().add(fromNow).toIso8601String();

  Map<String, dynamic> order(String status, [Map<String, dynamic>? more]) => {
        'id': 42,
        'trackingCode': 'FST-1',
        'status': status,
        'orderType': 'LOGISTICS',
        'hasStore': true,
        'storeName': 'Bakery',
        'totalPrice': 5.0,
        'grandTotal': 7.0,
        'deliveryFee': 2.0,
        'exchangeRate': 90000,
        'items': [
          {'name': 'Burger', 'quantity': 2}
        ],
        'createdAt': utc(const Duration(minutes: -30)),
        if (status != 'PENDING')
          'driver': {
            'id': 3,
            'fullName': 'Ali Hassan',
            'vehicleType': 'MOTO',
            if (status != 'DELIVERED') 'phone': '+96170000003',
          },
        if (status == 'DELIVERED')
          'deliveredAt': utc(const Duration(minutes: -2)),
        ...?more,
      };

  Map<String, dynamic> overview([Map<String, dynamic>? more]) => {
        'driver': {
          'id': 3,
          'fullName': 'Ali Hassan',
          'finishedOrders': 1204,
          'averageRating': 4.8,
          'ratingCount': 310,
          'since': '2024-01-01T00:00:00Z',
          'compliments': [
            {'tag': 'FRIENDLY', 'count': 87},
            {'tag': 'SOMETHING_NEW', 'count': 3},
          ],
        },
        'phoneShared': null,
        'reviewStore': false,
        'reviewDriver': false,
        ...?more,
      };

  setUp(() {
    api.reset();
    mockSecureStorage();
    ChatRequests.instance.orderId.value = null;
    api.on('GET $path/overview', overview());
    api.on('GET $path/chat', chatJson(open: false));
    api.on('POST $path/chat/read', <String, dynamic>{});
    api.on('POST $path/reviews/store', <String, dynamic>{});
    api.on('POST $path/reviews/driver', <String, dynamic>{});
  });
  tearDown(AppToast.debugReset);

  Future<void> settle(WidgetTester tester, [int ms = 700]) =>
      pumpFor(tester, Duration(milliseconds: ms));

  Future<void> open(WidgetTester tester) async {
    tester.view.physicalSize = const Size(420, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(const MaterialApp(
      home: CustomerOrderTrackingScreen(orderId: 42, trackingCode: 'FST-1'),
    ));
    await settle(tester);
  }

  Future<void> end(WidgetTester tester) async {
    await tester.pumpWidget(const SizedBox());
    WebSocketService.instance.disconnect();
    await tester.pump(AppToast.displayDuration);
  }

  testWidgets('shows both currencies with the rate of the order',
      (tester) async {
    api.on('GET $path', order('ACCEPTED'));
    await open(tester);
    expect(find.text('Bakery'), findsOneWidget);
    expect(find.text('Ali goes to the store'), findsOneWidget);
    expect(find.text(r'$7.00'), findsOneWidget);
    expect(find.text('630,000 LBP'), findsOneWidget);
    expect(find.text(r'$5.00'), findsOneWidget); // the items
    expect(find.textContaining(r'$1 = 90,000 LBP'), findsOneWidget);
    await end(tester);
  });

  testWidgets('free delivery is shown as free', (tester) async {
    api.on('GET $path', order('ACCEPTED', {'grandTotal': 5.0}));
    await open(tester);
    expect(find.text(r'$5.00'), findsNWidgets(2)); // the items and the total
    expect(find.text(r'$0.00'), findsOneWidget);
    expect(find.text(r'$2.00'), findsOneWidget); // crossed out
    expect(find.bySemanticsLabel(r'instead of $2.00'), findsOneWidget);
    await end(tester);
  });

  testWidgets('a driver without a position does not load the order again',
      (tester) async {
    api
      ..on('GET $path', order('PICKED_UP'))
      ..on('GET $path/driver-location', null, status: 204);
    await open(tester);
    await settle(tester, 2000);
    expect(api.sent('GET $path'), hasLength(1));
    expect(api.sent('GET $path/driver-location'), hasLength(1));
    expect(find.text('Track your driver live'), findsOneWidget);
    await end(tester);
  });

  testWidgets('the privacy page tells who sees the number', (tester) async {
    api.on('GET $path', order('ACCEPTED'));
    await open(tester);
    await tester.tap(find.text('Your privacy'));
    await settle(tester);
    expect(find.text('Your number stays hidden'), findsOneWidget);
    await end(tester);

    // The store took it by phone.
    api.on('GET $path',
        order('ACCEPTED', {'offlineCustomerPhone': '+96170000008'}));
    await open(tester);
    await tester.tap(find.text('Your privacy'));
    await settle(tester);
    expect(find.text('Your number stays hidden'), findsNothing);
    expect(find.text('The driver sees your number'), findsOneWidget);
    await end(tester);
  });

  testWidgets('an order from before the rate was saved shows dollars',
      (tester) async {
    api.on('GET $path', order('ACCEPTED', {'exchangeRate': null}));
    await open(tester);
    expect(find.text(r'$7.00'), findsOneWidget);
    expect(find.textContaining('LBP'), findsNothing);
    await end(tester);
  });

  testWidgets('the arrival is shown while it is still to come', (tester) async {
    api.on('GET $path', order('PICKED_UP'));
    api.on(
        'GET $path/overview',
        overview({
          'arrivalFrom': utc(const Duration(minutes: 5)),
          'arrivalTo': utc(const Duration(minutes: 15)),
        }));
    await open(tester);
    expect(find.text('Arrives'), findsOneWidget);
    expect(find.textContaining(RegExp(r'^\d\d:\d\d - \d\d:\d\d$')),
        findsOneWidget);

    api.on(
        'GET $path/overview',
        overview({
          'arrivalFrom': utc(const Duration(minutes: -15)),
          'arrivalTo': utc(const Duration(minutes: -5)),
        }));
    await tester.pump(const Duration(minutes: 1)); // it asks again by itself
    await settle(tester);
    expect(find.text('Arrives'), findsNothing);
    await end(tester);
  });

  testWidgets('works without the extra information', (tester) async {
    api.on('GET $path', order('PREPARING'));
    api.on('GET $path/overview', {'message': 'x'}, status: 500);
    await open(tester);
    expect(find.text('The store is preparing it'), findsOneWidget);
    expect(find.text('Ali Hassan'), findsOneWidget);
    expect(find.text('See profile'), findsNothing);
    await end(tester);
  });

  testWidgets('the driver opens as a profile', (tester) async {
    api.on('GET $path', order('ACCEPTED'));
    api.on('GET $path/chat', chatJson(unread: 0));
    await open(tester);
    await tester.tap(find.text('Ali Hassan'));
    await settle(tester);
    expect(find.text('1,204'), findsOneWidget);
    expect(find.text('310 ratings'), findsOneWidget);
    expect(find.text('Friendly'), findsOneWidget);
    expect(find.text('87'), findsOneWidget);
    // A word this version does not know yet.
    expect(find.textContaining('SOMETHING_NEW'), findsNothing);
    expect(find.text('Chat with Ali'), findsOneWidget);
    await end(tester);
  });

  testWidgets('a new driver has no rating yet', (tester) async {
    api.on('GET $path', order('ACCEPTED'));
    api.on(
        'GET $path/overview',
        overview({
          'driver': {
            'id': 3,
            'fullName': 'Ali Hassan',
            'finishedOrders': 0,
            'averageRating': null,
            'ratingCount': 0,
            'since': utc(Duration.zero),
            'compliments': <dynamic>[],
          }
        }));
    await open(tester);
    await tester.tap(find.text('Ali Hassan'));
    await settle(tester);
    expect(find.text('no ratings yet'), findsOneWidget);
    expect(find.text('New'), findsOneWidget);
    expect(find.textContaining('No compliments yet'), findsOneWidget);
    await end(tester);
  });

  testWidgets('the number is shared with a switch, and only when saved',
      (tester) async {
    api.on('GET $path', order('ACCEPTED'));
    api.on('GET $path/overview', overview({'phoneShared': false}));
    await open(tester);
    bool isOn() => tester.widget<Switch>(find.byType(Switch)).value;
    expect(isOn(), isFalse);

    api.on('PATCH $path/share-phone', {'message': 'No connection'},
        status: 500);
    await tester.tap(find.byType(Switch));
    await settle(tester);
    expect(isOn(), isFalse);

    api.on('PATCH $path/share-phone', <String, dynamic>{});
    await tester.tap(find.byType(Switch));
    await settle(tester);
    expect(isOn(), isTrue);
    expect(api.sent('PATCH $path/share-phone').last.body, {'shared': true});
    await end(tester);
  });

  testWidgets('the chat ends with the order', (tester) async {
    api.on('GET $path', order('PICKED_UP'));
    api.on('GET $path/chat',
        chatJson(messages: [chatMessageJson(1, 'I am outside')], unread: 1));
    await open(tester);
    await tester.tap(find.byTooltip('Chat with your driver, 1 new'));
    await settle(tester);
    expect(find.text('I am outside'), findsOneWidget);

    api.on('GET $path', order('DELIVERED'));
    WebSocketService.instance.debugDeliver(
        '/topic/order/42', {'type': 'STATUS_UPDATE', 'status': 'DELIVERED'});
    await settle(tester, 1500);
    expect(find.text('This chat is closed'), findsOneWidget);
    expect(find.text('I am outside'), findsNothing);
    // The review does not cover it.
    expect(find.byType(ReviewOrderScreen), findsNothing);
    await end(tester);
  });

  testWidgets('a tapped notification opens the chat once', (tester) async {
    api.on('GET $path', order('PICKED_UP'));
    api.on('GET $path/chat',
        chatJson(messages: [chatMessageJson(1, 'I am outside')], unread: 1));
    tester.view.physicalSize = const Size(420, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(MaterialApp(
        navigatorKey: navigatorKey,
        home: const Scaffold(body: Text('dashboard'))));
    void tap() => handleNotificationNavigation(navigatorKey.currentContext!,
        {'type': 'chat', 'orderId': '42', 'trackingCode': 'FST-1'});
    tap();
    await settle(tester, 1500);
    expect(find.byType(ChatScreen), findsOneWidget);
    tap();
    await settle(tester);
    expect(find.byType(ChatScreen, skipOffstage: false), findsOneWidget);
    expect(ChatRequests.instance.orderId.value, isNull);
    await end(tester);
  });

  group('after the delivery', () {
    setUp(() => api.on('GET $path/overview',
        overview({'reviewStore': true, 'reviewDriver': true})));

    Future<void> stars(WidgetTester tester, int stars) async {
      await tester.tap(find.byTooltip(stars == 1 ? '1 star' : '$stars stars'));
      await tester.pump();
    }

    Future<void> press(WidgetTester tester, String text) async {
      await tester.tap(find.text(text));
      await settle(tester);
    }

    testWidgets('first the store, then the driver', (tester) async {
      api.on('GET $path', order('DELIVERED'));
      await open(tester);
      await settle(tester, 1500);
      expect(find.text('How was Bakery?'), findsOneWidget);
      await press(tester, 'Send');
      expect(find.text('Choose 1 to 5 stars'), findsOneWidget);
      await stars(tester, 5);
      await tester.enterText(find.byType(TextFormField), ' Great bread ');
      await press(tester, 'Send');
      expect(api.sent('POST $path/reviews/store').single.body,
          {'stars': 5, 'text': 'Great bread'});

      expect(find.text('How was Ali Hassan?'), findsOneWidget);
      await stars(tester, 5);
      await press(tester, 'Friendly');
      // Compliments do not go with one star.
      await stars(tester, 1);
      expect(find.text('Friendly'), findsNothing);
      await press(tester, 'Send');
      expect(find.text('Please tell us what went wrong so we can help'),
          findsOneWidget);
      expect(api.sent('POST $path/reviews/driver'), isEmpty);
      await press(tester, 'Too late');

      api.on('GET $path/overview', overview());
      await press(tester, 'Send');
      expect(api.sent('POST $path/reviews/driver').single.body, {
        'stars': 1,
        'tags': ['LATE'],
        'note': '',
      });
      expect(find.byType(ReviewOrderScreen), findsNothing);
      expect(find.text('Write a review'), findsNothing);
      await end(tester);
    });

    testWidgets('the stars stay under the finger', (tester) async {
      api.on('GET $path', order('DELIVERED'));
      await open(tester);
      await settle(tester, 1500);
      final star = find.byTooltip('4 stars');
      final before = tester.getTopLeft(star);
      await stars(tester, 4);
      await settle(tester);
      expect(find.byType(TextFormField), findsOneWidget);
      expect(tester.getTopLeft(star), before);
      await end(tester);
    });

    testWidgets('each can be skipped', (tester) async {
      api.on('GET $path', order('DELIVERED'));
      await open(tester);
      await settle(tester, 1500);
      await press(tester, 'Skip');
      expect(find.text('How was Ali Hassan?'), findsOneWidget);
      await press(tester, 'Skip');
      expect(find.byType(ReviewOrderScreen), findsNothing);
      expect(api.sent('POST $path/reviews/store').single.body, isEmpty);
      expect(api.sent('POST $path/reviews/driver').single.body, isEmpty);
      await end(tester);
    });

    testWidgets('a refused review stays on the screen', (tester) async {
      api.on('GET $path', order('DELIVERED'));
      await open(tester);
      await settle(tester, 1500);
      api.on('POST $path/reviews/store', {'message': 'No links, please'},
          status: 422);
      await stars(tester, 3);
      await tester.enterText(find.byType(TextFormField), 'Look at this');
      await press(tester, 'Send');
      expect(find.text('No links, please'), findsOneWidget);
      expect(find.text('Look at this'), findsOneWidget);
      await end(tester);
    });

    testWidgets('it asks once; later there is a button', (tester) async {
      api.on('GET $path', order('DELIVERED'));
      await open(tester);
      await settle(tester, 1500);
      await tester.tap(find.byTooltip('Close'));
      await settle(tester, 1500);
      await tester.tap(find.bySemanticsLabel('Refresh'));
      await settle(tester, 1500);
      expect(find.byType(ReviewOrderScreen), findsNothing);
      await press(tester, 'Write a review');
      expect(find.text('How was Bakery?'), findsOneWidget);
      await end(tester);
    });

    testWidgets('it does not ask by itself for an old order', (tester) async {
      api.on('GET $path',
          order('DELIVERED', {'deliveredAt': utc(const Duration(days: -3))}));
      await open(tester);
      await settle(tester, 1500);
      expect(find.byType(ReviewOrderScreen), findsNothing);
      expect(find.text('Write a review'), findsOneWidget);
      await end(tester);
    });
  });
}

import 'package:faster_app/core/services/order_chat.dart';
import 'package:faster_app/core/services/websocket_service.dart';
import 'package:faster_app/features/chat/chat_button.dart';
import 'package:faster_app/features/chat/chat_screen.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../../helpers/chat_answers.dart';
import '../../helpers/fake_api.dart';

void main() {
  const path = '/api/orders/42/chat';
  late FakeApi api;
  setUpAll(() => api = FakeApi.install());
  setUp(() {
    api.reset();
    mockSecureStorage();
    api.on(
        'GET $path',
        chatJson(messages: [
          chatMessageJson(1, 'I am at the store'),
          chatMessageJson(2, 'شكرا', from: 9),
        ], otherRead: 2, unread: 1));
    api.on('POST $path/read', <String, dynamic>{});
  });

  Future<OrderChat> show(WidgetTester tester) async {
    final chat = OrderChat(42);
    addTearDown(chat.dispose);
    await tester.pumpWidget(MaterialApp(
      home: Scaffold(
        body: ChatButton(
          chat: chat,
          label: 'Chat with your driver',
          trackingCode: 'FST-1',
          quickReplies: customerQuickReplies,
          phone: '+96170000003',
        ),
      ),
    ));
    expect(find.byType(IconButton), findsNothing); // nobody to write to yet
    chat.load();
    await pumpFor(tester, const Duration(milliseconds: 300));
    return chat;
  }

  Future<void> open(WidgetTester tester) async {
    await tester.tap(find.byType(IconButton));
    await pumpFor(tester, const Duration(milliseconds: 600));
  }

  Future<void> end(WidgetTester tester) async {
    await tester.pumpWidget(const SizedBox());
    WebSocketService.instance.disconnect();
  }

  testWidgets('the button shows new messages, and they are read when open',
      (tester) async {
    final handle = tester.ensureSemantics();
    await show(tester);
    expect(find.text('1'), findsOneWidget);
    expect(
        find.bySemanticsLabel('Chat with your driver, 1 new'), findsOneWidget);
    await open(tester);
    expect(find.text('I am at the store'), findsOneWidget);
    expect(find.text('Ali'), findsOneWidget);
    expect(find.byTooltip('Call Ali'), findsOneWidget);
    expect(find.bySemanticsLabel(RegExp('Read')), findsOneWidget);
    expect(api.sent('POST $path/read'), hasLength(1));

    // Arabic starts on the right.
    expect(tester.widget<Text>(find.text('شكرا')).textDirection,
        TextDirection.rtl);

    await tester.tap(find.byTooltip('Back'));
    await pumpFor(tester, const Duration(milliseconds: 600));
    expect(find.text('1'), findsNothing);
    handle.dispose();
    await end(tester);
  });

  testWidgets('a quick reply is sent with one tap', (tester) async {
    await show(tester);
    await open(tester);
    api.onCall(
        'POST $path',
        (call) => (
              200,
              chatMessageJson(3, (call.body as Map)['text'],
                  from: 9, clientId: (call.body as Map)['clientId'])
            ));
    await tester.tap(find.text("I'm coming down"));
    await pumpFor(tester, const Duration(milliseconds: 300));
    expect(
        (api.sent('POST $path').single.body as Map)['text'], "I'm coming down");

    await tester.tap(find.byTooltip('Send')); // empty: nothing to send
    await tester.enterText(find.byType(TextField), 'Second floor');
    await tester.tap(find.byTooltip('Send'));
    await pumpFor(tester, const Duration(milliseconds: 300));
    expect(api.sent('POST $path'), hasLength(2));
    expect(tester.widget<TextField>(find.byType(TextField)).controller!.text,
        isEmpty);
    await end(tester);
  });

  testWidgets('a message that was not sent can be sent again', (tester) async {
    await show(tester);
    await open(tester);
    api.on('POST $path', {'message': 'Too many messages. Please wait.'},
        status: 422);
    await tester.enterText(find.byType(TextField), 'Second floor');
    await tester.tap(find.byTooltip('Send'));
    await pumpFor(tester, const Duration(milliseconds: 300));
    expect(find.text('Not sent. Tap to try again'), findsOneWidget);
    expect(find.text('Too many messages. Please wait.'), findsOneWidget);

    api.onCall(
        'POST $path',
        (call) => (
              200,
              chatMessageJson(3, 'Second floor',
                  from: 9, clientId: (call.body as Map)['clientId'])
            ));
    await tester.tap(find.text('Not sent. Tap to try again'));
    await pumpFor(tester, const Duration(milliseconds: 300));
    expect(find.text('Not sent. Tap to try again'), findsNothing);
    expect(find.text('Too many messages. Please wait.'), findsNothing);
    await end(tester);
  });

  testWidgets('the end of the order hides everything', (tester) async {
    await show(tester);
    await open(tester);
    WebSocketService.instance
        .debugDeliver('/topic/chat/42/3', {'type': 'CLOSED'});
    await pumpFor(tester, const Duration(milliseconds: 300));
    expect(find.text('This chat is closed'), findsOneWidget);
    expect(find.text('I am at the store'), findsNothing);
    expect(find.byType(TextField), findsNothing);
    expect(find.byTooltip('Call Ali'), findsNothing);
    await end(tester);
  });
}

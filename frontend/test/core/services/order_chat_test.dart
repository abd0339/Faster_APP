import 'dart:async';

import 'package:faster_app/core/services/order_chat.dart';
import 'package:faster_app/core/services/websocket_service.dart';
import 'package:flutter_test/flutter_test.dart';

import '../../helpers/chat_answers.dart';
import '../../helpers/fake_api.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const path = '/api/orders/42/chat';
  late FakeApi api;
  late OrderChat chat;
  setUpAll(() => api = FakeApi.install());

  setUp(() {
    api.reset();
    mockSecureStorage();
    api.on('GET $path',
        chatJson(messages: [chatMessageJson(1, 'Hello')], unread: 1));
    api.on('POST $path/read', <String, dynamic>{});
    chat = OrderChat(42);
  });
  tearDown(() {
    chat.dispose();
    WebSocketService.instance.disconnect();
  });

  List<String> texts() => [for (final m in chat.messages) m.text];

  /// Waits until it is [done], or as long as a slow computer may need.
  Future<void> until(bool Function() done) async {
    for (var i = 0; i < 400 && !done(); i++) {
      await Future<void>.delayed(const Duration(milliseconds: 10));
    }
    expect(done(), isTrue);
  }

  /// For something that must not happen.
  Future<void> wait() =>
      Future<void>.delayed(const Duration(milliseconds: 100));
  void deliver(Map<String, dynamic> event, {int driver = 3}) =>
      WebSocketService.instance.debugDeliver('/topic/chat/42/$driver', event);
  Map<String, dynamic> message(int id, String text, {String? clientId}) => {
        'type': 'MESSAGE',
        ...chatMessageJson(id, text,
            from: clientId == null ? 3 : 9, clientId: clientId)
      };

  test('counts new messages until they are looked at', () async {
    await chat.load();
    expect(chat.isOpen, isTrue);
    expect(chat.otherName, 'Ali');
    expect(chat.unread, 1);

    deliver(message(2, 'I am at the store'));
    deliver(message(2, 'I am at the store')); // the network sent it twice
    expect(texts(), ['Hello', 'I am at the store']);
    expect(chat.unread, 2);

    chat.watch(true);
    await until(() => api.sent('POST $path/read').isNotEmpty);
    expect(chat.unread, 0);
    expect(api.sent('POST $path/read').single.body, {'lastId': 2});

    deliver(message(3, 'I am outside'));
    await until(() => api.sent('POST $path/read').length == 2);
    expect(chat.unread, 0);
    expect(api.sent('POST $path/read').last.body, {'lastId': 3});
  });

  test('a message is on the screen at once and only once', () async {
    await chat.load();
    final answer = Completer<(int, Object?)>();
    api.onCall('POST $path', (_) => answer.future);
    chat.send('  I am coming down  ');
    expect(texts(), ['Hello', 'I am coming down']);
    expect(chat.messages.last.state, ChatState.sending);

    await until(() => api.sent('POST $path').isNotEmpty);
    final sent = api.sent('POST $path').single.body as Map;
    expect(sent['text'], 'I am coming down');
    final key = sent['clientId'] as String;
    expect(key, matches(RegExp(r'^[A-Za-z0-9-]{8,40}$')));

    // The live copy can be faster than the answer.
    deliver(message(2, 'I am coming down', clientId: key));
    answer.complete(
        (200, chatMessageJson(2, 'I am coming down', from: 9, clientId: key)));
    await wait();
    await until(() => chat.messages.last.state == ChatState.sent);
    expect(texts(), ['Hello', 'I am coming down']);
    expect(chat.isRead(chat.messages.last), isFalse);

    deliver({'type': 'READ', 'userId': 3, 'lastId': 2});
    expect(chat.isRead(chat.messages.last), isTrue);
  });

  test('sending again uses the same key, so nothing arrives twice', () async {
    await chat.load();
    api.on('POST $path', {'message': 'Please wait a moment'}, status: 429);
    chat.send('Where are you?');
    await until(() => chat.messages.last.state == ChatState.failed);
    expect(chat.sendError, isNotNull);

    api.onCall(
        'POST $path',
        (call) => (
              200,
              chatMessageJson(2, 'Where are you?',
                  from: 9, clientId: (call.body as Map)['clientId'])
            ));
    chat.retry(chat.messages.last);
    await until(() => chat.messages.last.state == ChatState.sent);
    expect(texts(), ['Hello', 'Where are you?']);
    final keys =
        api.sent('POST $path').map((c) => (c.body as Map)['clientId']).toSet();
    expect(keys, hasLength(1));
  });

  test('loading again keeps what is not sent yet', () async {
    await chat.load();
    api.on('POST $path', {'message': 'x'}, status: 500);
    chat.send('Not sent');
    await until(() => chat.messages.last.state == ChatState.failed);
    await chat.load();
    expect(texts(), ['Hello', 'Not sent']);
  });

  test('a message that comes while loading stays', () async {
    await chat.load();
    final answer = Completer<(int, Object?)>();
    api.onCall('GET $path', (_) => answer.future);
    final loading = chat.load();
    await until(() => api.sent('GET $path').length == 2);
    deliver(message(2, 'New'));
    answer.complete(
        (200, chatJson(messages: [chatMessageJson(1, 'Hello')], unread: 1)));
    await loading;
    expect(texts(), ['Hello', 'New']);
    expect(chat.unread, 2);
  });

  test('with another driver nothing of the old chat is left', () async {
    await chat.load();
    api.on('GET $path', chatJson(driverId: 4, otherName: 'Sami'));
    await chat.load();
    expect(chat.otherName, 'Sami');
    expect(texts(), isEmpty);
    deliver(message(5, 'From the old driver'));
    expect(texts(), isEmpty);
    deliver(message(6, 'From the new driver'), driver: 4);
    expect(texts(), ['From the new driver']);
  });

  test('the end of the order closes it for good', () async {
    await chat.load();
    deliver({'type': 'CLOSED'});
    expect(chat.isOpen, isFalse);
    expect(texts(), isEmpty);
    expect(chat.unread, 0);
    chat.send('Too late');
    await wait();
    expect(api.sent('POST $path'), isEmpty);
  });

  test('an answer from before the end does not open it again', () async {
    await chat.load();
    final answer = Completer<(int, Object?)>();
    api.onCall('GET $path', (_) => answer.future);
    final loading = chat.load();
    await until(() => api.sent('GET $path').length == 2);
    chat.close();
    answer.complete((200, chatJson(messages: [chatMessageJson(1, 'Hello')])));
    await loading;
    expect(chat.isOpen, isFalse);
    expect(texts(), isEmpty);
  });

  test('says why it could not be loaded, and keeps the messages', () async {
    await chat.load();
    api.on('GET $path', {'message': 'Try again later'}, status: 500);
    await chat.load();
    expect(chat.error, isNotNull);
    expect(texts(), ['Hello']);
  });
}

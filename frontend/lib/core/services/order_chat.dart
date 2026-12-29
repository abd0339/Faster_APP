import 'dart:async';
import 'dart:math';

import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';

import '../constants/api_constants.dart';
import '../utils/dates.dart';
import 'api_service.dart';
import 'websocket_service.dart';

/// The order whose chat should open, because its notification was tapped.
class ChatRequests {
  ChatRequests._();
  static final ChatRequests instance = ChatRequests._();

  final orderId = ValueNotifier<int?>(null);

  bool take(int id) {
    if (orderId.value != id) return false;
    orderId.value = null;
    return true;
  }
}

enum ChatState { sending, sent, failed }

class ChatMessage {
  /// Null until the server has saved it.
  final int? id;

  /// Made here. The server saves a message with the same one only once, so
  /// sending again after a lost answer is safe.
  final String clientId;
  final bool isMine;
  final String text;
  final DateTime sentAt;
  final ChatState state;

  const ChatMessage({
    required this.id,
    required this.clientId,
    required this.isMine,
    required this.text,
    required this.sentAt,
    this.state = ChatState.sent,
  });

  factory ChatMessage.fromJson(Map<String, dynamic> json, int me) =>
      ChatMessage(
        id: json['id'] as int,
        clientId: json['clientId'] as String? ?? '',
        isMine: json['senderId'] == me,
        text: json['text'] as String? ?? '',
        sentAt: localTime(json['sentAt']) ?? DateTime.now(),
      );

  ChatMessage withState(ChatState state) => ChatMessage(
        id: id,
        clientId: clientId,
        isMine: isMine,
        text: text,
        sentAt: sentAt,
        state: state,
      );
}

/// The chat of one order between its customer and its driver of now. The
/// screen of the order keeps it, so the number of unread messages is known
/// also while the chat itself is not open.
class OrderChat extends ChangeNotifier {
  OrderChat(this.orderId);

  final int orderId;

  bool _isOpen = false;
  bool _isLoaded = false;
  bool _isWatched = false;
  bool _isDisposed = false;
  String? _error;
  String? _sendError;
  Timer? _poll;
  String? _otherName;
  String? _topic;
  int _me = 0;
  int _otherRead = 0;
  int _unread = 0;
  int _loads = 0;
  List<ChatMessage> _messages = const [];
  Future<void> _sending = Future.value();

  /// False after the order has ended, or while nobody carries it.
  bool get isOpen => _isOpen;
  bool get isLoaded => _isLoaded;

  /// Why the messages could not be loaded.
  String? get error => _error;

  /// Why the last message was refused.
  String? get sendError => _sendError;
  String? get otherName => _otherName;
  int get unread => _unread;
  List<ChatMessage> get messages => _messages;

  bool isRead(ChatMessage message) =>
      message.id != null && message.id! <= _otherRead;

  /// Gets everything again: at the start, after a break in the connection and
  /// when the order has changed.
  Future<void> load() async {
    final load = ++_loads;
    try {
      final res =
          await ApiService.instance.get(ApiConstants.orderChat(orderId));
      if (_isDisposed || load != _loads) return;
      final data = res.data as Map<String, dynamic>;
      _isLoaded = true;
      _error = null;
      if (data['open'] != true) {
        _close();
        return;
      }
      _me = data['me'] as int;
      _isOpen = true;
      _otherName = data['otherName'] as String?;
      _otherRead = data['otherRead'] as int? ?? 0;
      _unread = data['unread'] as int? ?? 0;
      final topic = data['topic'] as String;
      final answer = [
        for (final json in data['messages'] as List)
          ChatMessage.fromJson(json as Map<String, dynamic>, _me),
      ];
      // With another driver it is another chat: nothing of the old one stays.
      if (topic == _topic) {
        final lastId = answer.lastOrNull?.id ?? 0;
        final keys = {for (final m in answer) m.clientId};
        for (final m in _messages) {
          // Not sent yet, or it came while this answer was on its way.
          if (m.id == null ? !keys.contains(m.clientId) : m.id! > lastId) {
            answer.add(m);
            if (!m.isMine) _unread++;
          }
        }
      }
      _messages = answer;
      _listen(topic);
      if (_isWatched) _markRead();
    } catch (e) {
      if (_isDisposed || load != _loads) return;
      _error = ApiService.getErrorMessage(e);
    }
    notifyListeners();
  }

  void _listen(String topic) {
    if (topic == _topic) return;
    _stopListening();
    _topic = topic;
    WebSocketService.instance.subscribeToChat(topic, _onEvent);
  }

  void _stopListening() {
    final topic = _topic;
    if (topic != null) WebSocketService.instance.unsubscribe(topic, _onEvent);
    _topic = null;
  }

  void _onEvent(Map<String, dynamic> data) {
    if (_isDisposed) return;
    switch (data['type']) {
      case 'MESSAGE':
        final message = ChatMessage.fromJson(data, _me);
        if (!message.isMine && !_messages.any((m) => m.id == message.id)) {
          _unread++;
          if (!_isWatched && !kIsWeb) HapticFeedback.mediumImpact();
        }
        _put(message);
        if (_isWatched) _markRead();
      case 'READ' when data['userId'] != _me:
        _otherRead = max(_otherRead, data['lastId'] as int? ?? 0);
      case 'CLOSED':
        _close();
        return;
    }
    notifyListeners();
  }

  /// Adds it, or replaces the same one that was waiting here.
  void _put(ChatMessage message) {
    final at = _messages.indexWhere(
        (m) => m.isMine == message.isMine && m.clientId == message.clientId);
    _messages = [..._messages];
    if (at < 0) {
      _messages.add(message);
    } else if (_messages[at].id == null) {
      _messages[at] = message;
    }
  }

  /// The order has ended or the driver has left it.
  void close() {
    if (_isDisposed || (_isLoaded && !_isOpen)) return;
    _loads++; // an answer on its way is about the time before
    _isLoaded = true;
    _close();
  }

  void _close() {
    _stopListening();
    _isOpen = false;
    _messages = const [];
    _unread = 0;
    notifyListeners();
  }

  void send(String text) {
    final clean = text.trim();
    if (clean.isEmpty || !_isOpen) return;
    final message = ChatMessage(
      id: null,
      clientId: _newKey(),
      isMine: true,
      text: clean,
      sentAt: DateTime.now(),
      state: ChatState.sending,
    );
    _put(message);
    notifyListeners();
    _post(message);
  }

  void retry(ChatMessage message) {
    if (message.state != ChatState.failed) return;
    _setState(message, ChatState.sending);
    _post(message);
  }

  // One after the other, so they arrive in the order they were written.
  void _post(ChatMessage message) {
    _sending = _sending.then((_) async {
      if (!_isOpen) return;
      try {
        final res = await ApiService.instance.post(
            ApiConstants.orderChat(orderId),
            data: {'clientId': message.clientId, 'text': message.text});
        if (_isDisposed || !_isOpen) return;
        _put(ChatMessage.fromJson(res.data as Map<String, dynamic>, _me));
        _sendError = null;
        notifyListeners();
      } catch (e) {
        if (_isDisposed || !_isOpen) return;
        _sendError = ApiService.getErrorMessage(e);
        _setState(message, ChatState.failed);
      }
    });
  }

  void _setState(ChatMessage message, ChatState state) {
    _messages = [
      for (final m in _messages)
        m.id == null && m.clientId == message.clientId ? m.withState(state) : m,
    ];
    notifyListeners();
  }

  /// Whether the messages are on the screen now. Then new ones are read.
  void watch(bool isWatched) {
    _isWatched = isWatched;
    _poll?.cancel();
    _poll = null;
    if (!isWatched || _isDisposed) return;
    _markRead();
    notifyListeners(); // nothing is unread now
    // In case the live connection does not get through.
    _poll = Timer.periodic(const Duration(seconds: 15), (_) => load());
  }

  void _markRead() {
    final last = _messages.where((m) => !m.isMine && m.id != null).lastOrNull;
    if (last == null || _unread == 0) return;
    _unread = 0;
    ApiService.instance.post(ApiConstants.orderChatRead(orderId),
        data: {'lastId': last.id}).then((_) {}, onError: (_) {
      // The next time it is opened or a message comes.
    });
  }

  static final _random = Random.secure();

  static String _newKey() => List.generate(
      24, (_) => _random.nextInt(16).toRadixString(16)).join();

  @override
  void dispose() {
    _isDisposed = true;
    _poll?.cancel();
    _stopListening();
    super.dispose();
  }
}

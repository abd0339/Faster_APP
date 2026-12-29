import 'dart:async';
import 'dart:convert';
import 'package:flutter/foundation.dart'
    show ValueNotifier, debugPrint, kIsWeb, visibleForTesting;
import 'package:stomp_dart_client/stomp_dart_client.dart';
import '../constants/app_config.dart';
import 'storage_service.dart';

class WebSocketService {
  WebSocketService._();
  static final WebSocketService instance = WebSocketService._();

  StompClient? _client;
  String? _token; // the sign-in the current connection belongs to
  bool _isConnected = false;
  bool _wasConnected = false;

  /// Changes when the connection is back after a break. What the server sent
  /// meanwhile is lost.
  final reconnected = ValueNotifier<int>(0);

  // Everything the screens want to hear about. It outlives the connection:
  // each time the socket (re)connects, all of it is subscribed again.
  final Map<String, void Function(Map<String, dynamic>)> _wanted = {};
  final Map<String, StompUnsubscribe> _subscriptions = {};

  // ─── Connect ──────────────────────────────────────
  // Adds heartbeat + auto-reconnect
  Future<void> connect() async {
    final token = await StorageService.instance.getToken();
    if (_client != null && _token == token) return;
    // A connection opened by an earlier sign-in still carries that
    // session: the server would refuse the new user's subscriptions, and
    // they would silently receive nothing.
    if (_client != null) disconnect();
    if (token == null || token.isEmpty) return;
    _token = token;

    // Build WS URL from the same base URL as the REST API
    // e.g. http://localhost:8080 → http://localhost:8080/ws
    final wsUrl = '${AppConfig.backendUrl}/ws';

    late final StompClient client;
    client = StompClient(
      config: StompConfig.sockJS(
        url: wsUrl,
        onConnect: (frame) => _onConnect(client),
        onDisconnect: (frame) => _onDropped(client),
        // The socket closing (screen lock, network change) does not call
        // onDisconnect, but the server forgets the subscriptions.
        onWebSocketDone: () => _onDropped(client),
        onWebSocketError: (error) => debugPrint('WS error: $error'),
        onStompError: (frame) => debugPrint('STOMP error: ${frame.body}'),

        // ─── Auth headers ─────────────────────────
        stompConnectHeaders: {'Authorization': 'Bearer $token'},
        // Browsers block custom WebSocket headers
        webSocketConnectHeaders:
            !kIsWeb ? {'Authorization': 'Bearer $token'} : {},

        // ─── Heartbeat ────────────────────────────
        // Keeps connection alive through NAT/proxies
        // Detects silent disconnects within 5 seconds
        heartbeatOutgoing: const Duration(seconds: 5),
        heartbeatIncoming: const Duration(seconds: 5),

        // ─── Auto-reconnect ───────────────────────
        reconnectDelay: const Duration(seconds: 5),
      ),
    );

    _client = client;
    client.activate();
  }

  void _onConnect(StompClient client) {
    if (client != _client) return; // a connection we already gave up
    _isConnected = true;
    debugPrint('✅ WebSocket connected');
    _subscriptions.clear();
    _wanted.forEach(_send);
    if (_wasConnected) reconnected.value++;
    _wasConnected = true;
  }

  void _onDropped(StompClient client) {
    if (client != _client) return;
    _isConnected = false;
    _subscriptions.clear();
  }

  /// Hands [data] to every subscriber of a destination starting with
  /// [prefix], as if the server had sent it. Tests have no server.
  @visibleForTesting
  void debugDeliver(String prefix, Map<String, dynamic> data) {
    final callbacks = _wanted.entries
        .where((e) => e.key.startsWith(prefix))
        .map((e) => e.value)
        .toList();
    for (final callback in callbacks) {
      callback(data);
    }
  }

  // ─── Subscribe to order tracking ──────────────────
  void subscribeToOrder(
    int orderId,
    void Function(Map<String, dynamic>) onUpdate,
  ) {
    _subscribe('/topic/order/$orderId', onUpdate);
  }

  // ─── Subscribe to where an order's driver is ──────
  // Only its customer may; the server sends it while the order is carried.
  void subscribeToDriverPosition(
    int orderId,
    void Function(Map<String, dynamic>) onUpdate,
  ) {
    _subscribe('/topic/driver-position/$orderId', onUpdate);
  }

  // ─── The chat of an order ─────────────────────────
  // The server names the topic: it is a new one for every driver.
  void subscribeToChat(
    String topic,
    void Function(Map<String, dynamic>) onUpdate,
  ) {
    _subscribe(topic, onUpdate);
  }

  // ─── Subscribe to driver notifications ────────────
  void subscribeToDriver(
    int driverId,
    void Function(Map<String, dynamic>) onUpdate,
  ) {
    _subscribe('/topic/driver/$driverId', onUpdate);
  }

  // ─── Subscribe to merchant notifications ──────────
  void subscribeToMerchant(
    int merchantId,
    void Function(Map<String, dynamic>) onUpdate,
  ) {
    _subscribe('/topic/merchant/$merchantId', onUpdate);
  }

  // ─── The admin changed the USD/LBP rate ───────────
  void subscribeToExchangeRate(void Function(Map<String, dynamic>) onUpdate) {
    _subscribe('/topic/exchange-rate', onUpdate);
  }

  // ─── Internal subscribe helper ────────────────────
  void _subscribe(
    String destination,
    void Function(Map<String, dynamic>) onUpdate,
  ) {
    _wanted[destination] = onUpdate;
    // Otherwise _onConnect sends it once the socket is up.
    if (_isConnected) _send(destination, onUpdate);
  }

  void _send(
    String destination,
    void Function(Map<String, dynamic>) onUpdate,
  ) {
    // Unsubscribe old listener for this destination
    _subscriptions.remove(destination)?.call();
    _subscriptions[destination] = _client!.subscribe(
      destination: destination,
      callback: (frame) {
        if (frame.body != null) {
          try {
            final data = jsonDecode(frame.body!) as Map<String, dynamic>;
            onUpdate(data);
          } catch (_) {}
        }
      },
    );
  }

  // ─── Send driver GPS via WebSocket ────────────────
  // Primary GPS channel — no auth header per packet,
  // much lower overhead than REST
  void sendDriverLocation(double lat, double lng) {
    if (_client == null || !_isConnected) return;
    _client!.send(
      destination: '/app/driver.location',
      body: jsonEncode({'lat': lat, 'lng': lng}),
    );
  }

  // ─── Unsubscribe from a topic ─────────────────────
  // Only what [onUpdate] itself listens to: a closing screen must not silence
  // a newer one for the same order.
  void unsubscribe(
    String destination,
    void Function(Map<String, dynamic>) onUpdate,
  ) {
    if (_wanted[destination] != onUpdate) return;
    _wanted.remove(destination);
    _subscriptions.remove(destination)?.call();
  }

  // ─── Disconnect ───────────────────────────────────
  void disconnect() {
    final client = _client;
    // Forget it first: its callbacks are ignored from here on.
    _client = null;
    _token = null;
    _isConnected = false;
    _wasConnected = false;
    _wanted.clear();
    _subscriptions.clear();
    client?.deactivate();
  }

  bool get isConnected => _isConnected;
}

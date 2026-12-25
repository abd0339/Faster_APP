import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import 'fake_http.dart';

/// One request the app made, with the body it really sent.
class ApiCall {
  ApiCall(this.method, this.uri, this.body);

  final String method;
  final Uri uri;
  final dynamic body;

  @override
  String toString() => '$method ${uri.path} $body';
}

/// A pretend server for screen tests. Unlike [RoutingHttpClient] it records
/// what the app sends and can answer with any status, so a test can check the
/// request itself and how a screen behaves when the server says no.
class FakeApi implements HttpClient {
  final List<ApiCall> calls = [];
  final Map<String, FutureOr<(int, Object?)> Function(ApiCall)> _routes = {};

  /// Answers `GET /api/x` with [body]. Anything not registered gets a 404.
  void on(String route, Object? body, {int status = 200}) =>
      _routes[route] = (_) => (status, body);

  void onCall(
          String route, FutureOr<(int, Object?)> Function(ApiCall) answer) =>
      _routes[route] = answer;

  void reset() {
    calls.clear();
    _routes.clear();
  }

  List<ApiCall> sent(String route) =>
      calls.where((c) => '${c.method} ${c.uri.path}' == route).toList();

  /// Installs one client for the whole test file: Dio keeps the first one.
  static FakeApi install() {
    final api = FakeApi();
    HttpOverrides.global = TestHttpOverrides(api);
    return api;
  }

  Future<HttpClientResponse> _answer(ApiCall call) async {
    calls.add(call);
    final route = _routes['${call.method} ${call.uri.path}'];
    if (route == null) {
      return FakeHttpClientResponse('{"message":"Not found"}', statusCode: 404);
    }
    final (status, body) = await route(call);
    return FakeHttpClientResponse(jsonEncode(body), statusCode: status);
  }

  @override
  Future<HttpClientRequest> openUrl(String method, Uri url) async =>
      _RecordingRequest(this, method, url);

  @override
  dynamic noSuchMethod(Invocation invocation) => null;
}

class _RecordingRequest implements HttpClientRequest {
  _RecordingRequest(this._api, this._method, this._uri);

  final FakeApi _api;
  final String _method;
  final Uri _uri;
  final List<int> _bytes = [];

  @override
  HttpHeaders get headers => FakeHttpHeaders();

  @override
  Future<void> addStream(Stream<List<int>> stream) =>
      stream.forEach(_bytes.addAll);

  @override
  Future<HttpClientResponse> close() {
    final text = utf8.decode(_bytes, allowMalformed: true);
    dynamic body = text;
    try {
      body = text.isEmpty ? null : jsonDecode(text);
    } catch (_) {}
    return _api._answer(ApiCall(_method, _uri, body));
  }

  @override
  dynamic noSuchMethod(Invocation invocation) => null;
}

/// The phone's secure storage, kept in memory.
void mockSecureStorage([Map<String, String> values = const {}]) {
  final store = Map<String, String>.of(values);
  TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(
    const MethodChannel('plugins.it_nomads.com/flutter_secure_storage'),
    (call) async {
      final key = (call.arguments as Map?)?['key'] as String?;
      switch (call.method) {
        case 'read':
          return store[key];
        case 'readAll':
          return store;
        case 'write':
          store[key!] = (call.arguments as Map)['value'] as String;
          return null;
        case 'delete':
          store.remove(key);
          return null;
        case 'deleteAll':
          store.clear();
          return null;
        case 'containsKey':
          return store.containsKey(key);
      }
      return null;
    },
  );
}

/// Lets requests and short animations finish. `pumpAndSettle` never returns on
/// screens with a spinner or a live map.
Future<void> pumpFor(WidgetTester tester, Duration time) async {
  for (var t = Duration.zero; t < time; t += const Duration(milliseconds: 50)) {
    await tester.pump(const Duration(milliseconds: 50));
  }
}

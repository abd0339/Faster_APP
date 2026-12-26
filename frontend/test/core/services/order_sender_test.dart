import 'dart:io';

import 'package:dio/dio.dart';
import 'package:faster_app/core/services/order_sender.dart';
import 'package:flutter_test/flutter_test.dart';

import '../../helpers/fake_api.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  late FakeApi api;
  setUpAll(() => api = FakeApi.install());
  setUp(() {
    api.reset();
    mockSecureStorage();
  });

  List<String> keys() => [
        for (final call in api.sent('POST /api/orders'))
          (call.body as Map)['requestKey'] as String
      ];

  test('an order without an answer is sent again with the same key', () async {
    api.onCall('POST /api/orders',
        (_) => throw const SocketException('Connection lost'));
    await expectLater(
        OrderSender.send({'merchantId': 7}), throwsA(isA<DioException>()));

    api.on('POST /api/orders', {'id': 1});
    await OrderSender.send({'merchantId': 7});
    expect(keys(), hasLength(2));
    expect(keys().first, keys().last);

    // The next order of the same things is a new one.
    await OrderSender.send({'merchantId': 7});
    expect(keys().last, isNot(keys().first));
  });

  test('another order gets another key', () async {
    api.onCall('POST /api/orders',
        (_) => throw const SocketException('Connection lost'));
    for (final store in [7, 8]) {
      await expectLater(OrderSender.send({'merchantId': store}),
          throwsA(isA<DioException>()));
    }
    expect(keys().toSet(), hasLength(2));
  });
}

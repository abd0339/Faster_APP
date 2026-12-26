import 'dart:convert';
import 'dart:math';
import 'package:dio/dio.dart';
import '../constants/api_constants.dart';
import 'api_service.dart';

/// Sends new orders. When the connection breaks, nobody knows if the order
/// arrived. The same order sent again then carries the same key, and the
/// server makes only one order out of it.
class OrderSender {
  OrderSender._();

  static String? _unanswered;
  static String _key = '';

  static Future<Response> send(Map<String, dynamic> order) async {
    final text = jsonEncode(order);
    if (text != _unanswered) {
      _unanswered = text;
      final random = Random.secure();
      _key = List.generate(
              16, (_) => random.nextInt(256).toRadixString(16).padLeft(2, '0'))
          .join();
    }
    try {
      final answer = await ApiService.instance
          .post(ApiConstants.orders, data: {...order, 'requestKey': _key});
      _unanswered = null;
      return answer;
    } on DioException catch (e) {
      // The server said no: the next try is a new order.
      if (e.response != null) _unanswered = null;
      rethrow;
    }
  }
}

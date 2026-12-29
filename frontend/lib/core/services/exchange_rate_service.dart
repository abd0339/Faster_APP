import 'package:flutter/foundation.dart';

import '../constants/api_constants.dart';
import 'api_service.dart';
import 'websocket_service.dart';

/// The admin's USD/LBP rate. The server owns it and saves it on every order;
/// here it is only for showing prices that are not part of an order yet.
class ExchangeRateService {
  ExchangeRateService._();
  static final ExchangeRateService instance = ExchangeRateService._();

  static const _freshFor = Duration(minutes: 10);
  static const _tryAgainAfter = Duration(seconds: 30);

  final _rate = ValueNotifier<double?>(null);
  Future<void>? _loading;
  DateTime? _loadedAt;
  DateTime? _failedAt;

  /// LBP for one dollar, or null while it is not known.
  ValueListenable<double?> get rate => _rate;

  Future<double> getCurrentRate() async {
    final res = await ApiService.instance.get(ApiConstants.exchangeRate);
    final rate = (res.data['usdToLbpRate'] as num).toDouble();
    _set(rate);
    return rate;
  }

  /// Loads the rate when it is missing or old. [now]: also when it has just
  /// failed. Never throws: prices are shown in dollars only then.
  Future<void> ensure({bool now = false}) {
    if (_within(_loadedAt, _freshFor) ||
        (!now && _within(_failedAt, _tryAgainAfter))) {
      return Future.value();
    }
    return _loading ??= getCurrentRate().then((_) {}, onError: (_) {
      _failedAt = DateTime.now();
    }).whenComplete(() => _loading = null);
  }

  /// Follows the admin's changes for as long as this user is signed in.
  void listen() {
    WebSocketService.instance.subscribeToExchangeRate((data) {
      final rate = data['usdToLbpRate'];
      if (rate is num) _set(rate.toDouble());
    });
  }

  void _set(double rate) {
    if (!rate.isFinite || rate <= 0) return;
    _loadedAt = DateTime.now();
    _failedAt = null;
    _rate.value = rate;
  }

  static bool _within(DateTime? moment, Duration time) =>
      moment != null && DateTime.now().difference(moment) < time;

  @visibleForTesting
  void debugReset() {
    _rate.value = null;
    _loading = null;
    _loadedAt = null;
    _failedAt = null;
  }
}

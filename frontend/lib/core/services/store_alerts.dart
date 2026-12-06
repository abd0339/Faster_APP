import 'package:flutter/foundation.dart' show ValueNotifier;

/// Tells the store dashboard that an order notification was tapped, even if
/// the tap started the app and the dashboard does not exist yet.
class StoreAlerts {
  StoreAlerts._();
  static final StoreAlerts instance = StoreAlerts._();

  final ValueNotifier<bool> openOrders = ValueNotifier(false);

  bool take() {
    final requested = openOrders.value;
    openOrders.value = false;
    return requested;
  }
}

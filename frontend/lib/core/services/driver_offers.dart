import 'package:flutter/foundation.dart' show ValueNotifier;

/// Hands an order a driver opened from a notification to their dashboard,
/// which may not exist yet if the tap started the app.
class DriverOffers {
  DriverOffers._();
  static final DriverOffers instance = DriverOffers._();

  final ValueNotifier<Map<String, dynamic>?> pending = ValueNotifier(null);

  Map<String, dynamic>? take() {
    final offer = pending.value;
    pending.value = null;
    return offer;
  }
}

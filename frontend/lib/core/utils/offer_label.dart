import 'money.dart';

/// Short headline for an offer, e.g. "20% OFF", or null if it has none.
String? offerLabel(Map<String, dynamic> offer) {
  if (offer['offerType'] == 'FREE_DELIVERY') return 'FREE DELIVERY';
  final discount = offer['discountPercent'];
  if (discount == null) return null;
  return offer['offerType'] == 'FIXED_AMOUNT'
      ? '${money(discount)} OFF'
      : '$discount% OFF';
}

/// A dollar amount with two decimals: 1.5 -> "$1.50". Accepts a number
/// or a numeric string (the API sends both); anything else shows "$0.00".
String money(Object? amount) {
  final value = amount is num ? amount : num.tryParse('${amount ?? ''}') ?? 0;
  return '\$${value.toStringAsFixed(2)}';
}

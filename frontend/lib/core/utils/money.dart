/// A dollar amount with two decimals: 1.5 -> "$1.50". Accepts a number
/// or a numeric string (the API sends both); anything else shows "$0.00".
String money(Object? amount) => '\$${numberOf(amount).toStringAsFixed(2)}';

/// 0 when there is no number in it.
double numberOf(Object? amount) =>
    (amount is num ? amount : num.tryParse('${amount ?? ''}') ?? 0).toDouble();

/// 1234567 -> "1,234,567"
String grouped(num amount) => amount
    .round()
    .toString()
    .replaceAllMapped(RegExp(r'\B(?=(\d{3})+(?!\d))'), (_) => ',');

/// Dollars in pounds, to the nearest 1,000: smaller notes are not in use.
/// It also gives back exactly what a store typed in pounds, although only
/// dollars and cents are saved.
int poundsOf(num usd, num rate) => (usd * rate / 1000).round() * 1000;

/// "180,000 LBP", or null while there is no rate.
String? pounds(Object? usd, Object? rate) {
  final value = numberOf(rate);
  return value <= 0 ? null : '${grouped(poundsOf(numberOf(usd), value))} LBP';
}

/// Both in one line, for sentences: "$2.00 or 180,000 LBP".
String dollarsOrPounds(Object? usd, Object? rate) =>
    [money(usd), pounds(usd, rate)].nonNulls.join(' or ');

/// "$1 = 89,500 LBP"
String rateText(num rate) => '\$1 = ${grouped(rate)} LBP';

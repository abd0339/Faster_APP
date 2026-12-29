const _months = [
  'Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', //
  'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec',
];

/// "29 Dec 2026"
String shortDate(DateTime date) =>
    '${date.day} ${_months[date.month - 1]} ${date.year}';

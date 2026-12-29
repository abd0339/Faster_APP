const _months = [
  'Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', //
  'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec',
];

/// "29 Dec 2026"
String shortDate(DateTime date) =>
    '${date.day} ${_months[date.month - 1]} ${date.year}';

/// A time from the server, on this phone's clock. Null when there is none.
DateTime? localTime(Object? value) =>
    value is String ? DateTime.tryParse(value)?.toLocal() : null;

/// "14:05"
String clock(DateTime time) => '${'${time.hour}'.padLeft(2, '0')}:'
    '${'${time.minute}'.padLeft(2, '0')}';

/// "Today", "Yesterday", "27 Dec", and with its year when it was another one.
String dayName(DateTime date, {DateTime? now}) {
  final today = now ?? DateTime.now();
  // Counted in days of the calendar, also when the clocks change.
  final days = DateTime.utc(today.year, today.month, today.day)
      .difference(DateTime.utc(date.year, date.month, date.day))
      .inDays;
  if (days == 0) return 'Today';
  if (days == 1) return 'Yesterday';
  return date.year == today.year
      ? '${date.day} ${_months[date.month - 1]}'
      : shortDate(date);
}

/// "Today, 14:05"
String moment(DateTime date) => '${dayName(date)}, ${clock(date)}';

/// How long somebody is with Faster: "New", "3 months", "2 years".
String timeSince(DateTime start, {DateTime? now}) {
  final today = now ?? DateTime.now();
  final months = (today.year - start.year) * 12 +
      today.month -
      start.month -
      (today.day < start.day ? 1 : 0);
  if (months < 1) return 'New';
  if (months < 12) return months == 1 ? '1 month' : '$months months';
  return months < 24 ? '1 year' : '${months ~/ 12} years';
}

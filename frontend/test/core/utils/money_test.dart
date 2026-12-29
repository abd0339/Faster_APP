import 'package:faster_app/core/utils/dates.dart';
import 'package:faster_app/core/utils/money.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  test('a price in LBP comes back exactly as the store typed it', () {
    for (final rate in [89500, 90000, 89750, 15000]) {
      for (var lbp = 1000; lbp <= 3000000; lbp += 7000) {
        final savedDollars = double.parse((lbp / rate).toStringAsFixed(2));
        expect((poundsOf(savedDollars, rate) - lbp).abs(),
            lessThanOrEqualTo(rate == 15000 ? 0 : 1000),
            reason: '$lbp at $rate');
      }
    }
    expect(poundsOf(3, 90000), 270000);
    expect(poundsOf(2, 90000), 180000);
  });

  test('both amounts, or only dollars without a rate', () {
    expect(dollarsOrPounds(2, 90000), r'$2.00 or 180,000 LBP');
    expect(dollarsOrPounds('2.5', '90000'), r'$2.50 or 225,000 LBP');
    expect(dollarsOrPounds(2, null), r'$2.00');
    expect(dollarsOrPounds(2, 0), r'$2.00');
    expect(dollarsOrPounds(null, 90000), r'$0.00 or 0 LBP');
    expect(rateText(89500), r'$1 = 89,500 LBP');
  });

  test('days and how long somebody is there', () {
    final now = DateTime(2026, 12, 29, 9);
    expect(dayName(DateTime(2026, 12, 29, 0, 1), now: now), 'Today');
    expect(dayName(DateTime(2026, 12, 28, 23, 59), now: now), 'Yesterday');
    expect(dayName(DateTime(2026, 12, 1), now: now), '1 Dec');
    expect(dayName(DateTime(2025, 12, 1), now: now), '1 Dec 2025');
    expect(timeSince(DateTime(2026, 12, 20), now: now), 'New');
    expect(timeSince(DateTime(2026, 11, 29), now: now), '1 month');
    expect(timeSince(DateTime(2026, 1, 30), now: now), '10 months');
    expect(timeSince(DateTime(2025, 12, 29), now: now), '1 year');
    expect(timeSince(DateTime(2023, 12, 30), now: now), '2 years');
    expect(localTime('2026-12-29T10:00:00Z')!.isUtc, isFalse);
    expect(localTime(null), isNull);
    expect(localTime('nonsense'), isNull);
  });
}

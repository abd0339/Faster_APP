import 'package:faster_app/core/utils/money.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  test('money always shows two decimals', () {
    expect(money(1.5), r'$1.50');
    expect(money(3), r'$3.00');
    expect(money('12.345'), r'$12.35');
    expect(money('8.50'), r'$8.50');
    expect(money(null), r'$0.00');
    expect(money('abc'), r'$0.00');
  });
}

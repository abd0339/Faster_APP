import 'package:faster_app/core/utils/vehicle.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  test('a vehicle in words', () {
    expect(vehicleText('MOTO', 'B 482193'), 'Moto · B 482193');
    expect(vehicleText('TOKTOK', ''), 'Toktok');
    expect(vehicleText(null, 'B 1'), 'B 1');
    expect(vehicleText('', null), '');
  });
}

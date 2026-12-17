import 'package:faster_app/shared/widgets/order_sections.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  test('orders still moving come first, finished ones under a heading', () {
    final orders = [
      {'id': 5, 'status': 'CANCELLED'},
      {'id': 4, 'status': 'PENDING'},
      {'id': 3, 'status': 'DELIVERED'},
      {'id': 2, 'status': 'PICKED_UP'},
    ];

    final ids = orderSections(orders)
        .map((e) => e is String ? e : (e as Map)['id'])
        .toList();

    expect(ids, [4, 2, 'Past orders', 5, 3]);
  });

  test('no heading when nothing is finished', () {
    expect(orderSections([
      {'id': 1, 'status': 'ACCEPTED'}
    ]).whereType<String>(), isEmpty);
  });
}

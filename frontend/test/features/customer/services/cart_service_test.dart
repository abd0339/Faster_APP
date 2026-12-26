import 'package:faster_app/core/constants/business_rules.dart';
import 'package:faster_app/features/customer/models/cart_item.dart';
import 'package:faster_app/features/customer/services/cart_service.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  final cart = CartService.instance;
  setUp(cart.clear);

  final cake = CartItem(itemId: 3, name: 'Cake', price: 10, quantity: 1);

  test('the cart stops at the most pieces the server takes', () {
    cart.addItem(cake, 7, 'Bakery');
    cart.updateQuantity(3, kMaxPiecesPerItem);
    expect(cart.items.single.quantity, kMaxPiecesPerItem);

    cart.updateQuantity(3, kMaxPiecesPerItem + 1);
    cart.addItem(cake, 7, 'Bakery');
    expect(cart.items.single.quantity, kMaxPiecesPerItem);
  });
}

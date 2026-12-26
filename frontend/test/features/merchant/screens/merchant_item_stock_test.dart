import 'package:faster_app/features/merchant/screens/merchant_items_screen.dart';
import 'package:faster_app/shared/widgets/app_toast.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../../../helpers/fake_api.dart';

void main() {
  late FakeApi api;
  setUpAll(() => api = FakeApi.install());
  setUp(() {
    api.reset();
    mockSecureStorage();
    api.on('GET /api/merchant/items', [
      {
        'id': 5,
        'name': 'Bread',
        'price': 2.0,
        'stockQuantity': 10,
        'prepTimeMinutes': 5,
        'isAvailable': true,
        'category': {'id': 1},
      },
    ]);
    api.on('PUT /api/merchant/items/5', {'id': 5});
  });
  tearDown(AppToast.debugReset);

  Future<Map> edit(WidgetTester tester, String from, String to) async {
    tester.view.physicalSize = const Size(1200, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(const MaterialApp(
      home: MerchantItemsScreen(category: {'id': 1, 'name': 'Bakery'}),
    ));
    await pumpFor(tester, const Duration(seconds: 1));
    await tester.tap(find.byIcon(Icons.edit_outlined));
    await pumpFor(tester, const Duration(seconds: 1));
    await tester.enterText(
        find.byWidgetPredicate(
            (w) => w is TextField && w.controller?.text == from),
        to);
    await tester.tap(find.text('Save Changes'));
    await pumpFor(tester, const Duration(seconds: 1));
    final body = api.sent('PUT /api/merchant/items/5').single.body as Map;
    await pumpFor(tester, AppToast.displayDuration);
    return body;
  }

  // The number of when the form was opened overwrote what orders had taken.
  testWidgets('a new price does not send the stock', (tester) async {
    final body = await edit(tester, '2.0', '3');
    expect(body['price'], 3);
    expect(body.containsKey('stockQuantity'), isFalse);
  });

  testWidgets('a new stock is sent', (tester) async {
    final body = await edit(tester, '10', '25');
    expect(body['stockQuantity'], 25);
  });
}

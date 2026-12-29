import 'package:faster_app/features/merchant/screens/merchant_offers_screen.dart';
import 'package:faster_app/shared/widgets/app_toast.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../../../helpers/fake_api.dart';

const _path = '/api/merchant/offers';

void main() {
  late FakeApi api;
  setUpAll(() => api = FakeApi.install());
  setUp(() {
    api.reset();
    mockSecureStorage();
    const category = {'id': 7, 'name': 'Food'};
    api
      ..on('GET $_path', [])
      ..on('GET /api/merchant/categories', [category])
      ..on('GET /api/merchant/items', [
        {'id': 1, 'name': 'Burger', 'price': 10.0, 'category': category},
        {'id': 2, 'name': 'Cola', 'price': 2.0, 'category': category},
      ])
      ..on('POST $_path', {'id': 9})
      ..on('PUT $_path/9', {'id': 9});
  });
  tearDown(AppToast.debugReset);

  Future<void> open(WidgetTester tester) async {
    tester.view.physicalSize = const Size(400, 2000);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(
        const MaterialApp(home: Scaffold(body: MerchantOffersScreen())));
    await pumpFor(tester, const Duration(seconds: 1));
  }

  Future<void> tap(WidgetTester tester, Finder what) async {
    await tester.ensureVisible(what);
    await tester.pump();
    await tester.tap(what);
    await pumpFor(tester, const Duration(milliseconds: 600));
  }

  Finder field(String label) => find.widgetWithText(TextFormField, label);

  testWidgets('a combination is made of several pieces', (tester) async {
    await open(tester);
    await tap(tester, find.text('Combination'));
    await tester.enterText(field('Title'), 'Lunch box');
    await tester.enterText(field('Discount %'), '25');
    await tap(tester, find.byTooltip('One more Burger'));
    await tap(tester, find.text('Create combination'));
    expect(find.text('Choose at least two pieces for this combination'),
        findsOneWidget);
    expect(api.sent('POST $_path'), isEmpty);

    await tap(tester, find.byTooltip('One more Cola'));
    await tap(tester, find.byTooltip('One more Cola'));
    expect(find.text('\$10.50'), findsOneWidget);
    expect(find.text('\$14.00'), findsOneWidget);
    await tap(tester, find.text('Create combination'));

    expect(api.sent('POST $_path').single.body, {
      'title': 'Lunch box',
      'description': '',
      'offerType': 'PERCENTAGE',
      'discountPercent': 25.0,
      'scope': 'COMBO',
      'comboItems': [
        {'itemId': 1, 'quantity': 1},
        {'itemId': 2, 'quantity': 2},
      ],
    });
    await tester.pump(AppToast.displayDuration);
  });

  testWidgets('money off cannot be the whole price', (tester) async {
    await open(tester);
    await tap(tester, find.text('Combination'));
    await tester.enterText(field('Title'), 'Two colas');
    await tap(tester, find.byTooltip('One more Cola'));
    await tap(tester, find.byTooltip('One more Cola'));
    await tap(tester, find.text('Money off'));
    await tester.enterText(field('Discount \$'), '4');
    await tap(tester, find.text('Create combination'));
    expect(find.textContaining('must be lower than the price'), findsOneWidget);
    expect(api.sent('POST $_path'), isEmpty);

    // A phone set to French writes 1,5.
    await tester.enterText(field('Discount \$'), '1,5');
    await tap(tester, find.text('Create combination'));
    expect(api.sent('POST $_path').single.body['discountPercent'], 1.5);
    await tester.pump(AppToast.displayDuration);
  });

  testWidgets('a combination opens again as a combination', (tester) async {
    api.on('GET $_path', [
      {
        'id': 9,
        'title': 'Lunch box',
        'offerType': 'FREE_DELIVERY',
        'isActive': true,
        'combo': true,
        'appliedToItems': [
          {'id': 1, 'name': 'Burger'},
          {'id': 2, 'name': 'Cola'}
        ],
        'comboItems': [
          {'id': 1, 'name': 'Burger', 'quantity': 1, 'price': 10.0},
          {'id': 2, 'name': 'Cola', 'quantity': 2, 'price': 2.0},
        ],
      }
    ]);
    await open(tester);
    expect(find.text('1 × Burger + 2 × Cola'), findsOneWidget);
    await tap(tester, find.byTooltip('Edit'));
    expect(find.text('Edit combination'), findsOneWidget);
    await tap(tester, find.byTooltip('One less Cola'));
    await tap(tester, find.text('Save changes'));
    final body = api.sent('PUT $_path/9').single.body as Map;
    expect(body['comboItems'], [
      {'itemId': 1, 'quantity': 1},
      {'itemId': 2, 'quantity': 1},
    ]);
    expect(body.containsKey('discountPercent'), isFalse);
    await tester.pump(AppToast.displayDuration);
  });
}

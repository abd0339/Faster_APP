import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:faster_app/features/merchant/screens/merchant_offers_screen.dart';
import 'package:faster_app/shared/widgets/app_toast.dart';

import '../../../helpers/fake_api.dart';

const _secureStorageChannel =
    MethodChannel('plugins.it_nomads.com/flutter_secure_storage');

void main() {
  late FakeApi api;
  setUpAll(() => api = FakeApi.install());

  setUp(() {
    api.reset();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_secureStorageChannel, (call) async => null);
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_secureStorageChannel, null);
    AppToast.debugReset();
  });

  testWidgets('a failed offers load shows an AppToast error, not a SnackBar',
      (tester) async {
    tester.view.physicalSize = const Size(1200, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    await tester.pumpWidget(
      const MaterialApp(home: MerchantOffersScreen()),
    );
    await tester.pump();
    for (var i = 0; i < 30; i++) {
      await tester.pump(const Duration(milliseconds: 100));
    }

    expect(find.byIcon(Icons.cancel_rounded), findsOneWidget);
    expect(find.byType(SnackBar), findsNothing);

    await tester.pump(AppToast.displayDuration);
    await tester.pump();
  });

  // It used to be saved as an offer for the whole store.
  testWidgets('"Specific Items" with nothing chosen is not saved',
      (tester) async {
    tester.view.physicalSize = const Size(1200, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    api.on('GET /api/merchant/offers', []);
    api.on('GET /api/merchant/categories', [
      {'id': 7, 'name': 'Sweets'}
    ]);
    api.on('GET /api/merchant/items', [
      {
        'id': 3,
        'name': 'Knefeh',
        'price': 4.0,
        'category': {'id': 7}
      }
    ]);
    api.on('POST /api/merchant/offers', {'id': 1});

    await tester.pumpWidget(
        const MaterialApp(home: Scaffold(body: MerchantOffersScreen())));
    await pumpFor(tester, const Duration(seconds: 1));
    await tester.tap(find.text('New Offer'));
    await pumpFor(tester, const Duration(seconds: 1));
    await tester.enterText(
        find.widgetWithText(TextFormField, 'Title'), 'Cake week');
    await tester.enterText(
        find.widgetWithText(TextFormField, 'Discount %'), '50');
    await tester.tap(find.text('Specific Items'));
    await pumpFor(tester, const Duration(milliseconds: 300));

    await tester.ensureVisible(find.text('Create Offer'));
    await tester.tap(find.text('Create Offer'));
    await pumpFor(tester, const Duration(seconds: 1));

    expect(api.sent('POST /api/merchant/offers'), isEmpty);
    expect(
        find.text('Choose at least one item for this offer'), findsOneWidget);

    await tester.tap(find.text('Knefeh'));
    await pumpFor(tester, AppToast.displayDuration);
    await tester.tap(find.text('Create Offer'));
    await pumpFor(tester, const Duration(seconds: 1));

    final body = api.sent('POST /api/merchant/offers').single.body as Map;
    expect(body['scope'], 'ITEMS');
    expect(body['itemIds'], [3]);
    await pumpFor(tester, AppToast.displayDuration);
  });
}

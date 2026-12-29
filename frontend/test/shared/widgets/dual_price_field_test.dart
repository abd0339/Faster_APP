import 'package:faster_app/core/services/exchange_rate_service.dart';
import 'package:faster_app/shared/widgets/dual_price_field.dart';
import 'package:faster_app/shared/widgets/price.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../../helpers/fake_api.dart';

void main() {
  late FakeApi api;
  late TextEditingController price;
  setUpAll(() => api = FakeApi.install());
  setUp(() {
    api.reset();
    mockSecureStorage();
    ExchangeRateService.instance.debugReset();
    api.on('GET /api/exchange-rate', {'usdToLbpRate': 90000});
    price = TextEditingController();
  });
  tearDown(() => price.dispose());

  final dollars = find.widgetWithText(TextFormField, r'Price ($)');
  final pounds = find.widgetWithText(TextFormField, 'Price (LBP)');
  String textOf(WidgetTester tester, Finder field) =>
      tester.widget<TextFormField>(field).controller!.text;

  Future<void> show(WidgetTester tester) async {
    await tester.pumpWidget(MaterialApp(
      home: Scaffold(
          body: SingleChildScrollView(
              child: DualPriceField(controller: price, label: 'Price'))),
    ));
    await pumpFor(tester, const Duration(milliseconds: 300));
  }

  testWidgets('each field fills the other one', (tester) async {
    await show(tester);
    expect(find.text(r'$1 = 90,000 LBP'), findsOneWidget);

    await tester.enterText(dollars, '2');
    expect(textOf(tester, pounds), '180,000');
    await tester.enterText(pounds, '270000');
    expect(textOf(tester, pounds), '270,000');
    expect(price.text, '3.00');

    await tester.enterText(pounds, '');
    expect(price.text, isEmpty);
    await tester.enterText(dollars, '2');
    await tester.enterText(dollars, '');
    expect(textOf(tester, pounds), isEmpty);
  });

  testWidgets('an item that is edited shows both at once', (tester) async {
    price.text = '4.50';
    await show(tester);
    expect(textOf(tester, pounds), '405,000');
    expect(price.text, '4.50');
  });

  testWidgets('follows a new rate, from the side that was typed',
      (tester) async {
    await show(tester);
    await tester.enterText(pounds, '270000');
    api.on('GET /api/exchange-rate', {'usdToLbpRate': 100000});
    await tester.runAsync(ExchangeRateService.instance.getCurrentRate);
    await tester.pump();
    expect(textOf(tester, pounds), '270,000');
    expect(price.text, '2.70');
  });

  testWidgets('dollars still work without a rate', (tester) async {
    api.on('GET /api/exchange-rate', {'message': 'x'}, status: 500);
    await show(tester);
    expect(find.text('The LBP rate could not be loaded.'), findsOneWidget);
    await tester.enterText(dollars, '2');
    expect(price.text, '2');
    expect(tester.widget<TextFormField>(pounds).enabled, isFalse);

    api.on('GET /api/exchange-rate', {'usdToLbpRate': 90000});
    await tester.tap(find.text('Try again'));
    await pumpFor(tester, const Duration(milliseconds: 300));
    expect(textOf(tester, pounds), '180,000');
    expect(price.text, '2');
  });

  testWidgets('an order keeps its own rate, an old one shows only dollars',
      (tester) async {
    await tester.pumpWidget(const MaterialApp(
      home: Column(children: [
        Price(2),
        Price(2, order: {'exchangeRate': 80000}),
        Price(3, order: {'exchangeRate': null}, was: 4),
      ]),
    ));
    await pumpFor(tester, const Duration(milliseconds: 300));
    expect(find.text('180,000 LBP'), findsOneWidget);
    expect(find.text('160,000 LBP'), findsOneWidget);
    expect(find.textContaining('LBP'), findsNWidgets(2));
    expect(find.bySemanticsLabel(r'instead of $4.00'), findsOneWidget);
  });
}

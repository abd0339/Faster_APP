import 'package:faster_app/core/services/exchange_rate_service.dart';
import 'dart:async';

import 'package:faster_app/features/customer/models/cart_item.dart';
import 'package:faster_app/features/customer/screens/customer_store_menu_screen.dart';
import 'package:faster_app/features/customer/screens/customer_stores_screen.dart';
import 'package:faster_app/features/customer/services/cart_service.dart';
import 'package:faster_app/shared/widgets/app_toast.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../../../helpers/fake_api.dart';
import '../../../helpers/store_answers.dart';

void main() {
  late FakeApi api;
  final cart = CartService.instance;
  setUpAll(() => api = FakeApi.install());
  setUp(() {
    ExchangeRateService.instance.debugReset();
    api.reset();
    cart.clear();
    mockSecureStorage();
    api
      ..on('GET /api/store/7/menu', menuJson)
      ..on('GET /api/store/7/details', detailsJson());
  });
  tearDown(AppToast.debugReset);

  Future<void> open(WidgetTester tester, Widget screen) async {
    tester.view.physicalSize = const Size(400, 2400);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(MaterialApp(home: screen));
    await pumpFor(tester, const Duration(seconds: 1));
  }

  Future<void> openStores(WidgetTester tester) =>
      open(tester, const Scaffold(body: CustomerStoresScreen()));

  Future<void> tap(WidgetTester tester, Finder what) async {
    await tester.ensureVisible(what);
    await tester.pump();
    await tester.tap(what);
    await pumpFor(tester, const Duration(seconds: 1));
  }

  Future<void> end(WidgetTester tester) async {
    await tester.pumpWidget(const SizedBox());
    await tester.pump(AppToast.displayDuration);
    await tester.pump(AppToast.displayDuration);
  }

  testWidgets('offers come first, then the stores with their badge',
      (tester) async {
    api.on(
        'GET /api/store/browse',
        browseJson(
            offers: [comboJson()], stores: [storeJson(offerLabel: '30% OFF')]));
    await openStores(tester);

    expect(tester.getTopLeft(find.text('Lunch box')).dy,
        lessThan(tester.getTopLeft(find.text('30% OFF')).dy));
    expect(find.text('1 × Burger, 2 × Cola'), findsOneWidget);
    expect(find.text('\$10.50'), findsOneWidget);
    expect(find.text('\$14.00'), findsOneWidget);
    expect(find.text('Ready in 15 min'), findsOneWidget);
    expect(find.text('4.6 (12)'), findsOneWidget);
    // The badge is in the top left corner of the store's card.
    final badge = tester.getTopLeft(find.text('30% OFF'));
    final name = tester.getTopLeft(find.text('Corner Bakery').last);
    expect(badge.dy, lessThan(name.dy));
    expect(badge.dx, lessThan(60));
    await end(tester);
  });

  testWidgets('a combination opens its store with the cart filled',
      (tester) async {
    api.on('GET /api/store/browse', browseJson(offers: [comboJson()]));
    await openStores(tester);
    await tap(tester, find.text('Lunch box'));
    expect(find.text('2 × Cola'), findsOneWidget);
    expect(find.text('Until 31 Jan 2027'), findsOneWidget);
    await tap(tester, find.text('Add to cart'));

    expect(find.byType(CustomerStoreMenuScreen), findsOneWidget);
    expect({for (final i in cart.items) i.itemId: i.quantity}, {1: 1, 2: 2});
    expect(cart.merchantId, 7);
    expect(find.text('View cart · 3 items'), findsOneWidget);
    await end(tester);
  });

  testWidgets('an offer on one item shows its new price', (tester) async {
    api.on('GET /api/store/browse', browseJson(offers: [itemOfferJson()]));
    await openStores(tester);
    expect(find.text('\$8.00'), findsOneWidget);
    expect(find.text('\$10.00'), findsOneWidget);
    expect(find.text('From'), findsNothing);
    await end(tester);
  });

  testWidgets('a closed store takes no combination', (tester) async {
    api.on('GET /api/store/browse',
        browseJson(offers: [comboJson(store: storeJson(isOpen: false))]));
    await openStores(tester);
    await tap(tester, find.text('Lunch box'));
    expect(find.text('This store is closed now'), findsOneWidget);
    expect(find.text('Add to cart'), findsNothing);
    await tap(tester, find.text('Go to the store'));
    expect(find.byType(CustomerStoreMenuScreen), findsOneWidget);
    expect(cart.isEmpty, isTrue);
    await end(tester);
  });

  testWidgets('the cart of another store is only emptied when asked for',
      (tester) async {
    CartItem bread() => CartItem(itemId: 50, name: 'Bread', price: 1);
    cart.addItem(bread(), 3, 'Other store');
    api.on('GET /api/store/browse', browseJson(offers: [comboJson()]));
    await openStores(tester);

    await tap(tester, find.text('Lunch box'));
    await tap(tester, find.text('Add to cart'));
    expect(find.text('Start a new cart?'), findsOneWidget);
    await tap(tester, find.text('Keep current cart'));
    expect(cart.merchantId, 3);
    expect(cart.totalItems, 1);

    await tap(tester, find.text('Lunch box'));
    await tap(tester, find.text('Add to cart'));
    await tap(tester, find.text('Clear cart & continue'));
    expect(cart.merchantId, 7);
    expect(cart.totalItems, 3);
    await end(tester);
  });

  testWidgets('the filters are asked from the server', (tester) async {
    api.on('GET /api/store/browse', browseJson(stores: [storeJson()]));
    await openStores(tester);
    await tap(tester, find.text('Top rated'));
    await tap(tester, find.text('Offers'));
    expect(api.sent('GET /api/store/browse').last.uri.queryParameters,
        {'topRated': 'true', 'offers': 'true'});

    api.on('GET /api/store/browse', browseJson());
    await tap(tester, find.text('Top rated'));
    expect(find.text('No store fits these filters now'), findsOneWidget);
    await tap(tester, find.text('Remove filters'));
    expect(api.sent('GET /api/store/browse').last.uri.queryParameters, isEmpty);
    await end(tester);
  });

  testWidgets('one letter does not stop the stores from loading',
      (tester) async {
    final slow = Completer<(int, Object?)>();
    api.onCall('GET /api/store/browse', (_) => slow.future);
    await openStores(tester);
    await tester.enterText(find.byType(TextField), 'b');
    await pumpFor(tester, const Duration(seconds: 1));
    slow.complete((200, browseJson(stores: [storeJson()])));
    await pumpFor(tester, const Duration(seconds: 1));
    expect(find.text('Corner Bakery'), findsOneWidget);
    expect(api.sent('GET /api/store/browse'), hasLength(1));
    await end(tester);
  });

  testWidgets('going back to the shown search keeps a filter chosen meanwhile',
      (tester) async {
    final slow = Completer<(int, Object?)>();
    api.onCall('GET /api/store/browse', (call) {
      if (call.uri.queryParameters['q'] == 'bu') return slow.future;
      return (200, browseJson(stores: [storeJson()]));
    });
    await openStores(tester);
    await tester.enterText(find.byType(TextField), 'bu');
    await pumpFor(tester, const Duration(milliseconds: 500));
    await tap(tester, find.text('Top rated'));
    await tester.enterText(find.byType(TextField), '');
    await pumpFor(tester, const Duration(seconds: 1));
    expect(api.sent('GET /api/store/browse').last.uri.queryParameters,
        {'topRated': 'true'});
    slow.complete((200, browseJson()));
    await pumpFor(tester, const Duration(seconds: 1));
    expect(find.text('Corner Bakery'), findsOneWidget);
    await end(tester);
  });

  testWidgets('typing sends one search, and a late answer changes nothing',
      (tester) async {
    final slow = Completer<(int, Object?)>();
    api.onCall('GET /api/store/browse', (call) {
      final q = call.uri.queryParameters['q'];
      if (q == 'bu') return slow.future;
      return (
        200,
        q == null
            ? browseJson(stores: [storeJson()])
            : browseJson(items: [
                {
                  'id': 1,
                  'name': 'Burger',
                  'price': 10.0,
                  'storeId': 7,
                  'storeName': 'Corner Bakery',
                  'storeIsOpen': true
                }
              ])
      );
    });
    await openStores(tester);
    final field = find.byType(TextField);
    await tester.enterText(field, 'b');
    await pumpFor(tester, const Duration(seconds: 1));
    expect(api.sent('GET /api/store/browse'), hasLength(1));

    await tester.enterText(field, 'bu');
    await pumpFor(tester, const Duration(milliseconds: 500));
    for (final text in ['bur', 'burg', 'burger']) {
      await tester.enterText(field, text);
      await tester.pump(const Duration(milliseconds: 50));
    }
    await pumpFor(tester, const Duration(seconds: 1));
    expect(
        api
            .sent('GET /api/store/browse')
            .map((c) => c.uri.queryParameters['q']),
        [null, 'bu', 'burger']);
    slow.complete((200, browseJson()));
    await pumpFor(tester, const Duration(seconds: 1));
    expect(find.text('Burger'), findsOneWidget);

    await tap(tester, find.text('Burger'));
    expect(find.text('You looked for'), findsOneWidget);
    await end(tester);
  });

  testWidgets('the store page shows its offers, tags and popular items',
      (tester) async {
    await open(tester,
        const CustomerStoreMenuScreen(merchantId: 7, merchantName: 'Bakery'));
    expect(find.text('Open until 23:00'), findsOneWidget);
    expect(find.text('Popular'), findsOneWidget);
    expect(find.text('Cola'), findsNWidgets(2));
    // On the offer's card and on the burger, not on the cola.
    expect(find.text('20% OFF'), findsNWidgets(2));

    await tap(tester, find.text('Drinks').first);
    expect(find.text('With cheese, tomatoes and our own sauce'), findsNothing);
    await end(tester);
  });

  Future<void> openInfo(WidgetTester tester) async {
    api.on('GET /api/exchange-rate', {'usdToLbpRate': 89500});
    await open(tester,
        const CustomerStoreMenuScreen(merchantId: 7, merchantName: 'Bakery'));
    await tap(tester, find.text('Reviews, address and opening hours'));
  }

  testWidgets('information and reviews; a review can be reported',
      (tester) async {
    api.on('POST /api/store-reviews/31/report', {});
    await openInfo(tester);
    expect(find.text('The best burger in Hamra.'), findsOneWidget);
    expect(find.text('Rana K.'), findsOneWidget);
    expect(find.text('20 Dec 2026'), findsOneWidget);
    expect(find.text('\$1 = 89,500 LBP'), findsOneWidget);
    expect(find.text('Show more reviews'), findsNothing);
    await tap(tester, find.byTooltip('Report this review'));
    await tap(tester, find.text('Report'));
    expect(api.sent('POST /api/store-reviews/31/report'), hasLength(1));
    await end(tester);
  });

  testWidgets('a review needs a delivered order and stars', (tester) async {
    api
      ..on('GET /api/store-reviews/store/7/allowed', {'canReview': false})
      ..on('POST /api/store-reviews/store/7', {});
    await openInfo(tester);
    await tap(tester, find.text('Write a review'));
    expect(find.text('Send review'), findsNothing);

    api.on('GET /api/store-reviews/store/7/allowed', {'canReview': true});
    await tap(tester, find.text('Write a review'));
    await tap(tester, find.text('Send review'));
    expect(find.text('Choose 1 to 5 stars'), findsOneWidget);
    await tap(tester, find.byTooltip('4 stars'));
    await tester.enterText(find.byType(TextField), ' Very good ');
    await tap(tester, find.text('Send review'));
    expect(api.sent('POST /api/store-reviews/store/7').single.body,
        {'stars': 4, 'text': 'Very good'});
    expect(find.text('Send review'), findsNothing);
    await end(tester);
  });
}

import 'dart:io';

import 'package:faster_app/core/constants/api_constants.dart';
import 'package:faster_app/features/customer/screens/customer_order_tracking_screen.dart';
import 'package:faster_app/features/customer/screens/customer_store_menu_screen.dart';
import 'package:faster_app/features/customer/screens/customer_stores_screen.dart';
import 'package:faster_app/features/customer/screens/public_tracking_screen.dart';
import 'package:faster_app/features/merchant/screens/merchant_categories_screen.dart';
import 'package:faster_app/features/merchant/screens/merchant_items_screen.dart';
import 'package:faster_app/features/merchant/screens/merchant_offers_screen.dart';
import 'package:faster_app/shared/widgets/app_toast.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../helpers/fake_api.dart';

typedef _Case = ({
  String name,
  Widget Function() screen,
  Map<String, Object?> answers,
  // What the screen showed instead of the failure.
  String wrong,
  // What it shows once the server answers again.
  String content,
});

void main() {
  late FakeApi api;
  setUpAll(() => api = FakeApi.install());
  setUp(() {
    api.reset();
    mockSecureStorage();
  });
  tearDown(AppToast.debugReset);

  final category = {'id': 1, 'name': 'Bakery', 'icon': 'bread'};
  final item = {
    'id': 5,
    'name': 'Bread',
    'price': 2.0,
    'stockQuantity': 10,
    'isAvailable': true,
    'category': category,
  };
  final cases = <_Case>[
    (
      name: 'stores',
      screen: () => const Scaffold(body: CustomerStoresScreen()),
      answers: {
        ApiConstants.browseStores: {
          'offers': [],
          'categories': [],
          'stores': [
            {'id': 7, 'name': 'Corner Bakery', 'isOpen': true}
          ],
          'items': [],
        }
      },
      wrong: 'No stores available yet',
      content: 'Corner Bakery',
    ),
    (
      name: 'menu of a store',
      screen: () => const CustomerStoreMenuScreen(
          merchantId: 7, merchantName: 'Corner Bakery'),
      answers: {
        ApiConstants.storeMenu(7): {
          'menu': [
            {
              'id': 1,
              'name': 'Bakery',
              'items': [item]
            }
          ]
        },
        ApiConstants.storeDetails(7): {
          'store': {'id': 7, 'name': 'Corner Bakery', 'isOpen': true},
          'offers': [],
        },
      },
      wrong: 'No items available',
      content: 'Bread',
    ),
    (
      name: 'categories',
      screen: () => const MerchantCategoriesScreen(),
      answers: {
        ApiConstants.categories: [category]
      },
      wrong: 'No categories yet',
      content: 'Bakery',
    ),
    (
      name: 'items',
      screen: () =>
          const MerchantItemsScreen(category: {'id': 1, 'name': 'Bakery'}),
      answers: {
        ApiConstants.items: [item]
      },
      wrong: 'No items yet',
      content: 'Bread',
    ),
    (
      name: 'offers',
      screen: () => const Scaffold(body: MerchantOffersScreen()),
      answers: {
        ApiConstants.offers: [
          {
            'id': 9,
            'title': 'Cake week',
            'offerType': 'PERCENTAGE',
            'discountPercent': 50,
            'isActive': true,
          }
        ],
        ApiConstants.categories: [category],
        ApiConstants.items: [item],
      },
      wrong: 'No offers yet',
      content: 'Cake week',
    ),
    (
      name: 'order of the customer',
      screen: () => const CustomerOrderTrackingScreen(
          orderId: 3, trackingCode: 'FST-123'),
      answers: {
        '${ApiConstants.orders}/3': {
          'status': 'PENDING',
          'grandTotal': 12.5,
          'deliveryAddress': 'Hamra street',
        }
      },
      wrong: 'Order Placed',
      content: 'Order Placed',
    ),
    (
      name: 'public link',
      screen: () => const PublicTrackingScreen(trackingCode: 'FST-123'),
      answers: {
        ApiConstants.publicTrackingData('FST-123'): {
          'status': 'PENDING',
          'trackingCode': 'FST-123',
        }
      },
      wrong: 'Order not found. Check your tracking link.',
      content: 'FST-123',
    ),
  ];

  for (final c in cases) {
    for (final offline in [false, true]) {
      testWidgets('${c.name}: ${offline ? 'no connection' : 'server error'}',
          (tester) async {
        tester.view.physicalSize = const Size(1200, 2600);
        tester.view.devicePixelRatio = 1.0;
        addTearDown(tester.view.reset);
        for (final path in c.answers.keys) {
          api.onCall(
              'GET $path',
              (_) => offline
                  ? throw const SocketException('Connection refused')
                  : (500, {'message': 'Something went wrong'}));
        }

        await tester.pumpWidget(MaterialApp(home: c.screen()));
        await pumpFor(tester, const Duration(seconds: 1));
        expect(find.text(c.wrong), findsNothing);
        expect(find.textContaining('backend'), findsNothing);
        expect(find.text('Retry'), findsOneWidget);

        c.answers.forEach((path, body) => api.on('GET $path', body));
        await tester.tap(find.text('Retry'));
        await pumpFor(tester, const Duration(seconds: 1));
        expect(find.text('Retry'), findsNothing);
        expect(find.textContaining(c.content), findsWidgets);

        await tester.pumpWidget(const SizedBox());
        await pumpFor(tester, AppToast.displayDuration);
      });
    }
  }

  testWidgets('a public link of no order says so', (tester) async {
    await tester.pumpWidget(
        const MaterialApp(home: PublicTrackingScreen(trackingCode: 'FST-000')));
    await pumpFor(tester, const Duration(seconds: 1));
    expect(find.text('Order not found. Check your tracking link.'),
        findsOneWidget);
    expect(find.text('Retry'), findsNothing);
    await tester.pumpWidget(const SizedBox());
  });
}

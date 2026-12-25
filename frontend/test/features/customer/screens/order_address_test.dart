import 'package:faster_app/features/auth/bloc/auth_bloc.dart';
import 'package:faster_app/features/customer/models/cart_item.dart';
import 'package:faster_app/features/customer/screens/customer_cart_screen.dart';
import 'package:faster_app/features/customer/screens/customer_dashboard_screen.dart';
import 'package:faster_app/features/customer/screens/customer_ride_screen.dart';
import 'package:faster_app/features/customer/services/cart_service.dart';
import 'package:faster_app/shared/widgets/app_toast.dart';
import 'package:flutter/material.dart';
import 'package:flutter_bloc/flutter_bloc.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../../../helpers/fake_api.dart';

/// The address on the screen must be the place the driver is sent to.
void main() {
  late FakeApi api;
  setUpAll(() => api = FakeApi.install());

  const askForPlace = 'from the list or on the map';

  setUp(() {
    api.reset();
    mockSecureStorage();
    SharedPreferences.setMockInitialValues({});
    CartService.instance.clear();
    api.on('GET /api/places/autocomplete', {
      'predictions': [
        {'description': 'Byblos Castle', 'place_id': 'castle'},
      ]
    });
    api.on('GET /api/places/details', {
      'result': {
        'geometry': {
          'location': {'lat': 34.12, 'lng': 35.65}
        }
      }
    });
    api.on('POST /api/orders/quote', {
      'subtotal': 5.0,
      'totalPrice': 5.0,
      'deliveryFee': 2.0,
      'grandTotal': 7.0,
    });
    api.on('POST /api/orders/quote-ride', {
      'fares': {'MOTO': 4.0, 'CAR': 6.0, 'TOKTOK': 5.0}
    });
    api.on('POST /api/orders/quote-delivery-fee', {'deliveryFee': 2.0});
    api.on('GET /api/orders/customer', []);
    // Refused on purpose: the tests only look at what was sent.
    api.on('POST /api/orders', {'message': 'stop here'}, status: 422);
  });
  tearDown(AppToast.debugReset);

  // The vehicle cards of the ride screen overflow a little in tests.
  Future<void> settle(WidgetTester tester, [int ms = 700]) async {
    for (var t = 0; t < ms; t += 50) {
      await tester.pump(const Duration(milliseconds: 50));
      tester.takeException();
    }
  }

  Future<void> open(WidgetTester tester, Widget screen) async {
    tester.view.physicalSize = const Size(1200, 4000);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(MaterialApp(home: screen));
    await settle(tester);
  }

  Finder field(String label) => find.widgetWithText(TextField, label);

  Future<void> choose(WidgetTester tester, String label) async {
    await tester.enterText(field(label), 'Byblos');
    await settle(tester);
    // The suggestion, not the text of another field.
    await tester.tap(find
        .byWidgetPredicate((w) => w is Text && w.data == 'Byblos Castle')
        .last);
    await settle(tester);
  }

  Future<void> tapAndRead(WidgetTester tester, Finder button) async {
    await tester.ensureVisible(button);
    await tester.tap(button);
    await settle(tester);
  }

  Future<void> closeToast(WidgetTester tester) async {
    await tester.pump(AppToast.displayDuration);
    await settle(tester);
  }

  testWidgets('cart: an address typed over the chosen one is not sent',
      (tester) async {
    CartService.instance
        .addItem(CartItem(itemId: 1, name: 'Burger', price: 5.0), 42, 'Store');
    await open(tester, const Scaffold(body: CustomerCartScreen()));
    final order = find.byIcon(Icons.check_rounded);

    await choose(tester, 'Address');
    await tester.enterText(field('Address'), 'My sister, old port');
    await settle(tester);
    await tapAndRead(tester, order);
    expect(find.textContaining(askForPlace), findsOneWidget);
    expect(api.sent('POST /api/orders'), isEmpty);
    await closeToast(tester);

    await choose(tester, 'Address');
    await tester.enterText(field('Address'), 'Byblos Castle, 2nd floor');
    await settle(tester);
    await tapAndRead(tester, order);
    final body = api.sent('POST /api/orders').single.body as Map;
    expect(body['deliveryAddress'], 'Byblos Castle, 2nd floor');
    expect(body['deliveryLat'], 34.12);
    await closeToast(tester);
  });

  testWidgets('ride: both places must be chosen, not only typed',
      (tester) async {
    await open(tester, const CustomerRideScreen());
    final order = find.byIcon(Icons.directions_car_rounded);

    await choose(tester, 'Pickup Point');
    await choose(tester, 'Destination');
    await tester.enterText(field('Destination'), 'Tripoli old souk');
    await settle(tester);
    await tapAndRead(tester, order);
    expect(find.textContaining(askForPlace), findsOneWidget);
    expect(api.sent('POST /api/orders'), isEmpty);
    await closeToast(tester);

    await choose(tester, 'Destination');
    await tapAndRead(tester, order);
    final body = api.sent('POST /api/orders').single.body as Map;
    expect(body['deliveryAddress'], 'Byblos Castle');
    expect(body['pickupLat'], 34.12);
    expect(body['deliveryLat'], 34.12);
    await closeToast(tester);
  });

  testWidgets('parcel: both places must be chosen, not only typed',
      (tester) async {
    await open(
        tester,
        BlocProvider<AuthBloc>(
            create: (_) => AuthBloc(), child: const CustomerDashboardScreen()));
    await tester.tap(find.text('New Order'));
    await settle(tester);
    await tester.tap(find.text('Direct Delivery Order'));
    await settle(tester);

    await tester.enterText(field('Pickup'), 'My office');
    await choose(tester, 'Delivery Address');
    await tester.enterText(
        find.byWidgetPredicate(
            (w) => w is TextField && w.keyboardType == TextInputType.phone),
        '70123456');
    await tester.enterText(field('Item Value \$'), '20');
    await tapAndRead(tester, find.text('Place Order'));
    expect(find.textContaining(askForPlace), findsOneWidget);
    expect(api.sent('POST /api/orders'), isEmpty);
    await closeToast(tester);

    await choose(tester, 'Pickup');
    await tapAndRead(tester, find.text('Place Order'));
    final body = api.sent('POST /api/orders').single.body as Map;
    expect(body['pickupLat'], 34.12);
    expect(body['deliveryLat'], 34.12);
    await closeToast(tester);
  });

  testWidgets('a saved place keeps its point', (tester) async {
    await open(tester, const CustomerRideScreen());
    await tester.tap(find.byIcon(Icons.bookmark_add_outlined));
    await settle(tester);
    await tester.enterText(field('Name'), 'Castle');
    await tester.enterText(field('Address'), 'Byblos');
    await tester.tap(find.text('Save').last);
    await settle(tester);
    expect(find.textContaining(askForPlace), findsOneWidget);
    await closeToast(tester);

    await choose(tester, 'Address');
    await tester.tap(find.text('Save').last);
    await settle(tester);
    final saved =
        (await SharedPreferences.getInstance()).getString('saved_destinations');
    expect(saved, contains('"lat":34.12'));

    await tester.tap(find.text('Castle'));
    await settle(tester);
    expect(
        (api.sent('POST /api/orders/quote-ride').last.body
            as Map)['deliveryLat'],
        34.12);
  });
}

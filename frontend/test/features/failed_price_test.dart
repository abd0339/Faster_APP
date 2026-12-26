import 'package:faster_app/core/services/location_service.dart';
import 'package:faster_app/features/auth/bloc/auth_bloc.dart';
import 'package:faster_app/features/customer/models/cart_item.dart';
import 'package:faster_app/features/customer/screens/customer_cart_screen.dart';
import 'package:faster_app/features/customer/screens/customer_dashboard_screen.dart';
import 'package:faster_app/features/customer/screens/customer_ride_screen.dart';
import 'package:faster_app/features/customer/services/cart_service.dart';
import 'package:faster_app/shared/widgets/app_toast.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_bloc/flutter_bloc.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../helpers/fake_api.dart';

/// No price is better than the price of another address.
void main() {
  late FakeApi api;
  setUpAll(() => api = FakeApi.install());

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
    api.on('GET /api/orders/customer', []);
    // The phone refuses to say where it is.
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
            const MethodChannel('flutter.baseflow.com/geolocator'),
            (call) async => 1);
  });
  tearDown(AppToast.debugReset);

  Future<void> open(WidgetTester tester, Widget screen) async {
    tester.view.physicalSize = const Size(1200, 4000);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(MaterialApp(home: screen));
    await pumpFor(tester, const Duration(milliseconds: 700));
  }

  Future<void> choose(WidgetTester tester, String label) async {
    await tester.enterText(find.widgetWithText(TextField, label), 'Byblos');
    await pumpFor(tester, const Duration(milliseconds: 700));
    await tester.tap(find
        .byWidgetPredicate((w) => w is Text && w.data == 'Byblos Castle')
        .last);
    await pumpFor(tester, const Duration(milliseconds: 700));
  }

  testWidgets('cart: an old price does not stay after a failed quote',
      (tester) async {
    CartService.instance
        .addItem(CartItem(itemId: 1, name: 'Burger', price: 5.0), 42, 'Store');
    const price = {
      'subtotal': 5.0,
      'totalPrice': 5.0,
      'deliveryFee': 2.0,
      'grandTotal': 7.0,
    };
    api.on('POST /api/orders/quote', price);
    await open(tester, const Scaffold(body: CustomerCartScreen()));
    // Without an address the server names the lowest fee, not the real one.
    expect(find.textContaining('\$7.00'), findsNothing);
    expect(find.text('\$2.00'), findsNothing);
    expect(find.text('Choose an address'), findsOneWidget);
    await choose(tester, 'Address');
    expect(find.textContaining('\$7.00'), findsWidgets);

    const reason = 'The delivery address is too far from the store.';
    api.on('POST /api/orders/quote', {'message': reason}, status: 422);
    await choose(tester, 'Address');
    expect(find.textContaining('\$7.00'), findsNothing);
    expect(find.text('\$2.00'), findsNothing);
    expect(find.text(reason), findsOneWidget);

    api.on('POST /api/orders/quote', price);
    await tester.tap(find.text('Try again'));
    await pumpFor(tester, const Duration(milliseconds: 700));
    expect(find.textContaining('\$7.00'), findsWidgets);
    expect(find.text(reason), findsNothing);
    await pumpFor(tester, AppToast.displayDuration);
  });

  Future<void> openParcel(WidgetTester tester) async {
    await open(
        tester,
        BlocProvider<AuthBloc>(
            create: (_) => AuthBloc(), child: const CustomerDashboardScreen()));
    await tester.tap(find.text('New Order'));
    await pumpFor(tester, const Duration(milliseconds: 700));
    await tester.tap(find.text('Direct Delivery Order'));
    await pumpFor(tester, const Duration(milliseconds: 700));
  }

  testWidgets('parcel: an old fee does not stay after a failed quote',
      (tester) async {
    api.on('POST /api/orders/quote-delivery-fee', {'deliveryFee': 2.0});
    await openParcel(tester);
    expect(find.text('Set both locations'), findsOneWidget);
    await choose(tester, 'Pickup');
    await choose(tester, 'Delivery Address');
    expect(find.text('\$2.00'), findsOneWidget);

    api.on('POST /api/orders/quote-delivery-fee', null, status: 500);
    await choose(tester, 'Delivery Address');
    expect(find.text('\$2.00'), findsNothing);
    expect(find.text('Set both locations'), findsNothing);

    api.on('POST /api/orders/quote-delivery-fee', {'deliveryFee': 3.0});
    await tester.tap(find.text('No fee. Try again'));
    await pumpFor(tester, const Duration(milliseconds: 700));
    expect(find.text('\$3.00'), findsOneWidget);
  });

  testWidgets('parcel: too far is said before the order is sent',
      (tester) async {
    const reason = 'This address is too far away.';
    api.on('POST /api/orders/quote-delivery-fee', {'message': reason},
        status: 422);
    await openParcel(tester);
    await choose(tester, 'Pickup');
    await choose(tester, 'Delivery Address');
    expect(find.text(reason), findsOneWidget);
    expect(find.text('No fee. Try again'), findsNothing);
  });

  testWidgets('ride: the lowest fare is not shown as the fare', (tester) async {
    api.on('POST /api/orders/quote-ride', {
      'fares': {'MOTO': 2.5, 'CAR': 5.0, 'TOKTOK': 3.0}
    });
    await open(tester, const CustomerRideScreen());
    expect(find.text('\$2.50'), findsNothing);
    expect(find.text('from \$2.50'), findsWidgets);
    expect(find.text('Request Moto'), findsOneWidget);

    await choose(tester, 'Pickup Point');
    await choose(tester, 'Destination');
    expect(find.text('\$2.50'), findsWidgets);
    expect(find.text('from \$2.50'), findsNothing);
  });

  // The button turned for ever.
  for (final parcel in [false, true]) {
    testWidgets('${parcel ? 'parcel' : 'ride'}: "My GPS" without permission',
        (tester) async {
      api.on('POST /api/orders/quote-ride', {
        'fares': {'MOTO': 4.0, 'CAR': 6.0, 'TOKTOK': 5.0}
      });
      parcel
          ? await openParcel(tester)
          : await open(tester, const CustomerRideScreen());
      await tester.tap(find.text('My GPS'));
      await pumpFor(tester, const Duration(milliseconds: 700));
      expect(find.text(noLocationMessage), findsOneWidget);
      expect(find.byType(CircularProgressIndicator), findsNothing);
      await pumpFor(tester, AppToast.displayDuration);
    });
  }
}

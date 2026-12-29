import 'package:faster_app/core/services/driver_offers.dart';
import 'package:faster_app/features/admin/screens/admin_dashboard_screen.dart';
import 'package:faster_app/features/auth/bloc/auth_bloc.dart';
import 'package:faster_app/features/auth/screens/account_screen.dart';
import 'package:faster_app/features/auth/screens/forgot_password_screen.dart';
import 'package:faster_app/features/auth/screens/login_screen.dart';
import 'package:faster_app/features/auth/screens/otp_screen.dart';
import 'package:faster_app/features/auth/screens/register_screen.dart';
import 'package:faster_app/features/customer/models/cart_item.dart';
import 'package:faster_app/features/customer/models/store_cards.dart';
import 'package:faster_app/features/customer/screens/customer_cart_screen.dart';
import 'package:faster_app/features/customer/screens/customer_dashboard_screen.dart';
import 'package:faster_app/features/customer/screens/customer_order_tracking_screen.dart';
import 'package:faster_app/features/customer/screens/customer_ride_screen.dart';
import 'package:faster_app/features/customer/screens/customer_store_menu_screen.dart';
import 'package:faster_app/features/customer/screens/customer_stores_screen.dart';
import 'package:faster_app/features/customer/screens/public_tracking_screen.dart';
import 'package:faster_app/features/customer/screens/store_info_screen.dart';
import 'package:faster_app/features/customer/services/cart_service.dart';
import 'package:faster_app/features/driver/screens/driver_dashboard_screen.dart';
import 'package:faster_app/features/driver/screens/driver_profile_screen.dart';
import 'package:faster_app/features/driver/screens/driver_verification_screen.dart';
import 'package:faster_app/features/merchant/screens/merchant_categories_screen.dart';
import 'package:faster_app/features/merchant/screens/merchant_dashboard_screen.dart';
import 'package:faster_app/features/merchant/screens/merchant_items_screen.dart';
import 'package:faster_app/features/merchant/screens/merchant_offers_screen.dart';
import 'package:faster_app/features/merchant/screens/merchant_schedule_screen.dart';
import 'package:faster_app/shared/widgets/app_toast.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_bloc/flutter_bloc.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../helpers/fake_api.dart';
import '../helpers/small_phone.dart';
import '../helpers/store_answers.dart';

const _name = 'Abdulrahman Mohammad El-Khatib';
const _address = 'Hamra Main Street, next to the old pharmacy, Beirut';

final _store = storeJson(
    name: 'The Grand Bakery of Tripoli', offerLabel: 'UP TO 50% OFF');

Map<String, Object?> _order(int id, String status, {String? type}) => {
      'id': id,
      'trackingCode': 'FST-20261226-0000$id',
      'status': status,
      'orderType': type ?? 'LOGISTICS',
      'grandTotal': 1234.5,
      'totalPrice': 1200.0,
      'deliveryFee': 34.5,
      'commissionAmount': 6.9,
      'deliveryAddress': _address,
      'pickupAddress': _address,
      'deliveryLat': 33.89,
      'deliveryLng': 35.5,
      'pickupLat': 33.9,
      'pickupLng': 35.49,
      'driverPaysMerchant': 1200.0,
      'hasStore': type == null,
      'customerNotes': 'Please ring twice and wait at the gate',
      'offlineCustomerLandmark': 'Next to the old pharmacy',
      'offlineCustomerPhone': '96170123456',
      'disputeReason': 'The customer says one bag is missing',
      'priceFlagReason': 'The price is far above the usual price',
      'distanceFlagReason': 'The address is far from the shared location',
      'distanceFlagged': true,
      'createdAt': '2026-12-26T10:15:00',
      'customer': {'fullName': _name, 'phone': '96170123456'},
      'driver': {
        'id': 5,
        'fullName': _name,
        'phone': '96170123456',
        'vehicleType': 'MOTO',
        'vehiclePlate': 'B 123456',
      },
      'merchant': {'id': 7, 'fullName': 'The Grand Bakery of Tripoli'},
    };

void main() {
  late FakeApi api;

  setUpAll(() async {
    await loadRealLetters();
    api = FakeApi.install();
  });

  setUp(() {
    SharedPreferences.setMockInitialValues({});
    mockSecureStorage({
      'full_name': _name,
      'user_phone': '96170123456',
      'user_id': '5',
    });
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
            const MethodChannel('flutter.baseflow.com/geolocator'),
            (_) async => null);
    api.reset();
    final orders = [
      _order(1, 'PENDING'),
      _order(2, 'READY_FOR_PICKUP'),
      _order(3, 'DELIVERED'),
      _order(4, 'CANCELLED', type: 'MOBILITY'),
    ];
    final person = {
      'id': 5,
      'fullName': _name,
      'phone': '96170123456',
      'email': 'a.long.address.of.somebody@example.com',
      'isBlocked': false,
      'isActive': true,
      'isOnline': true,
      'debtAmount': 1234.56,
      'driverMode': 'BOTH',
      'verificationStatus': 'PENDING',
      'vehicleType': 'MOTO',
      'vehiclePlate': 'B 123456',
      'hasProfilePhoto': true,
      'hasNationalId': true,
      'hasLicenseFront': true,
      'hasLicenseBack': false,
      'createdAt': '2026-12-26T10:15:00',
    };
    final item = {
      'id': 5,
      'name': 'Bread with cheese, thyme and tomatoes',
      'description': 'Fresh from the oven, every morning',
      'price': 1234.5,
      'stockQuantity': 10,
      'prepTimeMinutes': 45,
      'isAvailable': true,
      'isSnoozed': false,
      'category': {'id': 1},
    };
    api
      ..on('GET /api/users/me', person)
      ..on('GET /api/orders/customer', orders)
      ..on('GET /api/orders/merchant', orders)
      ..on('GET /api/orders/driver', orders)
      ..on('GET /api/orders/1', orders.first)
      ..on('GET /api/driver/status', {
        'driverId': 5,
        'isOnline': false,
        'isBlocked': false,
        'mode': 'BOTH',
        'currentDebt': 1234.56,
        'verificationStatus': 'APPROVED',
      })
      ..on('GET /api/ledger/my/debt', {'currentDebt': 1234.56})
      ..on('GET /api/merchant/location', {
        'storeAddress': _address,
        'storeLatitude': 33.9,
        'storeLongitude': 35.5,
      })
      ..on('GET /api/merchant/categories', [
        {'id': 1, 'name': 'Bread, pies and pastries', 'icon': 'x'},
      ])
      ..on('GET /api/merchant/items', [item])
      ..on('GET /api/merchant/offers', [
        {
          'id': 1,
          'title': 'Two for the price of one on Sundays',
          'description': 'Only while there is stock',
          'offerType': 'PERCENTAGE',
          'discountPercent': 50,
          'usageCount': 1200,
          'usageLimit': 5000,
          'isActive': true,
          'startDate': '2026-12-01T00:00:00',
          'endDate': '2026-12-31T00:00:00',
          'appliedToItems': [],
          'appliedToCategories': [],
        },
      ])
      ..on('GET /api/merchant/schedule', [
        {
          'id': 1,
          'dayOfWeek': 'WEDNESDAY',
          'openTime': '09:00:00',
          'closeTime': '23:30:00',
          'isClosed': false,
        },
      ])
      ..on('GET /api/merchant/schedule/status', {'isOpen': true})
      ..on('GET /api/admin/stats', {
        'totalPlatformRevenue': 1234567.89,
        'todayRevenue': 12345.67,
        'totalUsers': 12345,
        'totalOrders': 123456,
        'totalMerchants': 1234,
        'totalDrivers': 1234,
        'todayOrders': 1234,
        'todayDeliveries': 1234,
        'disputedOrders': 12,
        'deliveredOrders': 123456,
        'blockedDrivers': 12,
        'activeDrivers': 1234,
      })
      ..on('GET /api/admin/exchange-rate', {'usdToLbpRate': 89500})
      ..on('GET /api/admin/drivers', [person])
      ..on('GET /api/admin/drivers/pending', [person])
      ..on('GET /api/admin/merchants', [person])
      ..on('GET /api/admin/orders', orders)
      ..on('GET /api/admin/orders/disputed', [_order(5, 'DISPUTED')])
      ..on('GET /api/admin/orders/price-flagged', [_order(6, 'PENDING')])
      ..on('GET /api/admin/orders/distance-flagged', [_order(7, 'PENDING')])
      ..on('GET /api/admin/ledger', [
        {
          'id': 1,
          'type': 'DEBIT',
          'category': 'MERCHANT_COMMISSION',
          'amount': 1234.56,
          'description': 'Daily commission 10% of the sales',
          'createdAt': '2026-12-26T10:15:00',
          'user': person,
        },
      ])
      ..on('GET /api/admin/feedback', [
        {
          'id': 1,
          'driverThumbsUp': false,
          'merchantStars': 1,
          'driverStars': 2,
          'negativeNote': 'The driver was late and the food was cold',
          'storeReview': 'The bread was cold and the box was open',
          'reviewHidden': false,
          'reviewReports': 2,
          'driverName': _name,
          'merchantName': 'The Grand Bakery of Tripoli',
          'resolved': false,
          'createdAt': '2026-12-26T10:15:00',
        },
      ])
      ..on('POST /api/orders/quote-ride', {
        'fares': {'MOTO': 12.5, 'CAR': 25.0, 'TOKTOK': 13.0},
      })
      ..on('POST /api/orders/quote-delivery-fee', {'deliveryFee': 12.5});
    api
      ..on(
          'GET /api/store/browse',
          browseJson(offers: [
            comboJson(store: _store),
            itemOfferJson(store: _store),
            comboJson(store: storeJson(isOpen: false)),
          ], stores: [
            _store,
            storeJson(id: 8, isOpen: false, rating: null),
          ]))
      ..on('GET /api/store/7/menu', menuJson)
      ..on('GET /api/store/7/details', detailsJson(store: _store))
      ..on('GET /api/store-reviews/store/7/allowed', {'canReview': true})
      ..on('GET /api/exchange-rate', {'usdToLbpRate': 89500})
      ..on('GET /api/merchant/store', {'coverUrl': null, 'description': null})
      ..on('GET /api/tracking/public/FST-20261226-00001', {
        'trackingCode': 'FST-20261226-00001',
        'status': 'PICKED_UP',
        'orderType': 'LOGISTICS',
        'deliveryArea': 'Beirut',
        'locationShared': false,
        'deliveryFee': 34.5,
        'grandTotal': 1234.5,
        'driverName': 'Abdulrahman',
        'driverVehicleType': 'MOTO',
        'driverVehiclePlate': 'B 123456',
      });
  });
  tearDown(() {
    AppToast.debugReset();
    DriverOffers.instance.pending.value = null;
  });

  Widget withLogin(Widget screen) =>
      BlocProvider(create: (_) => AuthBloc(), child: screen);

  final screens = <String, Widget Function()>{
    'login': () => withLogin(const LoginScreen()),
    'register': () => withLogin(const RegisterScreen()),
    'code': () =>
        withLogin(const OtpScreen(phone: '96170123456', fullName: _name)),
    'forgot password': () => withLogin(const ForgotPasswordScreen()),
    'account': () => withLogin(AccountScreen(onLogout: () {})),
    'customer home': () => withLogin(const CustomerDashboardScreen()),
    'ride': () => const CustomerRideScreen(),
    'stores': () => const Scaffold(body: CustomerStoresScreen()),
    'store information': () => StoreInfoScreen(
        store: StoreSummary.fromJson(_store),
        details: detailsJson(store: _store),
        onChanged: () {}),
    'menu': () =>
        const CustomerStoreMenuScreen(merchantId: 7, merchantName: _name),
    'cart': () => const CustomerCartScreen(),
    'my order': () => const CustomerOrderTrackingScreen(
        orderId: 1, trackingCode: 'FST-20261226-00001'),
    'public tracking': () =>
        const PublicTrackingScreen(trackingCode: 'FST-20261226-00001'),
    'driver home': () => withLogin(const DriverDashboardScreen()),
    'driver profile': () => withLogin(const DriverProfileScreen()),
    'driver papers': () => const DriverVerificationScreen(),
    'store home': () => withLogin(const MerchantDashboardScreen()),
    'categories': () => const MerchantCategoriesScreen(),
    'items': () => const MerchantItemsScreen(
        category: {'id': 1, 'name': 'Bread, pies and pastries'}),
    'offers': () => const MerchantOffersScreen(),
    'opening hours': () => const MerchantScheduleScreen(),
    'admin': () => withLogin(const AdminDashboardScreen()),
  };

  // Things to press on a screen, each opened on its own.
  const presses = <String, List<String>>{
    'customer home': ['New Order', 'Stores', 'Orders'],
    'driver home': ['Orders', 'Earnings'],
    'store home': ['New Order'],
    'stores': ['Lunch box', 'See all (3)'],
    'store information': ['Write a review', 'Open until 23:00'],
    'offers': ['Combination'],
    'admin': ['Drivers', 'Merchants', 'Orders', 'Ledger', 'Feedback'],
  };

  for (final MapEntry(key: name, value: build) in screens.entries) {
    for (final press in [null, ...?presses[name]]) {
      for (final size in [1.0, 2.0]) {
        testWidgets(
            '$name${press == null ? '' : ' > $press'} fits at ${size * 100}%',
            (tester) async {
          CartService.instance.clear();
          if (name == 'driver papers') {
            api.on('GET /api/driver/status',
                {'driverId': 5, 'verificationStatus': 'REJECTED'});
          }
          if (name == 'cart') {
            CartService.instance.addItem(
                CartItem(
                    itemId: 5,
                    name: 'Bread with cheese, thyme and tomatoes',
                    price: 1234.5),
                7,
                _name);
          }
          final tooBig = await whatDoesNotFit(tester, build(), textSize: size,
              steps: () async {
            if (press != null) {
              final button = find.text(press).last;
              await tester.ensureVisible(button);
              await tester.tap(button, warnIfMissed: false);
              await pumpFor(tester, const Duration(seconds: 1));
            }
            await scrollThrough(tester);
          });
          if (size == 1.0) {
            // Every button has a name for a screen reader.
            final handle = tester.ensureSemantics();
            await tester.pump();
            await expectLater(
                tester, meetsGuideline(labeledTapTargetGuideline));
            handle.dispose();
          }
          await tester.pumpWidget(const SizedBox());
          await tester.pump(AppToast.displayDuration);
          expect(tooBig, isEmpty);
        });
      }
    }
  }

  for (final size in [1.0, 2.0]) {
    testWidgets('a new driver\'s papers fit at ${size * 100}%', (tester) async {
      api.on('GET /api/driver/status', {'driverId': 5});
      final tooBig = await whatDoesNotFit(
          tester, const DriverVerificationScreen(), textSize: size,
          steps: () async {
        Future<void> press(String label) async {
          final button = find.text(label).last;
          await tester.ensureVisible(button);
          await tester.pump();
          await tester.tap(button);
          await pumpFor(tester, const Duration(seconds: 1));
          await scrollThrough(tester);
        }

        await press('Motorcycle');
        await press('Both');
        await press('Continue');
        expect(find.text('Vehicle Details'), findsOneWidget);
        await tester.enterText(find.byType(TextField).first, 'B 123456');
        await pumpFor(tester, const Duration(seconds: 1));
        await press('Continue');
      });
      expect(find.textContaining('National ID'), findsWidgets);
      expect(tooBig, isEmpty);
    });

    testWidgets(
        'an order for a customer without the app fits at '
        '${size * 100}%', (tester) async {
      final tooBig = await whatDoesNotFit(
          tester, withLogin(const MerchantDashboardScreen()), textSize: size,
          steps: () async {
        await tester.tap(find.text('New Order').last);
        await pumpFor(tester, const Duration(seconds: 1));
        await tester.tap(find.byType(Switch).first);
        await pumpFor(tester, const Duration(seconds: 1));
        await scrollThrough(tester);
      });
      expect(find.text('Offline Customer Mode'), findsOneWidget);
      expect(tooBig, isEmpty);
    });
  }
}

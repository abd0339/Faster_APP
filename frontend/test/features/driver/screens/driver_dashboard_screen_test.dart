import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'package:animate_do/animate_do.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:faster_app/core/constants/api_constants.dart';
import 'package:faster_app/core/services/driver_offers.dart';
import 'package:faster_app/core/services/websocket_service.dart';
import 'package:faster_app/features/driver/screens/driver_dashboard_screen.dart';
import 'package:faster_app/features/driver/widgets/driver_trip_view.dart';
import 'package:faster_app/shared/widgets/app_empty_state.dart';
import 'package:faster_app/shared/widgets/app_error_state.dart';
import 'package:faster_app/shared/widgets/app_skeleton_card.dart';
import 'package:faster_app/shared/widgets/app_toast.dart';

import '../../../helpers/fake_http.dart';

const _geolocatorChannel = MethodChannel('flutter.baseflow.com/geolocator');
const _secureStorageChannel =
    MethodChannel('plugins.it_nomads.com/flutter_secure_storage');

/// Routes requests by path so the dashboard's own order-list fetch
/// (`/api/orders/driver`) can be driven per-test. `/api/ledger/my/debt` and
/// `/api/driver/status` always succeed quietly with an empty object — they
/// aren't under test here and a failure would otherwise race with (and
/// sometimes swallow) the order-list assignment, since both are awaited
/// together via `Future.wait`. Every other endpoint (going online/offline,
/// location pings) fails immediately, matching this screen's pre-existing
/// "backend unreachable" test below.
class _OrdersRouting {
  Future<HttpClientRequest> Function(Uri url)? ordersResponder;
  bool canGoOnline = false;
  int locationUpdates = 0;
  int onlineRequests = 0;
  final List<String> accepted = [];
  // What GET driver status answers; '{}' leaves the screen without an id.
  String statusBody = '{}';

  Future<HttpClientRequest> route(Uri url) {
    if (url.path == ApiConstants.driverStatus) {
      return Future.value(
        FakeHttpClientRequest(FakeHttpClientResponse(statusBody)),
      );
    }
    if (url.path == ApiConstants.driverOrders) {
      if (ordersResponder != null) return ordersResponder!(url);
      return Future.value(
        FakeHttpClientRequest(FakeHttpClientResponse('[]')),
      );
    }
    if (url.path == ApiConstants.myDebt || url.path == ApiConstants.driverStatus) {
      return Future.value(
        FakeHttpClientRequest(FakeHttpClientResponse('{}')),
      );
    }
    if (url.path.endsWith('/accept')) {
      accepted.add(url.path);
      return Future.value(
        FakeHttpClientRequest(FakeHttpClientResponse('{}')),
      );
    }
    if (url.path.endsWith('/status')) {
      return Future.value(
        FakeHttpClientRequest(FakeHttpClientResponse('{}')),
      );
    }
    if (url.path == ApiConstants.driverOnline) onlineRequests++;
    if (canGoOnline && url.path == ApiConstants.driverOnline) {
      return Future.value(
        FakeHttpClientRequest(FakeHttpClientResponse('{}')),
      );
    }
    if (url.path == ApiConstants.driverLocation) {
      locationUpdates++;
      return Future.value(
        FakeHttpClientRequest(FakeHttpClientResponse('{}')),
      );
    }
    return Future.error(const SocketException('Connection refused'));
  }
}

final _singleOrderJson = jsonEncode([
  {
    'id': 1,
    'trackingCode': 'ORD001',
    'status': 'DELIVERED',
    'grandTotal': 12.5,
    'deliveryAddress': '123 Main St',
    'orderType': 'LOGISTICS',
  },
]);

Widget _buildApp({MediaQueryData? mediaQueryData}) {
  const app = MaterialApp(home: DriverDashboardScreen());
  if (mediaQueryData == null) return app;
  return MediaQuery(data: mediaQueryData, child: app);
}

void _mockGps({required bool available}) {
  TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(_geolocatorChannel, (call) async {
    switch (call.method) {
      case 'checkPermission':
      case 'requestPermission':
        return available ? 3 : 1; // always : deniedForever
      case 'getCurrentPosition':
        return {
          'latitude': 34.43,
          'longitude': 35.84,
          'timestamp': 0,
          'accuracy': 5.0,
        };
    }
    return null;
  });
}

void main() {
  final routing = _OrdersRouting();

  setUpAll(() {
    // Every unrouted API call fired by the screen must fail immediately
    // rather than hang on a real network timeout — nothing here needs the
    // backend up.
    // Installed once, globally: see RoutingHttpClient's doc comment for
    // why a per-test HttpOverrides.runZoned wrapper wouldn't work here.
    HttpOverrides.global = TestHttpOverrides(RoutingHttpClient(routing.route));
  });

  setUp(() {
    final messenger =
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    _mockGps(available: true);
    // No stored session token.
    messenger.setMockMethodCallHandler(
        _secureStorageChannel, (call) async => null);
  });

  tearDown(() {
    final messenger =
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(_geolocatorChannel, null);
    messenger.setMockMethodCallHandler(_secureStorageChannel, null);
    AppToast.debugReset();
    routing.ordersResponder = null;
    routing.canGoOnline = false;
    routing.locationUpdates = 0;
    routing.onlineRequests = 0;
    routing.accepted.clear();
    DriverOffers.instance.take();
  });

  testWidgets(
      'going online when the backend rejects it shows an AppToast error, '
      'not a SnackBar', (tester) async {
    tester.view.physicalSize = const Size(1200, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    routing.ordersResponder = (_) async =>
        FakeHttpClientRequest(FakeHttpClientResponse('[]'));

    await tester.pumpWidget(_buildApp());
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));

    // The empty "No rides yet" state renders the AppEmptyState icon.
    expect(find.byIcon(Icons.local_shipping_outlined), findsOneWidget);

    await tester.ensureVisible(find.textContaining('Go Online'));
    await tester.tap(find.textContaining('Go Online'));
    for (var i = 0; i < 30; i++) {
      await tester.pump(const Duration(milliseconds: 100));
    }

    expect(find.byIcon(Icons.cancel_rounded), findsOneWidget);
    expect(find.byType(SnackBar), findsNothing);

    await tester.pump(AppToast.displayDuration);
    await tester.pump();
  });

  testWidgets(
      'loading the recent-orders list shows skeleton placeholders, not a '
      'spinner or order content', (tester) async {
    tester.view.physicalSize = const Size(1200, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    // Never resolves on its own — keeps the order-list fetch permanently
    // in flight, so the screen stays in its loading state for the
    // assertions below.
    final pendingOrders = Completer<HttpClientRequest>();
    routing.ordersResponder = (_) => pendingOrders.future;

    await tester.pumpWidget(_buildApp());
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));

    expect(find.byType(AppSkeletonCard), findsNWidgets(4));
    // The one remaining CircularProgressIndicator is the "Commission Due"
    // gauge, which is unrelated to order loading and always rendered — the
    // bare spinner that used to stand in for the order list is gone.
    expect(find.byType(CircularProgressIndicator), findsOneWidget);
    expect(find.byType(AppEmptyState), findsNothing);

    // Resolve the still-pending request so its own Dio request timer is
    // cancelled before the test tears down the widget tree.
    pendingOrders.complete(
      FakeHttpClientRequest(FakeHttpClientResponse('[]')),
    );
    await tester.pump(const Duration(milliseconds: 100));
  });

  testWidgets('an empty order list shows AppEmptyState with "No rides yet"',
      (tester) async {
    tester.view.physicalSize = const Size(1200, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    routing.ordersResponder = (_) async =>
        FakeHttpClientRequest(FakeHttpClientResponse('[]'));

    await tester.pumpWidget(_buildApp());
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));

    expect(find.byType(AppEmptyState), findsOneWidget);
    expect(find.text('No rides yet'), findsOneWidget);
    expect(find.byType(AppSkeletonCard), findsNothing);
  });

  testWidgets(
      'reduced motion renders a non-empty recent-orders list without a '
      'FadeInUp ancestor', (tester) async {
    tester.view.physicalSize = const Size(1200, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    final orderJson = jsonEncode([
      {
        'id': 1,
        'trackingCode': 'ORD001',
        'status': 'DELIVERED',
        'grandTotal': 12.5,
        'deliveryAddress': '123 Main St',
        'orderType': 'LOGISTICS',
      },
      {
        'id': 2,
        'trackingCode': 'ORD002',
        'status': 'DELIVERED',
        'grandTotal': 8.0,
        'deliveryAddress': '456 Oak Ave',
        'orderType': 'LOGISTICS',
      },
    ]);
    routing.ordersResponder = (_) async =>
        FakeHttpClientRequest(FakeHttpClientResponse(orderJson));

    await tester.pumpWidget(
      _buildApp(
        mediaQueryData: const MediaQueryData(disableAnimations: true),
      ),
    );
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));

    expect(find.text('ORD001'), findsOneWidget);
    expect(
      find.ancestor(
        of: find.text('ORD001'),
        matching: find.byType(FadeInUp),
      ),
      findsNothing,
    );
    expect(find.byType(FadeInUp), findsNothing);
  });
  testWidgets(
      'a failed order-list load shows AppErrorState, and Retry reloads the '
      'list', (tester) async {
    tester.view.physicalSize = const Size(1200, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    routing.ordersResponder =
        (_) => Future.error(const SocketException('Connection refused'));

    await tester.pumpWidget(
      _buildApp(
        mediaQueryData: const MediaQueryData(disableAnimations: true),
      ),
    );
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));

    expect(find.byType(AppErrorState), findsOneWidget);
    expect(find.text("Couldn't load orders"), findsOneWidget);
    expect(find.byType(AppEmptyState), findsNothing);

    routing.ordersResponder = (_) async =>
        FakeHttpClientRequest(FakeHttpClientResponse(_singleOrderJson));
    await tester.tap(find.text('Retry'));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));

    expect(find.byType(AppErrorState), findsNothing);
    expect(find.text('ORD001'), findsOneWidget);
  });

  testWidgets(
      'refreshing an already-populated order list keeps the recent orders '
      'on screen instead of swapping them for skeletons', (tester) async {
    tester.view.physicalSize = const Size(1200, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    routing.ordersResponder = (_) async =>
        FakeHttpClientRequest(FakeHttpClientResponse(_singleOrderJson));

    await tester.pumpWidget(
      _buildApp(
        mediaQueryData: const MediaQueryData(disableAnimations: true),
      ),
    );
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));
    expect(find.text('ORD001'), findsOneWidget);

    // Start a refresh from the Orders tab and keep it in flight, then come
    // back to the recent-orders list on the Home tab.
    final pendingOrders = Completer<HttpClientRequest>();
    routing.ordersResponder = (_) => pendingOrders.future;
    await tester.tap(find.text('Orders'));
    await tester.pump();
    await tester.tap(find.byIcon(Icons.refresh_rounded));
    await tester.pump();
    await tester.tap(find.text('Home'));
    await tester.pump();

    expect(find.text('ORD001'), findsOneWidget);
    expect(find.byType(AppSkeletonCard), findsNothing);

    pendingOrders.complete(
      FakeHttpClientRequest(FakeHttpClientResponse(_singleOrderJson)),
    );
    await tester.pump(const Duration(milliseconds: 100));
  });

  testWidgets(
      'an online driver who is not moving keeps reporting their position',
      (tester) async {
    tester.view.physicalSize = const Size(1200, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    routing.canGoOnline = true;

    await tester.pumpWidget(_buildApp());
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));
    await tester.ensureVisible(find.textContaining('Go Online'));
    await tester.tap(find.textContaining('Go Online'));
    for (var i = 0; i < 10; i++) {
      await tester.pump(const Duration(milliseconds: 100));
    }
    expect(find.text('You are Online'), findsOneWidget);

    // No GPS event ever arrives. The server forgets a driver after 10
    // minutes of silence, so several updates must land in that time.
    for (var i = 0; i < 10; i++) {
      await tester.pump(const Duration(minutes: 1));
      await tester.pump(const Duration(milliseconds: 100));
    }
    expect(routing.locationUpdates, greaterThanOrEqualTo(4));

    final sent = routing.locationUpdates;
    await tester.pumpWidget(const SizedBox());
    await tester.pump(const Duration(minutes: 10));
    expect(routing.locationUpdates, sent);
  });

  testWidgets('a driver without GPS is asked for it instead of going online',
      (tester) async {
    tester.view.physicalSize = const Size(1200, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    routing.canGoOnline = true;
    _mockGps(available: false);

    await tester.pumpWidget(_buildApp());
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));
    await tester.ensureVisible(find.textContaining('Go Online'));
    await tester.tap(find.textContaining('Go Online'));
    for (var i = 0; i < 10; i++) {
      await tester.pump(const Duration(milliseconds: 100));
    }

    expect(find.text('Turn on location access to go online.'), findsOneWidget);
    expect(find.text('You are Offline'), findsOneWidget);
    expect(routing.onlineRequests, 0);

    await tester.pump(AppToast.displayDuration);
    await tester.pump();
  });

  group('a new order', () {
    Future<void> settle(WidgetTester tester) async {
      for (var i = 0; i < 5; i++) {
        await tester.pump(const Duration(milliseconds: 100));
      }
    }

    // Exactly what OrderService sends; push notifications carry only strings.
    final offer = <String, dynamic>{
      'type': 'new_order',
      'orderId': '42',
      'trackingCode': 'FST-TEST',
      'totalPrice': '20.00',
      'grandTotal': '21.56',
      'deliveryFee': '1.56',
      'pickupAddress': 'Hamra',
      'deliveryAddress': 'Downtown',
    };

    testWidgets('disappears when another driver takes it', (tester) async {
      tester.view.physicalSize = const Size(1200, 2600);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(tester.view.reset);
      // A known driver, so the screen listens to its live messages.
      routing.statusBody = '{"driverId": 3, "isOnline": true, "mode": "PACKAGE"}';
      addTearDown(() => routing.statusBody = '{}');

      await tester.pumpWidget(_buildApp());
      await settle(tester);
      DriverOffers.instance.pending.value = offer;
      await settle(tester);
      expect(find.text('Accept Order'), findsOneWidget);

      // Another order's news changes nothing.
      WebSocketService.instance.debugDeliver('/topic/driver/',
          {'type': 'ORDER_TAKEN', 'orderId': 7, 'message': 'Taken'});
      await settle(tester);
      expect(find.text('Accept Order'), findsOneWidget);

      WebSocketService.instance.debugDeliver('/topic/driver/', {
        'type': 'ORDER_TAKEN',
        'orderId': 42,
        'message': 'Another driver took this order.'
      });
      await settle(tester);
      expect(find.text('Accept Order'), findsNothing);
      expect(find.text('Another driver took this order.'), findsOneWidget);
      expect(routing.accepted, isEmpty);

      AppToast.debugReset();
      await tester.pump(AppToast.displayDuration);
    });

    testWidgets('waits behind the one on screen instead of replacing it',
        (tester) async {
      tester.view.physicalSize = const Size(1200, 2600);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(tester.view.reset);
      routing.statusBody = '{"driverId": 3, "isOnline": true, "mode": "PACKAGE"}';
      addTearDown(() => routing.statusBody = '{}');
      void arrives(int id, String pickup) =>
          WebSocketService.instance.debugDeliver('/topic/driver/',
              {...offer, 'type': 'NEW_ORDER', 'orderId': id, 'pickupAddress': pickup});

      await tester.pumpWidget(_buildApp());
      await settle(tester);
      arrives(1, 'Hamra');
      arrives(2, 'Verdun');
      arrives(3, 'Achrafieh');
      arrives(1, 'Hamra'); // the same order again
      await settle(tester);
      expect(find.text('Hamra'), findsOneWidget);
      expect(find.text('Verdun'), findsNothing);

      // One that is not on screen yet is taken: nothing to see.
      WebSocketService.instance.debugDeliver('/topic/driver/',
          {'type': 'ORDER_TAKEN', 'orderId': 2, 'message': 'Taken'});
      await settle(tester);
      expect(find.text('Hamra'), findsOneWidget);
      expect(find.text('Taken'), findsNothing);

      await tester.tap(find.text('Skip this order'));
      await settle(tester);
      expect(find.text('Achrafieh'), findsOneWidget);
      await tester.tap(find.text('Skip this order'));
      await settle(tester);
      expect(find.text('Accept Order'), findsNothing);
    });

    for (final appWasClosed in [true, false]) {
      testWidgets(
          'opened from a notification can be accepted and opens the map '
          '(${appWasClosed ? 'app was closed' : 'app was open'})',
          (tester) async {
        tester.view.physicalSize = const Size(1200, 2600);
        tester.view.devicePixelRatio = 1.0;
        addTearDown(tester.view.reset);

        // The server's list holds the order once it is accepted.
        routing.ordersResponder = (_) async =>
            FakeHttpClientRequest(FakeHttpClientResponse(jsonEncode([
              if (routing.accepted.isNotEmpty)
                {
                  'id': 42,
                  'trackingCode': 'ORD042',
                  'status': 'ACCEPTED',
                  'hasStore': true,
                  'grandTotal': 21.56,
                  'driverPaysMerchant': 18,
                  'pickupAddress': 'Bakery street',
                  'pickupLat': 33.8980,
                  'pickupLng': 35.5690,
                  'deliveryAddress': 'Sassine',
                  'deliveryLat': 33.8886,
                  'deliveryLng': 35.5230,
                },
            ])));
        if (appWasClosed) DriverOffers.instance.pending.value = offer;
        await tester.pumpWidget(_buildApp());
        await settle(tester);
        if (!appWasClosed) {
          DriverOffers.instance.pending.value = offer;
          await settle(tester);
        }

        expect(find.text('Hamra'), findsOneWidget);
        expect(find.text('\$21.56'), findsOneWidget);
        await tester.tap(find.text('Accept Order'));
        await settle(tester);
        expect(routing.accepted, ['/api/orders/42/accept']);

        expect(find.byType(DriverTripView), findsOneWidget);
        expect(find.text('Go to the store'), findsOneWidget);
        expect(find.text('Bakery street'), findsOneWidget);
        expect(find.text('Pay the store \$18.00'), findsOneWidget);
        expect(find.text('Navigate'), findsOneWidget);
        expect(find.text('Mission Control'), findsNothing);

        await tester.pump(AppToast.displayDuration);
        await tester.pump();
      });
    }
  });

  group('the next step', () {
    late String now;

    Future<void> show(WidgetTester tester, String status,
        {required bool hasStore}) async {
      now = status;
      tester.view.physicalSize = const Size(1200, 2600);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(tester.view.reset);
      routing.ordersResponder = (_) async =>
          FakeHttpClientRequest(FakeHttpClientResponse(jsonEncode([
            {
              'id': 1,
              'trackingCode': 'ORD001',
              'status': now,
              'hasStore': hasStore,
              'grandTotal': 12.5,
              'deliveryAddress': '123 Main St',
              'orderType': hasStore ? 'LOGISTICS' : 'MOBILITY',
            }
          ])));
      await tester.pumpWidget(_buildApp());
      for (var i = 0; i < 15; i++) {
        await tester.pump(const Duration(milliseconds: 100));
      }
    }

    testWidgets('waits for the store to start preparing', (tester) async {
      await show(tester, 'ACCEPTED', hasStore: true);
      expect(find.textContaining('has not started preparing'), findsOneWidget);
      expect(find.text('Picked Up'), findsNothing);
      expect(find.text('Merchant Preparing'), findsNothing);
    });

    testWidgets('is picking up once the store prepares', (tester) async {
      await show(tester, 'PREPARING', hasStore: true);
      expect(find.text('Picked Up'), findsOneWidget);
    });

    testWidgets('is picking up straight away on a ride', (tester) async {
      await show(tester, 'ACCEPTED', hasStore: false);
      expect(find.text('Picked Up'), findsOneWidget);
      expect(find.text('Prep'), findsNothing);
    });

    testWidgets('is on the map too, which follows the order to its end',
        (tester) async {
      await show(tester, 'PREPARING', hasStore: true);
      expect(find.byType(DriverTripView), findsNothing);
      await tester.tap(find.text('Open map'));
      await tester.pump(const Duration(milliseconds: 100));
      expect(find.text('Go to the store'), findsOneWidget);
      expect(find.text('The store is preparing this order.'), findsOneWidget);

      now = 'PICKED_UP';
      await tester.tap(find.text('Picked Up'));
      for (var i = 0; i < 5; i++) {
        await tester.pump(const Duration(milliseconds: 100));
      }
      expect(find.text('Go to the customer'), findsOneWidget);
      expect(find.text('Collect \$12.50'), findsOneWidget);
      expect(find.textContaining('no exact place'), findsOneWidget);
      expect(find.text('Navigate'), findsNothing);

      // The phone's back button closes the map, not the app.
      await tester.binding.handlePopRoute();
      await tester.pump();
      expect(find.byType(DriverTripView), findsNothing);
      expect(find.text('Mission Control'), findsOneWidget);
      await tester.tap(find.text('Open map'));
      await tester.pump();

      now = 'DELIVERED';
      await tester.tap(find.text('Mark Delivered'));
      for (var i = 0; i < 5; i++) {
        await tester.pump(const Duration(milliseconds: 100));
      }
      expect(find.byType(DriverTripView), findsNothing);
      expect(find.text('Mission Control'), findsOneWidget);
      expect(tester.takeException(), isNull);

      AppToast.debugReset();
      await tester.pump(AppToast.displayDuration);
    });

    testWidgets('is there when the driver comes back from Google Maps',
        (tester) async {
      await show(tester, 'ACCEPTED', hasStore: true);
      await tester.tap(find.text('Open map'));
      await tester.pump(const Duration(milliseconds: 100));
      expect(find.text('Picked Up'), findsNothing);

      now = 'READY_FOR_PICKUP'; // the phone did not hear it
      for (final state in const [
        AppLifecycleState.inactive,
        AppLifecycleState.hidden,
        AppLifecycleState.paused,
        AppLifecycleState.hidden,
        AppLifecycleState.inactive,
        AppLifecycleState.resumed,
      ]) {
        tester.binding.handleAppLifecycleStateChanged(state);
      }
      for (var i = 0; i < 5; i++) {
        await tester.pump(const Duration(milliseconds: 100));
      }
      expect(find.byType(DriverTripView), findsOneWidget);
      expect(
          find.text('The order is ready. You can collect it.'), findsOneWidget);
      expect(find.text('Picked Up'), findsOneWidget);
    });

    testWidgets('warns an offline driver that nobody sees them',
        (tester) async {
      await show(tester, 'PICKED_UP', hasStore: true);
      expect(find.text('Mark Delivered'), findsOneWidget);
      expect(find.textContaining('You are offline'), findsOneWidget);
    });
  });
}

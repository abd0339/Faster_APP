import 'package:faster_app/features/customer/screens/customer_order_tracking_screen.dart';
import 'package:faster_app/features/driver/screens/driver_dashboard_screen.dart';
import 'package:faster_app/features/driver/widgets/driver_trip_view.dart';
import 'package:faster_app/features/merchant/screens/merchant_dashboard_screen.dart';
import 'package:faster_app/shared/widgets/app_toast.dart';
import 'package:faster_app/shared/widgets/report_problem_button.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import '../helpers/fake_api.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const launcher = MethodChannel('plugins.flutter.io/url_launcher');
  final messenger =
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  late FakeApi api;
  late List<String> opened;
  setUpAll(() => api = FakeApi.install());

  setUp(() {
    api.reset();
    mockSecureStorage();
    opened = [];
    messenger.setMockMethodCallHandler(launcher, (call) async {
      if (call.method == 'launch') opened.add((call.arguments as Map)['url']);
      return true;
    });
  });
  tearDown(() {
    messenger.setMockMethodCallHandler(launcher, null);
    AppToast.debugReset();
  });

  Future<void> open(WidgetTester tester, Widget screen) async {
    tester.view.physicalSize = const Size(400, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(MaterialApp(home: screen));
    await pumpFor(tester, const Duration(seconds: 1));
  }

  Map<String, dynamic> order(String status, [Map<String, dynamic>? more]) => {
        'id': 42,
        'trackingCode': 'FST-TEST',
        'status': status,
        'grandTotal': 12.5,
        'deliveryFee': 1.5,
        'deliveryAddress': 'Hamra',
        ...?more,
      };

  group('the customer', () {
    Future<void> openOrder(WidgetTester tester, Map<String, dynamic> order) {
      api.on('GET /api/orders/42', order);
      return open(
          tester,
          const CustomerOrderTrackingScreen(
              orderId: 42, trackingCode: 'FST-TEST'));
    }

    final driver = {
      'driver': {'id': 3, 'fullName': 'Ali Hassan', 'phone': '+96170000003'}
    };

    testWidgets('can call the driver who is coming', (tester) async {
      await openOrder(tester, order('PICKED_UP', driver));
      await tester.tap(find.byTooltip('Call your driver'));
      await pumpFor(tester, const Duration(milliseconds: 500));
      expect(opened, isEmpty);
      await tester.tap(find.text('Phone call'));
      await pumpFor(tester, const Duration(milliseconds: 500));
      expect(opened, ['tel:+96170000003']);

      await tester.tap(find.byTooltip('Call your driver'));
      await pumpFor(tester, const Duration(milliseconds: 500));
      await tester.tap(find.text('WhatsApp'));
      await pumpFor(tester, const Duration(milliseconds: 500));
      expect(opened.last, 'https://wa.me/96170000003');
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('but not after the delivery', (tester) async {
      await openOrder(tester, order('DELIVERED', driver));
      expect(find.byTooltip('Call your driver'), findsNothing);
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('can report a problem, and is told what is missing',
        (tester) async {
      await openOrder(tester, order('PICKED_UP', driver));
      api.on('PATCH /api/orders/42/status', {'message': 'No connection'},
          status: 500);
      await tester.tap(find.text('Report a problem'));
      await pumpFor(tester, const Duration(milliseconds: 500));
      await tester.tap(find.text('Send'));
      await tester.pump();
      expect(find.text('Please tell us what went wrong.'), findsOneWidget);
      expect(api.sent('PATCH /api/orders/42/status'), isEmpty);

      await tester.enterText(find.byType(TextFormField), ' The box is empty ');
      await tester.tap(find.text('Send'));
      await pumpFor(tester, const Duration(milliseconds: 500));
      expect(find.text(' The box is empty '), findsOneWidget);

      api.on('PATCH /api/orders/42/status', order('DISPUTED'));
      api.on('GET /api/orders/42', order('DISPUTED', driver));
      await tester.tap(find.text('Send'));
      await pumpFor(tester, const Duration(seconds: 1));
      expect(api.sent('PATCH /api/orders/42/status').last.body,
          {'status': 'DISPUTED', 'disputeReason': 'The box is empty'});
      expect(find.text('Under Review'), findsOneWidget);
      expect(find.text('Report a problem'), findsNothing);
      await tester.pump(AppToast.displayDuration);
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('of an order without a driver cancels it instead',
        (tester) async {
      await openOrder(tester, order('PENDING'));
      expect(find.text('Report a problem'), findsNothing);
      await tester.pumpWidget(const SizedBox());
    });
  });

  test('a problem can be reported for three days after the delivery', () {
    String ago(int hours) => DateTime.now()
        .toUtc()
        .subtract(Duration(hours: hours))
        .toIso8601String();
    expect(
        canReportProblem(order('DELIVERED', {'deliveredAt': ago(71)})), isTrue);
    expect(canReportProblem(order('DELIVERED', {'deliveredAt': ago(73)})),
        isFalse);
    expect(canReportProblem(order('CANCELLED')), isFalse);
    expect(canReportProblem(order('DISPUTED')), isFalse);
  });

  test('the driver calls whoever is at the next stop', () {
    const people = {
      'customerName': 'Rana',
      'customerPhone': '+96170000001',
      'offlineCustomerPhone': '+96170000002',
    };
    expect(orderContact(order('ACCEPTED', people)),
        (name: 'Rana', phone: '+96170000001'));
    expect(orderContact(order('PICKED_UP', people)),
        (name: 'the recipient', phone: '+96170000002'));
    expect(
        orderContact(order('ACCEPTED', {...people, 'hasStore': true}))!.phone,
        '+96170000002');
    expect(orderContact(order('PICKED_UP')), isNull);
  });

  testWidgets('the driver can call and report a problem at the door',
      (tester) async {
    api.on('GET /api/driver/status',
        {'driverId': 3, 'isOnline': false, 'mode': 'PACKAGE'});
    api.on('GET /api/ledger/my/debt', <String, dynamic>{});
    api.on('GET /api/orders/driver', [
      order('PICKED_UP',
          {'customerName': 'Rana', 'customerPhone': '+96170000001'})
    ]);
    await open(tester, const DriverDashboardScreen());
    expect(find.text('Report a problem'), findsOneWidget);
    Future<void> call(Finder button) async {
      await tester.tap(button);
      await pumpFor(tester, const Duration(milliseconds: 500));
      await tester.tap(find.text('Phone call'));
      await pumpFor(tester, const Duration(milliseconds: 500));
    }

    await call(find.byTooltip('Call Rana'));
    expect(opened, ['tel:+96170000001']);

    await tester.tap(find.text('Open map'));
    await pumpFor(tester, const Duration(seconds: 1));
    await call(find.byTooltip('Call Rana').last);
    expect(opened, hasLength(2));
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('the store can report a problem once the driver has it',
      (tester) async {
    api.on('GET /api/users/me', {'id': 5});
    api.on('GET /api/orders/merchant', [
      order('PICKED_UP', {'hasStore': true}),
      {
        ...order('ACCEPTED', {'hasStore': true}),
        'id': 43
      },
    ]);
    await open(tester, const MerchantDashboardScreen());
    await tester.tap(find.text('Orders').last);
    await pumpFor(tester, const Duration(seconds: 1));
    expect(find.text('Report a problem'), findsWidgets);
    expect(find.text("Can't make it"), findsWidgets);
    await tester.pumpWidget(const SizedBox());
  });
}

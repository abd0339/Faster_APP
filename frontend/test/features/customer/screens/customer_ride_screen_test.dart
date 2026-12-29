import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:faster_app/core/constants/api_constants.dart';
import 'package:faster_app/features/customer/screens/customer_ride_screen.dart';
import 'package:faster_app/shared/widgets/app_toast.dart';

import '../../../helpers/fake_http.dart';

const _secureStorageChannel =
    MethodChannel('plugins.it_nomads.com/flutter_secure_storage');

FakeHttpClientRequest _fares(double moto, double car, double toktok) =>
    FakeHttpClientRequest(FakeHttpClientResponse(jsonEncode({
      'fares': {'MOTO': moto, 'CAR': car, 'TOKTOK': toktok},
    })));

void main() {
  late Future<HttpClientRequest> Function() quote;
  var ordersPlaced = 0;

  setUpAll(() {
    SharedPreferences.setMockInitialValues({
      'saved_destinations': jsonEncode([
        {
          'id': '1',
          'name': 'Home',
          'address': 'Hamra',
          'icon': 'H',
          'lat': 33.9,
          'lng': 35.5
        },
      ]),
    });
    HttpOverrides.global = TestHttpOverrides(RoutingHttpClient((url) {
      if (url.path == ApiConstants.quoteRide) return quote();
      if (url.path == ApiConstants.orders) ordersPlaced++;
      if (url.path == ApiConstants.placesAutocomplete) {
        return Future.value(FakeHttpClientRequest(FakeHttpClientResponse(
            '{"predictions":[{"description":"Downtown","place_id":"1"}]}')));
      }
      if (url.path == ApiConstants.placesDetails) {
        return Future.value(FakeHttpClientRequest(FakeHttpClientResponse(
            '{"result":{"geometry":{"location":{"lat":33.89,"lng":35.5}}}}')));
      }
      return Future.error(const SocketException('Connection refused'));
    }));
  });

  setUp(() {
    ordersPlaced = 0;
    quote = () async => _fares(2.5, 5, 3);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_secureStorageChannel, (call) async => null);
  });

  Future<void> settle(WidgetTester tester) async {
    for (var i = 0; i < 5; i++) {
      await tester.pump(const Duration(milliseconds: 100));
    }
  }

  Future<void> open(WidgetTester tester) async {
    tester.view.physicalSize = const Size(1200, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(const MaterialApp(home: CustomerRideScreen()));
    await settle(tester);
  }

  Future<void> chooseTrip(WidgetTester tester) async {
    await tester.enterText(find.byType(TextField).first, 'Down');
    await settle(tester);
    await tester.tap(find.text('Downtown'));
    await settle(tester);
    await tester.tap(find.text('Home'));
    await settle(tester);
  }

  tearDown(AppToast.debugReset);

  testWidgets(
      'requesting a ride with no pickup location shows an AppToast error, '
      'not a SnackBar', (tester) async {
    // Tall, wide surface so the whole scrollable form is laid out
    // within the hit-testable area.
    tester.view.physicalSize = const Size(1200, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    await tester.pumpWidget(
      const MaterialApp(home: CustomerRideScreen()),
    );
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));

    await tester.ensureVisible(find.byIcon(Icons.two_wheeler_rounded).last);
    await tester.tap(find.byIcon(Icons.two_wheeler_rounded).last);
    await tester.pump();

    expect(find.text('Set pickup location'), findsOneWidget);
    expect(find.byIcon(Icons.cancel_rounded), findsOneWidget);
    expect(find.byType(SnackBar), findsNothing);

    await tester.pump(AppToast.displayDuration);
    await tester.pump();
  });

  testWidgets('shows the fare the server quotes for the chosen vehicle',
      (tester) async {
    quote = () async => _fares(10.5, 11, 10.75);
    await open(tester);
    await chooseTrip(tester);
    expect(find.textContaining('Request Moto — \$10.50'), findsOneWidget);

    await tester.tap(find.text('Car'));
    await settle(tester);
    expect(find.textContaining('Request Car — \$11.00'), findsOneWidget);
  });

  testWidgets('drops the old fare while a new destination is being priced',
      (tester) async {
    await open(tester);
    await chooseTrip(tester);
    expect(find.textContaining('Request Moto — \$2.50'), findsOneWidget);

    final pending = Completer<HttpClientRequest>();
    quote = () => pending.future;
    await tester.tap(find.text('Home'));
    await settle(tester);
    expect(find.textContaining('\$2.50'), findsNothing);

    pending.complete(_fares(8.1, 8.1, 8.1));
    await settle(tester);
    expect(find.textContaining('Request Moto — \$8.10'), findsOneWidget);
  });

  testWidgets('does not request a ride without a fare', (tester) async {
    quote = () => Future.error(const SocketException('Connection refused'));
    await open(tester);
    await chooseTrip(tester);

    await tester.tap(find.byIcon(Icons.two_wheeler_rounded).last);
    await settle(tester);
    expect(find.textContaining('Calculating your fare'), findsOneWidget);
    expect(ordersPlaced, 0);

    await tester.pump(AppToast.displayDuration);
    await settle(tester);
  });

  // The screen said "Calculating your fare" again and again.
  testWidgets('says why the server gives no fare', (tester) async {
    const reason = 'The longest ride is 50 km. Please choose a closer '
        'destination.';
    quote = () async => FakeHttpClientRequest(FakeHttpClientResponse(
        jsonEncode({'message': reason}),
        statusCode: 422));
    await open(tester);
    expect(find.text(reason), findsOneWidget);

    quote = () async => _fares(2.5, 5, 3);
    await tester.tap(find.text('Home'));
    await settle(tester);
    expect(find.text(reason), findsNothing);
  });
}

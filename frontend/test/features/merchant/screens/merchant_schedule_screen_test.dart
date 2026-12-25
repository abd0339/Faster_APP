import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:faster_app/features/merchant/screens/merchant_schedule_screen.dart';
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

  testWidgets('a failed schedule load shows an AppToast error, not a SnackBar',
      (tester) async {
    tester.view.physicalSize = const Size(1200, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    await tester.pumpWidget(
      const MaterialApp(home: MerchantScheduleScreen()),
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

  Future<void> open(WidgetTester tester) async {
    tester.view.physicalSize = const Size(1200, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(const MaterialApp(home: MerchantScheduleScreen()));
    await pumpFor(tester, const Duration(seconds: 1));
  }

  // It used to show 9:00-22:00 for every day here, and Save wrote those hours
  // over the store's real ones.
  testWidgets('a failed load offers a retry and nothing to save',
      (tester) async {
    api.on('GET /api/merchant/schedule', [
      {
        'id': 1,
        'dayOfWeek': 'MONDAY',
        'isClosed': false,
        'openTime': '18:00',
        'closeTime': '23:30'
      }
    ]);
    api.on('GET /api/merchant/schedule/status', {'isOpen': false});
    api.on('GET /api/merchant/location', {'message': 'x'}, status: 500);

    await open(tester);

    expect(find.text('Save Schedule'), findsNothing);
    expect(find.textContaining('9:00 AM'), findsNothing);

    api.on('GET /api/merchant/location',
        {'storeLatitude': null, 'storeLongitude': null, 'storeAddress': ''});
    await tester.tap(find.text('Retry'));
    await pumpFor(tester, const Duration(seconds: 1));

    expect(find.text('Save Schedule'), findsOneWidget);
    expect(find.text('6:00 PM'), findsOneWidget);
    await pumpFor(tester, AppToast.displayDuration);
  });
}

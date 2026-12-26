import 'package:faster_app/features/driver/screens/driver_dashboard_screen.dart';
import 'package:faster_app/features/driver/screens/driver_verification_screen.dart';
import 'package:faster_app/shared/widgets/app_error_state.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../../../helpers/fake_api.dart';

void main() {
  late FakeApi api;
  setUpAll(() => api = FakeApi.install());
  setUp(() {
    api.reset();
    mockSecureStorage();
    api.on('GET /api/orders/driver', []);
    api.on('GET /api/ledger/my/debt', <String, dynamic>{});
  });

  // One failed call showed an approved driver the registration form.
  testWidgets('a failed status offers Retry, not the form', (tester) async {
    tester.view.physicalSize = const Size(1200, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    api.on('GET /api/driver/status', {'message': 'x'}, status: 500);
    await tester
        .pumpWidget(const MaterialApp(home: DriverVerificationScreen()));
    await pumpFor(tester, const Duration(milliseconds: 500));

    expect(find.byType(AppErrorState), findsOneWidget);
    expect(find.text('Continue'), findsNothing);

    api.on('GET /api/driver/status',
        {'driverId': 3, 'verificationStatus': 'APPROVED'});
    await tester.tap(find.text('Retry'));
    await pumpFor(tester, const Duration(milliseconds: 500));
    expect(find.byType(DriverDashboardScreen), findsOneWidget);
  });

  testWidgets('a refused driver sees why', (tester) async {
    tester.view.physicalSize = const Size(1200, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    api.on('GET /api/driver/status', {
      'driverId': 3,
      'verificationStatus': 'REJECTED',
      'rejectionReason': 'Photo too dark',
    });
    await tester
        .pumpWidget(const MaterialApp(home: DriverVerificationScreen()));
    await pumpFor(tester, const Duration(milliseconds: 500));
    expect(find.textContaining('Reason: Photo too dark'), findsOneWidget);
  });
}

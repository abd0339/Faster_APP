import 'package:faster_app/features/admin/screens/admin_dashboard_screen.dart';
import 'package:faster_app/shared/widgets/app_toast.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../../../helpers/fake_api.dart';

// One wrong tap blocked a store, approved a driver or closed a dispute.
void main() {
  late FakeApi api;
  setUpAll(() => api = FakeApi.install());

  setUp(() {
    api.reset();
    mockSecureStorage();
    api.on('GET /api/admin/stats', <String, dynamic>{});
    for (final list in const [
      '/api/admin/drivers',
      '/api/admin/drivers/pending',
      '/api/admin/drivers/blocked',
      '/api/admin/merchants',
      '/api/admin/orders',
      '/api/admin/orders/active',
      '/api/admin/orders/disputed',
      '/api/admin/orders/price-flagged',
      '/api/admin/orders/distance-flagged',
      '/api/admin/ledger',
      '/api/admin/feedback',
      '/api/admin/feedback/unresolved',
    ]) {
      api.on('GET $list', <dynamic>[]);
    }
  });
  tearDown(AppToast.debugReset);

  Future<void> openTab(WidgetTester tester, String tab) async {
    tester.view.physicalSize = const Size(900, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(const MaterialApp(home: AdminDashboardScreen()));
    await pumpFor(tester, const Duration(seconds: 1));
    AppToast.debugReset();
    await tester.tap(
        find.descendant(of: find.byType(TabBar), matching: find.text(tab)));
    await pumpFor(tester, const Duration(seconds: 1));
  }

  // Lets a toast end before the test does.
  Future<void> close(WidgetTester tester) async {
    await tester.pump(AppToast.displayDuration);
    await tester.pumpWidget(const SizedBox());
  }

  Future<void> tap(WidgetTester tester, String text) async {
    await tester.tap(find.text(text).last);
    await pumpFor(tester, const Duration(milliseconds: 500));
  }

  Map<String, dynamic> driver(String verification) => {
        'id': 7,
        'fullName': 'Ali',
        'phone': '+96170000007',
        'role': 'DRIVER',
        'isBlocked': false,
        'isOnline': false,
        'verificationStatus': verification,
        'debtAmount': 12.0,
        'hasNationalId': true,
      };

  testWidgets('blocking asks first', (tester) async {
    api.on('GET /api/admin/drivers', [driver('APPROVED')]);
    api.on('PATCH /api/admin/users/7/block', <String, dynamic>{});
    await openTab(tester, 'Drivers');

    await tap(tester, 'Block');
    expect(find.text('Block Ali?'), findsOneWidget);
    await tap(tester, 'Cancel');
    expect(api.sent('PATCH /api/admin/users/7/block'), isEmpty);

    await tap(tester, 'Block');
    await tester.enterText(find.byType(TextField).last, 'Three false orders');
    await tap(tester, 'Block');
    expect(api.sent('PATCH /api/admin/users/7/block').single.body,
        {'reason': 'Three false orders'});
    await close(tester);
  });

  testWidgets('the admin sees why somebody is blocked', (tester) async {
    api.on('GET /api/admin/drivers', [
      {
        ...driver('APPROVED'),
        'isBlocked': true,
        'blockReason': 'Three false orders',
      }
    ]);
    await openTab(tester, 'Drivers');
    expect(find.text('Reason: Three false orders'), findsOneWidget);
    await close(tester);
  });

  testWidgets('approving asks first', (tester) async {
    api.on('GET /api/admin/drivers', [driver('SUBMITTED')]);
    api.on('GET /api/admin/drivers/pending', [driver('SUBMITTED')]);
    api.on('PATCH /api/admin/drivers/7/approve', <String, dynamic>{});
    await openTab(tester, 'Drivers');

    await tap(tester, 'Approve');
    expect(api.sent('PATCH /api/admin/drivers/7/approve'), isEmpty);
    await tap(tester, 'Approve');
    expect(api.sent('PATCH /api/admin/drivers/7/approve'), hasLength(1));
    await close(tester);
  });

  // Web addresses end up in logs.
  testWidgets('the reason of a refusal is sent in the body', (tester) async {
    api.on('GET /api/admin/drivers', [driver('SUBMITTED')]);
    api.on('GET /api/admin/drivers/pending', [driver('SUBMITTED')]);
    api.on('PATCH /api/admin/drivers/7/reject', <String, dynamic>{});
    await openTab(tester, 'Drivers');

    await tap(tester, 'Reject');
    await tester.enterText(find.byType(TextField).last, 'Too dark');
    await tap(tester, 'Reject');
    final sent = api.sent('PATCH /api/admin/drivers/7/reject').single;
    expect(sent.body, {'reason': 'Too dark'});
    expect(sent.uri.query, isEmpty);
    await close(tester);
  });

  // Together with our own words it has to fit into two SMS.
  testWidgets('the reason of a refusal cannot be too long', (tester) async {
    api.on('GET /api/admin/drivers', [driver('SUBMITTED')]);
    api.on('GET /api/admin/drivers/pending', [driver('SUBMITTED')]);
    api.on('PATCH /api/admin/drivers/7/reject', <String, dynamic>{});
    await openTab(tester, 'Drivers');

    await tap(tester, 'Reject');
    await tester.enterText(find.byType(TextField).last, 'a' * 300);
    await tap(tester, 'Reject');
    final sent = api.sent('PATCH /api/admin/drivers/7/reject').single;
    expect(sent.body, {'reason': 'a' * 170});
    await close(tester);
  });

  testWidgets('the documents can be opened after the approval', (tester) async {
    api.on('GET /api/admin/drivers', [driver('APPROVED')]);
    await openTab(tester, 'Drivers');
    bool loaded() => api.calls.any((c) => c.uri.path.contains('/documents/'));
    expect(loaded(), isFalse);
    await tap(tester, 'Documents');
    expect(loaded(), isTrue);
    await close(tester);
  });

  // The app never sent a decision, so the server refused every time.
  testWidgets('a dispute ends as delivered or as cancelled', (tester) async {
    final order = {
      'id': 42,
      'trackingCode': 'FST-TEST',
      'status': 'DISPUTED',
      'disputeReason': 'The box was empty',
      'grandTotal': 12.5,
    };
    api.on('GET /api/admin/orders/disputed', [order]);
    api.on('PATCH /api/admin/orders/42/resolve', <String, dynamic>{});
    await openTab(tester, 'Orders');

    await tap(tester, 'Resolve Dispute');
    expect(find.text('Reported: The box was empty'), findsOneWidget);
    await tap(tester, 'Close');
    expect(api.sent('PATCH /api/admin/orders/42/resolve'), isEmpty);

    await tap(tester, 'Resolve Dispute');
    await tap(tester, 'Cancel order');
    await tap(tester, 'Resolve Dispute');
    await tap(tester, 'Delivered');
    expect(
        api
            .sent('PATCH /api/admin/orders/42/resolve')
            .map((c) => c.uri.queryParameters['resolution']),
        ['CANCELLED', 'DELIVERED']);
    await close(tester);
  });

  testWidgets('a decided dispute has no button any more', (tester) async {
    api.on('GET /api/admin/orders', [
      {
        'id': 42,
        'trackingCode': 'FST-TEST',
        'status': 'DELIVERED',
        'disputeReason': 'The box was empty',
        'grandTotal': 12.5,
      }
    ]);
    await openTab(tester, 'Orders');
    expect(find.text('The box was empty'), findsWidgets);
    expect(find.text('Resolve Dispute'), findsNothing);
    await close(tester);
  });

  Finder field(String label) => find.widgetWithText(TextFormField, label);

  testWidgets('a part payment does not say that all is paid', (tester) async {
    api.on('GET /api/admin/drivers', [driver('APPROVED')]);
    api.on('PATCH /api/admin/drivers/7/settle', {'remainingDebt': 7.0});
    await openTab(tester, 'Drivers');
    await tap(tester, 'Settle Debt');
    await tester.enterText(field('Paid (\$)'), '5');
    await tester.enterText(field('Payment Reference'), 'OMT-1');
    await tap(tester, 'Confirm');
    await pumpFor(tester, const Duration(milliseconds: 500));
    expect(find.textContaining(r'Still owed: $7.00'), findsOneWidget);
    await close(tester);
  });

  testWidgets('a reported review comes first and can be hidden or kept',
      (tester) async {
    Map<String, dynamic> review(int id, int reports, {bool hidden = false}) => {
          'id': id,
          'merchantName': 'Bakery',
          'merchantStars': 1,
          'storeReview': 'Review $id',
          'reviewHidden': hidden,
          'reviewReports': reports,
          'createdAt': '2026-12-2${id}T10:00:00',
        };
    api.on('GET /api/admin/feedback',
        [review(1, 1), review(2, 0), review(3, 3, hidden: true)]);
    api.on('PATCH /api/admin/feedback/1/review', <String, dynamic>{});
    api.on('PATCH /api/admin/feedback/3/review', <String, dynamic>{});
    await openTab(tester, 'Feedback');

    double top(int id) => tester.getTopLeft(find.text('"Review $id"')).dy;
    expect(top(1), lessThan(top(2)));
    expect(find.text('Hidden review · reported 3 times'), findsOneWidget);
    expect(find.text('Keep review'), findsOneWidget);

    await tester.tap(find.text('Hide review').first);
    await pumpFor(tester, const Duration(milliseconds: 500));
    await tap(tester, 'Show review');
    expect(
        api
            .sent('PATCH /api/admin/feedback/1/review')
            .single
            .uri
            .queryParameters,
        {'hidden': 'true'});
    expect(
        api
            .sent('PATCH /api/admin/feedback/3/review')
            .single
            .uri
            .queryParameters,
        {'hidden': 'false'});
    await close(tester);
    await tester.pump(AppToast.displayDuration);
  });
}

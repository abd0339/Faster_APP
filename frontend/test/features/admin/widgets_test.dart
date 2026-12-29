import 'dart:async';

import 'package:faster_app/core/services/exchange_rate_service.dart';
import 'package:faster_app/features/admin/widgets/ledger_view.dart';
import 'package:faster_app/features/admin/widgets/order_chat_sheet.dart';
import 'package:faster_app/features/admin/widgets/settle_dialog.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../../helpers/fake_api.dart';

void main() {
  late FakeApi api;
  setUpAll(() => api = FakeApi.install());
  setUp(() {
    ExchangeRateService.instance.debugReset();
    api.reset();
    mockSecureStorage();
    api.on('GET /api/exchange-rate', {'usdToLbpRate': 90000});
  });

  Future<void> settle(WidgetTester tester) =>
      pumpFor(tester, const Duration(milliseconds: 500));

  Future<void> show(WidgetTester tester, Widget body) async {
    tester.view.physicalSize = const Size(420, 1400);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(MaterialApp(home: Scaffold(body: body)));
    await settle(tester);
  }

  Widget button(void Function(BuildContext) onPressed) => Builder(
      builder: (context) => TextButton(
          onPressed: () => onPressed(context), child: const Text('Open')));

  group('the ledger', () {
    Map<String, dynamic> entry(int id, String category,
            {String role = 'DRIVER', Duration ago = Duration.zero}) =>
        {
          'id': id,
          'type': category.endsWith('SETTLEMENT') ? 'CREDIT' : 'DEBIT',
          'category': category,
          'amount': 2.5,
          'balanceAfter': 10.0,
          'userId': id,
          'userName': 'Person $id',
          'userRole': role,
          'paymentReference':
              category.endsWith('SETTLEMENT') ? 'OMT-$id' : null,
          'processedBy': category.endsWith('SETTLEMENT') ? 1 : null,
          'order': category == 'DRIVER_COMMISSION'
              ? {'id': 9, 'trackingCode': 'FST-9'}
              : null,
          'createdAt': DateTime.now().toUtc().subtract(ago).toIso8601String(),
        };

    setUp(() => api.on('GET /api/admin/ledger/summary', {
          'driversOwe': 30.0,
          'storesOwe': 44.0,
          'storesToday': 3.25,
          'receivedThisMonth': 120.0,
          'earnedThisMonth': 95.0,
        }));

    testWidgets('is sorted by day, and an entry tells everything',
        (tester) async {
      api.on('GET /api/admin/ledger', [
        entry(3, 'MERCHANT_SETTLEMENT', role: 'MERCHANT'),
        entry(2, 'DRIVER_COMMISSION'),
        entry(1, 'DRIVER_COMMISSION', ago: const Duration(days: 40)),
      ]);
      await show(tester, const LedgerView());
      expect(find.text(r'$44.00'), findsOneWidget);
      expect(find.text(r'+ $3.25 tonight'), findsOneWidget);
      expect(find.text('Today'), findsOneWidget);
      expect(find.text(r'-$2.50'), findsOneWidget);
      expect(find.text(r'+$2.50'), findsNWidgets(2));
      expect(find.textContaining('Store · Payment'), findsOneWidget);
      expect(
          find.textContaining('Driver · Commission · FST-9'), findsNWidgets(2));

      await tester.tap(find.text('Person 3'));
      await settle(tester);
      expect(find.text('OMT-3'), findsOneWidget);
      expect(find.text('By an admin'), findsOneWidget);
      expect(find.text('225,000 LBP'), findsOneWidget);
    });

    testWidgets('the server does the filtering, the last choice counts',
        (tester) async {
      final all = Completer<(int, Object?)>();
      api.onCall('GET /api/admin/ledger', (call) {
        final role = call.uri.queryParameters['role'];
        final kind = call.uri.queryParameters['kind'];
        if (role == null) return all.future;
        return (
          200,
          [
            entry(5, 'MERCHANT_COMMISSION', role: role),
            if (kind == null) entry(6, 'MERCHANT_SETTLEMENT', role: role)
          ]
        );
      });
      await show(tester, const LedgerView());
      await tester.tap(find.text('Stores'));
      await settle(tester);
      expect(find.text('Person 5'), findsOneWidget);
      expect(find.text('Person 6'), findsOneWidget);

      all.complete((200, [entry(1, 'DRIVER_COMMISSION')])); // too late
      await settle(tester);
      expect(find.text('Person 1'), findsNothing);

      await tester.tap(find.text('Commission'));
      await settle(tester);
      expect(find.text('Person 6'), findsNothing);
      final last = api.sent('GET /api/admin/ledger').last.uri.queryParameters;
      expect(last['role'], 'MERCHANT');
      expect(last['kind'], 'COMMISSION');
    });

    testWidgets('of one person has no names and no totals', (tester) async {
      api.on('GET /api/admin/ledger', [entry(4, 'DRIVER_COMMISSION')]);
      await show(
          tester, button((c) => showLedgerOf(c, id: 4, name: 'Ali Hassan')));
      await tester.tap(find.text('Open'));
      await settle(tester);
      expect(find.text('Ali Hassan'), findsOneWidget);
      expect(find.text('Person 4'), findsNothing);
      expect(find.text('Drivers owe'), findsNothing);
      expect(
          api
              .sent('GET /api/admin/ledger')
              .single
              .uri
              .queryParameters['userId'],
          '4');
      expect(api.sent('GET /api/admin/ledger/summary'), isEmpty);
    });

    testWidgets('an empty one and a failed one are not the same',
        (tester) async {
      api.on('GET /api/admin/ledger', <dynamic>[]);
      await show(tester, const LedgerView());
      expect(find.text('No transactions here'), findsOneWidget);
      api.on('GET /api/admin/ledger', {'message': 'x'}, status: 500);
      await tester.tap(find.text('Drivers'));
      await settle(tester);
      expect(find.text('No transactions here'), findsNothing);
      api.on('GET /api/admin/ledger', [entry(2, 'DRIVER_COMMISSION')]);
      await tester.tap(find.text('Retry'));
      await settle(tester);
      expect(find.text('Person 2'), findsOneWidget);
    });
  });

  group('a payment', () {
    ({double amount, String reference})? paid;
    Finder field(String label) => find.widgetWithText(TextFormField, label);

    Future<void> open(WidgetTester tester, {num due = 12.5}) async {
      paid = null;
      await show(
          tester,
          button((c) async =>
              paid = await showSettleDialog(c, name: 'Bakery', due: due)));
      await tester.tap(find.text('Open'));
      await settle(tester);
    }

    testWidgets('of everything takes one tap', (tester) async {
      await open(tester);
      expect(find.text('1,125,000 LBP'), findsOneWidget);
      await tester.tap(find.text('They paid all of it'));
      await settle(tester);
      expect(find.text('1,125,000'), findsOneWidget);
      await tester.tap(find.text('Confirm'));
      await settle(tester);
      expect(find.text('Enter the number of the receipt'), findsOneWidget);
      await tester.enterText(field('Payment Reference'), ' OMT-1 ');
      await tester.tap(find.text('Confirm'));
      await settle(tester);
      expect(paid, (amount: 12.5, reference: 'OMT-1'));
    });

    // Rounded to 1,000 LBP and back, both are a cent off at this rate.
    for (final (due, lbp) in [(20.05, '1,794,000'), (20.14, '1,803,000')]) {
      testWidgets('of the LBP shown for \$$due is all of it', (tester) async {
        api.on('GET /api/exchange-rate', {'usdToLbpRate': 89500});
        await open(tester, due: due);
        expect(find.text('$lbp LBP'), findsOneWidget);
        await tester.enterText(field('Payment Reference'), 'OMT-1');
        await tester.enterText(field('In LBP'), lbp);
        await tester.tap(find.text('Confirm'));
        await settle(tester);
        expect(paid, (amount: due, reference: 'OMT-1'));
      });
    }

    testWidgets('can be typed in LBP but not be more than what is due',
        (tester) async {
      await open(tester);
      await tester.enterText(field('Payment Reference'), 'OMT-1');
      await tester.enterText(field('In LBP'), '1350000');
      await tester.tap(find.text('Confirm'));
      await settle(tester);
      expect(find.text(r'More than the $12.50 due'), findsOneWidget);
      await tester.enterText(field('In LBP'), '270000');
      await tester.tap(find.text('Confirm'));
      await settle(tester);
      expect(paid, (amount: 3.0, reference: 'OMT-1'));
    });
  });

  group('the chat of a reported order', () {
    Future<void> open(WidgetTester tester) async {
      await show(tester,
          button((c) => showOrderChat(c, orderId: 42, trackingCode: 'FST-1')));
      await tester.tap(find.text('Open'));
      await settle(tester);
    }

    testWidgets('says that the reading is recorded', (tester) async {
      api.on('GET /api/admin/orders/42/chat', [
        {
          'sender': 'Ali',
          'fromDriver': true,
          'text': 'I am outside',
          'sentAt': '2026-12-29T10:00:00Z'
        },
      ]);
      await open(tester);
      expect(
          find.text('It is recorded that you have read it.'), findsOneWidget);
      expect(find.text('I am outside'), findsOneWidget);
      expect(find.textContaining('Ali · driver'), findsOneWidget);
    });

    testWidgets('can be empty or refused', (tester) async {
      api.on('GET /api/admin/orders/42/chat', {'message': 'Not reported'},
          status: 422);
      await open(tester);
      expect(find.text('Not reported'), findsOneWidget);
      api.on('GET /api/admin/orders/42/chat', <dynamic>[]);
      await tester.tap(find.text('Retry'));
      await settle(tester);
      expect(find.text('They wrote no messages'), findsOneWidget);
    });
  });
}

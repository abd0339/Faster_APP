import 'package:faster_app/features/customer/widgets/order_feedback_sheet.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../../helpers/fake_api.dart';

void main() {
  late FakeApi api;
  setUpAll(() => api = FakeApi.install());
  setUp(() {
    api.reset();
    mockSecureStorage();
  });

  testWidgets('words about the store are sent with its stars', (tester) async {
    tester.view.physicalSize = const Size(400, 1400);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    api.on('POST /api/orders/5/feedback', {});
    await tester.pumpWidget(MaterialApp(
      home: Scaffold(
        body: Builder(
          builder: (context) => TextButton(
            onPressed: () => showOrderFeedbackSheet(context, orderId: 5),
            child: const Text('Open'),
          ),
        ),
      ),
    ));
    await tester.tap(find.text('Open'));
    await pumpFor(tester, const Duration(milliseconds: 500));

    // Nothing public before the store has stars.
    final review =
        find.widgetWithText(TextFormField, 'Review of the store (optional)');
    expect(review, findsNothing);
    await tester.tap(find.byIcon(Icons.star_border_rounded).last);
    await tester.pump();
    expect(find.textContaining('Everybody can read this'), findsOneWidget);
    await tester.enterText(review, ' Great bread ');
    await tester.tap(find.text('Submit'));
    await pumpFor(tester, const Duration(milliseconds: 500));

    final sent = api.sent('POST /api/orders/5/feedback').single.body as Map;
    expect(sent['merchantStars'], 5);
    expect(sent['storeReview'], 'Great bread');
  });
}

import 'dart:async';

import 'package:faster_app/shared/widgets/save_button.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  late Completer<bool> answer;

  Future<void> openSheet(WidgetTester tester) async {
    answer = Completer<bool>();
    await tester.pumpWidget(MaterialApp(
      home: Scaffold(
        body: Builder(
          builder: (context) => TextButton(
            onPressed: () => showModalBottomSheet<void>(
              context: context,
              builder: (_) => SaveButton(
                  label: 'Save', icon: Icons.add, onSave: () => answer.future),
            ),
            child: const Text('Open'),
          ),
        ),
      ),
    ));
    await tester.tap(find.text('Open'));
    await tester.pumpAndSettle();
  }

  testWidgets('the form stays open until the save worked', (tester) async {
    await openSheet(tester);

    await tester.tap(find.text('Save'));
    await tester.pump();
    expect(find.byType(CircularProgressIndicator), findsOneWidget);

    answer.complete(false); // refused by the server
    await tester.pumpAndSettle();
    expect(find.text('Save'), findsOneWidget);

    answer = Completer<bool>()..complete(true);
    await tester.tap(find.text('Save'));
    await tester.pumpAndSettle();
    expect(find.byType(SaveButton), findsNothing);
    expect(find.text('Open'), findsOneWidget);
  });

  testWidgets('closing the form while it saves does not close the screen too',
      (tester) async {
    await openSheet(tester);
    await tester.tap(find.text('Save'));
    await tester.pump();

    await tester.tapAt(const Offset(10, 10)); // outside the sheet
    await tester.pump(const Duration(milliseconds: 50));
    answer.complete(true);
    await tester.pumpAndSettle();

    expect(find.byType(SaveButton), findsNothing);
    expect(find.text('Open'), findsOneWidget);
  });
}

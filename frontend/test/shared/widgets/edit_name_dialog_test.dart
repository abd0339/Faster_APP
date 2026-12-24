import 'package:faster_app/shared/widgets/edit_name_dialog.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  test('cleanName trims, joins spaces and checks the length', () {
    expect(cleanName('  Faster   Demo  Bakery '), 'Faster Demo Bakery');
    expect(cleanName('ab'), isNull);
    expect(cleanName('   '), isNull);
    expect(cleanName('x' * 50), 'x' * 50);
    expect(cleanName('x' * 51), isNull);
    expect(cleanName('رنا حداد'), 'رنا حداد');
  });

  Future<String?> open(WidgetTester tester, Future<String> Function(String) save) async {
    String? result;
    await tester.pumpWidget(MaterialApp(
      home: Builder(
        builder: (context) => TextButton(
          onPressed: () async {
            result = await showEditNameDialog(context,
                title: 'Store name', currentName: 'Test Merchant', save: save);
          },
          child: const Text('open'),
        ),
      ),
    ));
    await tester.tap(find.text('open'));
    await tester.pumpAndSettle();
    return result;
  }

  testWidgets('a short name is refused without calling the server', (tester) async {
    var calls = 0;
    await open(tester, (n) async {
      calls++;
      return n;
    });
    await tester.enterText(find.byType(TextField), 'ab');
    await tester.tap(find.text('Save'));
    await tester.pump();
    expect(find.textContaining('between 3 and 50'), findsOneWidget);
    expect(calls, 0);
  });

  testWidgets('a good name is sent cleaned and the dialog closes', (tester) async {
    String? sent;
    await open(tester, (n) async {
      sent = n;
      return n;
    });
    await tester.enterText(find.byType(TextField), '  Faster  Demo Bakery ');
    await tester.tap(find.text('Save'));
    await tester.pumpAndSettle();
    expect(sent, 'Faster Demo Bakery');
    expect(find.text('Save'), findsNothing);
  });

  testWidgets('a server refusal is shown in the dialog', (tester) async {
    await open(tester, (n) async => throw Exception('Your name must match your ID documents.'));
    await tester.enterText(find.byType(TextField), 'Someone Else');
    await tester.tap(find.text('Save'));
    await tester.pumpAndSettle();
    expect(find.textContaining('ID documents'), findsOneWidget);
    expect(find.text('Save'), findsOneWidget);
  });
}

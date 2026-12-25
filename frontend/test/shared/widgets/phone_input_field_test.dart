import 'package:faster_app/shared/widgets/phone_input_field.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  late String sent;

  Future<void> open(WidgetTester tester) async {
    sent = '';
    await tester.pumpWidget(MaterialApp(
      home: Scaffold(
        body: PhoneInputField(label: 'Phone', onChanged: (v) => sent = v),
      ),
    ));
  }

  // "+961 70 555 333" became +961961705553, somebody else's number.
  testWidgets('every way to write a number gives the same number',
      (tester) async {
    await open(tester);
    for (final written in [
      '71234567',
      '071234567',
      '+961 71 234 567',
      '0096171234567',
      '+961 071 234 567',
      '96171234567',
      '(71) 234-567',
      '٧١٢٣٤٥٦٧',
    ]) {
      await tester.enterText(find.byType(TextField), '');
      await tester.enterText(find.byType(TextField), written);
      expect(sent, '+96171234567', reason: written);
    }
    await tester.enterText(find.byType(TextField), '03 123 456');
    expect(sent, '+9613123456');
  });

  testWidgets('a country code typed digit by digit is not kept',
      (tester) async {
    await open(tester);
    for (var i = 1; i <= '96171234567'.length; i++) {
      final shown =
          tester.widget<TextField>(find.byType(TextField)).controller!.text;
      await tester.enterText(
          find.byType(TextField), shown + '96171234567'[i - 1]);
    }
    expect(sent, '+96171234567');
  });

  testWidgets('a pasted foreign number changes the country', (tester) async {
    await open(tester);
    await tester.enterText(find.byType(TextField), '+33 6 12 34 56 78');
    await tester.pump();
    expect(sent, '+33612345678');
    expect(find.text('+33'), findsOneWidget);
    expect(find.text('612345678'), findsOneWidget);
  });

  testWidgets('a number that is too short is not used', (tester) async {
    await open(tester);
    await tester.enterText(find.byType(TextField), '7055');
    await tester.pump();
    expect(sent, '');
    expect(find.text('Enter the full number'), findsOneWidget);

    await tester.enterText(find.byType(TextField), '70555333');
    await tester.pump();
    expect(sent, '+96170555333');
    expect(find.text('Enter the full number'), findsNothing);
  });
}

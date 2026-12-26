import 'dart:io';

import 'package:faster_app/core/constants/app_colors.dart';
import 'package:faster_app/shared/widgets/app_button.dart';
import 'package:faster_app/shared/widgets/notification_bell_button.dart';
import 'package:faster_app/shared/widgets/tappable.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

double _contrast(Color a, Color b) {
  final x = a.computeLuminance() + 0.05, y = b.computeLuminance() + 0.05;
  return x > y ? x / y : y / x;
}

void main() {
  testWidgets('Tab reaches a card, Enter and Space press it', (tester) async {
    var pressed = 0;
    await tester.pumpWidget(MaterialApp(
      home: Tappable(onTap: () => pressed++, child: const Text('Ride')),
    ));
    await tester.sendKeyEvent(LogicalKeyboardKey.tab);
    await tester.pump();
    await tester.sendKeyEvent(LogicalKeyboardKey.enter);
    await tester.sendKeyEvent(LogicalKeyboardKey.space);
    expect(pressed, 2);

    // The place of the keyboard can be seen.
    final frame = tester.widget<DecoratedBox>(find.descendant(
        of: find.byType(Tappable), matching: find.byType(DecoratedBox)));
    expect((frame.decoration as BoxDecoration).border, isNotNull);
  });

  testWidgets('a screen reader hears a button with its name', (tester) async {
    final handle = tester.ensureSemantics();
    await tester.pumpWidget(MaterialApp(
      home: Column(children: [
        const NotificationBellButton(),
        Tappable(onTap: () {}, child: const Text('Ride')),
        Tappable(
            onTap: () {},
            label: 'Show in the store',
            toggled: true,
            child: const SizedBox(width: 44, height: 26)),
        Tappable(onTap: () {}, selected: true, child: const Text('Car')),
      ]),
    ));
    expect(tester.getSemantics(find.bySemanticsLabel('Notifications')),
        containsSemantics(isButton: true, hasTapAction: true));
    expect(tester.getSemantics(find.text('Ride')),
        containsSemantics(label: 'Ride', isButton: true, hasTapAction: true));
    expect(tester.getSemantics(find.bySemanticsLabel('Show in the store')),
        containsSemantics(hasToggledState: true, isToggled: true));
    expect(tester.getSemantics(find.text('Car')),
        containsSemantics(isSelected: true, isButton: true));
    handle.dispose();
  });

  testWidgets('a button that does nothing looks and reads as switched off',
      (tester) async {
    await tester.pumpWidget(
        const MaterialApp(home: AppButton(label: 'Continue', onPressed: null)));
    expect(tester.widget<ElevatedButton>(find.byType(ElevatedButton)).enabled,
        isFalse);
  });

  test('texts can be read on every background of the app', () {
    // The lightest card: glass on the raised surface.
    final card = Color.alphaBlend(AppColors.glassWhite, AppColors.surface);
    for (final text in [
      AppColors.textHint,
      AppColors.textSecondary,
      AppColors.customerText,
      AppColors.readyPickup,
      AppColors.error,
    ]) {
      for (final back in [AppColors.background, AppColors.surface, card]) {
        expect(_contrast(text, back), greaterThanOrEqualTo(4.5));
      }
    }
    for (final button in [
      AppColors.primary,
      AppColors.accent,
      AppColors.error,
      AppColors.warning,
    ]) {
      expect(
          _contrast(AppColors.background, button), greaterThanOrEqualTo(4.5));
    }
  });

  // A GestureDetector cannot be reached with the keyboard.
  test('everything to press is a Tappable or a real button', () {
    const allowed = {
      'tappable.dart',
      'app_button.dart', // the press animation and the slider
      'driver_dashboard_screen.dart', // stops taps behind an offer
      'dev_launcher.dart',
    };
    final others = [
      for (final file in Directory('lib').listSync(recursive: true))
        if (file is File &&
            file.path.toLowerCase().endsWith('.dart') &&
            !allowed.contains(file.uri.pathSegments.last.toLowerCase()) &&
            file.readAsStringSync().contains('GestureDetector('))
          file.path,
    ];
    expect(others, isEmpty);
  });
}

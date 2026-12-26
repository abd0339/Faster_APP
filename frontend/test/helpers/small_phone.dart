import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

/// Loads letters of a normal width. The letters that tests use otherwise are
/// all square, so nearly every row looks too narrow.
Future<void> loadRealLetters() async {
  TestWidgetsFlutterBinding.ensureInitialized();
  final flutter = Platform.environment['FLUTTER_ROOT']!;
  final folder = '$flutter/bin/cache/artifacts/material_fonts';
  Future<ByteData> file(String name) async =>
      ByteData.sublistView(File('$folder/$name').readAsBytesSync());

  // The app's own letters come from the internet. These are about as wide.
  for (final (family, name) in [
    ('Roboto', 'roboto-regular.ttf'),
    ('Poppins_regular', 'roboto-black.ttf'),
    ('Poppins_500', 'roboto-black.ttf'),
    ('Poppins_600', 'roboto-black.ttf'),
    ('Poppins_700', 'roboto-black.ttf'),
    ('OpenSans_regular', 'roboto-medium.ttf'),
    ('OpenSans_500', 'roboto-medium.ttf'),
    ('OpenSans_600', 'roboto-bold.ttf'),
    ('OpenSans_700', 'roboto-bold.ttf'),
    ('MaterialIcons', 'materialicons-regular.otf'),
  ]) {
    await (FontLoader(family)..addFont(file(name))).load();
  }
}

/// Opens [screen] on a 360 x 740 phone and returns everything that did not
/// fit, with its place in the code. [steps] can tap through the screen.
Future<Set<String>> whatDoesNotFit(
  WidgetTester tester,
  Widget screen, {
  required double textSize,
  Future<void> Function()? steps,
}) async {
  tester.view.physicalSize = const Size(360, 740);
  tester.view.devicePixelRatio = 1.0;
  addTearDown(tester.view.reset);

  final found = <String>{};
  final before = FlutterError.onError;
  FlutterError.onError = (details) {
    final text = details.toString();
    if (!text.contains('overflowed')) {
      before?.call(details);
      return;
    }
    final place = RegExp(r'lib/\S+\.dart:\d+').firstMatch(text)?.group(0);
    final size = RegExp('overflowed by [^.]+').firstMatch(text)?.group(0);
    found.add('${place ?? 'unknown place'} $size');
  };
  try {
    await tester.pumpWidget(MaterialApp(
      builder: (context, child) => MediaQuery(
        data: MediaQuery.of(context).copyWith(
          textScaler: TextScaler.linear(textSize),
          disableAnimations: true,
        ),
        child: child!,
      ),
      home: screen,
    ));
    for (var i = 0; i < 20; i++) {
      await tester.pump(const Duration(milliseconds: 100));
    }
    await steps?.call();
    for (var i = 0; i < 10; i++) {
      await tester.pump(const Duration(milliseconds: 100));
    }
  } finally {
    FlutterError.onError = before;
  }
  return found;
}

/// Scrolls the biggest list of the screen to its end, piece by piece, so that
/// everything in it is laid out.
Future<void> scrollThrough(WidgetTester tester) async {
  for (final list
      in find.byType(Scrollable).hitTestable().evaluate().toList()) {
    final position = Scrollable.maybeOf(list) == null
        ? null
        : (list as StatefulElement).state as ScrollableState;
    final at = position?.position;
    if (at == null || at.axis != Axis.vertical) continue;
    while (at.pixels < at.maxScrollExtent) {
      at.jumpTo((at.pixels + 400).clamp(0, at.maxScrollExtent).toDouble());
      await tester.pump(const Duration(milliseconds: 50));
    }
  }
}

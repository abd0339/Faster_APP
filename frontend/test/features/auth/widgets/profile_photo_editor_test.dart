import 'dart:io';

import 'package:faster_app/features/auth/widgets/profile_photo_editor.dart';
import 'package:faster_app/shared/widgets/app_toast.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import '../../../helpers/fake_http.dart';

const _pickerChannel = MethodChannel('plugins.flutter.io/image_picker');

void main() {
  setUpAll(() {
    HttpOverrides.global = TestHttpOverrides(RoutingHttpClient(
        (_) => Future.error(const SocketException('Connection refused'))));
  });
  tearDown(AppToast.debugReset);

  testWidgets('someone who refused camera access is told how to allow it',
      (tester) async {
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(
        _pickerChannel,
        (_) => throw PlatformException(code: 'camera_access_denied'));
    await tester.pumpWidget(const MaterialApp(
        home: Scaffold(body: ProfilePhotoEditor(isStore: true))));
    await tester.pump(const Duration(milliseconds: 100));

    await tester.tap(find.text('Add picture'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Take a Photo'));
    for (var i = 0; i < 5; i++) {
      await tester.pump(const Duration(milliseconds: 100));
    }

    expect(find.textContaining('Allow camera and photo access'), findsOneWidget);
    expect(find.text('Add picture'), findsOneWidget);

    await tester.pump(AppToast.displayDuration);
    await tester.pump();
  });
}

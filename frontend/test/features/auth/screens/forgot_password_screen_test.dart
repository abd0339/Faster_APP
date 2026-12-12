import 'dart:convert';
import 'dart:io';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:faster_app/core/constants/api_constants.dart';
import 'package:faster_app/features/auth/screens/forgot_password_screen.dart';
import 'package:faster_app/shared/widgets/app_toast.dart';

import '../../../helpers/fake_http.dart';

void main() {
  final requests = <String>[];

  setUpAll(() {
    HttpOverrides.global = TestHttpOverrides(RoutingHttpClient((url) async {
      requests.add(url.path);
      return FakeHttpClientRequest(
          FakeHttpClientResponse(jsonEncode({'message': 'ok'})));
    }));
  });

  setUp(() {
    requests.clear();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
            const MethodChannel('plugins.it_nomads.com/flutter_secure_storage'),
            (call) async => null);
  });

  tearDown(AppToast.debugReset);

  Future<void> settle(WidgetTester tester) async {
    for (var i = 0; i < 5; i++) {
      await tester.pump(const Duration(milliseconds: 100));
    }
  }

  testWidgets('sends a code, checks the new password, then changes it',
      (tester) async {
    tester.view.physicalSize = const Size(1200, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    await tester.pumpWidget(MaterialApp(
      home: Builder(
        builder: (context) => TextButton(
          onPressed: () => Navigator.push(
              context,
              MaterialPageRoute(
                  builder: (_) => const ForgotPasswordScreen())),
          child: const Text('open'),
        ),
      ),
    ));
    await tester.tap(find.text('open'));
    await tester.pumpAndSettle();

    await tester.tap(find.text('Send Code'));
    await settle(tester);
    expect(requests, isEmpty, reason: 'no phone number yet');

    await tester.enterText(find.byType(TextField).first, '70123456');
    await tester.tap(find.text('Send Code'));
    await settle(tester);
    expect(requests, [ApiConstants.forgotPassword]);
    expect(find.textContaining('+96170123456'), findsOneWidget);
    expect(find.textContaining('Send a new code in'), findsOneWidget);

    final fields = find.byType(TextFormField);
    await tester.enterText(fields.at(0), '123456');
    await tester.enterText(fields.at(1), 'weakpassword');
    await tester.enterText(fields.at(2), 'different');
    await tester.tap(find.text('Change Password'));
    await settle(tester);
    expect(find.text('The passwords do not match'), findsOneWidget);
    expect(find.textContaining('Use an uppercase'), findsOneWidget);
    expect(requests, hasLength(1));

    await tester.enterText(fields.at(1), 'New-Pass-1');
    await tester.enterText(fields.at(2), 'New-Pass-1');
    await tester.tap(find.text('Change Password'));
    await settle(tester);
    expect(requests.last, ApiConstants.resetPassword);
    await tester.pump(const Duration(seconds: 1));
    expect(find.byType(ForgotPasswordScreen), findsNothing);

    AppToast.debugReset();
    await tester.pump(AppToast.displayDuration);
  });

  testWidgets('a code can be sent by email instead', (tester) async {
    tester.view.physicalSize = const Size(1200, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    await tester.pumpWidget(const MaterialApp(home: ForgotPasswordScreen()));
    await tester.tap(find.text('Email'));
    await tester.pump();
    expect(find.textContaining('once your email is verified'), findsOneWidget);

    await tester.enterText(find.byType(TextField).first, 'not-an-email');
    await tester.tap(find.text('Send Code'));
    await settle(tester);
    expect(requests, isEmpty);

    await tester.enterText(find.byType(TextField).first, 'Rana@Example.test');
    await tester.tap(find.text('Send Code'));
    await settle(tester);
    expect(requests, [ApiConstants.forgotPassword]);
    expect(find.textContaining('rana@example.test'), findsOneWidget);

    AppToast.debugReset();
    await tester.pump(AppToast.displayDuration);
  });
}

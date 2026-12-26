import 'package:faster_app/features/auth/screens/login_screen.dart';
import 'package:faster_app/main.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'helpers/fake_api.dart';

void main() {
  setUpAll(FakeApi.install);

  testWidgets('the app starts with the login screen', (tester) async {
    mockSecureStorage();
    tester.view.physicalSize = const Size(1080, 2400);
    tester.view.devicePixelRatio = 2.0;
    addTearDown(tester.view.reset);

    await tester.pumpWidget(const FasterApp(isLoggedIn: false));
    await pumpFor(tester, const Duration(seconds: 1));

    expect(find.byType(LoginScreen), findsOneWidget);
  });
}

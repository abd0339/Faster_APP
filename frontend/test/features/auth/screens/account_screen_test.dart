import 'dart:convert';
import 'dart:io';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_bloc/flutter_bloc.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:faster_app/core/constants/api_constants.dart';
import 'package:faster_app/features/auth/bloc/auth_bloc.dart';
import 'package:faster_app/features/auth/bloc/auth_state.dart';
import 'package:faster_app/features/auth/screens/account_screen.dart';
import 'package:faster_app/shared/widgets/app_toast.dart';

import '../../../helpers/fake_http.dart';

class _FakeAuthBloc extends AuthBloc {
  void push(AuthState state) => emit(state);
}

void main() {
  final requests = <String>[];
  var serverFails = false;
  var emailVerified = true;

  setUpAll(() {
    HttpOverrides.global = TestHttpOverrides(RoutingHttpClient((url) async {
      // Opening the page asks whether the email is verified.
      if (url.path == ApiConstants.currentUser) {
        return FakeHttpClientRequest(FakeHttpClientResponse(jsonEncode(
            {'id': 7, 'role': 'CUSTOMER', 'isEmailVerified': emailVerified})));
      }
      requests.add(url.path);
      if (serverFails) throw const SocketException('Connection refused');
      return FakeHttpClientRequest(
          FakeHttpClientResponse(jsonEncode({'message': 'ok'})));
    }));
  });

  setUp(() {
    requests.clear();
    serverFails = false;
    emailVerified = true;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
            const MethodChannel('plugins.it_nomads.com/flutter_secure_storage'),
            (call) async => null);
  });

  tearDown(AppToast.debugReset);

  Future<void> settle(WidgetTester tester) async {
    for (var i = 0; i < 8; i++) {
      await tester.pump(const Duration(milliseconds: 100));
    }
  }

  Future<List<String>> open(WidgetTester tester) async {
    final logouts = <String>[];
    final bloc = _FakeAuthBloc();
    addTearDown(bloc.close);
    bloc.push(AuthSuccess(
        token: 't',
        role: 'CUSTOMER',
        fullName: 'Rana',
        email: 'rana@example.test',
        phone: '+96170000007'));
    await tester.pumpWidget(BlocProvider<AuthBloc>.value(
      value: bloc,
      child: MaterialApp(
        home: Scaffold(
            body: AccountButton(onLogout: () => logouts.add('logout'))),
      ),
    ));
    await tester.tap(find.byType(AccountButton));
    await tester.pumpAndSettle();
    return logouts;
  }

  testWidgets('shows who is signed in, the policies, and logs out',
      (tester) async {
    final logouts = await open(tester);
    expect(find.text('Rana'), findsOneWidget);
    expect(find.text('+96170000007'), findsOneWidget);
    expect(find.text('Terms of Service'), findsOneWidget);
    expect(find.text('Privacy Policy'), findsOneWidget);

    await tester.tap(find.text('Log Out'));
    await tester.pumpAndSettle();
    expect(logouts, hasLength(1));
    expect(find.byType(AccountScreen), findsNothing);
  });

  testWidgets('deleting needs the password, then signs out', (tester) async {
    final logouts = await open(tester);
    await tester.tap(find.text('Delete my account'));
    await tester.pumpAndSettle();

    await tester.tap(find.text('Delete forever'));
    await settle(tester);
    expect(find.text('Enter your password'), findsOneWidget);
    expect(requests, isEmpty);

    await tester.enterText(find.byType(TextFormField), 'Local-Test-1');
    await tester.tap(find.text('Delete forever'));
    await settle(tester);
    expect(requests, [ApiConstants.deleteAccount]);
    expect(logouts, hasLength(1));
    expect(find.byType(AccountScreen), findsNothing);

    AppToast.debugReset();
    await tester.pump(AppToast.displayDuration);
  });

  testWidgets('a refused deletion keeps the user signed in', (tester) async {
    final logouts = await open(tester);
    serverFails = true;
    await tester.tap(find.text('Delete my account'));
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(TextFormField), 'Local-Test-1');
    await tester.tap(find.text('Delete forever'));
    await settle(tester);

    expect(requests, [ApiConstants.deleteAccount]);
    expect(find.text('Delete your account?'), findsOneWidget);
    expect(find.text('Delete forever'), findsOneWidget);
    expect(logouts, isEmpty);
  });

  testWidgets('an unverified email can ask for a new link', (tester) async {
    emailVerified = false;
    await open(tester);
    await settle(tester);
    expect(find.textContaining('Email not verified'), findsOneWidget);

    await tester.tap(find.text('Send verification link'));
    await settle(tester);
    expect(requests, [ApiConstants.resendEmailVerification]);

    AppToast.debugReset();
    await tester.pump(AppToast.displayDuration);
  });

  testWidgets('a verified email says so', (tester) async {
    await open(tester);
    await settle(tester);
    expect(find.text('Email verified'), findsOneWidget);
    expect(find.text('Send verification link'), findsNothing);
  });
}

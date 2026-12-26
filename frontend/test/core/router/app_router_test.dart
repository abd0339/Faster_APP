import 'package:faster_app/core/router/app_router.dart';
import 'package:faster_app/core/services/api_service.dart';
import 'package:faster_app/core/services/storage_service.dart';
import 'package:faster_app/features/auth/bloc/auth_bloc.dart';
import 'package:faster_app/features/auth/bloc/auth_event.dart';
import 'package:faster_app/features/auth/screens/login_screen.dart';
import 'package:faster_app/features/auth/screens/otp_screen.dart';
import 'package:faster_app/features/merchant/screens/merchant_dashboard_screen.dart';
import 'package:faster_app/shared/widgets/app_toast.dart';
import 'package:flutter/material.dart';
import 'package:flutter_bloc/flutter_bloc.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../../helpers/fake_api.dart';

void main() {
  late FakeApi api;
  setUpAll(() => api = FakeApi.install());

  setUp(() {
    api.reset();
    SharedPreferences.setMockInitialValues({});
    mockSecureStorage();
  });
  tearDown(AppToast.debugReset);

  Future<AuthBloc> openApp(WidgetTester tester) async {
    tester.view.physicalSize = const Size(1000, 3000);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    final bloc = AuthBloc()..add(CheckAuthStatus());
    addTearDown(bloc.close);
    await tester.pumpWidget(BlocProvider<AuthBloc>.value(
      value: bloc,
      child: const MaterialApp(home: AppRouter()),
    ));
    await pumpFor(tester, const Duration(seconds: 1));
    return bloc;
  }

  // The form was replaced while signing in, so nobody showed the answer.
  testWidgets('a refused login says why and keeps what was typed',
      (tester) async {
    api.onCall('POST /api/auth/login', (_) async {
      await Future<void>.delayed(const Duration(milliseconds: 300));
      return (422, {'message': 'Wrong email or password'});
    });
    await openApp(tester);

    final fields = find.byType(TextFormField);
    await tester.enterText(fields.at(0), 'sara@example.com');
    await tester.enterText(fields.at(1), 'password123');
    await tester.tap(find.text('Sign In'));
    await pumpFor(tester, const Duration(milliseconds: 100));
    expect(find.byType(LoginScreen), findsOneWidget);
    await pumpFor(tester, const Duration(seconds: 1));

    expect(find.text('Wrong email or password'), findsOneWidget);
    expect(find.text('sara@example.com'), findsOneWidget);
    await tester.pump(AppToast.displayDuration);
    await pumpFor(tester, const Duration(seconds: 1));
  });

  void signedInAsStore() {
    mockSecureStorage({'auth_token': 'old', 'user_role': 'MERCHANT'});
    api.on('GET /api/orders/merchant', []);
    api.on('GET /api/x', {'message': 'Please sign in again.'}, status: 401);
  }

  // The app stayed on a screen whose Retry could never work.
  testWidgets('when the sign-in has ended the login screen opens',
      (tester) async {
    signedInAsStore();
    await openApp(tester);
    expect(find.byType(MerchantDashboardScreen), findsOneWidget);
    tester
        .state<NavigatorState>(find.byType(Navigator))
        .push(MaterialPageRoute<void>(builder: (_) => const Text('on top')));
    await pumpFor(tester, const Duration(seconds: 1));

    ApiService.instance.get('/api/x').ignore();
    await pumpFor(tester, const Duration(seconds: 1));

    expect(find.byType(LoginScreen), findsOneWidget);
    expect(find.text('on top'), findsNothing);
    expect(find.byType(MerchantDashboardScreen), findsNothing);
    expect(find.text('Please sign in again.'), findsOneWidget);
    expect(await StorageService.instance.getToken(), isNull);
    await tester.pump(AppToast.displayDuration);
    await pumpFor(tester, const Duration(seconds: 1));
  });

  testWidgets('a late answer to the old sign-in does not end the new one',
      (tester) async {
    signedInAsStore();
    api.onCall('GET /api/x', (_) async {
      await StorageService.instance.saveAuthData(
          token: 'new', role: 'MERCHANT', fullName: '', email: '', phone: '');
      return (401, {'message': 'Please sign in again.'});
    });
    await openApp(tester);

    ApiService.instance.get('/api/x').ignore();
    await pumpFor(tester, const Duration(seconds: 1));

    expect(find.byType(MerchantDashboardScreen), findsOneWidget);
    expect(await StorageService.instance.getToken(), 'new');
  });

  testWidgets('signing out does not say that the sign-in has ended',
      (tester) async {
    signedInAsStore();
    api.on('POST /api/auth/logout', {'message': 'Please sign in again.'},
        status: 401);
    final bloc = await openApp(tester);

    bloc.add(LogoutRequested());
    await pumpFor(tester, const Duration(seconds: 1));

    expect(find.byType(LoginScreen), findsOneWidget);
    expect(find.text('Please sign in again.'), findsNothing);
  });

  testWidgets('a wrong number at sign-up leads back to the login',
      (tester) async {
    api.on('POST /api/auth/login', {
      'requiresOtp': true,
      'phone': '+96170000007',
      'fullName': 'Sara',
      'message': 'Please verify your phone number.',
    });
    await openApp(tester);
    final fields = find.byType(TextFormField);
    await tester.enterText(fields.at(0), 'sara@example.com');
    await tester.enterText(fields.at(1), 'password123');
    await tester.tap(find.text('Sign In'));
    await pumpFor(tester, const Duration(seconds: 1));
    expect(find.byType(OtpScreen), findsOneWidget);

    await tester.tap(find.text('Wrong number? Go back'));
    await pumpFor(tester, const Duration(seconds: 1));
    expect(find.byType(OtpScreen), findsNothing);
    expect(find.byType(LoginScreen), findsOneWidget);
    expect(find.textContaining('same email and password'), findsOneWidget);
    await tester.pump(AppToast.displayDuration);
    await pumpFor(tester, const Duration(seconds: 1));
  });
}

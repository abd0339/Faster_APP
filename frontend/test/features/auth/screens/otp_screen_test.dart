import 'package:flutter/material.dart';
import 'package:flutter_bloc/flutter_bloc.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:faster_app/features/auth/bloc/auth_bloc.dart';
import 'package:faster_app/features/auth/bloc/auth_event.dart';
import 'package:faster_app/features/auth/bloc/auth_state.dart';
import 'package:faster_app/features/auth/screens/otp_screen.dart';
import 'package:faster_app/shared/widgets/app_toast.dart';

/// AuthBloc subclass that lets a test push states without hitting the API.
class _FakeAuthBloc extends AuthBloc {
  void push(AuthState state) => emit(state);

  final List<AuthEvent> events = [];

  @override
  void add(AuthEvent event) => events.add(event);
}

void main() {
  tearDown(AppToast.debugReset);

  testWidgets('a wrong OTP code shows an AppToast error, not a SnackBar',
      (tester) async {
    final bloc = _FakeAuthBloc();
    addTearDown(bloc.close);
    await tester.pumpWidget(
      MaterialApp(
        home: BlocProvider<AuthBloc>.value(
          value: bloc,
          child: const OtpScreen(phone: '+96170123456', fullName: 'Test User'),
        ),
      ),
    );

    bloc.push(
      OtpRequired(
        phone: '+96170123456',
        fullName: 'Test User',
        message: 'Invalid code. Try again.',
        isError: true,
      ),
    );
    await tester.pump();

    expect(find.text('Invalid code. Try again.'), findsOneWidget);
    expect(find.byIcon(Icons.cancel_rounded), findsOneWidget);
    expect(find.byType(SnackBar), findsNothing);

    await tester.pump(AppToast.displayDuration);
    // Unmount the screen so its resend countdown timer is cancelled.
    await tester.pumpWidget(const SizedBox());
  });

  Future<_FakeAuthBloc> open(WidgetTester tester) async {
    tester.view.physicalSize = const Size(320, 640);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    final bloc = _FakeAuthBloc();
    addTearDown(bloc.close);
    await tester.pumpWidget(MaterialApp(
      home: BlocProvider<AuthBloc>.value(
        value: bloc,
        child: const OtpScreen(phone: '+96170123456', fullName: 'Test User'),
      ),
    ));
    await tester.pump(const Duration(seconds: 1));
    return bloc;
  }

  // Only the first box was filled.
  testWidgets('a pasted code fills everything on a small phone',
      (tester) async {
    final bloc = await open(tester);
    final field = tester.widget<TextField>(find.byType(TextField));
    expect(field.autofillHints, contains(AutofillHints.oneTimeCode));
    expect(tester.getRect(find.byType(TextField)).right,
        lessThanOrEqualTo(320 - 24));

    await tester.enterText(find.byType(TextField), '123 456');
    await tester.pump();
    final sent = bloc.events.single as VerifyOtpRequested;
    expect(sent.code, '123456');
    expect(sent.phone, '+96170123456');
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('five digits are not sent', (tester) async {
    final bloc = await open(tester);
    await tester.enterText(find.byType(TextField), '12345');
    await tester.pump();
    expect(bloc.events, isEmpty);
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('a new code comes only by SMS', (tester) async {
    final bloc = await open(tester);
    expect(find.textContaining('WhatsApp'), findsNothing);
    for (var i = 0; i <= 61; i++) {
      await tester.pump(const Duration(seconds: 1));
    }
    await tester.ensureVisible(find.text('Send a new code'));
    await tester.tap(find.text('Send a new code'));
    await tester.pump();
    expect((bloc.events.single as ResendOtpRequested).phone, '+96170123456');
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('a wrong number leads back to the login', (tester) async {
    final bloc = await open(tester);
    await tester.ensureVisible(find.text('Wrong number? Go back'));
    await tester.tap(find.text('Wrong number? Go back'));
    await tester.pump();
    expect(bloc.events.single, isA<OtpCancelled>());
    await tester.pumpWidget(const SizedBox());
  });

  test('and the login screen then says how to go on', () async {
    final bloc = AuthBloc();
    addTearDown(bloc.close);
    bloc.add(OtpCancelled());
    final state = await bloc.stream.first as AuthLoggedOut;
    expect(state.message, contains('same email and password'));
  });
}

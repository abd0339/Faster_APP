import 'package:flutter/material.dart';
import 'package:flutter_bloc/flutter_bloc.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:faster_app/features/auth/bloc/auth_bloc.dart';
import 'package:faster_app/features/auth/bloc/auth_event.dart';
import 'package:faster_app/features/auth/bloc/auth_state.dart';
import 'package:faster_app/features/auth/screens/register_screen.dart';
import 'package:faster_app/shared/widgets/app_button.dart';
import 'package:faster_app/shared/widgets/app_toast.dart';
import 'package:faster_app/shared/widgets/phone_input_field.dart';

/// AuthBloc subclass that lets a test push states without hitting the API.
class _FakeAuthBloc extends AuthBloc {
  final sent = <AuthEvent>[];

  void push(AuthState state) => emit(state);

  @override
  void add(AuthEvent event) => sent.add(event);
}

void main() {
  tearDown(AppToast.debugReset);

  testWidgets(
      'a failed registration shows the server message in an AppToast error, '
      'not a SnackBar', (tester) async {
    final bloc = _FakeAuthBloc();
    addTearDown(bloc.close);
    await tester.pumpWidget(
      MaterialApp(
        home: BlocProvider<AuthBloc>.value(
          value: bloc,
          child: const RegisterScreen(),
        ),
      ),
    );

    bloc.push(AuthFailure('Email already registered'));
    await tester.pump();

    expect(find.text('Email already registered'), findsOneWidget);
    expect(find.byIcon(Icons.cancel_rounded), findsOneWidget);
    expect(find.byType(SnackBar), findsNothing);

    await tester.pump(AppToast.displayDuration);
    await tester.pumpAndSettle();
  });

  testWidgets('registering requires agreeing to the terms', (tester) async {
    tester.view.physicalSize = const Size(1200, 3200);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    final bloc = _FakeAuthBloc();
    addTearDown(bloc.close);
    await tester.pumpWidget(MaterialApp(
      home: BlocProvider<AuthBloc>.value(
          value: bloc, child: const RegisterScreen()),
    ));
    await tester.pump(const Duration(seconds: 1));

    expect(find.text('Terms of Service'), findsOneWidget);
    expect(find.text('Privacy Policy'), findsOneWidget);

    Future<void> fill(String hint, String text) => tester.enterText(
        find.widgetWithText(TextField, hint), text);
    await fill('Full name', 'Rana Test');
    await fill('name@email.com', 'rana@example.test');
    await fill('Password (min 8 chars)', 'Local-Test-1');
    await tester.enterText(
        find.descendant(
            of: find.byType(PhoneInputField), matching: find.byType(TextField)),
        '70123456');

    final submit = find.widgetWithText(AppButton, 'Create Account');
    await tester.tap(submit);
    await tester.pump();
    expect(find.textContaining('Please agree to the Terms'), findsOneWidget);
    expect(bloc.sent, isEmpty);

    await tester.tap(find.byType(CheckboxListTile));
    await tester.pump();
    await tester.tap(submit);
    await tester.pump();
    expect(bloc.sent.single, isA<RegisterRequested>());

    AppToast.debugReset();
    await tester.pump(AppToast.displayDuration);
  });
}

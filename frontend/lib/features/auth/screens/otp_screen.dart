import 'dart:async';
import 'package:flutter/foundation.dart' show kIsWeb;
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_bloc/flutter_bloc.dart';
import '../../../core/constants/app_colors.dart';
import '../../../core/constants/app_text_styles.dart';
import '../../../shared/widgets/app_button.dart';
import '../../../shared/widgets/app_toast.dart';
import '../bloc/auth_bloc.dart';
import '../bloc/auth_event.dart';
import '../bloc/auth_state.dart';

/// The code that the server sent by SMS at sign-up or at the first login.
/// This screen sends nothing by itself when it opens.
class OtpScreen extends StatefulWidget {
  final String phone;
  final String fullName;

  const OtpScreen({
    super.key,
    required this.phone,
    required this.fullName,
  });

  @override
  State<OtpScreen> createState() => _OtpScreenState();
}

class _OtpScreenState extends State<OtpScreen>
    with SingleTickerProviderStateMixin {
  final _codeCtrl = TextEditingController();
  final _codeFocus = FocusNode();

  int _resendSeconds = 60;
  Timer? _timer;

  late AnimationController _animCtrl;
  late Animation<double> _fadeAnim;

  @override
  void initState() {
    super.initState();
    _animCtrl = AnimationController(
      vsync: this,
      duration: const Duration(milliseconds: 600),
    );
    _fadeAnim = CurvedAnimation(parent: _animCtrl, curve: Curves.easeOut);
    _animCtrl.forward();
    _startResendTimer();
    WidgetsBinding.instance.addPostFrameCallback((_) {
      _codeFocus.requestFocus();
    });
  }

  @override
  void dispose() {
    _timer?.cancel();
    _codeCtrl.dispose();
    _codeFocus.dispose();
    _animCtrl.dispose();
    super.dispose();
  }

  // ─── Countdown timer ──────────────────────────────
  void _startResendTimer() {
    _timer?.cancel();
    setState(() => _resendSeconds = 60);
    _timer = Timer.periodic(const Duration(seconds: 1), (t) {
      if (!mounted) {
        t.cancel();
        return;
      }
      if (_resendSeconds <= 0) {
        t.cancel();
      } else {
        setState(() => _resendSeconds--);
      }
    });
  }

  String get _code => _codeCtrl.text;

  void _clearCode() {
    _codeCtrl.clear();
    _codeFocus.requestFocus();
  }

  void _onCodeChanged(String value) {
    setState(() {});
    if (value.length == 6) {
      _codeFocus.unfocus();
      _verify();
    }
  }

  // ─── Submit code — single Twilio verify path ──────
  void _verify() {
    if (_code.length < 6) {
      AppToast.error(context, 'Please enter all 6 digits');
      return;
    }
    if (!kIsWeb) HapticFeedback.mediumImpact();
    context.read<AuthBloc>().add(
          VerifyOtpRequested(phone: widget.phone, code: _code),
        );
  }

  void _resend() {
    if (_resendSeconds > 0) return;
    _clearCode();
    _startResendTimer();
    context.read<AuthBloc>().add(ResendOtpRequested(phone: widget.phone));
  }

  String get _maskedPhone {
    final p = widget.phone;
    if (p.length < 6) return p;
    return p.substring(0, 4) + '***' + p.substring(p.length - 4);
  }

  @override
  Widget build(BuildContext context) {
    return BlocConsumer<AuthBloc, AuthState>(
      listener: (context, state) {
        if (state is AuthFailure) {
          _clearCode();
          AppToast.error(context, state.message);
        } else if (state is OtpRequired && state.message.isNotEmpty) {
          // A wrong/expired code re-emits OtpRequired (isError: true)
          // instead of AuthFailure, specifically so the router keeps
          // showing this screen instead of bouncing to LoginScreen —
          // but it still needs the same clear-and-refocus + red
          // styling AuthFailure used to give. A plain resend
          // confirmation ("New code sent") keeps the lighter accent
          // styling and leaves whatever's typed alone.
          if (state.isError) {
            _clearCode();
            AppToast.error(context, state.message);
          } else {
            AppToast.success(context, state.message);
          }
        }
        // AuthSuccess is handled by AppRouter → navigates to dashboard
      },
      builder: (context, state) {
        final isLoading = state is AuthLoading;
        final canResend = _resendSeconds == 0 && !isLoading;

        return Scaffold(
          backgroundColor: AppColors.background,
          body: SafeArea(
            child: FadeTransition(
              opacity: _fadeAnim,
              child: SingleChildScrollView(
                padding: const EdgeInsets.all(24),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.center,
                  children: [
                    const SizedBox(height: 40),

                    Container(
                      width: 80,
                      height: 80,
                      decoration: BoxDecoration(
                        color: AppColors.primary.withValues(alpha: 0.1),
                        shape: BoxShape.circle,
                        border: Border.all(
                            color: AppColors.primary.withValues(alpha: 0.3),
                            width: 2),
                      ),
                      child: const Icon(Icons.sms_outlined,
                          color: AppColors.primary, size: 36),
                    ),

                    const SizedBox(height: 28),

                    Text('Verify Your Phone',
                        style: AppTextStyles.displayMedium,
                        textAlign: TextAlign.center),

                    const SizedBox(height: 10),

                    RichText(
                      textAlign: TextAlign.center,
                      text: TextSpan(
                        text: 'We sent a 6-digit code via SMS to\n',
                        style: AppTextStyles.bodyMedium,
                        children: [
                          TextSpan(
                            text: _maskedPhone,
                            style: AppTextStyles.bodyMedium.copyWith(
                              color: AppColors.primary,
                              fontWeight: FontWeight.w700,
                            ),
                          ),
                        ],
                      ),
                    ),

                    const SizedBox(height: 40),

                    // One field: a pasted code and the one the phone reads
                    // from the SMS fill it completely.
                    ConstrainedBox(
                      constraints: const BoxConstraints(maxWidth: 320),
                      child: TextField(
                        controller: _codeCtrl,
                        focusNode: _codeFocus,
                        onChanged: _onCodeChanged,
                        keyboardType: TextInputType.number,
                        autofillHints: const [AutofillHints.oneTimeCode],
                        textAlign: TextAlign.center,
                        inputFormatters: [
                          FilteringTextInputFormatter.digitsOnly,
                          LengthLimitingTextInputFormatter(6),
                        ],
                        style: AppTextStyles.headlineLarge.copyWith(
                          color: AppColors.primary,
                          letterSpacing: 10,
                        ),
                        decoration: const InputDecoration(
                          labelText: '6-digit code',
                          floatingLabelAlignment: FloatingLabelAlignment.center,
                        ),
                      ),
                    ),

                    const SizedBox(height: 36),

                    SizedBox(
                      width: double.infinity,
                      child: AppButton(
                        label: 'Verify & Continue',
                        icon: Icons.check_circle_outline_rounded,
                        isLoading: isLoading,
                        color: AppColors.accent,
                        textColor: AppColors.background,
                        onPressed: _code.length == 6 ? _verify : null,
                      ),
                    ),

                    const SizedBox(height: 28),

                    Text(
                      _resendSeconds > 0
                          ? "Didn't receive the code? You can ask for a new "
                              'one in ${_resendSeconds}s'
                          : "Didn't receive the code?",
                      style: AppTextStyles.bodyMedium,
                      textAlign: TextAlign.center,
                    ),
                    const SizedBox(height: 12),
                    TextButton.icon(
                      onPressed: canResend ? _resend : null,
                      icon: const Icon(Icons.sms_rounded, size: 18),
                      label: const Text('Send a new code'),
                    ),
                    TextButton(
                      onPressed: isLoading
                          ? null
                          : () => context.read<AuthBloc>().add(OtpCancelled()),
                      child: const Text('Wrong number? Go back'),
                    ),

                    const SizedBox(height: 32),

                    Container(
                      padding: const EdgeInsets.all(14),
                      decoration: BoxDecoration(
                        color: AppColors.glassWhite,
                        borderRadius: BorderRadius.circular(12),
                        border: Border.all(color: AppColors.glassBorder),
                      ),
                      child: Row(children: [
                        const Icon(Icons.info_outline,
                            color: AppColors.textHint, size: 16),
                        const SizedBox(width: 10),
                        Expanded(
                          child: Text(
                            'Code expires in 10 minutes. After 3 wrong '
                            'attempts you\'ll need to request a new code.',
                            style: AppTextStyles.caption,
                          ),
                        ),
                      ]),
                    ),
                  ],
                ),
              ),
            ),
          ),
        );
      },
    );
  }
}

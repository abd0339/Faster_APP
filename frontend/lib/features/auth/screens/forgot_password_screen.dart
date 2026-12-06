import 'dart:async';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import '../../../core/constants/api_constants.dart';
import '../../../core/constants/app_colors.dart';
import '../../../core/constants/app_spacing.dart';
import '../../../core/constants/app_text_styles.dart';
import '../../../core/services/api_service.dart';
import '../../../shared/widgets/app_button.dart';
import '../../../shared/widgets/app_input.dart';
import '../../../shared/widgets/app_toast.dart';
import '../../../shared/widgets/glass_card.dart';
import '../../../shared/widgets/phone_input_field.dart';

/// Reset a forgotten password: phone number, then the SMS code together with
/// the new password.
class ForgotPasswordScreen extends StatefulWidget {
  const ForgotPasswordScreen({super.key});

  @override
  State<ForgotPasswordScreen> createState() => _ForgotPasswordScreenState();
}

class _ForgotPasswordScreenState extends State<ForgotPasswordScreen> {
  // The server accepts a new request for the same number after this long.
  static const int _resendWaitSeconds = 60;

  final _formKey = GlobalKey<FormState>();
  final _codeCtrl = TextEditingController();
  final _passwordCtrl = TextEditingController();
  final _repeatCtrl = TextEditingController();

  String _phone = '';
  bool _codeSent = false;
  bool _isBusy = false;
  int _resendIn = 0;
  Timer? _resendTimer;

  @override
  void dispose() {
    _resendTimer?.cancel();
    _codeCtrl.dispose();
    _passwordCtrl.dispose();
    _repeatCtrl.dispose();
    super.dispose();
  }

  Future<void> _sendCode() async {
    if (_phone.isEmpty) {
      AppToast.error(context, 'Enter your phone number');
      return;
    }
    setState(() => _isBusy = true);
    try {
      final res = await ApiService.instance
          .post(ApiConstants.forgotPassword, data: {'phone': _phone});
      if (!mounted) return;
      AppToast.success(context, res.data['message'] as String);
      setState(() => _codeSent = true);
      _startResendTimer();
    } catch (e) {
      if (mounted) AppToast.error(context, ApiService.getErrorMessage(e));
    } finally {
      if (mounted) setState(() => _isBusy = false);
    }
  }

  void _startResendTimer() {
    _resendTimer?.cancel();
    setState(() => _resendIn = _resendWaitSeconds);
    _resendTimer = Timer.periodic(const Duration(seconds: 1), (timer) {
      if (_resendIn <= 1) timer.cancel();
      setState(() => _resendIn--);
    });
  }

  Future<void> _resetPassword() async {
    if (!_formKey.currentState!.validate()) return;
    setState(() => _isBusy = true);
    try {
      final res =
          await ApiService.instance.post(ApiConstants.resetPassword, data: {
        'phone': _phone,
        'code': _codeCtrl.text,
        'newPassword': _passwordCtrl.text,
      });
      if (!mounted) return;
      AppToast.success(context, res.data['message'] as String);
      Navigator.pop(context);
    } catch (e) {
      if (mounted) AppToast.error(context, ApiService.getErrorMessage(e));
    } finally {
      if (mounted) setState(() => _isBusy = false);
    }
  }

  String? _validatePassword(String? value) {
    final password = value ?? '';
    if (password.length < 8) return 'At least 8 characters';
    if (!RegExp(r'[a-z]').hasMatch(password) ||
        !RegExp(r'[A-Z]').hasMatch(password) ||
        !RegExp(r'[0-9]').hasMatch(password)) {
      return 'Use an uppercase letter, a lowercase letter and a number';
    }
    return null;
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      backgroundColor: AppColors.background,
      appBar: AppBar(
        backgroundColor: Colors.transparent,
        elevation: 0,
        iconTheme: const IconThemeData(color: AppColors.textPrimary),
      ),
      body: SafeArea(
        child: SingleChildScrollView(
          padding: const EdgeInsets.all(AppSpacing.xl),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text('Forgot password', style: AppTextStyles.displayMedium),
              const SizedBox(height: AppSpacing.sm),
              Text(
                _codeSent
                    ? 'Enter the code we sent to $_phone and choose a new '
                        'password.'
                    : 'We will send a code by SMS to the phone number of '
                        'your account.',
                style: AppTextStyles.bodyMedium,
              ),
              const SizedBox(height: AppSpacing.xl),
              GlassCard(
                padding: const EdgeInsets.all(AppSpacing.xl),
                child: _codeSent ? _buildResetForm() : _buildPhoneForm(),
              ),
            ],
          ),
        ),
      ),
    );
  }

  Widget _buildPhoneForm() {
    return Column(children: [
      PhoneInputField(
        label: 'Phone Number',
        onChanged: (e164) => _phone = e164,
      ),
      const SizedBox(height: AppSpacing.xl),
      AppButton(label: 'Send Code', isLoading: _isBusy, onPressed: _sendCode),
    ]);
  }

  Widget _buildResetForm() {
    return Form(
      key: _formKey,
      child: Column(children: [
        AppInput(
          controller: _codeCtrl,
          hint: '6-digit code',
          prefixIcon: Icons.sms_outlined,
          keyboardType: TextInputType.number,
          inputFormatters: [
            FilteringTextInputFormatter.digitsOnly,
            LengthLimitingTextInputFormatter(6),
          ],
          validator: (v) =>
              (v ?? '').length == 6 ? null : 'Enter the 6-digit code',
        ),
        const SizedBox(height: AppSpacing.lg),
        AppInput(
          controller: _passwordCtrl,
          hint: 'New password',
          prefixIcon: Icons.lock_outline,
          isPassword: true,
          validator: _validatePassword,
        ),
        const SizedBox(height: AppSpacing.lg),
        AppInput(
          controller: _repeatCtrl,
          hint: 'Repeat new password',
          prefixIcon: Icons.lock_outline,
          isPassword: true,
          validator: (v) =>
              v == _passwordCtrl.text ? null : 'The passwords do not match',
        ),
        const SizedBox(height: AppSpacing.xl),
        AppButton(
          label: 'Change Password',
          isLoading: _isBusy,
          onPressed: _resetPassword,
        ),
        const SizedBox(height: AppSpacing.md),
        TextButton(
          onPressed: _resendIn > 0 || _isBusy ? null : _sendCode,
          child: Text(
            _resendIn > 0 ? 'Send a new code in ${_resendIn}s' : 'Send a new code',
            style: AppTextStyles.bodyMedium.copyWith(
                color: _resendIn > 0 ? AppColors.textHint : AppColors.primary),
          ),
        ),
      ]),
    );
  }
}

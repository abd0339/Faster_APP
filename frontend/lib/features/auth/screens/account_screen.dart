import 'package:flutter/material.dart';
import 'package:flutter_bloc/flutter_bloc.dart';
import '../../../core/constants/api_constants.dart';
import '../../../core/constants/app_colors.dart';
import '../../../core/constants/app_spacing.dart';
import '../../../core/constants/app_text_styles.dart';
import '../../../core/services/api_service.dart';
import '../../../shared/widgets/app_button.dart';
import '../../../shared/widgets/app_input.dart';
import '../../../shared/widgets/app_toast.dart';
import '../../../shared/widgets/glass_card.dart';
import '../../../shared/widgets/legal_links.dart';
import '../bloc/auth_bloc.dart';
import '../bloc/auth_state.dart';

/// Opens [AccountScreen]; sits in the header of every dashboard.
class AccountButton extends StatelessWidget {
  /// Ends the session. Dashboards differ: a driver has to go offline first.
  final VoidCallback onLogout;

  const AccountButton({super.key, required this.onLogout});

  @override
  Widget build(BuildContext context) {
    return Semantics(
      label: 'Account',
      button: true,
      child: GestureDetector(
        onTap: () => Navigator.push(
          context,
          MaterialPageRoute(builder: (_) => AccountScreen(onLogout: onLogout)),
        ),
        child: Container(
          padding: const EdgeInsets.all(10),
          decoration: BoxDecoration(
            color: AppColors.glassWhite,
            borderRadius: BorderRadius.circular(12),
            border: Border.all(color: AppColors.glassBorder),
          ),
          child: const Icon(Icons.person_outline_rounded,
              color: AppColors.textPrimary, size: 20),
        ),
      ),
    );
  }
}

class AccountScreen extends StatelessWidget {
  final VoidCallback onLogout;

  const AccountScreen({super.key, required this.onLogout});

  // Back to the dashboard first: it is what turns into the login screen.
  void _logout(BuildContext context) {
    Navigator.popUntil(context, (route) => route.isFirst);
    onLogout();
  }

  Future<void> _deleteAccount(BuildContext context) async {
    final deleted = await showDialog<bool>(
      context: context,
      builder: (_) => const _DeleteAccountDialog(),
    );
    if (deleted == true && context.mounted) {
      AppToast.success(context, 'Your account has been deleted.');
      _logout(context);
    }
  }

  @override
  Widget build(BuildContext context) {
    final state = context.watch<AuthBloc>().state;

    return Scaffold(
      backgroundColor: AppColors.background,
      appBar: AppBar(
        backgroundColor: Colors.transparent,
        elevation: 0,
        iconTheme: const IconThemeData(color: AppColors.textPrimary),
        title: Text('Account', style: AppTextStyles.headlineMedium),
      ),
      body: SafeArea(
        child: ListView(
          padding: const EdgeInsets.all(AppSpacing.xl),
          children: [
            if (state is AuthSuccess)
              GlassCard(
                padding: const EdgeInsets.all(AppSpacing.lg),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(state.fullName, style: AppTextStyles.headlineSmall),
                    const SizedBox(height: AppSpacing.xs),
                    Text(state.phone, style: AppTextStyles.bodyMedium),
                    Text(state.email, style: AppTextStyles.bodyMedium),
                  ],
                ),
              ),
            const SizedBox(height: AppSpacing.xl),
            AppButton(
              label: 'Log Out',
              icon: Icons.logout_rounded,
              onPressed: () => _logout(context),
            ),
            const SizedBox(height: AppSpacing.lg),
            const LegalLinks(),
            const SizedBox(height: AppSpacing.xxl),
            TextButton(
              onPressed: () => _deleteAccount(context),
              child: Text('Delete my account',
                  style:
                      AppTextStyles.bodyMedium.copyWith(color: AppColors.error)),
            ),
          ],
        ),
      ),
    );
  }
}

class _DeleteAccountDialog extends StatefulWidget {
  const _DeleteAccountDialog();

  @override
  State<_DeleteAccountDialog> createState() => _DeleteAccountDialogState();
}

class _DeleteAccountDialogState extends State<_DeleteAccountDialog> {
  final _passwordCtrl = TextEditingController();
  bool _isBusy = false;
  String? _error;

  @override
  void dispose() {
    _passwordCtrl.dispose();
    super.dispose();
  }

  Future<void> _delete() async {
    if (_passwordCtrl.text.isEmpty) {
      setState(() => _error = 'Enter your password');
      return;
    }
    setState(() {
      _isBusy = true;
      _error = null;
    });
    try {
      await ApiService.instance.post(ApiConstants.deleteAccount,
          data: {'password': _passwordCtrl.text});
      if (mounted) Navigator.pop(context, true);
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _isBusy = false;
        _error = ApiService.getErrorMessage(e);
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    return AlertDialog(
      backgroundColor: AppColors.surface,
      title: Text('Delete your account?', style: AppTextStyles.headlineSmall),
      content: SingleChildScrollView(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(
              'This cannot be undone. Records of past orders are kept as '
              'described in the Privacy Policy.',
              style: AppTextStyles.bodyMedium,
            ),
            const SizedBox(height: AppSpacing.lg),
            AppInput(
              controller: _passwordCtrl,
              hint: 'Your password',
              prefixIcon: Icons.lock_outline,
              isPassword: true,
            ),
            if (_error != null) ...[
              const SizedBox(height: AppSpacing.sm),
              Text(_error!,
                  style:
                      AppTextStyles.bodyMedium.copyWith(color: AppColors.error)),
            ],
          ],
        ),
      ),
      actions: [
        TextButton(
          onPressed: _isBusy ? null : () => Navigator.pop(context, false),
          child: Text('Keep my account',
              style:
                  AppTextStyles.bodyMedium.copyWith(color: AppColors.textHint)),
        ),
        TextButton(
          onPressed: _isBusy ? null : _delete,
          child: Text(_isBusy ? 'Deleting…' : 'Delete forever',
              style: AppTextStyles.bodyMedium.copyWith(color: AppColors.error)),
        ),
      ],
    );
  }
}

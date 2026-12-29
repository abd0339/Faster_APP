import 'package:flutter/material.dart';

import '../../../core/constants/app_colors.dart';
import '../../../core/constants/app_spacing.dart';
import '../../../core/constants/app_text_styles.dart';

/// What the driver sees of the customer, and until when. Every line here is
/// kept by the server. [byPhone]: the store took the order by phone, so the
/// driver has the number.
Future<void> showPrivacySheet(BuildContext context, {bool byPhone = false}) =>
    showModalBottomSheet(
      context: context,
      isScrollControlled: true,
      backgroundColor: AppColors.surface,
      shape: const RoundedRectangleBorder(
        borderRadius: BorderRadius.vertical(top: Radius.circular(28)),
      ),
      builder: (_) => _PrivacySheet(byPhone: byPhone),
    );

class _PrivacySheet extends StatelessWidget {
  final bool byPhone;

  const _PrivacySheet({required this.byPhone});

  static const _hiddenNumber = (
    Icons.phone_locked_rounded,
    'Your number stays hidden',
    'The driver sees your number only if you share it with the switch on '
        'this order.'
  );

  static const _numberOfPhoneOrder = (
    Icons.phone_enabled_rounded,
    'The driver sees your number',
    'You ordered from the store by phone, so the driver can call you. When '
        'the order has ended, the app no longer shows it.'
  );

  static const _facts = [
    (
      Icons.forum_rounded,
      'The chat ends with the order',
      'It is only between you and the driver. When the order ends, it is '
          'hidden for both of you, and it is deleted after 14 days.'
    ),
    (
      Icons.location_off_rounded,
      'Hidden after the delivery',
      'When the order has ended, the app no longer shows the driver your '
          'name, your address or your notes.'
    ),
    (
      Icons.support_agent_rounded,
      'Help when something goes wrong',
      'Our team can read the chat only after a problem with the order was '
          'reported, and every reading is recorded.'
    ),
  ];

  @override
  Widget build(BuildContext context) => SafeArea(
        child: SingleChildScrollView(
          padding: const EdgeInsets.all(AppSpacing.xl),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(children: [
                const Icon(Icons.verified_user_rounded,
                    color: AppColors.accent, size: 28),
                const SizedBox(width: AppSpacing.md),
                Expanded(
                    child: Text('Your privacy',
                        style: AppTextStyles.headlineMedium)),
                IconButton(
                  tooltip: 'Close',
                  onPressed: () => Navigator.pop(context),
                  icon: const Icon(Icons.close_rounded,
                      color: AppColors.textSecondary),
                ),
              ]),
              const SizedBox(height: AppSpacing.md),
              for (final (icon, title, text) in [
                byPhone ? _numberOfPhoneOrder : _hiddenNumber,
                ..._facts,
              ])
                Padding(
                  padding: const EdgeInsets.symmetric(vertical: AppSpacing.md),
                  child: Row(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Icon(icon, color: AppColors.primary, size: 22),
                      const SizedBox(width: AppSpacing.lg),
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(title, style: AppTextStyles.labelLarge),
                            const SizedBox(height: 2),
                            Text(text, style: AppTextStyles.bodyMedium),
                          ],
                        ),
                      ),
                    ],
                  ),
                ),
            ],
          ),
        ),
      );
}

import 'package:flutter/material.dart';
import '../../core/constants/app_colors.dart';
import '../../core/constants/app_text_styles.dart';
import '../../core/constants/legal.dart';

/// "Terms of Service · Privacy Policy"
class LegalLinks extends StatelessWidget {
  const LegalLinks({super.key});

  @override
  Widget build(BuildContext context) {
    return Wrap(
      alignment: WrapAlignment.center,
      children: [
        _link('Terms of Service', Legal.openTerms),
        _link('Privacy Policy', Legal.openPrivacy),
      ],
    );
  }

  Widget _link(String label, VoidCallback onPressed) => TextButton(
        onPressed: onPressed,
        child: Text(label,
            style: AppTextStyles.caption.copyWith(
                color: AppColors.primary,
                decoration: TextDecoration.underline,
                decorationColor: AppColors.primary)),
      );
}

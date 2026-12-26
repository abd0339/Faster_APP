import 'package:flutter/material.dart';
import 'package:url_launcher/url_launcher.dart';

import '../../core/constants/app_colors.dart';
import 'app_toast.dart';

/// Opens the phone app with [phone] filled in. On a computer without one the
/// number is shown instead.
class CallButton extends StatelessWidget {
  final String phone;

  /// Whom it calls, e.g. "Call the customer".
  final String label;

  const CallButton({super.key, required this.phone, required this.label});

  Future<void> _call(BuildContext context) async {
    final opened = await launchUrl(Uri(scheme: 'tel', path: phone))
        .catchError((_) => false);
    if (!opened && context.mounted) AppToast.info(context, '$label: $phone');
  }

  @override
  Widget build(BuildContext context) => IconButton(
        tooltip: label,
        onPressed: () => _call(context),
        style: IconButton.styleFrom(
          backgroundColor: AppColors.accent.withValues(alpha: 0.15),
          minimumSize: const Size(48, 48),
        ),
        icon: const Icon(Icons.phone_rounded, color: AppColors.accent),
      );
}

import 'package:flutter/material.dart';
import 'package:url_launcher/url_launcher.dart';

import '../../core/constants/app_colors.dart';
import '../../core/constants/app_text_styles.dart';
import 'app_toast.dart';

/// Lets the user call [phone] with the phone or with WhatsApp.
class CallButton extends StatelessWidget {
  final String phone;

  /// Whom it calls, e.g. "Call the customer".
  final String label;

  const CallButton({super.key, required this.phone, required this.label});

  @override
  Widget build(BuildContext context) => IconButton(
        tooltip: label,
        onPressed: () => showCallSheet(context, phone: phone, title: label),
        style: IconButton.styleFrom(
          backgroundColor: AppColors.accent.withValues(alpha: 0.15),
          minimumSize: const Size(48, 48),
        ),
        icon: const Icon(Icons.phone_rounded, color: AppColors.accent),
      );
}

Future<void> showCallSheet(BuildContext context,
    {required String phone, required String title}) {
  // On a computer nothing may open: the number is shown then.
  Future<void> open(BuildContext sheet, Uri link) async {
    Navigator.pop(sheet);
    final opened = await launchUrl(link, mode: LaunchMode.externalApplication)
        .catchError((_) => false);
    if (!opened && context.mounted) AppToast.info(context, '$title: $phone');
  }

  return showModalBottomSheet(
    context: context,
    backgroundColor: AppColors.surface,
    isScrollControlled: true,
    shape: const RoundedRectangleBorder(
      borderRadius: BorderRadius.vertical(top: Radius.circular(24)),
    ),
    builder: (sheet) => SafeArea(
      child: SingleChildScrollView(
        padding: const EdgeInsets.fromLTRB(12, 20, 12, 12),
        child: Column(mainAxisSize: MainAxisSize.min, children: [
          Text(title, style: AppTextStyles.headlineSmall),
          const SizedBox(height: 2),
          Text(phone, style: AppTextStyles.bodyMedium),
          const SizedBox(height: 12),
          _way(Icons.phone_rounded, AppColors.accent, 'Phone call',
              () => open(sheet, Uri(scheme: 'tel', path: phone))),
          _way(
              Icons.chat_rounded,
              const Color(0xFF25D366),
              'WhatsApp',
              () => open(
                  sheet,
                  Uri.https(
                      'wa.me', '/${phone.replaceAll(RegExp(r'\D'), '')}'))),
          Padding(
            padding: const EdgeInsets.all(12),
            child: Text('Both show them your own number.',
                style: AppTextStyles.caption),
          ),
        ]),
      ),
    ),
  );
}

Widget _way(IconData icon, Color color, String label, VoidCallback onTap) =>
    ListTile(
      onTap: onTap,
      shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(14)),
      leading: CircleAvatar(
        backgroundColor: color.withValues(alpha: 0.15),
        child: Icon(icon, color: color, size: 20),
      ),
      title: Text(label, style: AppTextStyles.labelLarge),
      trailing:
          const Icon(Icons.chevron_right_rounded, color: AppColors.textHint),
    );

import 'package:flutter/material.dart';
import '../../../core/constants/app_colors.dart';
import '../../../core/constants/app_spacing.dart';
import '../../../core/constants/app_text_styles.dart';
import '../../../shared/widgets/app_button.dart';
import '../../../shared/widgets/app_input.dart';

/// Asks why the store cannot fulfil an order. Returns the reason for the
/// customer, or null if the store changed its mind.
Future<String?> showRefuseOrderSheet(BuildContext context) {
  return showModalBottomSheet<String>(
    context: context,
    backgroundColor: AppColors.surface,
    isScrollControlled: true,
    shape: const RoundedRectangleBorder(
        borderRadius: BorderRadius.vertical(top: Radius.circular(24))),
    builder: (_) => const _RefuseOrderSheet(),
  );
}

class _RefuseOrderSheet extends StatefulWidget {
  const _RefuseOrderSheet();

  @override
  State<_RefuseOrderSheet> createState() => _RefuseOrderSheetState();
}

class _RefuseOrderSheetState extends State<_RefuseOrderSheet> {
  static const _reasons = [
    'An item has run out',
    'The store is too busy',
    'The store is closing',
  ];

  final _otherCtrl = TextEditingController();
  String? _selected;

  @override
  void dispose() {
    _otherCtrl.dispose();
    super.dispose();
  }

  String get _reason {
    final other = _otherCtrl.text.trim();
    return other.isNotEmpty ? other : _selected ?? '';
  }

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: EdgeInsets.fromLTRB(AppSpacing.xl, AppSpacing.xl, AppSpacing.xl,
          MediaQuery.of(context).viewInsets.bottom + AppSpacing.xl),
      child: SingleChildScrollView(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text("Can't make this order?", style: AppTextStyles.headlineMedium),
            const SizedBox(height: AppSpacing.xs),
            Text('The order will be cancelled and this reason shown to the customer.',
                style: AppTextStyles.bodyMedium),
            const SizedBox(height: AppSpacing.lg),
            Wrap(
              spacing: AppSpacing.sm,
              runSpacing: AppSpacing.sm,
              children: [
                for (final reason in _reasons)
                  ChoiceChip(
                    label: Text(reason),
                    selected: _selected == reason && _otherCtrl.text.isEmpty,
                    onSelected: (_) => setState(() {
                      _selected = reason;
                      _otherCtrl.clear();
                    }),
                  ),
              ],
            ),
            const SizedBox(height: AppSpacing.lg),
            AppInput(
              controller: _otherCtrl,
              hint: 'Or write another reason',
              maxLength: 200,
              counterText: '',
              onChanged: (_) => setState(() {}),
            ),
            const SizedBox(height: AppSpacing.xl),
            AppButton(
              label: 'Cancel This Order',
              icon: Icons.close_rounded,
              color: AppColors.error,
              onPressed: _reason.isEmpty
                  ? null
                  : () => Navigator.pop(context, _reason),
            ),
            Center(
              child: TextButton(
                onPressed: () => Navigator.pop(context),
                child: Text('Keep the order',
                    style: AppTextStyles.bodyMedium
                        .copyWith(color: AppColors.textHint)),
              ),
            ),
          ],
        ),
      ),
    );
  }
}

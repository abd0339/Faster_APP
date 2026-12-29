import 'package:flutter/material.dart';

import '../../../core/constants/app_colors.dart';
import '../../../core/constants/app_spacing.dart';
import '../../../core/constants/app_text_styles.dart';
import '../../../core/utils/money.dart';
import '../../../shared/widgets/app_input.dart';
import '../../../shared/widgets/dual_price_field.dart';
import '../../../shared/widgets/price.dart';
import '../../../shared/widgets/wrap_row.dart';

/// Records that a driver or a store has paid their commission. Null when the
/// admin changed their mind.
Future<({double amount, String reference})?> showSettleDialog(
  BuildContext context, {
  required String name,
  required num due,
}) =>
    showDialog(
      context: context,
      builder: (_) => _SettleDialog(name: name, due: due),
    );

class _SettleDialog extends StatefulWidget {
  final String name;
  final num due;

  const _SettleDialog({required this.name, required this.due});

  @override
  State<_SettleDialog> createState() => _SettleDialogState();
}

class _SettleDialogState extends State<_SettleDialog> {
  final _formKey = GlobalKey<FormState>();
  final _amountCtrl = TextEditingController();
  final _referenceCtrl = TextEditingController();

  // The field for pounds is filled when it is built.
  int _filled = 0;

  @override
  void dispose() {
    _amountCtrl.dispose();
    _referenceCtrl.dispose();
    super.dispose();
  }

  void _confirm() {
    if (!_formKey.currentState!.validate()) return;
    Navigator.pop(context, (
      amount: double.parse(_amountCtrl.text.trim()),
      reference: _referenceCtrl.text.trim(),
    ));
  }

  @override
  Widget build(BuildContext context) {
    return AlertDialog(
      backgroundColor: AppColors.surface,
      insetPadding: const EdgeInsets.all(AppSpacing.lg),
      shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(20)),
      title: Text('Settle ${widget.name}', style: AppTextStyles.headlineMedium),
      content: SingleChildScrollView(
        child: Form(
          key: _formKey,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              WrapRow(children: [
                Text('Commission due', style: AppTextStyles.bodyMedium),
                Price(widget.due,
                    align: CrossAxisAlignment.end, style: AppTextStyles.price),
              ]),
              Align(
                alignment: Alignment.centerRight,
                child: TextButton(
                  onPressed: () => setState(() {
                    _amountCtrl.text = widget.due.toStringAsFixed(2);
                    _filled++;
                  }),
                  child: const Text('They paid all of it'),
                ),
              ),
              DualPriceField(
                key: ValueKey(_filled),
                controller: _amountCtrl,
                label: 'Paid',
                due: widget.due,
                stacked: true,
                validator: (text) {
                  final amount = double.tryParse(text?.trim() ?? '');
                  if (amount == null || amount <= 0) return 'Enter the amount';
                  return amount > widget.due
                      ? 'More than the ${money(widget.due)} due'
                      : null;
                },
              ),
              const SizedBox(height: AppSpacing.md),
              AppInput(
                controller: _referenceCtrl,
                hint: 'e.g. OMT-12345',
                label: 'Payment Reference',
                prefixIcon: Icons.receipt_outlined,
                validator: (text) => text == null || text.trim().isEmpty
                    ? 'Enter the number of the receipt'
                    : null,
              ),
            ],
          ),
        ),
      ),
      actions: [
        TextButton(
          onPressed: () => Navigator.pop(context),
          child: Text('Cancel',
              style: AppTextStyles.labelLarge
                  .copyWith(color: AppColors.textSecondary)),
        ),
        TextButton(
          onPressed: _confirm,
          child: Text('Confirm',
              style:
                  AppTextStyles.labelLarge.copyWith(color: AppColors.accent)),
        ),
      ],
    );
  }
}

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../../core/constants/app_colors.dart';
import '../../core/constants/app_spacing.dart';
import '../../core/constants/app_text_styles.dart';
import '../../core/services/exchange_rate_service.dart';
import '../../core/utils/currency_input_formatter.dart';
import '../../core/utils/money.dart';
import 'app_input.dart';
import 'price.dart';
import 'wrap_row.dart';

/// A price typed in dollars or in pounds. Each field fills the other one with
/// the admin's rate. Only the dollars, in [controller], are saved.
class DualPriceField extends StatefulWidget {
  final TextEditingController controller;

  /// For example "Price".
  final String label;
  final String? Function(String?)? validator;

  /// An amount in dollars that is also shown in pounds. Those pounds are
  /// rounded; whoever types them means exactly this amount.
  final num? due;

  /// One field below the other, for a narrow place such as a dialog.
  final bool stacked;

  const DualPriceField({
    super.key,
    required this.controller,
    required this.label,
    this.validator,
    this.due,
    this.stacked = false,
  });

  @override
  State<DualPriceField> createState() => _DualPriceFieldState();
}

class _DualPriceFieldState extends State<DualPriceField> {
  final _lbpCtrl = TextEditingController();
  final _rate = ExchangeRateService.instance.rate;

  // The other one follows when the admin changes the rate.
  bool _typedPounds = false;
  bool _loading = false;

  @override
  void initState() {
    super.initState();
    _rate.addListener(_convert);
    _convert();
    _load();
  }

  @override
  void dispose() {
    _rate.removeListener(_convert);
    _lbpCtrl.dispose();
    super.dispose();
  }

  Future<void> _load({bool now = false}) async {
    _loading = true;
    await ExchangeRateService.instance.ensure(now: now);
    if (mounted) setState(() => _loading = false);
  }

  void _convert() {
    final rate = _rate.value;
    if (rate == null) return;
    if (_typedPounds) {
      final lbp = int.tryParse(_lbpCtrl.text.replaceAll(',', ''));
      final due = widget.due;
      final usd = lbp == null
          ? null
          : due != null && lbp == poundsOf(due, rate)
              ? due
              : lbp / rate;
      widget.controller.text = usd?.toStringAsFixed(2) ?? '';
    } else {
      final usd = double.tryParse(widget.controller.text);
      _lbpCtrl.text = usd == null ? '' : grouped(poundsOf(usd, rate));
    }
  }

  void _typed({required bool pounds}) {
    _typedPounds = pounds;
    _convert();
  }

  @override
  Widget build(BuildContext context) {
    return RateBuilder(builder: (context, rate) {
      final dollars = AppInput(
        controller: widget.controller,
        hint: '0.00',
        label: 'In dollars',
        keyboardType: const TextInputType.numberWithOptions(decimal: true),
        inputFormatters: [CurrencyInputFormatter.usd()],
        // Also keeps a long number from becoming infinite.
        maxLength: 10,
        counterText: '',
        validator: widget.validator,
        onChanged: (_) => _typed(pounds: false),
      );
      final pounds = AppInput(
        controller: _lbpCtrl,
        hint: '0',
        label: 'In LBP',
        enabled: rate != null,
        keyboardType: TextInputType.number,
        inputFormatters: const [GroupedNumberFormatter()],
        maxLength: 15,
        counterText: '',
        onChanged: (_) => _typed(pounds: true),
      );
      // Large letters need the whole width.
      final narrow =
          widget.stacked || MediaQuery.textScalerOf(context).scale(1) > 1.3;
      return Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          WrapRow(children: [
            Text(widget.label, style: AppTextStyles.labelLarge),
            _rateLine(rate),
          ]),
          const SizedBox(height: AppSpacing.md),
          if (narrow) ...[
            dollars,
            const SizedBox(height: AppSpacing.md),
            pounds,
          ] else
            Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
              Expanded(flex: 6, child: dollars),
              const Padding(
                padding: EdgeInsets.fromLTRB(6, 18, 6, 0),
                child: Icon(Icons.sync_alt_rounded,
                    size: 18, color: AppColors.textHint),
              ),
              Expanded(flex: 7, child: pounds),
            ]),
        ],
      );
    });
  }

  Widget _rateLine(double? rate) {
    if (rate == null && !_loading) {
      return Wrap(crossAxisAlignment: WrapCrossAlignment.center, children: [
        Text('The LBP rate could not be loaded.',
            style: AppTextStyles.bodySmall.copyWith(color: AppColors.warning)),
        TextButton(
          onPressed: () {
            _load(now: true);
            setState(() {}); // it says that it is loading
          },
          child: const Text('Try again'),
        ),
      ]);
    }
    return Row(mainAxisSize: MainAxisSize.min, children: [
      const Icon(Icons.currency_exchange_rounded,
          size: 14, color: AppColors.primary),
      const SizedBox(width: 6),
      Flexible(
        child: Text(rate == null ? 'Loading the LBP rate...' : rateText(rate),
            style: AppTextStyles.bodySmall),
      ),
    ]);
  }
}

/// Whole numbers with a comma after every three digits, while typing.
class GroupedNumberFormatter extends TextInputFormatter {
  const GroupedNumberFormatter();

  static final _notADigit = RegExp(r'\D');

  @override
  TextEditingValue formatEditUpdate(
      TextEditingValue oldValue, TextEditingValue newValue) {
    var digits = newValue.text.replaceAll(_notADigit, '');
    final cursor = newValue.selection.end.clamp(0, newValue.text.length);
    var before =
        newValue.text.substring(0, cursor).replaceAll(_notADigit, '').length;

    // Deleting a comma alone would put it straight back: take the digit too.
    final deletedComma = oldValue.text.length == newValue.text.length + 1 &&
        oldValue.text.replaceAll(_notADigit, '') == digits;
    if (deletedComma && before > 0) {
      digits = digits.replaceRange(before - 1, before, '');
      before--;
    }
    if (digits.isEmpty) return TextEditingValue.empty;

    final text =
        digits.replaceAllMapped(RegExp(r'\B(?=(\d{3})+(?!\d))'), (_) => ',');
    var offset = 0;
    for (var seen = 0; seen < before && offset < text.length; offset++) {
      if (text[offset] != ',') seen++;
    }
    return TextEditingValue(
        text: text, selection: TextSelection.collapsed(offset: offset));
  }
}

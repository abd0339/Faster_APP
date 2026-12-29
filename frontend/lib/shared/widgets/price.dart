import 'package:flutter/material.dart';

import '../../core/constants/app_spacing.dart';
import '../../core/constants/app_text_styles.dart';
import '../../core/services/exchange_rate_service.dart';
import '../../core/utils/money.dart';

/// Builds with today's USD/LBP rate and again whenever it changes. Null while
/// it is not known.
class RateBuilder extends StatefulWidget {
  final Widget Function(BuildContext context, double? rate) builder;

  const RateBuilder({super.key, required this.builder});

  @override
  State<RateBuilder> createState() => _RateBuilderState();
}

class _RateBuilderState extends State<RateBuilder> {
  @override
  void initState() {
    super.initState();
    ExchangeRateService.instance.ensure();
  }

  @override
  Widget build(BuildContext context) => ValueListenableBuilder(
        valueListenable: ExchangeRateService.instance.rate,
        builder: (context, rate, _) => widget.builder(context, rate),
      );
}

/// An amount in dollars with the same in pounds below it, so that everybody
/// can pay in what they have.
class Price extends StatelessWidget {
  final Object? usd;
  final TextStyle? style;
  final CrossAxisAlignment align;

  /// The price without the offer. It is shown crossed out when it is higher.
  final num? was;

  /// The order the amount belongs to. It keeps the rate of its own day; an
  /// order from before that was saved shows only dollars.
  final Map? order;

  const Price(
    this.usd, {
    super.key,
    this.was,
    this.order,
    this.style,
    this.align = CrossAxisAlignment.start,
  });

  @override
  Widget build(BuildContext context) => order == null
      ? RateBuilder(builder: (_, rate) => _amounts(rate))
      : _amounts(order!['exchangeRate']);

  Widget _amounts(Object? rate) {
    final lbp = pounds(usd, rate);
    final now = Text(money(usd), style: style ?? AppTextStyles.priceSmall);
    final isLower = was != null && was! > numberOf(usd);
    return Column(
      mainAxisSize: MainAxisSize.min,
      crossAxisAlignment: align,
      children: [
        if (isLower)
          Wrap(
            spacing: AppSpacing.sm,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              now,
              Text(
                money(was),
                semanticsLabel: 'instead of ${money(was)}',
                style: AppTextStyles.bodyMedium
                    .copyWith(decoration: TextDecoration.lineThrough),
              ),
            ],
          )
        else
          now,
        if (lbp != null) Text(lbp, style: AppTextStyles.bodySmall),
      ],
    );
  }
}

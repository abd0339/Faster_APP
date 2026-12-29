import 'package:flutter/material.dart';

import '../../core/constants/app_colors.dart';
import '../../core/constants/app_motion.dart';
import '../../core/constants/app_spacing.dart';
import '../../core/constants/app_text_styles.dart';
import '../../core/utils/dates.dart';
import '../../core/utils/order_status.dart';
import 'glass_card.dart';
import 'order_contents.dart';
import 'price.dart';
import 'status_badge.dart';
import 'wrap_row.dart';

/// An order in a list, the same for its customer, driver, store and the
/// admin: what it is, how far it is, and its amounts in both currencies.
class OrderCard extends StatelessWidget {
  final Map<String, dynamic> order;

  /// For example the store's name. The tracking code is below it.
  final String? title;

  /// A short mark next to the title, for example "Phone order".
  final String? tag;
  final VoidCallback? onTap;

  /// Which amounts matter to this reader, for example "Collect".
  final List<(String label, Object? usd)>? amounts;

  /// Next to the amounts, for example a cancel button.
  final Widget? action;

  /// Below everything else.
  final List<Widget> children;

  /// Only what it is and how far, for the home screen.
  final bool brief;

  const OrderCard({
    super.key,
    required this.order,
    this.title,
    this.tag,
    this.onTap,
    this.amounts,
    this.action,
    this.children = const [],
    this.brief = false,
  });

  static bool isRide(Map order) => order['orderType'] == 'MOBILITY';

  static String nameOf(Map order) =>
      order['storeName'] as String? ??
      (isRide(order)
          ? 'Ride'
          : order['hasStore'] == false
              ? 'Parcel'
              : 'Store order');

  static IconData iconOf(Map order) => isRide(order)
      ? Icons.directions_car_filled_rounded
      : order['hasStore'] == false
          ? Icons.inventory_2_rounded
          : Icons.storefront_rounded;

  @override
  Widget build(BuildContext context) {
    final status = order['status'] as String? ?? '';
    final color = StatusBadge.colorOf(status);
    final isOver = status == 'DELIVERED' || status == 'CANCELLED';
    final tracking = order['trackingCode'] as String? ?? '';
    final created = localTime(order['createdAt']);
    final address =
        order['deliveryAddress'] ?? order['offlineCustomerLandmark'];

    return GlassCard(
      onTap: onTap,
      padding: const EdgeInsets.all(AppSpacing.lg),
      borderColor: isOver ? null : color.withValues(alpha: 0.45),
      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
          _KindIcon(icon: iconOf(order), color: color, glows: !isOver),
          const SizedBox(width: AppSpacing.md),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                WrapRow(children: [
                  Text(title ?? tracking, style: AppTextStyles.labelLarge),
                  StatusBadge(status: status, isRide: isRide(order)),
                ]),
                const SizedBox(height: 2),
                Text(
                  [
                    if (tag != null) tag!,
                    if (title != null) tracking,
                    if (created != null) moment(created),
                  ].join(' · '),
                  style: AppTextStyles.bodySmall,
                ),
              ],
            ),
          ),
        ]),
        if (!isOver && status != 'DISPUTED') ...[
          const SizedBox(height: AppSpacing.md),
          OrderProgressBar(order: order),
        ],
        if (!brief) ..._details(address),
        ...children,
      ]),
    );
  }

  List<Widget> _details(Object? address) => [
        OrderContents(order: order),
        if (address is String && address.isNotEmpty) ...[
          const SizedBox(height: AppSpacing.sm),
          Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
            const Padding(
              padding: EdgeInsets.only(top: 3),
              child: Icon(Icons.place_outlined,
                  size: 14, color: AppColors.textHint),
            ),
            const SizedBox(width: 6),
            Expanded(
              child: Text(address,
                  style: AppTextStyles.bodyMedium,
                  maxLines: 2,
                  overflow: TextOverflow.ellipsis),
            ),
          ]),
        ],
        const SizedBox(height: AppSpacing.md),
        SizedBox(
          width: double.infinity,
          child: Wrap(
            alignment: WrapAlignment.spaceBetween,
            crossAxisAlignment: WrapCrossAlignment.end,
            spacing: AppSpacing.lg,
            runSpacing: AppSpacing.sm,
            children: [
              for (final (label, usd)
                  in amounts ?? [('Total', order['grandTotal'])])
                Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(label, style: AppTextStyles.caption),
                    Price(usd, order: order),
                  ],
                ),
              if (action != null) action!,
            ],
          ),
        ),
      ];
}

class _KindIcon extends StatelessWidget {
  final IconData icon;
  final Color color;
  final bool glows;

  const _KindIcon(
      {required this.icon, required this.color, required this.glows});

  @override
  Widget build(BuildContext context) => Container(
        width: 44,
        height: 44,
        decoration: BoxDecoration(
          gradient: LinearGradient(
            colors: [
              color.withValues(alpha: 0.28),
              color.withValues(alpha: 0.08)
            ],
            begin: Alignment.topLeft,
            end: Alignment.bottomRight,
          ),
          borderRadius: BorderRadius.circular(14),
          boxShadow: glows
              ? [
                  BoxShadow(
                      color: color.withValues(alpha: 0.25), blurRadius: 14)
                ]
              : null,
        ),
        child: Icon(icon, color: color, size: 22),
      );
}

/// How far an order is: one piece for every step, the one of now glowing.
class OrderProgressBar extends StatelessWidget {
  final Map<String, dynamic> order;

  const OrderProgressBar({super.key, required this.order});

  @override
  Widget build(BuildContext context) {
    final steps = orderSteps(order);
    final now = steps.indexOf(order['status'] as String? ?? '');
    final color = StatusBadge.colorOf(order['status'] as String? ?? '');
    return Semantics(
      label: 'Step ${now + 1} of ${steps.length}',
      child: Row(children: [
        for (var i = 0; i < steps.length; i++) ...[
          if (i > 0) const SizedBox(width: 4),
          Expanded(
            child: AnimatedContainer(
              duration: AppMotion.transitionDuration,
              height: 4,
              decoration: BoxDecoration(
                color: i > now
                    ? AppColors.glassBorder
                    : color.withValues(alpha: i == now ? 1 : 0.55),
                borderRadius: BorderRadius.circular(2),
                boxShadow: i == now
                    ? [
                        BoxShadow(
                            color: color.withValues(alpha: 0.6), blurRadius: 8)
                      ]
                    : null,
              ),
            ),
          ),
        ],
      ]),
    );
  }
}

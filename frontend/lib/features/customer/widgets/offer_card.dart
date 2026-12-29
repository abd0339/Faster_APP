import 'package:flutter/material.dart';

import '../../../core/constants/app_colors.dart';
import '../../../core/constants/app_spacing.dart';
import '../../../core/constants/app_text_styles.dart';
import '../../../core/utils/money.dart';
import '../../../shared/widgets/app_picture.dart';
import '../../../shared/widgets/glass_card.dart';
import '../models/store_cards.dart';
import 'store_labels.dart';

/// An offer: what it is, what is in it, what it costs and who sells it.
class OfferCard extends StatelessWidget {
  final StoreOffer offer;
  final VoidCallback onTap;

  /// Off on the page of the store itself.
  final bool showStore;

  const OfferCard({
    super.key,
    required this.offer,
    required this.onTap,
    this.showStore = true,
  });

  @override
  Widget build(BuildContext context) {
    final store = offer.store;
    return GlassCard(
      padding: EdgeInsets.zero,
      onTap: onTap,
      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        SizedBox(
          height: 120,
          child: Stack(fit: StackFit.expand, children: [
            AppPicture(url: offer.imageUrl, icon: Icons.local_offer_outlined),
            Positioned(
              top: AppSpacing.md,
              left: AppSpacing.md,
              right: AppSpacing.md,
              child: Align(
                  alignment: Alignment.topLeft, child: OfferBadge(offer.label)),
            ),
          ]),
        ),
        Padding(
          padding: const EdgeInsets.all(AppSpacing.md),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(offer.title,
                  style: AppTextStyles.labelLarge,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis),
              Text(offer.contents,
                  style: AppTextStyles.bodyMedium,
                  maxLines: 2,
                  overflow: TextOverflow.ellipsis),
              if (offer.isCombo || offer.cheapest != null) ...[
                const SizedBox(height: AppSpacing.xs),
                OfferPrice(offer: offer),
              ],
              const SizedBox(height: AppSpacing.sm),
              if (showStore)
                Text(store.name,
                    style: AppTextStyles.bodyMedium
                        .copyWith(color: AppColors.primary),
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis),
              Wrap(
                  spacing: AppSpacing.md,
                  runSpacing: AppSpacing.xs,
                  children: [
                    IconNote(Icons.schedule_rounded,
                        'Ready in ${offer.prepMinutes} min'),
                    if (!store.isOpen)
                      const IconNote(Icons.do_not_disturb_on_outlined, 'Closed',
                          color: AppColors.error),
                  ]),
            ],
          ),
        ),
      ]),
    );
  }
}

/// The price of a combination, or of the cheapest item of the offer, and,
/// crossed out, the price without the offer.
class OfferPrice extends StatelessWidget {
  final StoreOffer offer;

  const OfferPrice({super.key, required this.offer});

  @override
  Widget build(BuildContext context) {
    final item = offer.cheapest;
    final normal = item?.price ?? offer.normalPrice ?? 0;
    final now = item?.offerPrice ?? offer.offerPrice ?? normal;
    return Wrap(
      spacing: AppSpacing.sm,
      crossAxisAlignment: WrapCrossAlignment.center,
      children: [
        if (item != null && offer.items.length > 1)
          Text('From', style: AppTextStyles.bodyMedium),
        Text(money(now), style: AppTextStyles.price),
        if (now < normal)
          Text(
            money(normal),
            semanticsLabel: 'instead of ${money(normal)}',
            style: AppTextStyles.bodyMedium.copyWith(
                decoration: TextDecoration.lineThrough,
                decorationColor: AppColors.textSecondary),
          ),
      ],
    );
  }
}

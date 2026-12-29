import 'package:flutter/material.dart';

import '../../../core/constants/app_colors.dart';
import '../../../core/constants/app_spacing.dart';
import '../../../core/constants/app_text_styles.dart';
import '../../../shared/widgets/app_picture.dart';
import '../../../shared/widgets/glass_card.dart';
import '../../../shared/widgets/profile_avatar.dart';
import '../models/store_cards.dart';
import 'store_labels.dart';

/// A store in the list: cover, offer badge, name, rating and time.
class StoreCard extends StatelessWidget {
  final StoreSummary store;
  final VoidCallback onTap;

  const StoreCard({super.key, required this.store, required this.onTap});

  @override
  Widget build(BuildContext context) {
    final offer = store.offerLabel;
    return GlassCard(
      padding: EdgeInsets.zero,
      onTap: onTap,
      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        SizedBox(
          height: 140,
          child: Stack(fit: StackFit.expand, children: [
            AppPicture(url: store.coverUrl, icon: Icons.storefront_rounded),
            if (!store.isOpen)
              ColoredBox(
                color: AppColors.background.withValues(alpha: 0.65),
                child: Center(
                  child: Text('Closed', style: AppTextStyles.headlineSmall),
                ),
              ),
            Positioned(
              top: AppSpacing.md,
              left: AppSpacing.md,
              right: AppSpacing.md,
              child: Wrap(
                  spacing: AppSpacing.sm,
                  runSpacing: AppSpacing.xs,
                  children: [
                    if (offer != null) OfferBadge(offer),
                    if (store.isNew) const _NewBadge(),
                  ]),
            ),
          ]),
        ),
        Padding(
          padding: const EdgeInsets.all(AppSpacing.md),
          child: Row(children: [
            ProfileAvatar(
                photoUrl: store.photoUrl, icon: Icons.store_rounded, size: 48),
            const SizedBox(width: AppSpacing.md),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(store.name,
                      style: AppTextStyles.headlineSmall,
                      maxLines: 2,
                      overflow: TextOverflow.ellipsis),
                  const SizedBox(height: AppSpacing.xs),
                  Wrap(
                    spacing: AppSpacing.md,
                    runSpacing: AppSpacing.xs,
                    children: [
                      RatingNote(
                          rating: store.rating, count: store.ratingCount),
                      if (store.tooFar)
                        const IconNote(
                            Icons.location_off_outlined, 'Too far for delivery',
                            color: AppColors.warning)
                      else
                        IconNote(Icons.schedule_rounded, store.time),
                      if (store.freeDelivery)
                        const IconNote(
                            Icons.delivery_dining_rounded, 'Free delivery',
                            color: AppColors.accent),
                    ],
                  ),
                ],
              ),
            ),
          ]),
        ),
      ]),
    );
  }
}

class _NewBadge extends StatelessWidget {
  const _NewBadge();

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(
          horizontal: AppSpacing.md, vertical: AppSpacing.xs),
      decoration: BoxDecoration(
        color: AppColors.background.withValues(alpha: 0.8),
        borderRadius: BorderRadius.circular(8),
        border: Border.all(color: AppColors.primary),
      ),
      child: Text('NEW',
          style: AppTextStyles.labelMedium.copyWith(color: AppColors.primary)),
    );
  }
}

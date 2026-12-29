import 'package:flutter/material.dart';

import '../../../core/constants/app_colors.dart';
import '../../../core/constants/app_spacing.dart';
import '../../../core/constants/app_text_styles.dart';
import '../../../core/utils/dates.dart';
import '../../../core/utils/money.dart';
import '../../../shared/widgets/app_button.dart';
import '../../../shared/widgets/app_picture.dart';
import '../../../shared/widgets/profile_avatar.dart';
import '../models/cart_item.dart';
import '../models/store_cards.dart';
import 'add_to_cart.dart';
import 'offer_card.dart';
import 'store_labels.dart';

/// Everything about an offer. Returns true when the customer goes on with it;
/// a combination is in the cart then.
Future<bool> showOfferDetails(BuildContext context, StoreOffer offer,
    {bool inStore = false}) async {
  final goOn = await showModalBottomSheet<bool>(
    context: context,
    isScrollControlled: true,
    backgroundColor: AppColors.surface,
    clipBehavior: Clip.antiAlias,
    shape: const RoundedRectangleBorder(
      borderRadius: BorderRadius.vertical(top: Radius.circular(24)),
    ),
    builder: (_) => _OfferDetails(offer: offer, inStore: inStore),
  );
  if (goOn != true || !context.mounted) return false;
  if (!offer.isCombo || !offer.store.isOpen) return true;
  return addToCart(
    context,
    [
      for (final part in offer.items)
        CartItem(
          itemId: part.id,
          name: part.name,
          price: part.price,
          imageUrl: part.imageUrl,
          quantity: part.quantity,
        ),
    ],
    storeId: offer.store.id,
    storeName: offer.store.name,
  );
}

class _OfferDetails extends StatelessWidget {
  final StoreOffer offer;
  final bool inStore;

  const _OfferDetails({required this.offer, required this.inStore});

  @override
  Widget build(BuildContext context) {
    final store = offer.store;
    final description = offer.description;
    final endDate = offer.endDate;
    final canAdd = offer.isCombo && store.isOpen;
    return ConstrainedBox(
      constraints:
          BoxConstraints(maxHeight: MediaQuery.sizeOf(context).height * 0.9),
      child: Column(mainAxisSize: MainAxisSize.min, children: [
        Flexible(
          child: SingleChildScrollView(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                SizedBox(
                  height: 180,
                  child: Stack(fit: StackFit.expand, children: [
                    AppPicture(
                        url: offer.imageUrl, icon: Icons.local_offer_outlined),
                    Positioned(
                      left: AppSpacing.lg,
                      bottom: AppSpacing.md,
                      child: OfferBadge(offer.label),
                    ),
                    Positioned(
                      top: AppSpacing.sm,
                      right: AppSpacing.sm,
                      child: IconButton.filled(
                        tooltip: 'Close',
                        style: IconButton.styleFrom(
                            backgroundColor:
                                AppColors.background.withValues(alpha: 0.7),
                            foregroundColor: AppColors.textPrimary),
                        onPressed: () => Navigator.pop(context),
                        icon: const Icon(Icons.close_rounded),
                      ),
                    ),
                  ]),
                ),
                Padding(
                  padding: const EdgeInsets.all(AppSpacing.xl),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(offer.title, style: AppTextStyles.headlineMedium),
                      if (description != null && description.isNotEmpty) ...[
                        const SizedBox(height: AppSpacing.xs),
                        Text(description, style: AppTextStyles.bodyMedium),
                      ],
                      if (offer.isCombo) ...[
                        const SizedBox(height: AppSpacing.sm),
                        OfferPrice(offer: offer),
                      ],
                      const SizedBox(height: AppSpacing.lg),
                      Row(children: [
                        ProfileAvatar(
                            photoUrl: store.photoUrl,
                            icon: Icons.store_rounded,
                            size: 40),
                        const SizedBox(width: AppSpacing.md),
                        Expanded(
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Text(store.name, style: AppTextStyles.labelLarge),
                              RatingNote(
                                  rating: store.rating,
                                  count: store.ratingCount),
                            ],
                          ),
                        ),
                      ]),
                      const SizedBox(height: AppSpacing.lg),
                      Wrap(
                        spacing: AppSpacing.lg,
                        runSpacing: AppSpacing.sm,
                        children: [
                          IconNote(Icons.schedule_rounded,
                              'Ready in ${offer.prepMinutes} min'),
                          IconNote(Icons.delivery_dining_rounded,
                              'With you in ${store.time}'),
                          if (endDate != null)
                            IconNote(Icons.event_rounded,
                                'Until ${shortDate(endDate)}'),
                        ],
                      ),
                      const SizedBox(height: AppSpacing.xl),
                      Text(offer.isCombo ? 'What is in it' : 'What it is for',
                          style: AppTextStyles.headlineSmall),
                      const SizedBox(height: AppSpacing.sm),
                      if (offer.items.isEmpty)
                        Text(offer.contents, style: AppTextStyles.bodyLarge),
                      for (final part in offer.items) _part(part),
                      const SizedBox(height: AppSpacing.md),
                      Text(
                        'The discount is taken off in your cart, by itself. '
                        'An order gets one offer: the one that saves you the '
                        'most.',
                        style: AppTextStyles.bodySmall,
                      ),
                    ],
                  ),
                ),
              ],
            ),
          ),
        ),
        SafeArea(
          top: false,
          child: Padding(
            padding: const EdgeInsets.fromLTRB(
                AppSpacing.xl, AppSpacing.sm, AppSpacing.xl, AppSpacing.lg),
            child: Column(children: [
              if (!store.isOpen) ...[
                const IconNote(Icons.do_not_disturb_on_outlined,
                    'This store is closed now',
                    color: AppColors.error),
                const SizedBox(height: AppSpacing.sm),
              ],
              AppButton(
                label: canAdd
                    ? 'Add to cart'
                    : inStore
                        ? 'Got it'
                        : 'Go to the store',
                icon: canAdd
                    ? Icons.add_shopping_cart_rounded
                    : inStore
                        ? Icons.check_rounded
                        : Icons.storefront_rounded,
                onPressed: () => Navigator.pop(context, canAdd || !inStore),
              ),
            ]),
          ),
        ),
      ]),
    );
  }

  Widget _part(OfferPart part) {
    final offerPrice = part.offerPrice;
    return Padding(
      padding: const EdgeInsets.only(bottom: AppSpacing.sm),
      child: Row(children: [
        ClipRRect(
          borderRadius: BorderRadius.circular(8),
          child: SizedBox.square(
              dimension: 48, child: AppPicture(url: part.imageUrl)),
        ),
        const SizedBox(width: AppSpacing.md),
        Expanded(
          child: Text(
              offer.isCombo ? '${part.quantity} × ${part.name}' : part.name,
              style: AppTextStyles.bodyLarge),
        ),
        const SizedBox(width: AppSpacing.sm),
        Column(crossAxisAlignment: CrossAxisAlignment.end, children: [
          Text(money(offerPrice ?? part.price * part.quantity),
              style: offerPrice != null
                  ? AppTextStyles.priceSmall
                  : AppTextStyles.bodyMedium),
          if (offerPrice != null)
            Text(money(part.price),
                semanticsLabel: 'instead of ${money(part.price)}',
                style: AppTextStyles.bodySmall
                    .copyWith(decoration: TextDecoration.lineThrough)),
        ]),
      ]),
    );
  }
}

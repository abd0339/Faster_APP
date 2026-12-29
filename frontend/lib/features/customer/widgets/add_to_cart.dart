import 'package:flutter/material.dart';

import '../../../core/constants/app_colors.dart';
import '../../../core/constants/app_spacing.dart';
import '../../../core/constants/app_text_styles.dart';
import '../../../shared/widgets/app_button.dart';
import '../models/cart_item.dart';
import '../services/cart_service.dart';

/// Puts [items] in the cart. A cart holds one store: when it has items of
/// another one, the customer decides. False when nothing was added.
Future<bool> addToCart(BuildContext context, List<CartItem> items,
    {required int storeId, required String storeName}) async {
  final cart = CartService.instance;
  if (cart.merchantId != null && cart.merchantId != storeId) {
    if (!await _startNewCart(context, cart.merchantName ?? 'another store')) {
      return false;
    }
    cart.clear();
  }
  for (final item in items) {
    cart.addItem(item, storeId, storeName);
  }
  return true;
}

Future<bool> _startNewCart(BuildContext context, String otherStore) async {
  final answer = await showModalBottomSheet<bool>(
    context: context,
    isScrollControlled: true,
    backgroundColor: AppColors.surface,
    shape: const RoundedRectangleBorder(
      borderRadius: BorderRadius.vertical(top: Radius.circular(24)),
    ),
    builder: (ctx) => SafeArea(
      child: SingleChildScrollView(
        padding: const EdgeInsets.all(AppSpacing.xl),
        child: Column(mainAxisSize: MainAxisSize.min, children: [
          const Icon(Icons.warning_amber_rounded,
              color: AppColors.warning, size: 40),
          const SizedBox(height: AppSpacing.lg),
          Text('Start a new cart?', style: AppTextStyles.headlineMedium),
          const SizedBox(height: AppSpacing.sm),
          Text(
            'Your cart has items from "$otherStore". '
            'Starting a new order will clear your current cart.',
            style: AppTextStyles.bodyMedium,
            textAlign: TextAlign.center,
          ),
          const SizedBox(height: AppSpacing.xl),
          AppButton(
            label: 'Clear cart & continue',
            icon: Icons.refresh_rounded,
            color: AppColors.warning,
            textColor: AppColors.background,
            onPressed: () => Navigator.pop(ctx, true),
          ),
          const SizedBox(height: AppSpacing.md),
          TextButton(
            onPressed: () => Navigator.pop(ctx, false),
            child: Text('Keep current cart',
                style: AppTextStyles.labelLarge
                    .copyWith(color: AppColors.textHint)),
          ),
        ]),
      ),
    ),
  );
  return answer ?? false;
}

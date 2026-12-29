import 'package:flutter/material.dart';

import '../../core/constants/app_colors.dart';
import '../../core/constants/app_text_styles.dart';
import 'price.dart';

/// The delivery fee as the server computed it. Nobody can type it.
class DeliveryFeeBox extends StatelessWidget {
  final double? fee;
  final bool isLoading;
  final bool failed;

  /// Why the server does not deliver there, for example too far.
  final String? refusal;
  final VoidCallback onRetry;

  const DeliveryFeeBox({
    super.key,
    required this.fee,
    required this.isLoading,
    required this.failed,
    required this.refusal,
    required this.onRetry,
  });

  @override
  Widget build(BuildContext context) => Container(
        width: double.infinity,
        padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
        decoration: BoxDecoration(
          color: AppColors.glassWhite,
          borderRadius: BorderRadius.circular(14),
          border: Border.all(color: AppColors.glassBorder),
        ),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text('Delivery Fee', style: AppTextStyles.caption),
            const SizedBox(height: 4),
            if (isLoading)
              const SizedBox(
                height: 18,
                width: 18,
                child: CircularProgressIndicator(
                    strokeWidth: 2, color: AppColors.primary),
              )
            else if (refusal != null)
              Text(refusal!,
                  style:
                      AppTextStyles.caption.copyWith(color: AppColors.error))
            else if (failed)
              TextButton(
                  onPressed: onRetry, child: const Text('No fee. Try again'))
            else if (fee != null)
              Price(fee,
                  style: AppTextStyles.headlineSmall
                      .copyWith(color: AppColors.accent))
            else
              Text('Set both locations', style: AppTextStyles.caption),
          ],
        ),
      );
}

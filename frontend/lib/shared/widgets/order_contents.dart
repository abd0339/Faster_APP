import 'package:flutter/material.dart';
import '../../core/constants/app_colors.dart';
import '../../core/constants/app_text_styles.dart';

/// What a store order contains and the customer's note. Takes no space for
/// orders without either (rides, parcels).
class OrderContents extends StatelessWidget {
  final Map<String, dynamic> order;

  const OrderContents({super.key, required this.order});

  @override
  Widget build(BuildContext context) {
    final items = (order['items'] as List?) ?? const [];
    final notes = (order['customerNotes'] as String?)?.trim() ?? '';
    if (items.isEmpty && notes.isEmpty) return const SizedBox.shrink();

    return Padding(
      padding: const EdgeInsets.only(top: 8),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          for (final item in items)
            Text('${item['quantity']} × ${item['name']}',
                style: AppTextStyles.bodyMedium
                    .copyWith(color: AppColors.textPrimary)),
          if (notes.isNotEmpty)
            Text('Note: $notes',
                style:
                    AppTextStyles.bodyMedium.copyWith(color: AppColors.warning)),
        ],
      ),
    );
  }
}

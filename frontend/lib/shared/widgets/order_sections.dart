import 'package:flutter/material.dart';
import '../../core/constants/api_constants.dart';
import '../../core/constants/app_colors.dart';
import '../../core/constants/app_text_styles.dart';
import '../../core/services/api_service.dart';
import 'app_toast.dart';

/// Orders still moving first, then a "Past orders" heading and the finished
/// ones. Each order keeps its place (newest first) within its group.
/// A [String] in the result is a heading, anything else is an order.
List<Object> orderSections(List<dynamic> orders) {
  final active = <Object>[];
  final past = <Object>[];
  for (final order in orders) {
    final status = (order as Map)['status'];
    (status == 'DELIVERED' || status == 'CANCELLED' ? past : active).add(order);
  }
  return [
    ...active,
    if (past.isNotEmpty) 'Past orders',
    ...past,
  ];
}

class OrderSectionHeading extends StatelessWidget {
  const OrderSectionHeading(this.title, {super.key});

  final String title;

  @override
  Widget build(BuildContext context) => Padding(
        padding: const EdgeInsets.only(top: 12),
        child: Text(title, style: AppTextStyles.headlineSmall),
      );
}

/// Takes a cancelled order off this user's own list, after asking. The order
/// itself stays for the other side and the admin.
class RemoveOrderButton extends StatefulWidget {
  const RemoveOrderButton({
    super.key,
    required this.order,
    required this.onRemoved,
  });

  final Map<String, dynamic> order;
  final VoidCallback onRemoved;

  @override
  State<RemoveOrderButton> createState() => _RemoveOrderButtonState();
}

class _RemoveOrderButtonState extends State<RemoveOrderButton> {
  bool _busy = false;

  Future<void> _remove() async {
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: AppColors.surface,
        title: Text('Remove this order?', style: AppTextStyles.headlineSmall),
        content: Text(
          'Order ${widget.order['trackingCode'] ?? ''} will no longer show in '
          'your list.',
          style: AppTextStyles.bodyMedium,
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx, false),
            child: Text('Keep',
                style: AppTextStyles.bodyMedium
                    .copyWith(color: AppColors.textHint)),
          ),
          TextButton(
            onPressed: () => Navigator.pop(ctx, true),
            child: Text('Remove',
                style:
                    AppTextStyles.bodyMedium.copyWith(color: AppColors.error)),
          ),
        ],
      ),
    );
    if (ok != true || !mounted) return;
    setState(() => _busy = true);
    try {
      await ApiService.instance
          .patch(ApiConstants.hideOrder(widget.order['id'] as int));
      if (!mounted) return;
      AppToast.success(context, 'Order removed');
      widget.onRemoved();
    } catch (e) {
      if (!mounted) return;
      AppToast.error(context, ApiService.getErrorMessage(e));
    }
    if (mounted) setState(() => _busy = false);
  }

  @override
  Widget build(BuildContext context) => TextButton.icon(
        onPressed: _busy ? null : _remove,
        icon: const Icon(Icons.delete_outline_rounded,
            size: 16, color: AppColors.textHint),
        label: Text('Remove',
            style:
                AppTextStyles.caption.copyWith(color: AppColors.textHint)),
      );
}

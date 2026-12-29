import 'package:flutter/material.dart';

import '../../../core/constants/app_colors.dart';
import '../../../core/constants/app_spacing.dart';
import '../../../core/constants/app_text_styles.dart';
import '../../../core/services/order_chat.dart';
import '../../../core/utils/dates.dart';
import '../../../core/utils/money.dart';
import '../../../shared/widgets/call_button.dart';
import '../../../shared/widgets/profile_avatar.dart';
import '../../../shared/widgets/rating_ring.dart';
import '../../chat/chat_button.dart';
import '../../chat/chat_screen.dart';
import 'driver_tags.dart';

/// Who brings the order. [driver] is the profile of the order's overview.
Future<void> showDriverSheet(
  BuildContext context, {
  required Map<String, dynamic> driver,
  required OrderChat chat,
  required String trackingCode,
}) =>
    showModalBottomSheet(
      context: context,
      isScrollControlled: true,
      backgroundColor: AppColors.surface,
      shape: const RoundedRectangleBorder(
        borderRadius: BorderRadius.vertical(top: Radius.circular(28)),
      ),
      builder: (_) => _DriverSheet(
          driver: driver, chat: chat, trackingCode: trackingCode),
    );

class _DriverSheet extends StatelessWidget {
  final Map<String, dynamic> driver;
  final OrderChat chat;
  final String trackingCode;

  const _DriverSheet({
    required this.driver,
    required this.chat,
    required this.trackingCode,
  });

  @override
  Widget build(BuildContext context) {
    final name = driver['fullName'] as String? ?? 'Your driver';
    final photo = driver['photoUrl'] as String?;
    final phone = driver['phone'] as String?;
    final rating = (driver['averageRating'] as num? ?? 0).toDouble();
    final ratings = driver['ratingCount'] as int? ?? 0;
    final since = localTime(driver['since']);
    final vehicle = [driver['vehicleType'], driver['vehiclePlate']]
        .whereType<String>()
        .where((text) => text.isNotEmpty)
        .join(' · ');

    return SafeArea(
      child: SingleChildScrollView(
        padding: const EdgeInsets.fromLTRB(
            AppSpacing.xl, AppSpacing.md, AppSpacing.xl, AppSpacing.xl),
        child: Column(mainAxisSize: MainAxisSize.min, children: [
          Container(
            width: 40,
            height: 4,
            decoration: BoxDecoration(
              color: AppColors.glassBorder,
              borderRadius: BorderRadius.circular(2),
            ),
          ),
          const SizedBox(height: AppSpacing.xl),
          RatingRing(
            rating: ratings == 0 ? 0 : rating,
            child: ProfileAvatar(
              photoUrl: photo,
              icon: Icons.delivery_dining_rounded,
              size: 92,
              color: AppColors.driverColor,
            ),
          ),
          const SizedBox(height: AppSpacing.md),
          Text(name,
              textAlign: TextAlign.center, style: AppTextStyles.headlineLarge),
          if (vehicle.isNotEmpty)
            Text(vehicle, style: AppTextStyles.bodyMedium),
          const SizedBox(height: AppSpacing.xl),
          IntrinsicHeight(
            child: Row(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                _fact(grouped(driver['finishedOrders'] as num? ?? 0),
                    'finished orders'),
                const SizedBox(width: AppSpacing.sm),
                _fact(
                    ratings == 0 ? '-' : rating.toStringAsFixed(1),
                    ratings == 0
                        ? 'no ratings yet'
                        : ratings == 1
                            ? '1 rating'
                            : '${grouped(ratings)} ratings',
                    icon: Icons.star_rounded),
                const SizedBox(width: AppSpacing.sm),
                _fact(since == null ? '-' : timeSince(since), 'with Faster'),
              ],
            ),
          ),
          const SizedBox(height: AppSpacing.xl),
          _compliments(),
          const SizedBox(height: AppSpacing.xl),
          Row(children: [
            Expanded(
              child: ChatButton(
                chat: chat,
                label: 'Chat with ${name.split(' ').first}',
                trackingCode: trackingCode,
                quickReplies: customerQuickReplies,
                photoUrl: photo,
                phone: phone,
                wide: true,
              ),
            ),
            if (phone != null) ...[
              const SizedBox(width: AppSpacing.md),
              CallButton(phone: phone, label: 'Call your driver'),
            ],
          ]),
        ]),
      ),
    );
  }

  Widget _fact(String value, String label, {IconData? icon}) => Expanded(
        child: Container(
          padding: const EdgeInsets.symmetric(
              horizontal: AppSpacing.sm, vertical: AppSpacing.md),
          decoration: BoxDecoration(
            color: AppColors.glassWhite,
            borderRadius: BorderRadius.circular(16),
            border: Border.all(color: AppColors.glassBorder),
          ),
          child: Column(mainAxisAlignment: MainAxisAlignment.center, children: [
            FittedBox(
              fit: BoxFit.scaleDown,
              child: Row(children: [
                if (icon != null) ...[
                  Icon(icon, size: 18, color: AppColors.warning),
                  const SizedBox(width: 2),
                ],
                Text(value, style: AppTextStyles.headlineSmall),
              ]),
            ),
            const SizedBox(height: 2),
            Text(label,
                textAlign: TextAlign.center, style: AppTextStyles.caption),
          ]),
        ),
      );

  Widget _compliments() {
    final given = (driver['compliments'] as List? ?? const [])
        .cast<Map<String, dynamic>>()
        .where((c) => driverCompliments.containsKey(c['tag']))
        .toList();
    return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
      Text('What customers say', style: AppTextStyles.labelLarge),
      const SizedBox(height: AppSpacing.md),
      if (given.isEmpty)
        Text('No compliments yet. Yours can be the first.',
            style: AppTextStyles.bodyMedium)
      else
        Wrap(spacing: AppSpacing.sm, runSpacing: AppSpacing.sm, children: [
          for (final compliment in given)
            _compliment(driverCompliments[compliment['tag']]!,
                compliment['count'] as int? ?? 0),
        ]),
    ]);
  }

  Widget _compliment((String, IconData) tag, int count) => Container(
        padding: const EdgeInsets.fromLTRB(10, 8, 12, 8),
        decoration: BoxDecoration(
          color: AppColors.accent.withValues(alpha: 0.08),
          borderRadius: BorderRadius.circular(20),
          border: Border.all(color: AppColors.accent.withValues(alpha: 0.3)),
        ),
        child: Row(mainAxisSize: MainAxisSize.min, children: [
          Icon(tag.$2, size: 18, color: AppColors.accent),
          const SizedBox(width: 6),
          Flexible(
            child: Text(tag.$1,
                style: AppTextStyles.bodyMedium
                    .copyWith(color: AppColors.textPrimary)),
          ),
          const SizedBox(width: 6),
          Text('$count',
              style: AppTextStyles.labelMedium
                  .copyWith(color: AppColors.accent)),
        ]),
      );
}

import 'package:flutter/material.dart';

import '../../../core/constants/app_colors.dart';
import '../../../core/constants/app_spacing.dart';
import '../../../core/constants/app_text_styles.dart';

/// The offer in the corner of a picture, for example "30% OFF".
class OfferBadge extends StatelessWidget {
  final String label;

  const OfferBadge(this.label, {super.key});

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(
          horizontal: AppSpacing.md, vertical: AppSpacing.xs),
      decoration: BoxDecoration(
        color: AppColors.accent,
        borderRadius: BorderRadius.circular(8),
      ),
      child: Text(
        label,
        style: AppTextStyles.labelMedium
            .copyWith(color: AppColors.background, fontWeight: FontWeight.w700),
      ),
    );
  }
}

/// A small icon with a few words: a rating, a time, a note.
class IconNote extends StatelessWidget {
  final IconData icon;
  final String text;
  final Color color;

  const IconNote(this.icon, this.text,
      {super.key, this.color = AppColors.textSecondary});

  @override
  Widget build(BuildContext context) {
    return Row(mainAxisSize: MainAxisSize.min, children: [
      Icon(icon, size: 16, color: color),
      const SizedBox(width: AppSpacing.xs),
      Flexible(
        child: Text(text,
            style: AppTextStyles.bodySmall.copyWith(
                color:
                    color == AppColors.warning ? AppColors.textPrimary : color,
                fontWeight: FontWeight.w600)),
      ),
    ]);
  }
}

/// "4.6 (12)", or that nobody rated the store yet.
class RatingNote extends StatelessWidget {
  final double? rating;
  final int count;

  const RatingNote({super.key, required this.rating, required this.count});

  @override
  Widget build(BuildContext context) => rating == null
      ? const IconNote(Icons.star_border_rounded, 'No ratings yet',
          color: AppColors.textHint)
      : IconNote(Icons.star_rounded, '${rating!.toStringAsFixed(1)} ($count)',
          color: AppColors.warning);
}

/// Five stars, [value] of them full.
class StarRow extends StatelessWidget {
  final int value;
  final double size;

  const StarRow({super.key, required this.value, this.size = 16});

  @override
  Widget build(BuildContext context) {
    return Semantics(
      label: value == 1 ? '1 star' : '$value stars',
      child: ExcludeSemantics(
        child: Row(mainAxisSize: MainAxisSize.min, children: [
          for (var star = 1; star <= 5; star++)
            Icon(star <= value ? Icons.star_rounded : Icons.star_border_rounded,
                size: size,
                color: star <= value ? AppColors.warning : AppColors.textHint),
        ]),
      ),
    );
  }
}

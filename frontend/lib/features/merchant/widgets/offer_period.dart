import 'package:flutter/material.dart';

import '../../../core/constants/app_colors.dart';
import '../../../core/constants/app_text_styles.dart';
import '../../../shared/widgets/tappable.dart';

/// The first and the last day of an offer, both optional.
class OfferPeriod extends StatelessWidget {
  final DateTime? start;
  final DateTime? end;
  final ValueChanged<DateTime> onStart;
  final ValueChanged<DateTime> onEnd;

  const OfferPeriod({
    super.key,
    required this.start,
    required this.end,
    required this.onStart,
    required this.onEnd,
  });

  /// As the server wants it.
  static Map<String, dynamic> toJson(DateTime? start, DateTime? end) {
    String text(DateTime date) => date.toIso8601String().split('.').first;
    return {
      if (start != null) 'startDate': text(start),
      // The chosen end date is the offer's last day.
      if (end != null)
        'endDate': text(DateTime(end.year, end.month, end.day, 23, 59, 59)),
    };
  }

  static DateTime? parse(Object? date) =>
      date == null ? null : DateTime.tryParse('$date');

  Future<void> _pick(BuildContext context, DateTime? initial, DateTime? first,
      ValueChanged<DateTime> onPicked) async {
    final firstDate = first ?? DateTime.now().subtract(const Duration(days: 1));
    // CRITICAL: initialDate must not be before firstDate
    var safeInitial = initial ?? DateTime.now();
    if (safeInitial.isBefore(firstDate)) safeInitial = firstDate;
    final date = await showDatePicker(
      context: context,
      initialDate: safeInitial,
      firstDate: firstDate,
      lastDate: DateTime.now().add(const Duration(days: 730)),
      builder: (ctx, child) => Theme(
        data: ThemeData.dark().copyWith(
          colorScheme: const ColorScheme.dark(
            primary: AppColors.primary,
            surface: AppColors.surface,
          ),
        ),
        child: child!,
      ),
    );
    if (date != null) onPicked(date);
  }

  @override
  Widget build(BuildContext context) {
    return Row(children: [
      Expanded(
        child:
            _tile('Start', start, () => _pick(context, start, null, onStart)),
      ),
      const SizedBox(width: 12),
      Expanded(
        child: _tile('End', end, () => _pick(context, end, start, onEnd)),
      ),
    ]);
  }

  Widget _tile(String label, DateTime? date, VoidCallback onTap) {
    return Tappable(
      onTap: onTap,
      child: Container(
        padding: const EdgeInsets.all(14),
        decoration: BoxDecoration(
          color: AppColors.glassWhite,
          borderRadius: BorderRadius.circular(14),
          border: Border.all(
            color: date != null
                ? AppColors.primary.withValues(alpha: 0.5)
                : AppColors.glassBorder,
          ),
        ),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(label,
                style:
                    AppTextStyles.caption.copyWith(color: AppColors.textHint)),
            const SizedBox(height: 4),
            Text(
              date != null
                  ? '${date.year}-${date.month.toString().padLeft(2, '0')}-${date.day.toString().padLeft(2, '0')}'
                  : 'Tap to set',
              style: AppTextStyles.bodyMedium.copyWith(
                color:
                    date != null ? AppColors.textPrimary : AppColors.textHint,
              ),
            ),
          ],
        ),
      ),
    );
  }
}

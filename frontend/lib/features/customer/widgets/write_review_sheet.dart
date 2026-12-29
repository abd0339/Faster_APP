import 'package:flutter/material.dart';

import '../../../core/constants/api_constants.dart';
import '../../../core/constants/app_colors.dart';
import '../../../core/constants/app_spacing.dart';
import '../../../core/constants/app_text_styles.dart';
import '../../../core/services/api_service.dart';
import '../../../shared/widgets/app_button.dart';
import '../../../shared/widgets/app_input.dart';

/// Said wherever a customer writes about a store.
const publicReviewNote = 'Everybody can read this, with your first name '
    'and the first letter of your last name. Please write no phone numbers, '
    'insults or links.';

/// Stars and words for a store. True once the review is saved.
Future<bool> showWriteReviewSheet(BuildContext context,
    {required int storeId}) async {
  final saved = await showModalBottomSheet<bool>(
    context: context,
    isScrollControlled: true,
    backgroundColor: AppColors.surface,
    shape: const RoundedRectangleBorder(
      borderRadius: BorderRadius.vertical(top: Radius.circular(24)),
    ),
    builder: (_) => _WriteReview(storeId: storeId),
  );
  return saved ?? false;
}

class _WriteReview extends StatefulWidget {
  final int storeId;

  const _WriteReview({required this.storeId});

  @override
  State<_WriteReview> createState() => _WriteReviewState();
}

class _WriteReviewState extends State<_WriteReview> {
  final _textCtrl = TextEditingController();
  int _stars = 0;
  bool _isBusy = false;
  String? _error;

  @override
  void dispose() {
    _textCtrl.dispose();
    super.dispose();
  }

  Future<void> _send() async {
    if (_stars == 0) {
      setState(() => _error = 'Choose 1 to 5 stars');
      return;
    }
    setState(() {
      _isBusy = true;
      _error = null;
    });
    try {
      await ApiService.instance.post(ApiConstants.reviewStore(widget.storeId),
          data: {'stars': _stars, 'text': _textCtrl.text.trim()});
      if (mounted) Navigator.pop(context, true);
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _isBusy = false;
        _error = ApiService.getErrorMessage(e);
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    return SafeArea(
      child: SingleChildScrollView(
        padding: EdgeInsets.fromLTRB(AppSpacing.xl, AppSpacing.xl,
            AppSpacing.xl, MediaQuery.viewInsetsOf(context).bottom + 24),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text('How was this store?', style: AppTextStyles.headlineMedium),
            const SizedBox(height: AppSpacing.md),
            Wrap(children: [
              for (var star = 1; star <= 5; star++)
                IconButton(
                  tooltip: star == 1 ? '1 star' : '$star stars',
                  isSelected: star <= _stars,
                  onPressed: () => setState(() {
                    _stars = star;
                    _error = null;
                  }),
                  icon: Icon(
                    star <= _stars
                        ? Icons.star_rounded
                        : Icons.star_border_rounded,
                    size: 36,
                    color:
                        star <= _stars ? AppColors.warning : AppColors.textHint,
                  ),
                ),
            ]),
            const SizedBox(height: AppSpacing.md),
            AppInput(
              controller: _textCtrl,
              label: 'Your review (optional)',
              hint: 'What did you like, and what could be better?',
              maxLines: 4,
              maxLength: 500,
            ),
            const SizedBox(height: AppSpacing.xs),
            Text(publicReviewNote, style: AppTextStyles.bodySmall),
            if (_error != null) ...[
              const SizedBox(height: AppSpacing.md),
              Text(_error!,
                  style: AppTextStyles.bodyMedium
                      .copyWith(color: AppColors.error)),
            ],
            const SizedBox(height: AppSpacing.xl),
            AppButton(
              label: 'Send review',
              icon: Icons.check_rounded,
              isLoading: _isBusy,
              onPressed: _send,
            ),
          ],
        ),
      ),
    );
  }
}

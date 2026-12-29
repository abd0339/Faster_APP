import 'package:flutter/material.dart';

import '../../../core/constants/api_constants.dart';
import '../../../core/constants/app_colors.dart';
import '../../../core/constants/app_motion.dart';
import '../../../core/constants/app_spacing.dart';
import '../../../core/constants/app_text_styles.dart';
import '../../../core/services/api_service.dart';
import '../../../shared/widgets/app_button.dart';
import '../../../shared/widgets/app_input.dart';
import '../../../shared/widgets/app_toast.dart';
import '../../../shared/widgets/profile_avatar.dart';
import '../../../shared/widgets/rating_ring.dart';
import '../widgets/driver_tags.dart';
import '../widgets/write_review_sheet.dart';

/// After the delivery: first the store, then the driver. Each can be skipped.
class ReviewOrderScreen extends StatefulWidget {
  final int orderId;
  final String? storeName;

  /// The profile from the order's overview.
  final Map<String, dynamic>? driver;
  final bool reviewStore;
  final bool reviewDriver;

  const ReviewOrderScreen({
    super.key,
    required this.orderId,
    required this.storeName,
    required this.driver,
    required this.reviewStore,
    required this.reviewDriver,
  }) : assert(reviewStore || reviewDriver);

  @override
  State<ReviewOrderScreen> createState() => _ReviewOrderScreenState();
}

class _ReviewOrderScreenState extends State<ReviewOrderScreen> {
  static const _words = ['', 'Bad', 'Not good', 'Okay', 'Good', 'Excellent'];

  late final _steps = [
    if (widget.reviewStore) ApiConstants.reviewOrderStore(widget.orderId),
    if (widget.reviewDriver) ApiConstants.reviewOrderDriver(widget.orderId),
  ];
  final _textCtrl = TextEditingController();
  int _at = 0;
  int _stars = 0;
  Set<String> _tags = {};
  bool _isSending = false;
  bool _hasSent = false;
  String? _error;

  bool get _isStore => widget.reviewStore && _at == 0;
  bool get _isHappy => _stars >= 4;

  @override
  void dispose() {
    _textCtrl.dispose();
    super.dispose();
  }

  void _rate(int stars) => setState(() {
        // A compliment does not go with two stars.
        if ((stars >= 4) != _isHappy) _tags = {};
        _stars = stars;
        _error = null;
      });

  Future<void> _send() async {
    if (_stars == 0) {
      setState(() => _error = 'Choose 1 to 5 stars');
      return;
    }
    final text = _textCtrl.text.trim();
    if (!_isStore && _stars <= 2 && _tags.isEmpty && text.isEmpty) {
      setState(() => _error = 'Please tell us what went wrong so we can help');
      return;
    }
    setState(() {
      _isSending = true;
      _error = null;
    });
    try {
      await ApiService.instance.post(_steps[_at], data: {
        'stars': _stars,
        if (_isStore)
          'text': text
        else ...{
          'tags': _tags.toList(),
          if (!_isHappy) 'note': text,
        },
      });
      _hasSent = true;
      if (mounted) _next();
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _isSending = false;
        _error = ApiService.getErrorMessage(e);
      });
    }
  }

  void _skip() {
    // When this gets lost, the button on the order simply stays.
    ApiService.instance.post(_steps[_at],
        data: const <String, Object?>{}).then((_) {}, onError: (_) {});
    _next();
  }

  void _next() {
    if (_at + 1 < _steps.length) {
      setState(() {
        _at++;
        _stars = 0;
        _tags = {};
        _textCtrl.clear();
        _isSending = false;
        _error = null;
      });
      return;
    }
    if (_hasSent) AppToast.success(context, 'Thank you for your review');
    Navigator.pop(context);
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      backgroundColor: AppColors.background,
      body: SafeArea(
        child: Column(children: [
          _progress(),
          Expanded(
            child: AnimatedSwitcher(
              duration: AppMotion.reduceMotion(context)
                  ? Duration.zero
                  : AppMotion.transitionDuration,
              // At the top, so that the stars stay under the finger when more
              // opens below them.
              layoutBuilder: (now, before) => Stack(
                  alignment: Alignment.topCenter,
                  children: [...before, if (now != null) now]),
              child: SingleChildScrollView(
                key: ValueKey(_at),
                padding: const EdgeInsets.fromLTRB(
                    AppSpacing.xl, AppSpacing.xl, AppSpacing.xl, AppSpacing.lg),
                child: Center(
                  child: ConstrainedBox(
                    constraints: const BoxConstraints(maxWidth: 520),
                    child: _question(),
                  ),
                ),
              ),
            ),
          ),
          _buttons(),
        ]),
      ),
    );
  }

  Widget _progress() => Padding(
        padding: const EdgeInsets.fromLTRB(
            AppSpacing.sm, AppSpacing.sm, AppSpacing.xl, 0),
        child: Row(children: [
          IconButton(
            tooltip: 'Close',
            onPressed: () => Navigator.pop(context),
            icon:
                const Icon(Icons.close_rounded, color: AppColors.textSecondary),
          ),
          for (var i = 0; i < _steps.length; i++)
            Expanded(
              child: AnimatedContainer(
                duration: AppMotion.transitionDuration,
                height: 4,
                margin: const EdgeInsets.only(left: AppSpacing.sm),
                decoration: BoxDecoration(
                  color: i <= _at ? AppColors.primary : AppColors.glassBorder,
                  borderRadius: BorderRadius.circular(2),
                ),
              ),
            ),
          const SizedBox(width: AppSpacing.md),
          Text('${_at + 1} of ${_steps.length}', style: AppTextStyles.caption),
        ]),
      );

  Widget _question() {
    final driverName = widget.driver?['fullName'] as String? ?? 'your driver';
    return Column(children: [
      RatingRing(
        rating: _stars.toDouble(),
        size: 132,
        child: _isStore
            ? const ProfileAvatar(
                photoUrl: null, icon: Icons.storefront_rounded, size: 106)
            : ProfileAvatar(
                photoUrl: widget.driver?['photoUrl'] as String?,
                icon: Icons.delivery_dining_rounded,
                size: 106,
                color: AppColors.driverColor,
              ),
      ),
      const SizedBox(height: AppSpacing.xl),
      Text(
        _isStore
            ? 'How was ${widget.storeName ?? 'the store'}?'
            : 'How was $driverName?',
        textAlign: TextAlign.center,
        style: AppTextStyles.headlineLarge,
      ),
      const SizedBox(height: AppSpacing.xs),
      Text(
        _isStore ? 'The food, the items, the packing' : 'The trip to your door',
        textAlign: TextAlign.center,
        style: AppTextStyles.bodyMedium,
      ),
      const SizedBox(height: AppSpacing.lg),
      Wrap(alignment: WrapAlignment.center, children: [
        for (var star = 1; star <= 5; star++)
          IconButton(
            tooltip: star == 1 ? '1 star' : '$star stars',
            isSelected: star <= _stars,
            onPressed: _isSending ? null : () => _rate(star),
            icon: Icon(
              star <= _stars ? Icons.star_rounded : Icons.star_border_rounded,
              size: 42,
              color: star <= _stars ? AppColors.warning : AppColors.textHint,
            ),
          ),
      ]),
      SizedBox(
        height: MediaQuery.textScalerOf(context).scale(28),
        child: Text(_words[_stars],
            style: AppTextStyles.labelLarge.copyWith(
                color: _isHappy ? AppColors.accent : AppColors.warning)),
      ),
      if (_stars > 0) ...[
        const SizedBox(height: AppSpacing.lg),
        if (_isStore) ..._storeWords() else ..._driverWords(),
      ],
      if (_error != null) ...[
        const SizedBox(height: AppSpacing.lg),
        Semantics(
          liveRegion: true,
          child: Text(_error!,
              textAlign: TextAlign.center,
              style: AppTextStyles.bodyMedium.copyWith(color: AppColors.error)),
        ),
      ],
    ]);
  }

  List<Widget> _storeWords() => [
        AppInput(
          controller: _textCtrl,
          label: 'Your review (optional)',
          hint: 'What did you like, and what could be better?',
          maxLines: 4,
          maxLength: 500,
        ),
        const SizedBox(height: AppSpacing.xs),
        Text(publicReviewNote, style: AppTextStyles.bodySmall),
      ];

  List<Widget> _driverWords() => [
        Text(_isHappy ? 'What was great?' : 'What went wrong?',
            style: AppTextStyles.labelLarge),
        const SizedBox(height: AppSpacing.md),
        Wrap(
          alignment: WrapAlignment.center,
          spacing: AppSpacing.sm,
          runSpacing: AppSpacing.sm,
          children: [
            for (final MapEntry(key: tag, value: (label, icon))
                in (_isHappy ? driverCompliments : driverProblems).entries)
              _tag(tag, label, icon),
          ],
        ),
        if (!_isHappy) ...[
          const SizedBox(height: AppSpacing.xl),
          AppInput(
            controller: _textCtrl,
            label: 'Tell us more',
            hint: 'What happened?',
            maxLines: 3,
            maxLength: 1000,
          ),
          const SizedBox(height: AppSpacing.xs),
          Text('Only our team reads this.', style: AppTextStyles.bodySmall),
        ],
      ];

  Widget _tag(String tag, String label, IconData icon) {
    final chosen = _tags.contains(tag);
    final color = _isHappy ? AppColors.accent : AppColors.warning;
    return FilterChip(
      selected: chosen,
      showCheckmark: false,
      avatar: Icon(icon, size: 20, color: chosen ? color : AppColors.textHint),
      label: Text(label),
      labelStyle: AppTextStyles.bodyMedium
          .copyWith(color: chosen ? color : AppColors.textPrimary),
      backgroundColor: AppColors.glassWhite,
      selectedColor: color.withValues(alpha: 0.16),
      side: BorderSide(color: chosen ? color : AppColors.glassBorder),
      shape: const StadiumBorder(),
      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 10),
      onSelected: (_) => setState(() {
        _tags = chosen ? ({..._tags}..remove(tag)) : {..._tags, tag};
        _error = null;
      }),
    );
  }

  Widget _buttons() => Padding(
        padding: const EdgeInsets.fromLTRB(
            AppSpacing.xl, AppSpacing.sm, AppSpacing.xl, AppSpacing.lg),
        child: Row(children: [
          Expanded(
            child: TextButton(
              onPressed: _isSending ? null : _skip,
              style: TextButton.styleFrom(minimumSize: const Size(0, 52)),
              child: Text('Skip',
                  style: AppTextStyles.labelLarge
                      .copyWith(color: AppColors.textSecondary)),
            ),
          ),
          const SizedBox(width: AppSpacing.md),
          Expanded(
            flex: 2,
            child: AppButton(
              label: 'Send',
              icon: Icons.check_rounded,
              isLoading: _isSending,
              onPressed: _send,
            ),
          ),
        ]),
      );
}

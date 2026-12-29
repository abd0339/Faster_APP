import 'package:flutter/material.dart';
import 'package:url_launcher/url_launcher.dart';

import '../../../core/constants/api_constants.dart';
import '../../../core/constants/app_colors.dart';
import '../../../core/constants/app_spacing.dart';
import '../../../core/constants/app_text_styles.dart';
import '../../../core/services/api_service.dart';
import '../../../core/services/exchange_rate_service.dart';
import '../../../core/utils/dates.dart';
import '../../../shared/widgets/app_button.dart';
import '../../../shared/widgets/app_toast.dart';
import '../../../shared/widgets/glass_card.dart';
import '../models/store_cards.dart';
import '../widgets/store_labels.dart';
import '../widgets/write_review_sheet.dart';

/// Address, hours and reviews of a store.
class StoreInfoScreen extends StatefulWidget {
  final StoreSummary store;

  /// The answer of [ApiConstants.storeDetails].
  final Map<String, dynamic> details;

  /// The customer wrote or removed a review.
  final VoidCallback onChanged;

  const StoreInfoScreen({
    super.key,
    required this.store,
    required this.details,
    required this.onChanged,
  });

  @override
  State<StoreInfoScreen> createState() => _StoreInfoScreenState();
}

class _StoreInfoScreenState extends State<StoreInfoScreen> {
  // Both of the server.
  static const _pageSize = 20;
  static const _firstReviews = 3;
  static const _days = {
    'MONDAY': 'Monday',
    'TUESDAY': 'Tuesday',
    'WEDNESDAY': 'Wednesday',
    'THURSDAY': 'Thursday',
    'FRIDAY': 'Friday',
    'SATURDAY': 'Saturday',
    'SUNDAY': 'Sunday',
  };

  late StoreSummary _store = widget.store;
  late Map<String, dynamic> _details = widget.details;
  late List<Map<String, dynamic>> _reviews = _reviewsOf(widget.details);
  bool _loadingReviews = false;
  bool _hasMore = false;
  bool _isBusy = false;
  double? _rate;

  static List<Map<String, dynamic>> _reviewsOf(Map<String, dynamic> details) =>
      (details['reviews'] as List? ?? const []).cast<Map<String, dynamic>>();

  @override
  void initState() {
    super.initState();
    _hasMore = _reviews.length >= _firstReviews;
    _loadRate();
  }

  Future<void> _loadRate() async {
    try {
      final rate = await ExchangeRateService.instance.getCurrentRate();
      if (mounted) setState(() => _rate = rate);
    } catch (_) {
      // The line is not shown then.
    }
  }

  Future<void> _reload() async {
    widget.onChanged();
    try {
      final res =
          await ApiService.instance.get(ApiConstants.storeDetails(_store.id));
      if (!mounted) return;
      setState(() {
        _details = res.data as Map<String, dynamic>;
        _store =
            StoreSummary.fromJson(_details['store'] as Map<String, dynamic>);
        _reviews = _reviewsOf(_details);
        _hasMore = _reviews.length >= _firstReviews;
      });
    } catch (e) {
      if (mounted) AppToast.error(context, ApiService.getErrorMessage(e));
    }
  }

  Future<void> _moreReviews() async {
    setState(() => _loadingReviews = true);
    try {
      final res = await ApiService.instance.get(
          ApiConstants.storeReviews(_store.id),
          queryParams: {'before': _reviews.last['id']});
      if (!mounted) return;
      final older = (res.data as List).cast<Map<String, dynamic>>();
      setState(() {
        _reviews = [..._reviews, ...older];
        _hasMore = older.length == _pageSize;
      });
    } catch (e) {
      if (mounted) AppToast.error(context, ApiService.getErrorMessage(e));
    } finally {
      if (mounted) setState(() => _loadingReviews = false);
    }
  }

  Future<void> _writeReview() async {
    setState(() => _isBusy = true);
    try {
      final res =
          await ApiService.instance.get(ApiConstants.canReviewStore(_store.id));
      if (!mounted) return;
      if ((res.data as Map)['canReview'] != true) {
        AppToast.info(
            context,
            'You can write a review after an order from this store has '
            'arrived, once for every order.');
        return;
      }
      if (await showWriteReviewSheet(context, storeId: _store.id) && mounted) {
        AppToast.success(context, 'Thank you for your review!');
        await _reload();
      }
    } catch (e) {
      if (mounted) AppToast.error(context, ApiService.getErrorMessage(e));
    } finally {
      if (mounted) setState(() => _isBusy = false);
    }
  }

  Future<void> _reviewAction(Map<String, dynamic> review) async {
    final mine = review['mine'] == true;
    final id = review['id'] as int;
    final sure = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: AppColors.surface,
        title: Text(mine ? 'Remove your review?' : 'Report this review?',
            style: AppTextStyles.headlineSmall),
        content: Text(
            mine
                ? 'The text is deleted. Your stars stay.'
                : 'Our team looks at it and hides it if it breaks our rules, '
                    'for example insults, lies or private data.',
            style: AppTextStyles.bodyMedium),
        actions: [
          TextButton(
              onPressed: () => Navigator.pop(ctx, false),
              child: const Text('Cancel')),
          TextButton(
              onPressed: () => Navigator.pop(ctx, true),
              child: Text(mine ? 'Remove' : 'Report',
                  style: const TextStyle(color: AppColors.error))),
        ],
      ),
    );
    if (sure != true) return;
    try {
      if (mine) {
        await ApiService.instance.delete(ApiConstants.reviewById(id));
        if (mounted) AppToast.success(context, 'Your review was removed');
        await _reload();
      } else {
        await ApiService.instance.post(ApiConstants.reportReview(id));
        if (mounted) {
          AppToast.success(context, 'Thank you. We will look at this review.');
        }
      }
    } catch (e) {
      if (mounted) AppToast.error(context, ApiService.getErrorMessage(e));
    }
  }

  Future<void> _openMap(double lat, double lng) async {
    final opened = await launchUrl(
      Uri.https('www.google.com', '/maps/search/',
          {'api': '1', 'query': '$lat,$lng'}),
      mode: LaunchMode.externalApplication,
    ).catchError((_) => false);
    if (!opened && mounted) {
      AppToast.error(context, 'Could not open Google Maps.');
    }
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      backgroundColor: AppColors.background,
      appBar: AppBar(
        backgroundColor: AppColors.background,
        iconTheme: const IconThemeData(color: AppColors.textPrimary),
        title: Text(_store.name, style: AppTextStyles.headlineMedium),
      ),
      body: SafeArea(
        child: ListView(
          padding: const EdgeInsets.all(AppSpacing.xl),
          children: [
            _about(),
            const SizedBox(height: AppSpacing.xl),
            _ratings(),
            const SizedBox(height: AppSpacing.xl),
            _title('What people say'),
            if (_reviews.isEmpty)
              Text('Nobody has written a review yet.',
                  style: AppTextStyles.bodyMedium),
            for (final review in _reviews) _review(review),
            if (_reviews.isNotEmpty && _hasMore)
              Center(
                child: TextButton(
                  onPressed: _loadingReviews ? null : _moreReviews,
                  child: Text(
                      _loadingReviews ? 'Loading...' : 'Show more reviews'),
                ),
              ),
          ],
        ),
      ),
      bottomNavigationBar: SafeArea(
        child: Padding(
          padding: const EdgeInsets.fromLTRB(
              AppSpacing.xl, AppSpacing.sm, AppSpacing.xl, AppSpacing.lg),
          child: AppButton(
            label: 'Write a review',
            icon: Icons.rate_review_outlined,
            isLoading: _isBusy,
            onPressed: _writeReview,
          ),
        ),
      ),
    );
  }

  Widget _title(String text) => Padding(
        padding: const EdgeInsets.only(bottom: AppSpacing.md),
        child: Semantics(
            header: true,
            child: Text(text, style: AppTextStyles.headlineSmall)),
      );

  Widget _about() {
    final address = _details['address'] as String?;
    final lat = (_details['latitude'] as num?)?.toDouble();
    final lng = (_details['longitude'] as num?)?.toDouble();
    final rate = _rate;
    return GlassCard(
      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        if (_store.description != null) ...[
          Text(_store.description!, style: AppTextStyles.bodyLarge),
          const SizedBox(height: AppSpacing.md),
        ],
        if (address != null && address.isNotEmpty)
          _line(
            Icons.location_on_outlined,
            address,
            action: lat == null || lng == null
                ? null
                : TextButton(
                    onPressed: () => _openMap(lat, lng),
                    child: const Text('Map')),
          ),
        _hours(),
        if (rate != null)
          _line(Icons.currency_exchange_rounded,
              '\$1 = ${_thousands(rate.round())} LBP'),
      ]),
    );
  }

  static String _thousands(int value) =>
      '$value'.replaceAllMapped(RegExp(r'\B(?=(\d{3})+(?!\d))'), (_) => ',');

  Widget _line(IconData icon, String text, {Widget? action, Color? color}) {
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: AppSpacing.sm),
      child: Row(children: [
        Icon(icon, size: 20, color: color ?? AppColors.primary),
        const SizedBox(width: AppSpacing.md),
        Expanded(
            child: Text(text,
                style: AppTextStyles.bodyMedium
                    .copyWith(color: color ?? AppColors.textPrimary))),
        if (action != null) action,
      ]),
    );
  }

  Widget _hours() {
    final text = _details['openingText'] as String? ??
        (_store.isOpen ? 'Open' : 'Closed');
    final color = _store.isOpen ? AppColors.accent : AppColors.error;
    final week = {
      for (final day in _details['hours'] as List? ?? const [])
        (day as Map)['dayOfWeek']: day
    };
    if (week.isEmpty) return _line(Icons.schedule_rounded, text, color: color);

    String time(Object? value) {
      final text = '$value';
      return text.length >= 5 ? text.substring(0, 5) : text;
    }

    return Theme(
      data: Theme.of(context).copyWith(dividerColor: Colors.transparent),
      child: ExpansionTile(
        tilePadding: EdgeInsets.zero,
        iconColor: AppColors.textPrimary,
        collapsedIconColor: AppColors.textHint,
        childrenPadding:
            const EdgeInsets.only(left: AppSpacing.xxl, bottom: AppSpacing.sm),
        title: Row(children: [
          Icon(Icons.schedule_rounded, size: 20, color: color),
          const SizedBox(width: AppSpacing.md),
          Expanded(
              child: Text(text,
                  style: AppTextStyles.bodyMedium.copyWith(color: color))),
        ]),
        children: [
          for (final MapEntry(key: day, value: name) in _days.entries)
            Padding(
              padding: const EdgeInsets.symmetric(vertical: 2),
              child: Row(children: [
                Expanded(child: Text(name, style: AppTextStyles.bodyMedium)),
                Text(
                  week[day] == null || week[day]!['isClosed'] == true
                      ? 'Closed'
                      : '${time(week[day]!['openTime'])} – '
                          '${time(week[day]!['closeTime'])}',
                  style: AppTextStyles.bodyMedium
                      .copyWith(color: AppColors.textPrimary),
                ),
              ]),
            ),
        ],
      ),
    );
  }

  Widget _ratings() {
    final rating = _store.rating;
    if (rating == null) {
      return const RatingNote(rating: null, count: 0);
    }
    // How many gave 5, 4, 3, 2 and 1 stars.
    final counts = (_details['stars'] as List? ?? const []).cast<num>();
    return Row(children: [
      Column(children: [
        Text(rating.toStringAsFixed(1), style: AppTextStyles.displayLarge),
        StarRow(value: rating.round()),
        const SizedBox(height: AppSpacing.xs),
        Text(
            _store.ratingCount == 1
                ? '1 rating'
                : '${_store.ratingCount} ratings',
            style: AppTextStyles.bodySmall),
      ]),
      const SizedBox(width: AppSpacing.xl),
      Expanded(
        child: Column(children: [
          for (final (i, count) in counts.indexed)
            Semantics(
              label: '${5 - i} stars: $count',
              child: ExcludeSemantics(
                child: Row(children: [
                  Text('${5 - i}', style: AppTextStyles.bodySmall),
                  const SizedBox(width: AppSpacing.sm),
                  Expanded(
                    child: LinearProgressIndicator(
                      value: _store.ratingCount == 0
                          ? 0
                          : count / _store.ratingCount,
                      minHeight: 6,
                      borderRadius: BorderRadius.circular(3),
                      color: AppColors.warning,
                      backgroundColor: AppColors.glassWhite,
                    ),
                  ),
                ]),
              ),
            ),
        ]),
      ),
    ]);
  }

  Widget _review(Map<String, dynamic> review) {
    final mine = review['mine'] == true;
    final date = DateTime.tryParse('${review['createdAt']}');
    return Padding(
      padding: const EdgeInsets.only(bottom: AppSpacing.md),
      child: GlassCard(
        borderRadius: 16,
        child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          Row(children: [
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                      mine
                          ? '${review['author']} (you)'
                          : review['author'] as String? ?? 'Customer',
                      style: AppTextStyles.labelLarge),
                  Wrap(
                    spacing: AppSpacing.sm,
                    crossAxisAlignment: WrapCrossAlignment.center,
                    children: [
                      StarRow(value: (review['stars'] as num?)?.toInt() ?? 0),
                      if (date != null)
                        Text(shortDate(date), style: AppTextStyles.bodySmall),
                    ],
                  ),
                ],
              ),
            ),
            IconButton(
              tooltip: mine ? 'Remove your review' : 'Report this review',
              icon: Icon(
                  mine ? Icons.delete_outline_rounded : Icons.flag_outlined,
                  size: 20,
                  color: AppColors.textHint),
              onPressed: () => _reviewAction(review),
            ),
          ]),
          const SizedBox(height: AppSpacing.sm),
          Text(review['text'] as String? ?? '', style: AppTextStyles.bodyLarge),
        ]),
      ),
    );
  }
}

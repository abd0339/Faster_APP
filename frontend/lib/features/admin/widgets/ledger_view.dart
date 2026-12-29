import 'package:flutter/material.dart';

import '../../../core/constants/api_constants.dart';
import '../../../core/constants/app_colors.dart';
import '../../../core/constants/app_spacing.dart';
import '../../../core/constants/app_text_styles.dart';
import '../../../core/services/api_service.dart';
import '../../../core/utils/dates.dart';
import '../../../core/utils/money.dart';
import '../../../shared/widgets/app_empty_state.dart';
import '../../../shared/widgets/app_error_state.dart';
import '../../../shared/widgets/app_skeleton_card.dart';
import '../../../shared/widgets/glass_card.dart';
import '../../../shared/widgets/paged_list.dart';
import '../../../shared/widgets/price.dart';
import '../../../shared/widgets/tappable.dart';
import '../../../shared/widgets/wrap_row.dart';

/// The commissions and payments of one driver or store.
void showLedgerOf(BuildContext context,
    {required int id, required String name}) {
  Navigator.push(
    context,
    MaterialPageRoute<void>(
      builder: (_) => Scaffold(
        backgroundColor: AppColors.background,
        appBar: AppBar(
          backgroundColor: AppColors.background,
          iconTheme: const IconThemeData(color: AppColors.textPrimary),
          title: Text(name, style: AppTextStyles.headlineMedium),
        ),
        body: LedgerView(userId: id),
      ),
    ),
  );
}

/// All commissions and payments, sorted by day, with what is still owed on
/// top. With [userId] only those of one person.
class LedgerView extends StatefulWidget {
  final int? userId;

  const LedgerView({super.key, this.userId});

  @override
  State<LedgerView> createState() => LedgerViewState();
}

class LedgerViewState extends State<LedgerView> {
  static const _roles = {
    null: 'Everybody',
    'DRIVER': 'Drivers',
    'MERCHANT': 'Stores'
  };
  static const _kinds = {
    null: 'All',
    'COMMISSION': 'Commission',
    'PAYMENT': 'Payments',
    'CORRECTION': 'Corrections',
  };

  String? _role;
  String? _kind;
  late PagedList _list = _newList();
  Map? _summary;
  bool _isLoading = true;
  String? _error;

  PagedList _newList() => PagedList(ApiConstants.adminLedger, filter: {
        if (_role != null) 'role': _role,
        if (_kind != null) 'kind': _kind,
        if (widget.userId != null) 'userId': widget.userId,
      });

  @override
  void initState() {
    super.initState();
    load();
  }

  Future<void> load() async {
    // The filter can change while an answer is on its way.
    final list = _list;
    setState(() {
      _isLoading = true;
      _error = null;
    });
    try {
      await Future.wait([list.refresh(), _loadSummary()]);
    } catch (e) {
      if (mounted && list == _list) {
        setState(() => _error = ApiService.getErrorMessage(e));
      }
    }
    if (mounted && list == _list) setState(() => _isLoading = false);
  }

  Future<void> _loadSummary() async {
    if (widget.userId != null) return;
    final res = await ApiService.instance.get(ApiConstants.adminLedgerSummary);
    if (mounted) setState(() => _summary = res.data as Map?);
  }

  void _filter({String? role, String? kind}) {
    if (role == _role && kind == _kind) return;
    _role = role;
    _kind = kind;
    _list = _newList();
    load();
  }

  @override
  Widget build(BuildContext context) {
    final rows = _rows();
    return RefreshIndicator(
      onRefresh: load,
      color: AppColors.primary,
      child: ListView.builder(
        physics: const AlwaysScrollableScrollPhysics(),
        padding: const EdgeInsets.fromLTRB(
            AppSpacing.lg, AppSpacing.lg, AppSpacing.lg, AppSpacing.xl),
        itemCount: rows.length + 2,
        itemBuilder: (_, i) => switch (i) {
          0 => _summary == null ? const SizedBox.shrink() : _tiles(_summary!),
          1 => _filters(),
          _ => rows[i - 2],
        },
      ),
    );
  }

  // ─── What is owed ─────────────────────────────────
  Widget _tiles(Map summary) {
    final today = numberOf(summary['storesToday']);
    final tiles = [
      _tile('Drivers owe', summary['driversOwe'], Icons.delivery_dining_rounded,
          AppColors.warning),
      _tile('Stores owe', summary['storesOwe'], Icons.storefront_rounded,
          AppColors.warning,
          note: today > 0 ? '+ ${money(today)} tonight' : null),
      _tile('Received this month', summary['receivedThisMonth'],
          Icons.south_west_rounded, AppColors.accent),
      _tile('Earned this month', summary['earnedThisMonth'],
          Icons.trending_up_rounded, AppColors.primary),
    ];
    // Two next to each other need normal letters.
    if (MediaQuery.textScalerOf(context).scale(10) > 13) {
      return Column(children: [
        for (final tile in tiles)
          Padding(
              padding: const EdgeInsets.only(bottom: AppSpacing.md),
              child: tile),
      ]);
    }
    return Column(children: [
      for (var i = 0; i < tiles.length; i += 2)
        Padding(
          padding: const EdgeInsets.only(bottom: AppSpacing.md),
          child: IntrinsicHeight(
            child: Row(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Expanded(child: tiles[i]),
                const SizedBox(width: AppSpacing.md),
                Expanded(child: tiles[i + 1]),
              ],
            ),
          ),
        ),
    ]);
  }

  Widget _tile(String label, Object? usd, IconData icon, Color color,
          {String? note}) =>
      GlassCard(
        padding: const EdgeInsets.all(AppSpacing.md),
        child: SizedBox(
          width: double.infinity,
          child:
              Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
            Icon(icon, color: color, size: 20),
            const SizedBox(height: AppSpacing.sm),
            Price(usd,
                style: AppTextStyles.headlineSmall.copyWith(color: color)),
            const SizedBox(height: 2),
            Text(label, style: AppTextStyles.bodySmall),
            if (note != null)
              Text(note, style: AppTextStyles.bodySmall.copyWith(color: color)),
          ]),
        ),
      );

  // ─── Filters ──────────────────────────────────────
  Widget _filters() => Padding(
        padding: const EdgeInsets.only(bottom: AppSpacing.sm),
        child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          if (widget.userId == null)
            _chips(_roles, _role, (role) => _filter(role: role, kind: _kind)),
          _chips(_kinds, _kind, (kind) => _filter(role: _role, kind: kind)),
        ]),
      );

  Widget _chips(Map<String?, String> choices, String? chosen,
          ValueChanged<String?> onChosen) =>
      Wrap(spacing: AppSpacing.sm, children: [
        for (final MapEntry(key: value, value: label) in choices.entries)
          ChoiceChip(
            label: Text(label),
            selected: value == chosen,
            showCheckmark: false,
            labelStyle: AppTextStyles.bodyMedium.copyWith(
                color: value == chosen
                    ? AppColors.primary
                    : AppColors.textSecondary),
            backgroundColor: AppColors.glassWhite,
            selectedColor: AppColors.primary.withValues(alpha: 0.16),
            side: BorderSide(
                color: value == chosen
                    ? AppColors.primary
                    : AppColors.glassBorder),
            shape: const StadiumBorder(),
            // Room between the rows, on a computer too.
            materialTapTargetSize: MaterialTapTargetSize.padded,
            onSelected: (_) => onChosen(value),
          ),
      ]);

  // ─── The transactions, by day ─────────────────────
  List<Widget> _rows() {
    final items = _list.items.cast<Map<String, dynamic>>();
    if (_error != null) {
      return [AppErrorState(message: _error!, onRetry: load)];
    }
    if (items.isEmpty) {
      return _isLoading
          ? [
              for (var i = 0; i < 4; i++)
                const Padding(
                  padding: EdgeInsets.only(bottom: AppSpacing.md),
                  child: AppSkeletonCard(),
                ),
            ]
          : const [
              AppEmptyState(
                  icon: Icons.receipt_long_outlined,
                  message: 'No transactions here'),
            ];
    }
    String dayOf(int i) =>
        dayName(localTime(items[i]['createdAt']) ?? DateTime.now());
    return [
      for (var i = 0; i < items.length; i++) ...[
        if (i == 0 || dayOf(i) != dayOf(i - 1))
          Padding(
            padding: const EdgeInsets.fromLTRB(4, AppSpacing.lg, 4, 8),
            child: Text(dayOf(i), style: AppTextStyles.labelLarge),
          ),
        _Row(
          entry: items[i],
          showName: widget.userId == null,
          isFirst: i == 0 || dayOf(i) != dayOf(i - 1),
          isLast: i == items.length - 1 || dayOf(i) != dayOf(i + 1),
        ),
      ],
      if (_list.hasMore)
        ShowOlderButton(list: _list, onLoaded: () => setState(() {})),
    ];
  }
}

/// What an entry is: its words, its picture and its color.
({String label, IconData icon, Color color}) _look(Map entry) =>
    switch (entry['category']) {
      'DRIVER_COMMISSION' || 'MERCHANT_COMMISSION' => (
          label: 'Commission',
          icon: Icons.percent_rounded,
          color: AppColors.warning
        ),
      'DRIVER_SETTLEMENT' || 'MERCHANT_SETTLEMENT' => (
          label: 'Payment',
          icon: Icons.south_west_rounded,
          color: AppColors.accent
        ),
      'REFUND' => (
          label: 'Commission given back',
          icon: Icons.undo_rounded,
          color: AppColors.textSecondary
        ),
      _ => (
          label: 'Correction',
          icon: Icons.tune_rounded,
          color: AppColors.textSecondary
        ),
    };

/// With its sign for the debt: a commission adds to it, a payment lowers it.
String _amount(Map entry) =>
    '${entry['type'] == 'DEBIT' ? '+' : '-'}${money(entry['amount'])}';

String? _trackingOf(Map entry) =>
    (entry['order'] as Map?)?['trackingCode'] as String?;

class _Row extends StatelessWidget {
  final Map<String, dynamic> entry;
  final bool showName;

  // The rows of a day look like one card.
  final bool isFirst;
  final bool isLast;

  const _Row({
    required this.entry,
    required this.showName,
    required this.isFirst,
    required this.isLast,
  });

  @override
  Widget build(BuildContext context) {
    final look = _look(entry);
    final time = localTime(entry['createdAt']);
    final name = showName ? entry['userName'] as String? : null;
    final isDriver = entry['userRole'] == 'DRIVER';
    const round = Radius.circular(16);
    final what = Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(name ?? look.label, style: AppTextStyles.labelLarge),
        Text(
          [
            if (name != null) ...[isDriver ? 'Driver' : 'Store', look.label],
            if (_trackingOf(entry) case final code?) code,
            if (time != null) clock(time),
          ].join(' · '),
          style: AppTextStyles.bodySmall,
        ),
      ],
    );
    final amounts = Column(
      crossAxisAlignment: CrossAxisAlignment.end,
      children: [
        Text(_amount(entry),
            style: AppTextStyles.labelLarge.copyWith(color: look.color)),
        Text('Owes ${money(entry['balanceAfter'])}',
            style: AppTextStyles.bodySmall),
      ],
    );
    return Tappable(
      onTap: () => _showDetails(context),
      child: Container(
        padding: const EdgeInsets.all(AppSpacing.md),
        margin: EdgeInsets.only(bottom: isLast ? 0 : 1),
        decoration: BoxDecoration(
          color: AppColors.glassWhite,
          borderRadius: BorderRadius.vertical(
            top: isFirst ? round : Radius.zero,
            bottom: isLast ? round : Radius.zero,
          ),
        ),
        child: Row(children: [
          Container(
            width: 38,
            height: 38,
            decoration: BoxDecoration(
              color: look.color.withValues(alpha: 0.12),
              borderRadius: BorderRadius.circular(12),
            ),
            child: Icon(look.icon, color: look.color, size: 18),
          ),
          const SizedBox(width: AppSpacing.md),
          // Large letters need the whole width.
          if (MediaQuery.textScalerOf(context).scale(1) > 1.3)
            Expanded(child: WrapRow(children: [what, amounts]))
          else ...[
            Expanded(child: what),
            const SizedBox(width: AppSpacing.md),
            amounts,
          ],
        ]),
      ),
    );
  }

  void _showDetails(BuildContext context) {
    final time = localTime(entry['createdAt']);
    Widget line(String label, Object? value) => value == null || value == ''
        ? const SizedBox.shrink()
        : Padding(
            padding: const EdgeInsets.symmetric(vertical: AppSpacing.sm),
            child: WrapRow(children: [
              Text(label, style: AppTextStyles.bodyMedium),
              value is Widget
                  ? value
                  : SelectableText('$value', style: AppTextStyles.labelLarge),
            ]),
          );
    showModalBottomSheet<void>(
      context: context,
      isScrollControlled: true,
      backgroundColor: AppColors.surface,
      shape: const RoundedRectangleBorder(
        borderRadius: BorderRadius.vertical(top: Radius.circular(28)),
      ),
      builder: (_) => SafeArea(
        child: SingleChildScrollView(
          padding: const EdgeInsets.all(AppSpacing.xl),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(_look(entry).label, style: AppTextStyles.headlineMedium),
              const SizedBox(height: AppSpacing.md),
              line(entry['userRole'] == 'DRIVER' ? 'Driver' : 'Store',
                  entry['userName']),
              line('When', time == null ? null : moment(time)),
              line('Amount',
                  Price(entry['amount'], align: CrossAxisAlignment.end)),
              line('Owed after it',
                  Price(entry['balanceAfter'], align: CrossAxisAlignment.end)),
              line('Order', _trackingOf(entry)),
              line('Payment reference', entry['paymentReference']),
              line(
                  'Recorded',
                  entry['processedBy'] == null
                      ? 'Automatically'
                      : 'By an admin'),
              if (entry['description'] case final String text) ...[
                const SizedBox(height: AppSpacing.sm),
                Text(text, style: AppTextStyles.bodyMedium),
              ],
            ],
          ),
        ),
      ),
    );
  }
}

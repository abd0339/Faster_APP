import 'package:flutter/material.dart';

import '../../../core/constants/app_colors.dart';
import '../../../core/constants/app_spacing.dart';
import '../../../core/constants/app_text_styles.dart';
import '../../../core/utils/money.dart';
import '../../../shared/widgets/app_input.dart';
import '../../../shared/widgets/save_button.dart';
import '../../../shared/widgets/tappable.dart';
import 'offer_period.dart';

/// Opens the form of a combination: several items together, with one offer on
/// their total. [onSave] gets what the server wants and says whether it was
/// saved; if not, the form stays open with everything typed.
Future<void> showComboSheet(
  BuildContext context, {
  Map<String, dynamic>? existing,
  required List<dynamic> categories,
  required List<dynamic> items,
  required Future<bool> Function(Map<String, dynamic> body) onSave,
}) {
  return showModalBottomSheet(
    context: context,
    backgroundColor: AppColors.surface,
    isScrollControlled: true,
    useSafeArea: true,
    shape: const RoundedRectangleBorder(
      borderRadius: BorderRadius.vertical(top: Radius.circular(24)),
    ),
    builder: (_) => _ComboForm(
      existing: existing,
      categories: categories.cast<Map<String, dynamic>>(),
      items: items.cast<Map<String, dynamic>>(),
      onSave: onSave,
    ),
  );
}

class _ComboForm extends StatefulWidget {
  final Map<String, dynamic>? existing;
  final List<Map<String, dynamic>> categories;
  final List<Map<String, dynamic>> items;
  final Future<bool> Function(Map<String, dynamic>) onSave;

  const _ComboForm({
    required this.existing,
    required this.categories,
    required this.items,
    required this.onSave,
  });

  @override
  State<_ComboForm> createState() => _ComboFormState();
}

class _ComboFormState extends State<_ComboForm> {
  // The server refuses more.
  static const _maxPieces = 20;
  static const _maxItems = 20;

  static const _types = [
    ('PERCENTAGE', '% off', Icons.percent_rounded),
    ('FIXED_AMOUNT', 'Money off', Icons.attach_money_rounded),
    ('FREE_DELIVERY', 'Free delivery', Icons.delivery_dining_rounded),
  ];

  final _formKey = GlobalKey<FormState>();
  late final _titleCtrl = TextEditingController(text: _text('title'));
  late final _descriptionCtrl =
      TextEditingController(text: _text('description'));
  late final _valueCtrl = TextEditingController(text: _text('discountPercent'));
  late final _limitCtrl = TextEditingController(text: _text('usageLimit'));
  late String _type = widget.existing?['offerType'] as String? ?? 'PERCENTAGE';
  late DateTime? _start = OfferPeriod.parse(widget.existing?['startDate']);
  late DateTime? _end = OfferPeriod.parse(widget.existing?['endDate']);

  /// Item id → how many of it.
  late final Map<int, int> _pieces = {
    for (final part in widget.existing?['comboItems'] as List? ?? const [])
      (part as Map)['id'] as int: part['quantity'] as int
  };
  String? _error;

  String _text(String key) => '${widget.existing?[key] ?? ''}';

  @override
  void dispose() {
    _titleCtrl.dispose();
    _descriptionCtrl.dispose();
    _valueCtrl.dispose();
    _limitCtrl.dispose();
    super.dispose();
  }

  double get _value =>
      double.tryParse(_valueCtrl.text.trim().replaceAll(',', '.')) ?? 0;

  double _price(Map<String, dynamic> item) =>
      (item['price'] as num? ?? 0).toDouble() +
      (item['serviceFee'] as num? ?? 0).toDouble();

  double get _normalPrice => widget.items
      .fold(0, (sum, item) => sum + _price(item) * (_pieces[item['id']] ?? 0));

  // Only to show; the server works it out again for every order.
  double get _offerPrice => switch (_type) {
        'PERCENTAGE' => _normalPrice * (1 - _value.clamp(0, 100) / 100),
        'FIXED_AMOUNT' => (_normalPrice - _value).clamp(0, double.infinity),
        _ => _normalPrice,
      };

  void _change(int id, int by) {
    setState(() {
      final pieces = (_pieces[id] ?? 0) + by;
      pieces <= 0 ? _pieces.remove(id) : _pieces[id] = pieces;
      _error = null;
    });
  }

  Future<bool> _save() async {
    setState(() => _error = null);
    if (!_formKey.currentState!.validate()) return false;
    final pieces = _pieces.values.fold(0, (sum, count) => sum + count);
    if (pieces < 2) {
      setState(
          () => _error = 'Choose at least two pieces for this combination');
      return false;
    }
    if (_type == 'FIXED_AMOUNT' && _value >= _normalPrice) {
      setState(() => _error = 'The discount must be lower than the price of '
          'the combination (${money(_normalPrice)})');
      return false;
    }
    return widget.onSave({
      'title': _titleCtrl.text.trim(),
      'description': _descriptionCtrl.text.trim(),
      'offerType': _type,
      if (_type != 'FREE_DELIVERY') 'discountPercent': _value,
      if (_limitCtrl.text.trim().isNotEmpty)
        'usageLimit': int.tryParse(_limitCtrl.text.trim()),
      ...OfferPeriod.toJson(_start, _end),
      'scope': 'COMBO',
      'comboItems': [
        for (final MapEntry(key: id, value: count) in _pieces.entries)
          {'itemId': id, 'quantity': count}
      ],
    });
  }

  @override
  Widget build(BuildContext context) {
    final isEdit = widget.existing != null;
    return Column(children: [
      Padding(
        padding: const EdgeInsets.fromLTRB(
            AppSpacing.xl, AppSpacing.lg, AppSpacing.md, AppSpacing.sm),
        child: Row(children: [
          Expanded(
            child: Text(isEdit ? 'Edit combination' : 'New combination',
                style: AppTextStyles.headlineLarge),
          ),
          IconButton(
            tooltip: 'Close',
            onPressed: () => Navigator.pop(context),
            icon: const Icon(Icons.close_rounded, color: AppColors.textPrimary),
          ),
        ]),
      ),
      Expanded(
        child: Form(
          key: _formKey,
          child: ListView(
            padding: EdgeInsets.fromLTRB(AppSpacing.xl, AppSpacing.sm,
                AppSpacing.xl, MediaQuery.viewInsetsOf(context).bottom + 32),
            children: [
              Text(
                  'Customers get the offer when all these items are in '
                  'their cart.',
                  style: AppTextStyles.bodyMedium),
              const SizedBox(height: AppSpacing.lg),
              AppInput(
                controller: _titleCtrl,
                maxLength: 100,
                label: 'Title',
                hint: 'e.g. Family box',
                prefixIcon: Icons.fastfood_outlined,
                validator: (value) => (value ?? '').trim().length < 3
                    ? 'Write at least 3 letters'
                    : null,
              ),
              const SizedBox(height: AppSpacing.md),
              AppInput(
                controller: _descriptionCtrl,
                maxLength: 1000,
                label: 'Description (optional)',
                hint: 'What makes it special?',
                maxLines: 2,
              ),
              const SizedBox(height: AppSpacing.lg),
              _title('Items'),
              if (widget.items.isEmpty)
                Text('Add items to your menu first.',
                    style: AppTextStyles.bodyMedium),
              for (final category in widget.categories) ..._category(category),
              const SizedBox(height: AppSpacing.lg),
              _title('Offer'),
              Wrap(
                spacing: AppSpacing.sm,
                runSpacing: AppSpacing.sm,
                children: [
                  for (final (value, label, icon) in _types)
                    _typeChip(value, label, icon),
                ],
              ),
              if (_type != 'FREE_DELIVERY') ...[
                const SizedBox(height: AppSpacing.lg),
                AppInput(
                  controller: _valueCtrl,
                  label: _type == 'PERCENTAGE' ? 'Discount %' : 'Discount \$',
                  hint: _type == 'PERCENTAGE'
                      ? 'e.g. 20 for 20%'
                      : 'e.g. 5 for \$5 off',
                  keyboardType:
                      const TextInputType.numberWithOptions(decimal: true),
                  onChanged: (_) => setState(() {}),
                  validator: (_) => _value <= 0
                      ? 'Write a number above 0'
                      : _type == 'PERCENTAGE' && _value > 100
                          ? 'At most 100%'
                          : null,
                ),
              ],
              const SizedBox(height: AppSpacing.lg),
              _preview(),
              const SizedBox(height: AppSpacing.xl),
              _title('When (optional)'),
              OfferPeriod(
                start: _start,
                end: _end,
                onStart: (date) => setState(() => _start = date),
                onEnd: (date) => setState(() => _end = date),
              ),
              const SizedBox(height: AppSpacing.lg),
              AppInput(
                controller: _limitCtrl,
                label: 'How many orders can use it (optional)',
                hint: 'Leave empty for no limit',
                keyboardType: TextInputType.number,
                validator: (value) {
                  final text = (value ?? '').trim();
                  return text.isEmpty || (int.tryParse(text) ?? 0) > 0
                      ? null
                      : 'Write a whole number above 0';
                },
              ),
              const SizedBox(height: AppSpacing.xl),
              if (_error != null) ...[
                Text(_error!,
                    style: AppTextStyles.bodyMedium
                        .copyWith(color: AppColors.error)),
                const SizedBox(height: AppSpacing.md),
              ],
              SaveButton(
                label: isEdit ? 'Save changes' : 'Create combination',
                icon: isEdit ? Icons.save_outlined : Icons.add_rounded,
                onSave: _save,
              ),
            ],
          ),
        ),
      ),
    ]);
  }

  Widget _title(String text) => Padding(
        padding: const EdgeInsets.only(bottom: AppSpacing.md),
        child: Text(text, style: AppTextStyles.headlineSmall),
      );

  List<Widget> _category(Map<String, dynamic> category) {
    final items = widget.items
        .where((item) => (item['category'] as Map?)?['id'] == category['id'])
        .toList();
    if (items.isEmpty) return const [];
    return [
      Padding(
        padding: const EdgeInsets.only(bottom: AppSpacing.sm),
        child: Text('${category['name']}',
            style:
                AppTextStyles.labelMedium.copyWith(color: AppColors.primary)),
      ),
      for (final item in items) _item(item),
      const SizedBox(height: AppSpacing.sm),
    ];
  }

  Widget _item(Map<String, dynamic> item) {
    final id = item['id'] as int;
    final pieces = _pieces[id] ?? 0;
    final canAdd =
        pieces == 0 ? _pieces.length < _maxItems : pieces < _maxPieces;
    return Container(
      margin: const EdgeInsets.only(bottom: AppSpacing.sm),
      padding: const EdgeInsets.fromLTRB(
          AppSpacing.md, AppSpacing.xs, AppSpacing.xs, AppSpacing.xs),
      decoration: BoxDecoration(
        color: pieces > 0
            ? AppColors.primary.withValues(alpha: 0.1)
            : AppColors.glassWhite,
        borderRadius: BorderRadius.circular(12),
        border: Border.all(
            color: pieces > 0 ? AppColors.primary : AppColors.glassBorder),
      ),
      child: Row(children: [
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text('${item['name'] ?? ''}',
                  style: AppTextStyles.bodyMedium
                      .copyWith(color: AppColors.textPrimary)),
              Text(money(_price(item)), style: AppTextStyles.priceSmall),
            ],
          ),
        ),
        if (pieces > 0) ...[
          IconButton(
            tooltip: 'One less ${item['name']}',
            onPressed: () => _change(id, -1),
            icon: const Icon(Icons.remove_rounded, color: AppColors.primary),
          ),
          Text('$pieces', style: AppTextStyles.labelLarge),
        ],
        IconButton(
          tooltip: 'One more ${item['name']}',
          onPressed: canAdd ? () => _change(id, 1) : null,
          icon: Icon(Icons.add_rounded,
              color: canAdd ? AppColors.primary : AppColors.textHint),
        ),
      ]),
    );
  }

  Widget _typeChip(String value, String label, IconData icon) {
    final chosen = _type == value;
    final color = chosen ? AppColors.primary : AppColors.textSecondary;
    return Tappable(
      selected: chosen,
      onTap: () => setState(() {
        _type = value;
        _error = null;
      }),
      child: Container(
        constraints: const BoxConstraints(minHeight: 48),
        padding: const EdgeInsets.symmetric(horizontal: AppSpacing.lg),
        decoration: BoxDecoration(
          color: chosen
              ? AppColors.primary.withValues(alpha: 0.15)
              : AppColors.glassWhite,
          borderRadius: BorderRadius.circular(12),
          border: Border.all(
              color: chosen ? AppColors.primary : AppColors.glassBorder,
              width: chosen ? 2 : 1),
        ),
        child: Row(mainAxisSize: MainAxisSize.min, children: [
          Icon(icon, size: 18, color: color),
          const SizedBox(width: AppSpacing.sm),
          Flexible(
            child: Text(label,
                style: AppTextStyles.labelLarge.copyWith(color: color)),
          ),
        ]),
      ),
    );
  }

  Widget _preview() {
    final saves = _normalPrice - _offerPrice;
    return Container(
      padding: const EdgeInsets.all(AppSpacing.lg),
      decoration: BoxDecoration(
        color: AppColors.accent.withValues(alpha: 0.08),
        borderRadius: BorderRadius.circular(12),
        border: Border.all(color: AppColors.accent.withValues(alpha: 0.4)),
      ),
      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        Text('The customer pays', style: AppTextStyles.bodyMedium),
        Wrap(
          spacing: AppSpacing.sm,
          crossAxisAlignment: WrapCrossAlignment.center,
          children: [
            Text(money(_offerPrice), style: AppTextStyles.price),
            if (saves > 0)
              Text(money(_normalPrice),
                  semanticsLabel: 'instead of ${money(_normalPrice)}',
                  style: AppTextStyles.bodyMedium
                      .copyWith(decoration: TextDecoration.lineThrough)),
          ],
        ),
        const SizedBox(height: AppSpacing.xs),
        Text(
            _type == 'FREE_DELIVERY'
                ? 'You pay the delivery: it is taken off your items, at most '
                    'their full price.'
                : 'You pay this discount. Our commission is counted on the '
                    'lower price.',
            style: AppTextStyles.bodySmall),
      ]),
    );
  }
}

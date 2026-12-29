import 'dart:async';

import 'package:flutter/material.dart';

import '../../../core/constants/api_constants.dart';
import '../../../core/constants/app_colors.dart';
import '../../../core/constants/app_spacing.dart';
import '../../../core/constants/app_text_styles.dart';
import '../../../core/services/api_service.dart';
import '../../../core/services/location_service.dart';
import '../../../shared/widgets/price.dart';
import '../../../shared/widgets/app_empty_state.dart';
import '../../../shared/widgets/app_error_state.dart';
import '../../../shared/widgets/app_picture.dart';
import '../../../shared/widgets/app_skeleton_card.dart';
import '../../../shared/widgets/app_toast.dart';
import '../../../shared/widgets/tappable.dart';
import '../models/store_cards.dart';
import '../widgets/offer_card.dart';
import '../widgets/offer_details_sheet.dart';
import '../widgets/store_card.dart';
import 'customer_store_menu_screen.dart';

/// The offers of all stores, then the stores; or what fits the search.
class CustomerStoresScreen extends StatefulWidget {
  const CustomerStoresScreen({super.key});

  @override
  State<CustomerStoresScreen> createState() => _CustomerStoresScreenState();
}

class _CustomerStoresScreenState extends State<CustomerStoresScreen> {
  static const _filters = [
    ('offers', 'Offers', Icons.local_offer_outlined),
    ('topRated', 'Top rated', Icons.star_outline_rounded),
    ('freeDelivery', 'Free delivery', Icons.delivery_dining_rounded),
    ('under30', 'Under 30 min', Icons.schedule_rounded),
    ('newStores', 'New', Icons.fiber_new_outlined),
  ];

  // The server looks for nothing shorter.
  static const _minLetters = 2;
  static const _offersInRow = 10;

  final _searchCtrl = TextEditingController();
  final Set<String> _chosen = {};
  Timer? _typing;
  int _requestId = 0;
  ({double lat, double lng})? _position;

  bool _isLoading = true;
  bool _failed = false;
  bool _loadedOnce = false;
  String _shownSearch = '';
  String _requestedSearch = '';
  List<StoreOffer> _offers = [];
  List<StoreSummary> _stores = [];
  List<Map<String, dynamic>> _categories = [];
  List<Map<String, dynamic>> _items = [];

  @override
  void initState() {
    super.initState();
    _start();
  }

  @override
  void dispose() {
    _typing?.cancel();
    _searchCtrl.dispose();
    super.dispose();
  }

  // The list does not wait for the phone to find out where it is.
  Future<void> _start() async {
    final load = _load();
    final position = await LocationService.instance.roughPosition();
    await load;
    if (position == null || !mounted) return;
    _position = position;
    await _load();
  }

  String get _search {
    final text = _searchCtrl.text.trim();
    return text.length < _minLetters ? '' : text;
  }

  void _onTyped(String _) {
    _typing?.cancel();
    setState(() {});
    // What is on its way, or else on the screen, is for this text already.
    if (_search == (_isLoading ? _requestedSearch : _shownSearch)) return;
    _typing = Timer(const Duration(milliseconds: 300), _load);
  }

  void _searchFor(String text) {
    _searchCtrl.text = text;
    FocusScope.of(context).unfocus();
    _load();
  }

  void _toggle(String filter) {
    _chosen.contains(filter) ? _chosen.remove(filter) : _chosen.add(filter);
    _load();
  }

  Future<void> _load() async {
    if (!mounted) return;
    _typing?.cancel();
    final request = ++_requestId;
    final search = _requestedSearch = _search;
    setState(() {
      _isLoading = true;
      _failed = false;
    });
    try {
      final res = await ApiService.instance.get(
        ApiConstants.browseStores,
        queryParams: {
          if (search.isNotEmpty) 'q': search,
          for (final filter in _chosen) filter: true,
          if (_position != null) ...{
            'lat': _position!.lat,
            'lng': _position!.lng,
          },
        },
      );
      if (!mounted || request != _requestId) return;
      final data = res.data as Map<String, dynamic>;
      List<Map<String, dynamic>> list(String name) =>
          (data[name] as List? ?? []).cast<Map<String, dynamic>>();
      setState(() {
        _offers = list('offers').map(StoreOffer.fromJson).toList();
        _stores = list('stores').map(StoreSummary.fromJson).toList();
        _categories = list('categories');
        _items = list('items');
        _shownSearch = search;
        _loadedOnce = true;
      });
    } catch (e) {
      if (!mounted || request != _requestId) return;
      setState(() => _failed = true);
      AppToast.error(context, ApiService.getErrorMessage(e));
    } finally {
      if (mounted && request == _requestId) {
        setState(() => _isLoading = false);
      }
    }
  }

  void _openStore(int id, String name, {int? itemId}) {
    Navigator.push(
      context,
      MaterialPageRoute(
        builder: (_) => CustomerStoreMenuScreen(
            merchantId: id,
            merchantName: name,
            searchedItemId: itemId,
            position: _position),
      ),
    );
  }

  Future<void> _openOffer(StoreOffer offer) async {
    if (await showOfferDetails(context, offer) && mounted) {
      if (offer.isCombo && offer.store.isOpen) {
        AppToast.success(context, '${offer.title} added to cart');
      }
      _openStore(offer.store.id, offer.store.name);
    }
  }

  @override
  Widget build(BuildContext context) {
    return Column(children: [
      _searchField(),
      _filterRow(),
      SizedBox(
        height: 2,
        child: _isLoading && _loadedOnce
            ? const LinearProgressIndicator(
                color: AppColors.primary, backgroundColor: Colors.transparent)
            : null,
      ),
      Expanded(child: _content()),
    ]);
  }

  Widget _searchField() {
    return Padding(
      padding: const EdgeInsets.fromLTRB(
          AppSpacing.xl, AppSpacing.lg, AppSpacing.xl, AppSpacing.md),
      child: TextField(
        controller: _searchCtrl,
        onChanged: _onTyped,
        onSubmitted: (_) => _load(),
        textInputAction: TextInputAction.search,
        maxLength: 64,
        style: AppTextStyles.bodyLarge,
        decoration: InputDecoration(
          hintText: 'Search food or stores',
          counterText: '',
          prefixIcon: const Icon(Icons.search_rounded,
              color: AppColors.textHint, size: 20),
          suffixIcon: _searchCtrl.text.isEmpty
              ? null
              : IconButton(
                  tooltip: 'Clear search',
                  icon: const Icon(Icons.close_rounded,
                      color: AppColors.textHint, size: 20),
                  onPressed: () {
                    _searchCtrl.clear();
                    _load();
                  },
                ),
        ),
      ),
    );
  }

  Widget _filterRow() {
    return SingleChildScrollView(
      scrollDirection: Axis.horizontal,
      padding: const EdgeInsets.fromLTRB(
          AppSpacing.xl, 0, AppSpacing.xl, AppSpacing.md),
      child: Row(children: [
        for (final (filter, label, icon) in _filters)
          Padding(
            padding: const EdgeInsets.only(right: AppSpacing.sm),
            child: _filterChip(filter, label, icon),
          ),
      ]),
    );
  }

  Widget _filterChip(String filter, String label, IconData icon) {
    final chosen = _chosen.contains(filter);
    final color = chosen ? AppColors.background : AppColors.textPrimary;
    return Tappable(
      selected: chosen,
      onTap: () => _toggle(filter),
      radius: 24,
      child: Container(
        constraints: const BoxConstraints(minHeight: 44),
        padding: const EdgeInsets.symmetric(horizontal: AppSpacing.lg),
        decoration: BoxDecoration(
          color: chosen ? AppColors.primary : AppColors.glassWhite,
          borderRadius: BorderRadius.circular(24),
          border: Border.all(
              color: chosen ? AppColors.primary : AppColors.glassBorder),
        ),
        child: Row(mainAxisSize: MainAxisSize.min, children: [
          Icon(chosen ? Icons.check_rounded : icon, size: 18, color: color),
          const SizedBox(width: AppSpacing.sm),
          Text(label, style: AppTextStyles.labelMedium.copyWith(color: color)),
        ]),
      ),
    );
  }

  Widget _content() {
    if (_failed && !_loadedOnce) {
      return AppErrorState(
          message: 'We could not load the stores.', onRetry: _load);
    }
    if (!_loadedOnce) {
      return ListView.separated(
        padding: const EdgeInsets.symmetric(horizontal: AppSpacing.xl),
        itemCount: 4,
        separatorBuilder: (_, __) => const SizedBox(height: AppSpacing.lg),
        itemBuilder: (_, __) => const AppSkeletonCard(height: 210),
      );
    }
    final parts = _shownSearch.isEmpty ? _everything() : _found();
    return RefreshIndicator(
      onRefresh: _load,
      color: AppColors.primary,
      child: ListView.builder(
        physics: const AlwaysScrollableScrollPhysics(),
        keyboardDismissBehavior: ScrollViewKeyboardDismissBehavior.onDrag,
        padding: const EdgeInsets.only(bottom: 100),
        itemCount: parts.length,
        itemBuilder: (_, i) => parts[i],
      ),
    );
  }

  List<Widget> _everything() {
    if (_offers.isEmpty && _stores.isEmpty) return [_nothing()];
    return [
      if (_offers.isNotEmpty) ...[
        _title(
          'Offers',
          action: _offers.length > 2
              ? TextButton(
                  onPressed: _showAllOffers,
                  child: Text('See all (${_offers.length})',
                      style: AppTextStyles.labelMedium
                          .copyWith(color: AppColors.primary)),
                )
              : null,
        ),
        _offerRow(),
      ],
      if (_stores.isNotEmpty) ...[
        _title('Stores'),
        for (final store in _stores) _storeCard(store),
      ],
    ];
  }

  // Not a list: that needs a fixed height, and letters can be large.
  Widget _offerRow() {
    final offers = _offers.take(_offersInRow).toList();
    final width = (MediaQuery.sizeOf(context).width * 0.75).clamp(240.0, 320.0);
    return SingleChildScrollView(
      scrollDirection: Axis.horizontal,
      padding: const EdgeInsets.symmetric(horizontal: AppSpacing.xl),
      child: IntrinsicHeight(
        child: Row(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
          for (final offer in offers)
            Padding(
              padding: const EdgeInsets.only(right: AppSpacing.md),
              child: SizedBox(
                width: width,
                child: OfferCard(offer: offer, onTap: () => _openOffer(offer)),
              ),
            ),
        ]),
      ),
    );
  }

  void _showAllOffers() {
    Navigator.push(
      context,
      MaterialPageRoute(
        builder: (ctx) => Scaffold(
          backgroundColor: AppColors.background,
          appBar: AppBar(
            backgroundColor: AppColors.background,
            iconTheme: const IconThemeData(color: AppColors.textPrimary),
            title: Text('All offers', style: AppTextStyles.headlineMedium),
          ),
          body: SafeArea(
            child: ListView.separated(
              padding: const EdgeInsets.all(AppSpacing.xl),
              itemCount: _offers.length,
              separatorBuilder: (_, __) =>
                  const SizedBox(height: AppSpacing.lg),
              itemBuilder: (_, i) => OfferCard(
                  offer: _offers[i], onTap: () => _openOffer(_offers[i])),
            ),
          ),
        ),
      ),
    );
  }

  List<Widget> _found() {
    if (_stores.isEmpty && _items.isEmpty && _categories.isEmpty) {
      return [_nothing()];
    }
    return [
      if (_categories.isNotEmpty) ...[
        _title('Categories'),
        Padding(
          padding: const EdgeInsets.symmetric(horizontal: AppSpacing.xl),
          child: Wrap(
            spacing: AppSpacing.sm,
            runSpacing: AppSpacing.sm,
            children: [for (final category in _categories) _category(category)],
          ),
        ),
      ],
      if (_items.isNotEmpty) ...[
        _title('Items'),
        for (final item in _items) _itemRow(item),
      ],
      if (_stores.isNotEmpty) ...[
        _title('Stores'),
        for (final store in _stores) _storeCard(store),
      ],
    ];
  }

  Widget _nothing() {
    final filtered = _chosen.isNotEmpty;
    return AppEmptyState(
      icon: Icons.search_off_rounded,
      message: _shownSearch.isNotEmpty
          ? 'Nothing found for "$_shownSearch"'
              '${filtered ? ' with these filters' : ''}'
          : filtered
              ? 'No store fits these filters now'
              : 'No stores available yet',
      actionLabel: filtered ? 'Remove filters' : null,
      onAction: () {
        _chosen.clear();
        _load();
      },
    );
  }

  Widget _title(String text, {Widget? action}) {
    return Padding(
      padding: const EdgeInsets.fromLTRB(
          AppSpacing.xl, AppSpacing.lg, AppSpacing.xl, AppSpacing.md),
      child: Row(children: [
        Expanded(
          child: Semantics(
              header: true,
              child: Text(text, style: AppTextStyles.headlineMedium)),
        ),
        if (action != null) action,
      ]),
    );
  }

  Widget _storeCard(StoreSummary store) {
    return Padding(
      padding: const EdgeInsets.fromLTRB(
          AppSpacing.xl, 0, AppSpacing.xl, AppSpacing.lg),
      child: StoreCard(
          store: store, onTap: () => _openStore(store.id, store.name)),
    );
  }

  Widget _category(Map<String, dynamic> category) {
    final name = category['name'] as String? ?? '';
    final stores = category['storeCount'] as int? ?? 0;
    return Tappable(
      onTap: () => _searchFor(name),
      child: Container(
        padding: const EdgeInsets.symmetric(
            horizontal: AppSpacing.lg, vertical: AppSpacing.md),
        decoration: BoxDecoration(
          color: AppColors.glassWhite,
          borderRadius: BorderRadius.circular(12),
          border: Border.all(color: AppColors.glassBorder),
        ),
        child: Text('$name · ${stores == 1 ? '1 store' : '$stores stores'}',
            style: AppTextStyles.labelMedium
                .copyWith(color: AppColors.textPrimary)),
      ),
    );
  }

  Widget _itemRow(Map<String, dynamic> item) {
    final isOpen = item['storeIsOpen'] == true;
    final storeName = item['storeName'] as String? ?? 'Store';
    return Padding(
      padding: const EdgeInsets.fromLTRB(
          AppSpacing.xl, 0, AppSpacing.xl, AppSpacing.sm),
      child: Tappable(
        onTap: () => _openStore(item['storeId'] as int, storeName,
            itemId: item['id'] as int),
        child: Container(
          padding: const EdgeInsets.all(AppSpacing.sm),
          decoration: BoxDecoration(
            color: AppColors.glassWhite,
            borderRadius: BorderRadius.circular(12),
          ),
          child: Row(children: [
            ClipRRect(
              borderRadius: BorderRadius.circular(8),
              child: SizedBox.square(
                  dimension: 56,
                  child: AppPicture(url: item['imageUrl'] as String?)),
            ),
            const SizedBox(width: AppSpacing.md),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(item['name'] as String? ?? '',
                      style: AppTextStyles.labelLarge,
                      maxLines: 2,
                      overflow: TextOverflow.ellipsis),
                  Text(isOpen ? storeName : '$storeName · Closed',
                      style: AppTextStyles.bodyMedium,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis),
                ],
              ),
            ),
            const SizedBox(width: AppSpacing.sm),
            Price(item['price'], align: CrossAxisAlignment.end),
          ]),
        ),
      ),
    );
  }
}

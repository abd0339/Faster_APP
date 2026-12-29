import 'package:flutter/foundation.dart' show kIsWeb;
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import '../../../core/constants/app_colors.dart';
import '../../../core/constants/app_spacing.dart';
import '../../../core/constants/app_text_styles.dart';
import '../../../core/constants/api_constants.dart';
import '../../../core/services/api_service.dart';
import '../../../shared/widgets/app_empty_state.dart';
import '../../../shared/widgets/app_picture.dart';
import '../../../shared/widgets/glass_card.dart';
import '../../../shared/widgets/app_error_state.dart';
import '../../../shared/widgets/app_toast.dart';
import '../../../shared/widgets/profile_avatar.dart';
import '../../../shared/widgets/tappable.dart';
import '../models/cart_item.dart';
import '../models/store_cards.dart';
import '../services/cart_service.dart';
import '../widgets/add_to_cart.dart';
import '../widgets/offer_card.dart';
import '../widgets/offer_details_sheet.dart';
import '../widgets/store_labels.dart';
import 'customer_cart_screen.dart';
import 'store_info_screen.dart';
import '../../../core/utils/money.dart';

class CustomerStoreMenuScreen extends StatefulWidget {
  final int merchantId;
  final String merchantName;

  /// The item the customer looked for: shown first.
  final int? searchedItemId;

  /// About where the customer is, for the delivery time.
  final ({double lat, double lng})? position;

  const CustomerStoreMenuScreen({
    super.key,
    required this.merchantId,
    required this.merchantName,
    this.searchedItemId,
    this.position,
  });

  @override
  State<CustomerStoreMenuScreen> createState() =>
      _CustomerStoreMenuScreenState();
}

class _CustomerStoreMenuScreenState extends State<CustomerStoreMenuScreen> {
  // Only what can be ordered now.
  List<({String name, String icon, List<Map<String, dynamic>> items})>
      _categories = [];
  Map<String, dynamic>? _details;
  StoreSummary? _store;
  List<StoreOffer> _offers = [];
  String? _shownCategory;
  bool _isLoading = true;
  bool _failed = false;

  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    if (!mounted) return;
    setState(() {
      _isLoading = true;
      _failed = false;
    });
    try {
      final position = widget.position;
      final results = await Future.wait([
        ApiService.instance.get(ApiConstants.storeMenu(widget.merchantId)),
        ApiService.instance.get(
          ApiConstants.storeDetails(widget.merchantId),
          queryParams: {
            if (position != null) ...{
              'lat': position.lat,
              'lng': position.lng,
            },
          },
        ),
      ]);
      if (!mounted) return;

      final menu = (results[0].data as Map<String, dynamic>)['menu'] as List?;
      final details = results[1].data as Map<String, dynamic>;
      setState(() {
        _categories = [
          for (final category
              in (menu ?? const []).cast<Map<String, dynamic>>())
            (
              name: category['name'] as String? ?? '',
              icon: category['icon'] as String? ?? '',
              items: (category['items'] as List? ?? const [])
                  .cast<Map<String, dynamic>>()
                  .where(
                      (i) => i['isAvailable'] == true && i['isSnoozed'] != true)
                  .toList(),
            )
        ].where((category) => category.items.isNotEmpty).toList();
        if (!_categories.any((c) => c.name == _shownCategory)) {
          _shownCategory = null;
        }
        _details = details;
        _store =
            StoreSummary.fromJson(details['store'] as Map<String, dynamic>);
        _offers = (details['offers'] as List? ?? const [])
            .cast<Map<String, dynamic>>()
            .map(StoreOffer.fromJson)
            .toList();
      });
    } catch (e) {
      if (!mounted) return;
      setState(() => _failed = true);
      AppToast.error(context, ApiService.getErrorMessage(e));
    } finally {
      if (mounted) setState(() => _isLoading = false);
    }
  }

  // Only when the server said so: the order itself is checked there again.
  bool get _isClosed => _store?.isOpen == false;

  Future<void> _addToCart(Map<String, dynamic> item) async {
    if (!kIsWeb) HapticFeedback.lightImpact();
    final added = await addToCart(
      context,
      [
        CartItem(
          itemId: item['id'] as int,
          name: item['name'] as String,
          price: (item['price'] as num).toDouble(),
          imageUrl: item['imageUrl'] as String?,
        ),
      ],
      storeId: widget.merchantId,
      storeName: widget.merchantName,
    );
    if (!added || !mounted) return;
    setState(() {}); // Rebuild cart badge
    AppToast.success(context, '${item['name']} added to cart');
  }

  Future<void> _openOffer(StoreOffer offer) async {
    final added = await showOfferDetails(context, offer, inStore: true);
    if (!added || !mounted) return;
    setState(() {});
    AppToast.success(context, '${offer.title} added to cart');
  }

  Future<void> _openInfo() async {
    await Navigator.push(
      context,
      MaterialPageRoute(
        builder: (_) => StoreInfoScreen(
            store: _store!,
            details: _details!,
            onChanged: () {
              if (mounted) _load();
            }),
      ),
    );
  }

  int _cartQty(int itemId) => CartService.instance.items
      .where((i) => i.itemId == itemId)
      .fold(0, (sum, i) => sum + i.quantity);

  Map<String, dynamic>? _itemById(int? id) => _categories
      .expand((category) => category.items)
      .where((item) => item['id'] == id)
      .firstOrNull;

  /// The offer to show on one item: its highest percentage, or another one
  /// that is for it. Free delivery on everything is said at the top.
  String? _itemOffer(int itemId, String category) {
    final offers = _offers
        .where((o) =>
            o.covers(itemId, category) &&
            !(o.isForWholeStore && o.type == 'FREE_DELIVERY'))
        .toList();
    if (offers.isEmpty) return null;
    double rank(StoreOffer o) => o.type == 'PERCENTAGE' ? o.discount : 0;
    return offers.reduce((a, b) => rank(b) > rank(a) ? b : a).label;
  }

  @override
  Widget build(BuildContext context) {
    final cartCount = CartService.instance.totalItems;

    return Scaffold(
      backgroundColor: AppColors.background,
      body: SafeArea(
        child: _store == null ? _beforeLoaded() : _page(),
      ),
      // Cart FAB
      floatingActionButton: cartCount > 0
          ? FloatingActionButton.extended(
              heroTag: 'cart_fab',
              onPressed: () async {
                await Navigator.push(
                  context,
                  MaterialPageRoute(builder: (_) => const CustomerCartScreen()),
                );
                if (mounted) setState(() {}); // Refresh cart badge
              },
              backgroundColor: AppColors.primary,
              foregroundColor: AppColors.background,
              icon: const Icon(Icons.shopping_cart_rounded),
              label: Text(
                // No sum: the offer is only taken off in the cart.
                'View cart · '
                '${cartCount == 1 ? '1 item' : '$cartCount items'}',
                style: AppTextStyles.labelLarge
                    .copyWith(color: AppColors.background),
              ),
            )
          : null,
    );
  }

  Widget _backButton() {
    return IconButton.filled(
      tooltip: 'Back',
      style: IconButton.styleFrom(
        backgroundColor: AppColors.background.withValues(alpha: 0.7),
        foregroundColor: AppColors.textPrimary,
        minimumSize: const Size.square(48),
      ),
      onPressed: () => Navigator.pop(context),
      icon: const Icon(Icons.arrow_back_rounded),
    );
  }

  Widget _beforeLoaded() {
    return Column(children: [
      Padding(
        padding: const EdgeInsets.all(AppSpacing.md),
        child: Row(children: [
          _backButton(),
          const SizedBox(width: AppSpacing.md),
          Expanded(
            child: Text(widget.merchantName,
                style: AppTextStyles.headlineMedium,
                maxLines: 2,
                overflow: TextOverflow.ellipsis),
          ),
        ]),
      ),
      Expanded(
        child: _failed && !_isLoading
            ? AppErrorState(
                message: 'We could not load the menu.', onRetry: _load)
            : const Center(
                child: CircularProgressIndicator(color: AppColors.primary)),
      ),
    ]);
  }

  Widget _page() {
    final searched = _itemById(widget.searchedItemId);
    final popular = [
      for (final id in _details!['popularItemIds'] as List? ?? const [])
        _itemById(id as int)
    ].nonNulls.toList();
    final shown = _shownCategory == null
        ? _categories
        : _categories.where((c) => c.name == _shownCategory).toList();
    final parts = <Widget>[
      _header(),
      if (_offers.isNotEmpty) _offerRow(),
      if (_categories.isEmpty)
        const AppEmptyState(
            icon: Icons.fastfood_outlined, message: 'No items available'),
      if (searched != null) ...[
        _title('You looked for'),
        _itemCard(searched),
      ],
      if (_categories.length > 1) _categoryRow(),
      if (popular.isNotEmpty && _shownCategory == null) ...[
        _title('Popular'),
        for (final item in popular) _itemCard(item),
      ],
      for (final category in shown) ...[
        _title(category.name, icon: category.icon),
        for (final item in category.items)
          _itemCard(item, category: category.name),
      ],
    ];
    return RefreshIndicator(
      onRefresh: _load,
      color: AppColors.primary,
      child: ListView.builder(
        physics: const AlwaysScrollableScrollPhysics(),
        // Clears the floating cart button.
        padding: const EdgeInsets.only(bottom: 120),
        itemCount: parts.length,
        itemBuilder: (_, i) => parts[i],
      ),
    );
  }

  Widget _header() {
    final store = _store!;
    final opening = _details!['openingText'] as String?;
    return Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
      SizedBox(
        height: 200,
        child: Stack(children: [
          Positioned.fill(
            bottom: 32,
            child:
                AppPicture(url: store.coverUrl, icon: Icons.storefront_rounded),
          ),
          Positioned(
              top: AppSpacing.md, left: AppSpacing.md, child: _backButton()),
          Positioned(
            left: AppSpacing.xl,
            bottom: 0,
            child: Container(
              padding: const EdgeInsets.all(AppSpacing.xs),
              decoration: const BoxDecoration(
                  color: AppColors.background, shape: BoxShape.circle),
              child: DecoratedBox(
                decoration: const BoxDecoration(
                    color: AppColors.surface, shape: BoxShape.circle),
                child: ProfileAvatar(
                    photoUrl: store.photoUrl,
                    icon: Icons.store_rounded,
                    size: 72),
              ),
            ),
          ),
        ]),
      ),
      Padding(
        padding: const EdgeInsets.fromLTRB(
            AppSpacing.xl, AppSpacing.md, AppSpacing.xl, 0),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Semantics(
                header: true,
                child: Text(store.name, style: AppTextStyles.headlineLarge)),
            if (store.description != null)
              Text(store.description!,
                  style: AppTextStyles.bodyMedium,
                  maxLines: 2,
                  overflow: TextOverflow.ellipsis),
            const SizedBox(height: AppSpacing.md),
            Wrap(
              spacing: AppSpacing.lg,
              runSpacing: AppSpacing.sm,
              children: [
                if (store.tooFar)
                  const IconNote(
                      Icons.location_off_outlined, 'Too far for delivery',
                      color: AppColors.warning)
                else
                  IconNote(Icons.schedule_rounded, store.time),
                if (store.freeDelivery)
                  const IconNote(Icons.delivery_dining_rounded, 'Free delivery',
                      color: AppColors.accent),
                IconNote(
                    store.isOpen
                        ? Icons.check_circle_outline_rounded
                        : Icons.do_not_disturb_on_outlined,
                    opening ?? (store.isOpen ? 'Open' : 'Closed'),
                    color: store.isOpen ? AppColors.accent : AppColors.error),
              ],
            ),
            const SizedBox(height: AppSpacing.md),
            GlassCard(
              padding: const EdgeInsets.symmetric(
                  horizontal: AppSpacing.lg, vertical: AppSpacing.md),
              borderRadius: 12,
              onTap: _openInfo,
              child: Row(children: [
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      RatingNote(
                          rating: store.rating, count: store.ratingCount),
                      const SizedBox(height: AppSpacing.xs),
                      Text('Reviews, address and opening hours',
                          style: AppTextStyles.bodySmall),
                    ],
                  ),
                ),
                const Icon(Icons.chevron_right_rounded,
                    color: AppColors.textHint),
              ]),
            ),
          ],
        ),
      ),
    ]);
  }

  Widget _offerRow() {
    final width = (MediaQuery.sizeOf(context).width * 0.7).clamp(220.0, 300.0);
    return Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
      _title('Offers'),
      SingleChildScrollView(
        scrollDirection: Axis.horizontal,
        padding: const EdgeInsets.symmetric(horizontal: AppSpacing.xl),
        child: Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
          for (final offer in _offers)
            Padding(
              padding: const EdgeInsets.only(right: AppSpacing.md),
              child: SizedBox(
                width: width,
                child: OfferCard(
                    offer: offer,
                    showStore: false,
                    onTap: () => _openOffer(offer)),
              ),
            ),
        ]),
      ),
    ]);
  }

  Widget _categoryRow() {
    return SingleChildScrollView(
      scrollDirection: Axis.horizontal,
      padding: const EdgeInsets.fromLTRB(
          AppSpacing.xl, AppSpacing.xl, AppSpacing.xl, 0),
      child: Row(children: [
        for (final name in <String?>[null, ..._categories.map((c) => c.name)])
          Padding(
            padding: const EdgeInsets.only(right: AppSpacing.sm),
            child: Tappable(
              selected: _shownCategory == name,
              onTap: () => setState(() => _shownCategory = name),
              child: Container(
                constraints: const BoxConstraints(minHeight: 44),
                padding: const EdgeInsets.symmetric(horizontal: AppSpacing.lg),
                alignment: Alignment.center,
                decoration: BoxDecoration(
                  border: Border(
                    bottom: BorderSide(
                        width: 2,
                        color: _shownCategory == name
                            ? AppColors.primary
                            : Colors.transparent),
                  ),
                ),
                child: Text(name ?? 'All',
                    style: AppTextStyles.labelLarge.copyWith(
                        color: _shownCategory == name
                            ? AppColors.primary
                            : AppColors.textSecondary)),
              ),
            ),
          ),
      ]),
    );
  }

  Widget _title(String text, {String icon = ''}) {
    return Padding(
      padding: const EdgeInsets.fromLTRB(
          AppSpacing.xl, AppSpacing.xl, AppSpacing.xl, AppSpacing.md),
      child: Row(children: [
        if (icon.isNotEmpty) ...[
          Text(icon, style: const TextStyle(fontSize: 18)),
          const SizedBox(width: AppSpacing.sm),
        ],
        Expanded(
          child: Semantics(
              header: true,
              child: Text(text, style: AppTextStyles.headlineSmall)),
        ),
      ]),
    );
  }

  Widget _itemCard(Map<String, dynamic> item, {String? category}) {
    final itemId = item['id'] as int;
    final description = item['description'] as String?;
    final qty = _cartQty(itemId);
    final offer = _itemOffer(itemId,
        category ?? _categories.firstWhere((c) => c.items.contains(item)).name);

    return Padding(
      padding: const EdgeInsets.fromLTRB(
          AppSpacing.xl, 0, AppSpacing.xl, AppSpacing.md),
      child: GlassCard(
        padding: const EdgeInsets.all(AppSpacing.md),
        child: Row(children: [
          ClipRRect(
            borderRadius: BorderRadius.circular(12),
            child: SizedBox.square(
                dimension: 80,
                child: AppPicture(url: item['imageUrl'] as String?)),
          ),
          const SizedBox(width: AppSpacing.md),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  item['name'] as String? ?? '',
                  style: AppTextStyles.labelLarge,
                  maxLines: 2,
                  overflow: TextOverflow.ellipsis,
                ),
                if (description != null && description.isNotEmpty)
                  Text(
                    description,
                    style: AppTextStyles.bodyMedium,
                    maxLines: 2,
                    overflow: TextOverflow.ellipsis,
                  ),
                const SizedBox(height: AppSpacing.xs),
                Wrap(
                  spacing: AppSpacing.sm,
                  runSpacing: AppSpacing.xs,
                  crossAxisAlignment: WrapCrossAlignment.center,
                  children: [
                    Text(money(item['price']), style: AppTextStyles.priceSmall),
                    if (offer != null)
                      IconNote(Icons.local_offer_outlined, offer,
                          color: AppColors.primary),
                  ],
                ),
              ],
            ),
          ),

          // Add / Qty control
          if (!_isClosed) ...[
            const SizedBox(width: AppSpacing.sm),
            qty == 0
                ? IconButton.filled(
                    tooltip: 'Add to cart',
                    style: IconButton.styleFrom(
                      backgroundColor: AppColors.primary,
                      foregroundColor: AppColors.background,
                      minimumSize: const Size.square(44),
                    ),
                    onPressed: () => _addToCart(item),
                    icon: const Icon(Icons.add_rounded),
                  )
                : _qtyControl(itemId, qty),
          ],
        ]),
      ),
    );
  }

  Widget _qtyControl(int itemId, int qty) {
    Widget button(String label, IconData icon, int change) => IconButton(
          tooltip: label,
          color: AppColors.primary,
          constraints: const BoxConstraints(minWidth: 36, minHeight: 44),
          padding: EdgeInsets.zero,
          onPressed: () {
            if (!kIsWeb) HapticFeedback.selectionClick();
            CartService.instance.updateQuantity(itemId, qty + change);
            setState(() {});
          },
          icon: Icon(icon, size: 20),
        );
    return Row(mainAxisSize: MainAxisSize.min, children: [
      button('One less', Icons.remove_rounded, -1),
      Text('$qty', style: AppTextStyles.labelLarge),
      button('One more', Icons.add_rounded, 1),
    ]);
  }
}

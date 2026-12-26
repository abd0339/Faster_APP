import 'package:flutter/foundation.dart' show kIsWeb;
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import '../../../core/constants/app_colors.dart';
import '../../../core/constants/app_spacing.dart';
import '../../../core/constants/app_text_styles.dart';
import '../../../core/constants/api_constants.dart';
import '../../../core/services/api_service.dart';
import '../../../core/utils/offer_label.dart';
import '../../../shared/widgets/glass_card.dart';
import '../../../shared/widgets/app_button.dart';
import '../../../shared/widgets/app_error_state.dart';
import '../../../shared/widgets/app_toast.dart';
import '../../../shared/widgets/tappable.dart';
import '../models/cart_item.dart';
import '../services/cart_service.dart';
import 'customer_cart_screen.dart';
import '../../../core/utils/money.dart';

class CustomerStoreMenuScreen extends StatefulWidget {
  final int merchantId;
  final String merchantName;

  const CustomerStoreMenuScreen({
    super.key,
    required this.merchantId,
    required this.merchantName,
  });

  @override
  State<CustomerStoreMenuScreen> createState() =>
      _CustomerStoreMenuScreenState();
}

class _CustomerStoreMenuScreenState extends State<CustomerStoreMenuScreen> {
  List<dynamic> _categories = [];
  List<dynamic> _offers = [];
  Map<String, dynamic>? _storeStatus;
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
      final results = await Future.wait([
        ApiService.instance.get(ApiConstants.storeMenu(widget.merchantId)),
        ApiService.instance.get(ApiConstants.storeStatus(widget.merchantId)),
        ApiService.instance.get('/api/store/${widget.merchantId}/offers'),
      ]);
      if (!mounted) return;

      final menuResponse = results[0].data as Map<String, dynamic>?;
      final cats = menuResponse?['menu'] as List? ?? [];

      final offerData = results[2].data;
      setState(() {
        _categories = cats;
        _storeStatus = results[1].data as Map<String, dynamic>?;
        _offers = offerData is List ? offerData : [];
      });
    } catch (e) {
      if (!mounted) return;
      setState(() => _failed = true);
      _showError(ApiService.getErrorMessage(e));
    } finally {
      if (mounted) setState(() => _isLoading = false);
    }
  }

  // Only when the server said so: the order itself is checked there again.
  bool get _isClosed => _storeStatus?['isOpen'] == false;

  void _addToCart(Map<String, dynamic> item) {
    if (!kIsWeb) HapticFeedback.lightImpact();

    final cartItem = CartItem(
      itemId: item['id'] as int,
      name: item['name'] as String,
      price: (item['price'] as num).toDouble(),
      imageUrl: item['imageUrl'] as String?,
    );

    final success = CartService.instance.addItem(
      cartItem,
      widget.merchantId,
      widget.merchantName,
    );

    if (!success && mounted) {
      // Cart has items from different merchant
      _showMerchantConflictSheet();
      return;
    }

    setState(() {}); // Rebuild cart badge
    AppToast.success(context, '${item['name']} added to cart');
  }

  void _showMerchantConflictSheet() {
    showModalBottomSheet(
      context: context,
      backgroundColor: AppColors.surface,
      shape: const RoundedRectangleBorder(
        borderRadius: BorderRadius.vertical(top: Radius.circular(24)),
      ),
      builder: (ctx) => Padding(
        padding: const EdgeInsets.all(AppSpacing.xl),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            const Icon(Icons.warning_amber_rounded,
                color: AppColors.warning, size: 40),
            const SizedBox(height: AppSpacing.lg),
            Text('Start a new cart?', style: AppTextStyles.headlineMedium),
            const SizedBox(height: AppSpacing.sm),
            Text(
              'Your cart has items from "${CartService.instance.merchantName}". '
              'Starting a new order will clear your current cart.',
              style: AppTextStyles.bodyMedium,
              textAlign: TextAlign.center,
            ),
            const SizedBox(height: AppSpacing.xl),
            AppButton(
              label: 'Clear cart & continue',
              icon: Icons.refresh_rounded,
              color: AppColors.warning,
              textColor: AppColors.background,
              onPressed: () {
                CartService.instance.clear();
                Navigator.pop(ctx);
              },
            ),
            const SizedBox(height: AppSpacing.md),
            Tappable(
              onTap: () => Navigator.pop(ctx),
              child: Padding(
                padding: const EdgeInsets.all(AppSpacing.md),
                child: Text('Keep current cart',
                    style: AppTextStyles.labelLarge
                        .copyWith(color: AppColors.textHint)),
              ),
            ),
          ],
        ),
      ),
    );
  }

  int _cartQty(int itemId) {
    final items = CartService.instance.items;
    try {
      return items.firstWhere((i) => i.itemId == itemId).quantity;
    } catch (_) {
      return 0;
    }
  }

  @override
  Widget build(BuildContext context) {
    final cartCount = CartService.instance.totalItems;
    final isOpen = !_isClosed;

    return Scaffold(
      backgroundColor: AppColors.background,
      body: SafeArea(
        child: Column(
          children: [
            _buildHeader(isOpen, cartCount),
            Expanded(
              child: _isLoading
                  ? const Center(
                      child:
                          CircularProgressIndicator(color: AppColors.primary))
                  : _buildMenu(),
            ),
          ],
        ),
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
                setState(() {}); // Refresh cart badge
              },
              backgroundColor: AppColors.primary,
              foregroundColor: AppColors.background,
              icon: const Icon(Icons.shopping_cart_rounded),
              label: Text(
                '$cartCount items — ${money(CartService.instance.subtotal)}',
                style: AppTextStyles.labelLarge
                    .copyWith(color: AppColors.background),
              ),
            )
          : null,
    );
  }

  Widget _buildHeader(bool isOpen, int cartCount) {
    return Padding(
      padding: const EdgeInsets.fromLTRB(
          AppSpacing.xl, AppSpacing.lg, AppSpacing.xl, AppSpacing.sm),
      child: Row(children: [
        Tappable(
          label: 'Back',
          onTap: () => Navigator.pop(context),
          child: Container(
            padding: const EdgeInsets.all(AppSpacing.md),
            decoration: BoxDecoration(
              color: AppColors.glassWhite,
              borderRadius: BorderRadius.circular(12),
              border: Border.all(color: AppColors.glassBorder),
            ),
            child: const Icon(Icons.arrow_back_rounded,
                color: AppColors.textPrimary, size: 20),
          ),
        ),
        const SizedBox(width: AppSpacing.lg),
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(widget.merchantName,
                  style: AppTextStyles.headlineMedium,
                  overflow: TextOverflow.ellipsis),
              Row(children: [
                Container(
                  width: 7,
                  height: 7,
                  margin: const EdgeInsets.only(right: AppSpacing.xs),
                  decoration: BoxDecoration(
                    shape: BoxShape.circle,
                    color: isOpen ? AppColors.accent : AppColors.error,
                  ),
                ),
                Expanded(
                  child: Text(
                    isOpen
                        ? 'Open'
                        : _storeStatus?['message'] as String? ?? 'Closed',
                    style: AppTextStyles.caption.copyWith(
                      color: isOpen ? AppColors.accent : AppColors.error,
                    ),
                  ),
                ),
              ]),
            ],
          ),
        ),
      ]),
    );
  }

  Widget _buildMenu() {
    if (_failed && _categories.isEmpty) {
      return AppErrorState(
          message: 'We could not load the menu.', onRetry: _load);
    }
    if (_categories.isEmpty) {
      return Center(
        child: Text('No items available', style: AppTextStyles.bodyMedium),
      );
    }

    return RefreshIndicator(
      onRefresh: _load,
      color: AppColors.primary,
      child: ListView(
        // bottom: 120 clears the floating cart FAB — not a spacing-scale
        // value, left as a literal.
        padding:
            const EdgeInsets.fromLTRB(AppSpacing.xl, 0, AppSpacing.xl, 120),
        children: [
          // ─── Offers banner ─────────────────────
          if (_offers.isNotEmpty) ...[
            _buildOffersBanner(),
            const SizedBox(height: AppSpacing.xl),
          ],

          // ─── Categories + items ────────────────
          ..._categories.map((cat) {
            final catMap = cat as Map<String, dynamic>;
            final items = (catMap['items'] as List?) ?? [];
            // Only show active items
            final activeItems = items
                .where((i) =>
                    (i as Map<String, dynamic>)['isAvailable'] == true &&
                    (i)['isSnoozed'] != true)
                .toList();
            if (activeItems.isEmpty) {
              return const SizedBox.shrink();
            }
            return Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                _categoryHeader(catMap),
                ...activeItems
                    .map((item) => _itemCard(item as Map<String, dynamic>)),
                const SizedBox(height: AppSpacing.md),
              ],
            );
          }),
        ],
      ),
    );
  }

  Widget _buildOffersBanner() {
    return SizedBox(
      height: 100,
      child: ListView.separated(
        scrollDirection: Axis.horizontal,
        itemCount: _offers.length,
        separatorBuilder: (_, __) => const SizedBox(width: AppSpacing.md),
        itemBuilder: (_, i) {
          final offer = _offers[i] as Map<String, dynamic>;
          final label = offerLabel(offer);
          return Container(
            width: 200,
            padding: const EdgeInsets.all(AppSpacing.lg),
            decoration: BoxDecoration(
              gradient: const LinearGradient(
                colors: [Color(0xFF1A1A2E), Color(0xFF16213E)],
              ),
              borderRadius: BorderRadius.circular(16),
              border:
                  Border.all(color: AppColors.primary.withValues(alpha: 0.3)),
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                if (label != null)
                  Text(
                    label,
                    style: AppTextStyles.price.copyWith(fontSize: 22),
                  ),
                const SizedBox(height: AppSpacing.xs),
                Text(
                  offer['title'] as String? ?? '',
                  style: AppTextStyles.bodyMedium,
                  maxLines: 2,
                  overflow: TextOverflow.ellipsis,
                ),
              ],
            ),
          );
        },
      ),
    );
  }

  Widget _categoryHeader(Map<String, dynamic> cat) {
    return Padding(
      padding: const EdgeInsets.only(bottom: AppSpacing.md),
      child: Row(children: [
        if ((cat['icon'] as String? ?? '').isNotEmpty)
          Text(cat['icon'] as String, style: const TextStyle(fontSize: 18)),
        const SizedBox(width: AppSpacing.sm),
        Text(
          cat['name'] as String? ?? '',
          style: AppTextStyles.headlineSmall,
        ),
      ]),
    );
  }

  Widget _itemCard(Map<String, dynamic> item) {
    final itemId = item['id'] as int;
    final price = (item['price'] as num).toDouble();
    final imageUrl = item['imageUrl'] as String?;
    final hasImage = imageUrl != null && imageUrl.isNotEmpty;
    final qty = _cartQty(itemId);

    return Padding(
      padding: const EdgeInsets.only(bottom: AppSpacing.md),
      child: GlassCard(
        padding: EdgeInsets.zero,
        child: Row(children: [
          // Image
          ClipRRect(
            borderRadius:
                const BorderRadius.horizontal(left: Radius.circular(20)),
            child: SizedBox(
              width: 90,
              height: 90,
              child: hasImage
                  ? Image.network(
                      '${ApiConstants.baseUrl}$imageUrl',
                      fit: BoxFit.cover,
                      errorBuilder: (_, __, ___) => _imagePlaceholder(),
                    )
                  : _imagePlaceholder(),
            ),
          ),

          // Info
          Expanded(
            child: Padding(
              padding: const EdgeInsets.all(AppSpacing.md),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    item['name'] as String? ?? '',
                    style: AppTextStyles.headlineSmall,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                  ),
                  if (item['description'] != null &&
                      (item['description'] as String).isNotEmpty) ...[
                    const SizedBox(height: AppSpacing.xs),
                    Text(
                      item['description'] as String,
                      style: AppTextStyles.bodyMedium,
                      maxLines: 2,
                      overflow: TextOverflow.ellipsis,
                    ),
                  ],
                  const SizedBox(height: AppSpacing.sm),
                  Text(money(price), style: AppTextStyles.priceSmall),
                ],
              ),
            ),
          ),

          // Add / Qty control
          if (!_isClosed)
            Padding(
              padding: const EdgeInsets.only(right: AppSpacing.md),
              child: qty == 0
                  ? Tappable(
                      label: 'Add to cart',
                      onTap: () => _addToCart(item),
                      child: Container(
                        width: 36,
                        height: 36,
                        decoration: BoxDecoration(
                          color: AppColors.primary,
                          borderRadius: BorderRadius.circular(10),
                        ),
                        child: const Icon(Icons.add_rounded,
                            color: AppColors.background, size: 20),
                      ),
                    )
                  : _qtyControl(itemId, qty),
            ),
        ]),
      ),
    );
  }

  Widget _qtyControl(int itemId, int qty) {
    return Row(
      mainAxisSize: MainAxisSize.min,
      children: [
        Tappable(
          label: 'One less',
          onTap: () {
            if (!kIsWeb) HapticFeedback.selectionClick();
            CartService.instance.updateQuantity(itemId, qty - 1);
            setState(() {});
          },
          child: Container(
            width: 30,
            height: 30,
            decoration: BoxDecoration(
              color: AppColors.glassWhite,
              borderRadius: BorderRadius.circular(8),
              border: Border.all(color: AppColors.glassBorder),
            ),
            child: const Icon(Icons.remove_rounded,
                size: 16, color: AppColors.textPrimary),
          ),
        ),
        Padding(
          padding: const EdgeInsets.symmetric(horizontal: AppSpacing.sm),
          child: Text('$qty', style: AppTextStyles.labelLarge),
        ),
        Tappable(
          label: 'One more',
          onTap: () {
            if (!kIsWeb) HapticFeedback.selectionClick();
            CartService.instance.updateQuantity(itemId, qty + 1);
            setState(() {});
          },
          child: Container(
            width: 30,
            height: 30,
            decoration: BoxDecoration(
              color: AppColors.primary,
              borderRadius: BorderRadius.circular(8),
            ),
            child: const Icon(Icons.add_rounded,
                size: 16, color: AppColors.background),
          ),
        ),
      ],
    );
  }

  Widget _imagePlaceholder() {
    return Container(
      color: AppColors.glassWhite,
      child: const Center(
        child:
            Icon(Icons.fastfood_outlined, color: AppColors.textHint, size: 28),
      ),
    );
  }

  void _showError(String msg) {
    if (!mounted) return;
    AppToast.error(context, msg);
  }
}

import 'dart:typed_data';
import 'package:dio/dio.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_bloc/flutter_bloc.dart';
import '../../../core/constants/app_colors.dart';
import '../../../core/constants/app_text_styles.dart';
import '../../../core/constants/api_constants.dart';
import '../../../core/services/api_service.dart';
import '../../../core/services/exchange_rate_service.dart';
import '../../../shared/widgets/glass_card.dart';
import '../../../shared/widgets/profile_avatar.dart';
import '../../../shared/widgets/app_button.dart';
import '../../../shared/widgets/app_input.dart';
import '../../../shared/widgets/app_toast.dart';
import '../../../shared/widgets/edit_name_dialog.dart';
import '../../../shared/widgets/paged_list.dart';
import '../../../shared/widgets/status_badge.dart';
import '../../../shared/widgets/wrap_row.dart';
import '../../../shared/widgets/tappable.dart';
import '../../auth/bloc/auth_bloc.dart';
import '../../auth/bloc/auth_event.dart';
import '../../../core/utils/money.dart';

class AdminDashboardScreen extends StatefulWidget {
  const AdminDashboardScreen({super.key});

  @override
  State<AdminDashboardScreen> createState() => _AdminDashboardScreenState();
}

class _AdminDashboardScreenState extends State<AdminDashboardScreen>
    with SingleTickerProviderStateMixin {
  late TabController _tabController;
  int _currentTab = 0;

  // Data per tab — lazy loaded
  Map<String, dynamic>? _stats;
  List<dynamic> _drivers = [];
  List<dynamic> _pendingDrivers = [];
  List<dynamic> _merchants = [];
  final _orderList = PagedList(ApiConstants.adminOrders);
  List<dynamic> _disputedOrders = [];
  List<dynamic> _priceFlaggedOrders = [];
  List<dynamic> _distanceFlaggedOrders = [];
  final _ledgerList = PagedList(ApiConstants.adminLedger);
  // NEW — Feedback tab data
  List<dynamic> _feedback = [];

  // Admin exchange-rate control
  final TextEditingController _exchangeRateCtrl = TextEditingController();
  bool _exchangeRateLoading = true;
  bool _exchangeRateSaving = false;
  // NEW (final review fix wave, finding #3) — last known-good rate
  // from the server, so the confirmation dialog can show "old vs
  // new" even though _exchangeRateCtrl's text may have been edited
  // since the last successful load/save.
  double? _currentExchangeRate;

  // Loading flags per tab
  bool _statsLoading = true;
  bool _driversLoading = false;
  bool _merchantsLoading = false;
  bool _ordersLoading = false;
  bool _ledgerLoading = false;
  bool _feedbackLoading = false;

  // Track which tabs have been loaded
  final Set<int> _loadedTabs = {};

  @override
  void initState() {
    super.initState();
    _tabController = TabController(length: 6, vsync: this);
    _tabController.addListener(() {
      if (!_tabController.indexIsChanging) {
        setState(() => _currentTab = _tabController.index);
        _loadTabIfNeeded(_tabController.index);
      }
    });
    _loadTab(0); // Load overview immediately
    _loadExchangeRate();
  }

  @override
  void dispose() {
    _tabController.dispose();
    _exchangeRateCtrl.dispose();
    super.dispose();
  }

  void _loadTabIfNeeded(int tab) {
    if (!_loadedTabs.contains(tab)) {
      _loadTab(tab);
    }
  }

  Future<void> _loadTab(int tab) async {
    _loadedTabs.add(tab);
    switch (tab) {
      case 0:
        await _loadStats();
        break;
      case 1:
        await _loadDrivers();
        break;
      case 2:
        await _loadMerchants();
        break;
      case 3:
        await _loadOrders();
        break;
      case 4:
        await _loadLedger();
        break;
      case 5:
        await _loadFeedback();
        break;
    }
  }

  Future<void> _refreshCurrentTab() async {
    _loadedTabs.remove(_currentTab);
    await _loadTab(_currentTab);
  }

  // ─── LOAD STATS ───────────────────────────────────
  Future<void> _loadStats() async {
    if (!mounted) return;
    setState(() => _statsLoading = true);
    try {
      final res = await ApiService.instance.get(ApiConstants.adminStats);
      if (!mounted) return;
      setState(() => _stats = res.data as Map<String, dynamic>?);
    } catch (e) {
      if (mounted) _showError(ApiService.getErrorMessage(e));
    } finally {
      if (mounted) setState(() => _statsLoading = false);
    }
  }

  // ─── LOAD DRIVERS ─────────────────────────────────
  Future<void> _loadDrivers() async {
    if (!mounted) return;
    setState(() => _driversLoading = true);
    try {
      final results = await Future.wait([
        ApiService.instance.get(ApiConstants.adminDrivers),
        ApiService.instance.get(ApiConstants.adminDriversPending),
      ]);
      if (!mounted) return;
      final d = results[0].data;
      final p = results[1].data;
      setState(() {
        _drivers = d is List ? d : [];
        _pendingDrivers = p is List ? p : [];
      });
    } catch (e) {
      if (mounted) _showError(ApiService.getErrorMessage(e));
    } finally {
      if (mounted) setState(() => _driversLoading = false);
    }
  }

  // ─── LOAD MERCHANTS ───────────────────────────────
  Future<void> _loadMerchants() async {
    if (!mounted) return;
    setState(() => _merchantsLoading = true);
    try {
      final res = await ApiService.instance.get(ApiConstants.adminMerchants);
      if (!mounted) return;
      final d = res.data;
      setState(() => _merchants = d is List ? d : []);
    } catch (e) {
      if (mounted) _showError(ApiService.getErrorMessage(e));
    } finally {
      if (mounted) setState(() => _merchantsLoading = false);
    }
  }

  // ─── LOAD ORDERS ──────────────────────────────────
  Future<void> _loadOrders() async {
    if (!mounted) return;
    setState(() => _ordersLoading = true);
    try {
      final results = await Future.wait<dynamic>([
        _orderList.refresh(),
        ApiService.instance.get(ApiConstants.adminOrdersDisputed),
        ApiService.instance.get(ApiConstants.adminOrdersPriceFlagged),
        ApiService.instance.get(ApiConstants.adminOrdersDistanceFlagged),
      ]);
      if (!mounted) return;
      final d = results[1].data;
      final pf = results[2].data;
      final df = results[3].data;
      setState(() {
        _disputedOrders = d is List ? d : [];
        _priceFlaggedOrders = pf is List ? pf : [];
        _distanceFlaggedOrders = df is List ? df : [];
      });
    } catch (e) {
      if (mounted) _showError(ApiService.getErrorMessage(e));
    } finally {
      if (mounted) setState(() => _ordersLoading = false);
    }
  }

  // ─── LOAD LEDGER ──────────────────────────────────
  Future<void> _loadLedger() async {
    if (!mounted) return;
    setState(() => _ledgerLoading = true);
    try {
      await _ledgerList.refresh();
    } catch (e) {
      if (mounted) _showError(ApiService.getErrorMessage(e));
    } finally {
      if (mounted) setState(() => _ledgerLoading = false);
    }
  }

  // ─── LOAD FEEDBACK ────────────────────────────────
  // NEW — new "Feedback" category, matching the Ledger tab
  // pattern. Shows ALL feedback, newest first — unresolved
  // negative ones are visually surfaced at the top via
  // sorting in the widget build, not a separate fetch.
  Future<void> _loadFeedback() async {
    if (!mounted) return;
    setState(() => _feedbackLoading = true);
    try {
      final res = await ApiService.instance.get(ApiConstants.adminFeedback);
      if (!mounted) return;
      final d = res.data;
      setState(() => _feedback = d is List ? d : []);
    } catch (e) {
      if (mounted) _showError(ApiService.getErrorMessage(e));
    } finally {
      if (mounted) setState(() => _feedbackLoading = false);
    }
  }

  Future<void> _resolveFeedback(int id) async {
    try {
      await ApiService.instance.patch(ApiConstants.adminResolveFeedback(id));
      await _loadFeedback();
      if (mounted) _showSuccess('Marked as resolved');
    } catch (e) {
      if (mounted) _showError(ApiService.getErrorMessage(e));
    }
  }

  // ─── EXCHANGE RATE ─────────────────────────────────
  // Minimal operator control: shows the current USD/LBP rate
  // and lets an admin push a new one. Deliberately unstyled
  // beyond matching this screen's existing conventions —
  // Project B redesigns this screen later.
  Future<void> _loadExchangeRate() async {
    if (!mounted) return;
    setState(() => _exchangeRateLoading = true);
    try {
      final rate = await ExchangeRateService.instance.getCurrentRate();
      if (!mounted) return;
      setState(() {
        _exchangeRateCtrl.text = rate.toString();
        _currentExchangeRate = rate;
      });
    } catch (e) {
      if (mounted) _showError(ApiService.getErrorMessage(e));
    } finally {
      if (mounted) setState(() => _exchangeRateLoading = false);
    }
  }

  Future<void> _saveExchangeRate() async {
    final newRate = double.tryParse(_exchangeRateCtrl.text.trim());
    if (newRate == null) {
      _showError('Enter a valid number');
      return;
    }
    await _submitExchangeRate(newRate, confirm: false);
  }

  // NEW (final review fix wave, finding #3) — ExchangeRateService.
  // updateRate now rejects a rate that's a large (default >50%) swing
  // from the current one unless the request explicitly confirms it.
  // On that specific rejection, show a confirmation dialog (old rate,
  // new rate, one sample conversion for each) and, if the admin
  // confirms, resubmit with confirm:true.
  Future<void> _submitExchangeRate(double newRate,
      {required bool confirm}) async {
    setState(() => _exchangeRateSaving = true);
    try {
      final res = await ApiService.instance.put(
        ApiConstants.adminExchangeRate,
        data: {
          'rate': newRate,
          if (confirm) 'confirm': true,
        },
      );
      if (!mounted) return;
      final updated = (res.data['usdToLbpRate'] as num).toDouble();
      setState(() {
        _exchangeRateCtrl.text = updated.toString();
        _currentExchangeRate = updated;
      });
      _showSuccess('Exchange rate updated!');
    } catch (e) {
      final message = ApiService.getErrorMessage(e);
      final needsConfirmation = !confirm &&
          e is DioException &&
          e.response?.statusCode == 422 &&
          message.toLowerCase().contains('confirm');

      if (needsConfirmation) {
        if (mounted) setState(() => _exchangeRateSaving = false);
        final confirmed = await _showExchangeRateConfirmDialog(
          oldRate: _currentExchangeRate,
          newRate: newRate,
        );
        if (confirmed == true) {
          await _submitExchangeRate(newRate, confirm: true);
        }
        return;
      }

      if (mounted) _showError(message);
    } finally {
      if (mounted) setState(() => _exchangeRateSaving = false);
    }
  }

  Future<bool?> _showExchangeRateConfirmDialog({
    required double? oldRate,
    required double newRate,
  }) {
    String sampleConversion(double rate) =>
        '\$1 = ${rate.toStringAsFixed(2)} ل.ل';

    return showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: AppColors.surface,
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(20)),
        title: Text('Confirm large rate change',
            style: AppTextStyles.headlineMedium),
        content: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(
              "This is a big jump from the current rate — double-check "
              "it isn't a typo (e.g. a missing zero) before continuing.",
              style: AppTextStyles.bodyMedium,
            ),
            const SizedBox(height: 16),
            Text(
              oldRate != null
                  ? 'Current: ${sampleConversion(oldRate)}'
                  : 'Current: unknown',
              style: AppTextStyles.bodyMedium,
            ),
            const SizedBox(height: 4),
            Text(
              'New: ${sampleConversion(newRate)}',
              style: AppTextStyles.bodyMedium
                  .copyWith(fontWeight: FontWeight.bold),
            ),
          ],
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx, false),
            child: Text('Cancel',
                style: AppTextStyles.labelLarge
                    .copyWith(color: AppColors.textHint)),
          ),
          TextButton(
            onPressed: () => Navigator.pop(ctx, true),
            child: Text('Confirm anyway',
                style:
                    AppTextStyles.labelLarge.copyWith(color: AppColors.error)),
          ),
        ],
      ),
    );
  }

  // ─── ACTIONS ──────────────────────────────────────
  Future<void> _approveDriver(int id, String name) async {
    final confirmed = await _confirm(
      title: 'Approve $name?',
      message: 'Look at the documents first. The driver gets orders at once.',
      action: 'Approve',
      color: AppColors.accent,
    );
    if (!confirmed || !mounted) return;
    try {
      await ApiService.instance.patch(ApiConstants.adminApproveDriver(id));
      await _loadDrivers();
      if (mounted) _showSuccess('Driver approved!');
    } catch (e) {
      if (mounted) _showError(ApiService.getErrorMessage(e));
    }
  }

  Future<void> _rejectDriver(int id, String name) async {
    final reason = await _askReason(
      title: 'Reject $name',
      text: 'Give a reason for rejection:',
      hint: 'e.g. Documents unclear',
      action: 'Reject',
    );
    if (reason == null || reason.isEmpty) return;
    try {
      await ApiService.instance.patch(
        ApiConstants.adminRejectDriver(id),
        data: {'reason': reason},
      );
      await _loadDrivers();
      if (mounted) _showSuccess('Driver rejected and told why.');
    } catch (e) {
      if (mounted) _showError(ApiService.getErrorMessage(e));
    }
  }

  Future<void> _blockUser(int id, String name) async {
    final reason = await _askReason(
      title: 'Block $name?',
      text: 'They are signed out at once and cannot use the app until you '
          'unblock them. They see the reason when they sign in. Leave it '
          'empty for an unpaid commission.',
      hint: 'e.g. Three false orders',
      action: 'Block',
    );
    if (reason == null || !mounted) return;
    try {
      await ApiService.instance
          .patch(ApiConstants.adminBlockUser(id), data: {'reason': reason});
      await _refreshCurrentTab();
      if (mounted) _showSuccess('User blocked.');
    } catch (e) {
      if (mounted) _showError(ApiService.getErrorMessage(e));
    }
  }

  // Also for drivers, whose own name is locked once their ID is sent.
  Future<void> _editUserName(int id, String currentName) async {
    final saved = await showEditNameDialog(
      context,
      title: 'Change name',
      currentName: currentName,
      save: (name) async {
        final res = await ApiService.instance
            .patch(ApiConstants.adminUserName(id), data: {'fullName': name});
        return (res.data as Map)['fullName'] as String? ?? name;
      },
    );
    if (saved == null || !mounted) return;
    await _refreshCurrentTab();
    if (mounted) _showSuccess('Name updated.');
  }

  Future<void> _unblockUser(int id) async {
    try {
      await ApiService.instance.patch(ApiConstants.adminUnblockUser(id));
      await _refreshCurrentTab();
      if (mounted) _showSuccess('User unblocked!');
    } catch (e) {
      if (mounted) _showError(ApiService.getErrorMessage(e));
    }
  }

  // Shared by _deleteUser/_deleteOrder below — both are real, permanent
  // DELETEs (not a flag), so both need an explicit "are you sure" step
  // before firing. The backend itself refuses to delete anything with
  // real order/catalog/ledger history (see AdminService.deleteUser/
  // deleteOrder), so this dialog's job is just making sure the admin
  // meant to hit the button, not re-explaining that guard.
  Future<bool> _confirm({
    required String title,
    required String message,
    String action = 'Delete',
    Color color = AppColors.error,
    Widget? picture,
  }) async {
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: AppColors.surface,
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(20)),
        title: Text(title, style: AppTextStyles.headlineMedium),
        content: Column(mainAxisSize: MainAxisSize.min, children: [
          if (picture != null) ...[picture, const SizedBox(height: 16)],
          Text(message, style: AppTextStyles.bodyMedium),
        ]),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx, false),
            child: Text('Cancel',
                style: AppTextStyles.labelLarge
                    .copyWith(color: AppColors.textHint)),
          ),
          TextButton(
            onPressed: () => Navigator.pop(ctx, true),
            child: Text(action,
                style: AppTextStyles.labelLarge
                    .copyWith(color: color, fontWeight: FontWeight.bold)),
          ),
        ],
      ),
    );
    return confirmed ?? false;
  }

  Future<void> _deleteUser(int id, String name) async {
    final confirmed = await _confirm(
      title: 'Delete $name?',
      message: 'This permanently removes this account. This cannot be '
          "undone. A user with any order, catalog, or ledger history "
          "can't be deleted — use Block or Deactivate for those instead.",
    );
    if (!confirmed || !mounted) return;
    try {
      await ApiService.instance.delete(ApiConstants.adminUserById(id));
      await _refreshCurrentTab();
      if (mounted) _showSuccess('User deleted.');
    } catch (e) {
      if (mounted) _showError(ApiService.getErrorMessage(e));
    }
  }

  Future<void> _deleteOrder(int id, String tracking) async {
    final confirmed = await _confirm(
      title: 'Delete order $tracking?',
      message: 'This permanently removes this order. This cannot be '
          "undone. An order with ledger/commission history can't be "
          'deleted — cancel or resolve it instead.',
    );
    if (!confirmed || !mounted) return;
    try {
      await ApiService.instance.delete(ApiConstants.adminOrderById(id));
      await _loadOrders();
      if (mounted) _showSuccess('Order deleted.');
    } catch (e) {
      if (mounted) _showError(ApiService.getErrorMessage(e));
    }
  }

  Future<void> _resolveDispute(Map<String, dynamic> order) async {
    final delivered = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: AppColors.surface,
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(20)),
        title: Text('How does ${order['trackingCode']} end?',
            style: AppTextStyles.headlineMedium),
        content: SingleChildScrollView(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text('Reported: ${order['disputeReason']}',
                  style: AppTextStyles.bodyMedium
                      .copyWith(color: AppColors.textPrimary)),
              const SizedBox(height: 12),
              Text(
                'Delivered: the order counts as done, and the driver and the '
                'store owe their commission.\n\n'
                'Cancel order: nobody owes a commission for it, and the store '
                'gets its stock back.\n\n'
                'Everybody in the order is told.',
                style: AppTextStyles.bodyMedium,
              ),
            ],
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx),
            child: Text('Close',
                style: AppTextStyles.labelLarge
                    .copyWith(color: AppColors.textHint)),
          ),
          TextButton(
            onPressed: () => Navigator.pop(ctx, false),
            child: Text('Cancel order',
                style:
                    AppTextStyles.labelLarge.copyWith(color: AppColors.error)),
          ),
          TextButton(
            onPressed: () => Navigator.pop(ctx, true),
            child: Text('Delivered',
                style:
                    AppTextStyles.labelLarge.copyWith(color: AppColors.accent)),
          ),
        ],
      ),
    );
    if (delivered == null || !mounted) return;
    try {
      await ApiService.instance.patch(ApiConstants.adminResolveOrder(
          order['id'] as int, delivered ? 'DELIVERED' : 'CANCELLED'));
      await _loadOrders();
      if (mounted) {
        _showSuccess(delivered
            ? 'The order counts as delivered.'
            : 'The order is cancelled.');
      }
    } catch (e) {
      if (mounted) _showError(ApiService.getErrorMessage(e));
    }
  }

  Future<void> _settleDriver(int id, String name) async {
    final result = await _showSettleDialog(name, 'Driver');
    if (result == null) return;
    try {
      final res = await ApiService.instance.patch(
        ApiConstants.adminSettleDriver(id),
        data: {
          'amount': result['amount'],
          'paymentReference': result['ref'],
        },
      );
      await _loadDrivers();
      if (mounted) _showSuccess(_paymentText(res.data));
    } catch (e) {
      if (mounted) _showError(ApiService.getErrorMessage(e));
    }
  }

  // Often only a part is paid.
  static String _paymentText(dynamic answer) {
    final data = answer is Map ? answer : const {};
    final left = data['remainingDebt'] ?? data['remainingBalance'];
    if (left is! num) return 'Payment saved.';
    return left > 0
        ? 'Payment saved. Still owed: ${money(left)}'
        : 'Payment saved. Everything is paid.';
  }

  Future<void> _settleMerchant(int id, String name) async {
    final result = await _showSettleDialog(name, 'Merchant');
    if (result == null) return;
    try {
      final res = await ApiService.instance.patch(
        ApiConstants.adminSettleMerchant(id),
        data: {
          'amount': result['amount'],
          'paymentReference': result['ref'],
        },
      );
      await _loadMerchants();
      if (mounted) _showSuccess(_paymentText(res.data));
    } catch (e) {
      if (mounted) _showError(ApiService.getErrorMessage(e));
    }
  }

  // ─── BUILD ────────────────────────────────────────
  @override
  Widget build(BuildContext context) {
    return Scaffold(
      backgroundColor: AppColors.background,
      body: SafeArea(
        child: Column(
          children: [
            _buildHeader(),
            _buildTabBar(),
            Expanded(
              child: TabBarView(
                controller: _tabController,
                children: [
                  _buildOverviewTab(),
                  _buildDriversTab(),
                  _buildMerchantsTab(),
                  _buildOrdersTab(),
                  _buildLedgerTab(),
                  _buildFeedbackTab(),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }

  // Six tabs or two cards next to each other are then too much for a phone.
  bool get _largeText => MediaQuery.textScalerOf(context).scale(10) > 13;

  // ─── HEADER ───────────────────────────────────────
  Widget _buildHeader() {
    return Padding(
      padding: const EdgeInsets.fromLTRB(24, 20, 24, 0),
      child: Row(
        children: [
          Expanded(
              child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text('Admin Panel', style: AppTextStyles.displayMedium),
              Text('Platform control center', style: AppTextStyles.bodyMedium),
            ],
          )),
          // Refresh
          Tappable(
            label: 'Refresh',
            onTap: _refreshCurrentTab,
            child: Container(
              padding: const EdgeInsets.all(10),
              decoration: BoxDecoration(
                color: AppColors.glassWhite,
                borderRadius: BorderRadius.circular(12),
                border: Border.all(color: AppColors.glassBorder),
              ),
              child: const Icon(Icons.refresh_rounded,
                  color: AppColors.textPrimary, size: 20),
            ),
          ),
          const SizedBox(width: 10),
          // Logout
          Tappable(
            label: 'Sign out',
            onTap: () => context.read<AuthBloc>().add(LogoutRequested()),
            child: Container(
              padding: const EdgeInsets.all(10),
              decoration: BoxDecoration(
                color: AppColors.glassWhite,
                borderRadius: BorderRadius.circular(12),
                border: Border.all(color: AppColors.glassBorder),
              ),
              child: const Icon(Icons.logout_rounded,
                  color: AppColors.error, size: 20),
            ),
          ),
        ],
      ),
    );
  }

  // ─── TAB BAR ──────────────────────────────────────
  Widget _buildTabBar() {
    final tabs = [
      (Icons.dashboard_outlined, 'Overview'),
      (Icons.delivery_dining_outlined, 'Drivers'),
      (Icons.store_outlined, 'Merchants'),
      (Icons.receipt_long_outlined, 'Orders'),
      (Icons.account_balance_wallet_outlined, 'Ledger'),
      (Icons.reviews_outlined, 'Feedback'),
    ];

    final height = 28 + MediaQuery.textScalerOf(context).scale(20);
    return Padding(
      padding: const EdgeInsets.fromLTRB(24, 16, 24, 0),
      child: Container(
        height: height,
        decoration: BoxDecoration(
          color: AppColors.glassWhite,
          borderRadius: BorderRadius.circular(14),
          border: Border.all(color: AppColors.glassBorder),
        ),
        child: TabBar(
          controller: _tabController,
          indicator: BoxDecoration(
            color: AppColors.primary,
            borderRadius: BorderRadius.circular(12),
          ),
          indicatorSize: TabBarIndicatorSize.tab,
          labelColor: AppColors.background,
          unselectedLabelColor: AppColors.textHint,
          dividerColor: Colors.transparent,
          padding: const EdgeInsets.all(4),
          isScrollable: _largeText,
          tabAlignment: _largeText ? TabAlignment.start : null,
          labelPadding: EdgeInsets.symmetric(horizontal: _largeText ? 12 : 0),
          tabs: tabs
              .map((t) => Tab(
                    height: height - 10,
                    child: Column(
                      mainAxisAlignment: MainAxisAlignment.center,
                      children: [
                        Icon(t.$1, size: 16),
                        Text(t.$2,
                            style: TextStyle(
                              fontFamily: AppTextStyles.caption.fontFamily,
                              fontWeight: AppTextStyles.caption.fontWeight,
                              fontSize: 9,
                              // No `color` here, deliberately: this sits
                              // inside a TabBar, whose own `labelColor` /
                              // `unselectedLabelColor` must keep controlling
                              // the selected vs. unselected tint (exactly
                              // like the original Montserrat literal this
                              // replaced, which also left color unset).
                            )),
                      ],
                    ),
                  ))
              .toList(),
        ),
      ),
    );
  }

  // ═══════════════════════════════════════════════════
  // TAB 1 — OVERVIEW
  // ═══════════════════════════════════════════════════
  Widget _buildOverviewTab() {
    if (_statsLoading) {
      return const Center(
          child: CircularProgressIndicator(color: AppColors.primary));
    }
    if (_stats == null) {
      return Center(
        child: Column(
          mainAxisAlignment: MainAxisAlignment.center,
          children: [
            Text('Could not load stats', style: AppTextStyles.headlineMedium),
            const SizedBox(height: 16),
            AppButton(
              label: 'Retry',
              isFullWidth: false,
              icon: Icons.refresh_rounded,
              onPressed: _loadStats,
            ),
          ],
        ),
      );
    }
    return RefreshIndicator(
      onRefresh: _loadStats,
      color: AppColors.primary,
      child: SingleChildScrollView(
        physics: const AlwaysScrollableScrollPhysics(),
        padding: const EdgeInsets.fromLTRB(24, 16, 24, 24),
        child: Column(
          children: [
            // Revenue hero card
            GlassCard(
              padding: const EdgeInsets.all(20),
              child: Row(
                children: [
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text('Total Platform Revenue',
                            style: AppTextStyles.bodyMedium),
                        const SizedBox(height: 4),
                        Text(
                          money(_stats!['totalPlatformRevenue'] ?? 0),
                          style: AppTextStyles.price.copyWith(fontSize: 28),
                        ),
                        const SizedBox(height: 4),
                        Text(
                          "Today: ${money(_stats!['todayRevenue'] ?? 0)}",
                          style: AppTextStyles.bodyMedium.copyWith(
                            color: AppColors.accent,
                          ),
                        ),
                      ],
                    ),
                  ),
                  Container(
                    padding: const EdgeInsets.all(16),
                    decoration: BoxDecoration(
                      color: AppColors.primary.withValues(alpha: 0.1),
                      borderRadius: BorderRadius.circular(16),
                    ),
                    child: const Icon(Icons.trending_up_rounded,
                        color: AppColors.primary, size: 36),
                  ),
                ],
              ),
            ),

            const SizedBox(height: 16),

            // Stats grid
            GridView(
              shrinkWrap: true,
              physics: const NeverScrollableScrollPhysics(),
              gridDelegate: SliverGridDelegateWithFixedCrossAxisCount(
                crossAxisCount: _largeText ? 1 : 2,
                mainAxisSpacing: 12,
                crossAxisSpacing: 12,
                mainAxisExtent: 64 + MediaQuery.textScalerOf(context).scale(60),
              ),
              children: [
                _statCard('Total Orders', '${_stats!['totalOrders'] ?? 0}',
                    Icons.receipt_long_outlined, AppColors.primary),
                _statCard('Delivered', '${_stats!['deliveredOrders'] ?? 0}',
                    Icons.check_circle_outline, AppColors.accent),
                _statCard('Disputed', '${_stats!['disputedOrders'] ?? 0}',
                    Icons.warning_amber_outlined, AppColors.warning),
                _statCard(
                    'Blocked Drivers',
                    '${_stats!['blockedDrivers'] ?? 0}',
                    Icons.block_rounded,
                    AppColors.error),
                _statCard('Total Users', '${_stats!['totalUsers'] ?? 0}',
                    Icons.people_outline, AppColors.primary),
                _statCard('Active Drivers', '${_stats!['activeDrivers'] ?? 0}',
                    Icons.delivery_dining, AppColors.accent),
              ],
            ),

            const SizedBox(height: 16),

            // Today summary
            GlassCard(
              padding: const EdgeInsets.all(20),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Row(children: [
                    const Icon(Icons.today_rounded,
                        color: AppColors.primary, size: 18),
                    const SizedBox(width: 8),
                    Expanded(
                        child: Text("Today's Summary",
                            style: AppTextStyles.headlineSmall)),
                  ]),
                  const SizedBox(height: 16),
                  _summaryRow('Orders Today', '${_stats!['todayOrders'] ?? 0}',
                      AppColors.primary),
                  _summaryRow('Deliveries',
                      '${_stats!['todayDeliveries'] ?? 0}', AppColors.accent),
                  _summaryRow(
                      'Total Merchants',
                      '${_stats!['totalMerchants'] ?? 0}',
                      AppColors.merchantColor),
                  _summaryRow('Total Drivers',
                      '${_stats!['totalDrivers'] ?? 0}', AppColors.driverColor),
                ],
              ),
            ),

            const SizedBox(height: 16),

            // Exchange rate control (minimal/unstyled)
            GlassCard(
              padding: const EdgeInsets.all(20),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Row(children: [
                    const Icon(Icons.currency_exchange_rounded,
                        color: AppColors.primary, size: 18),
                    const SizedBox(width: 8),
                    Expanded(
                        child: Text('USD / LBP Exchange Rate',
                            style: AppTextStyles.headlineSmall)),
                  ]),
                  const SizedBox(height: 16),
                  if (_exchangeRateLoading)
                    const Center(
                        child:
                            CircularProgressIndicator(color: AppColors.primary))
                  else
                    // FIX: this used to be a Row([Expanded(input), button])
                    // on one line. On the actual admin-panel viewport width
                    // this silently overflowed -- Flutter's release web
                    // build clips an overflowing Row with no error banner
                    // (that banner only shows in debug builds), so the
                    // Save button rendered completely off-canvas with zero
                    // visible indication anything was wrong. Confirmed live:
                    // the input showed with no button, yet a PUT to
                    // /api/admin/exchange-rate had still gone through
                    // (reachable via keyboard/Enter), proving the backend
                    // was never the problem. Stacking input above button
                    // removes the overflow risk entirely regardless of
                    // viewport width.
                    Column(
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: [
                        AppInput(
                          controller: _exchangeRateCtrl,
                          hint: 'e.g. 89500',
                          label: 'LBP per 1 USD',
                          prefixIcon: Icons.attach_money_rounded,
                          keyboardType: const TextInputType.numberWithOptions(
                              decimal: true),
                        ),
                        const SizedBox(height: 12),
                        AppButton(
                          label: 'Save',
                          height: 56,
                          isLoading: _exchangeRateSaving,
                          onPressed: _saveExchangeRate,
                        ),
                      ],
                    ),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }

  Widget _statCard(String label, String value, IconData icon, Color color) {
    return GlassCard(
      padding: const EdgeInsets.all(16),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Icon(icon, color: color, size: 22),
          const Spacer(),
          Text(value,
              style: AppTextStyles.headlineLarge.copyWith(color: color)),
          Text(label, style: AppTextStyles.bodySmall),
        ],
      ),
    );
  }

  Widget _summaryRow(String label, String value, Color color) {
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 6),
      child: Row(
        mainAxisAlignment: MainAxisAlignment.spaceBetween,
        children: [
          Expanded(child: Text(label, style: AppTextStyles.bodyMedium)),
          Text(value, style: AppTextStyles.labelLarge.copyWith(color: color)),
        ],
      ),
    );
  }

  // ═══════════════════════════════════════════════════
  // TAB 2 — DRIVERS
  // ═══════════════════════════════════════════════════
  Widget _buildDriversTab() {
    if (_driversLoading) {
      return const Center(
          child: CircularProgressIndicator(color: AppColors.primary));
    }
    return RefreshIndicator(
      onRefresh: _loadDrivers,
      color: AppColors.primary,
      child: ListView(
        padding: const EdgeInsets.fromLTRB(24, 16, 24, 24),
        children: [
          // ─── Pending verification ──────────────
          if (_pendingDrivers.isNotEmpty) ...[
            _sectionHeader('Awaiting Verification', '${_pendingDrivers.length}',
                AppColors.warning),
            ..._pendingDrivers.map((d) => _driverCard(d, isPending: true)),
            const SizedBox(height: 20),
          ],

          // ─── All drivers ──────────────────────
          _sectionHeader(
              'All Drivers', '${_drivers.length}', AppColors.primary),
          if (_drivers.isEmpty)
            _emptyState('No drivers registered yet')
          else
            ..._drivers.map((d) => _driverCard(d)),
        ],
      ),
    );
  }

  Widget _driverCard(Map<String, dynamic> driver, {bool isPending = false}) {
    final id = driver['id'] as int;
    final name = driver['fullName'] as String? ?? 'Unknown';
    final isBlocked = driver['isBlocked'] as bool? ?? false;
    final debt = driver['debtAmount']?.toString() ?? '0.00';
    final verStatus = driver['verificationStatus'] as String? ?? '';
    final mode = driver['driverMode'] as String? ?? '';
    final isOnline = driver['isOnline'] as bool? ?? false;

    return Padding(
      padding: const EdgeInsets.only(bottom: 12),
      child: GlassCard(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(children: [
              // Avatar
              Container(
                width: 44,
                height: 44,
                decoration: BoxDecoration(
                  color: AppColors.driverColor.withValues(alpha: 0.1),
                  borderRadius: BorderRadius.circular(12),
                ),
                child: const Center(
                  child: Icon(Icons.delivery_dining,
                      color: AppColors.driverColor, size: 22),
                ),
              ),
              const SizedBox(width: 12),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(name, style: AppTextStyles.headlineSmall),
                    Text(
                      driver['phone'] as String? ?? '',
                      style: AppTextStyles.bodyMedium,
                    ),
                  ],
                ),
              ),
              // Status badges
              if (isBlocked)
                _badge('BLOCKED', AppColors.error)
              else if (isOnline)
                _badge('ONLINE', AppColors.accent)
              else
                _badge('OFFLINE', AppColors.textHint),
              _deleteIconButton(() => _deleteUser(id, name)),
            ]),
            _reason(driver),

            const SizedBox(height: 12),

            // Info row
            WrapRow(children: [
              Wrap(spacing: 16, runSpacing: 4, children: [
                if (mode.isNotEmpty)
                  Row(mainAxisSize: MainAxisSize.min, children: [
                    const Icon(Icons.directions_bike_outlined,
                        size: 13, color: AppColors.textHint),
                    const SizedBox(width: 4),
                    Text(mode, style: AppTextStyles.caption),
                  ]),
                Row(mainAxisSize: MainAxisSize.min, children: [
                  const Icon(Icons.account_balance_wallet_outlined,
                      size: 13, color: AppColors.warning),
                  const SizedBox(width: 4),
                  Flexible(
                      child: Text('Debt: ${money(debt)}',
                          style: AppTextStyles.caption.copyWith(
                            color: double.tryParse(debt) != null &&
                                    double.parse(debt) > 0
                                ? AppColors.warning
                                : AppColors.textHint,
                          ))),
                ]),
              ]),
              if (verStatus.isNotEmpty) _badge(verStatus, _verColor(verStatus)),
            ]),

            // NEW — document thumbnails so admin can actually
            // review what the driver uploaded before approving.
            // Previously there was no way to see these at all
            // from the admin dashboard even though the backend
            // has stored them securely for a while.
            if (isPending) ...[
              const SizedBox(height: 12),
              _driverDocThumbnails(id, driver),
            ] else if (_documents(driver).isNotEmpty)
              // Private papers: loaded only when somebody asks for them.
              TextButton.icon(
                onPressed: () => _showDocuments(id, name, driver),
                icon: const Icon(Icons.badge_outlined, size: 18),
                label: const Text('Documents'),
              ),

            const SizedBox(height: 12),
            const Divider(color: AppColors.glassBorder, height: 1),
            const SizedBox(height: 12),

            // Action buttons
            if (isPending)
              Row(children: [
                Expanded(
                  child: AppButton(
                    label: 'Approve',
                    icon: Icons.check_rounded,
                    color: AppColors.accent,
                    textColor: AppColors.background,
                    height: 44,
                    onPressed: () => _approveDriver(id, name),
                  ),
                ),
                const SizedBox(width: 10),
                Expanded(
                  child: AppButton(
                    label: 'Reject',
                    icon: Icons.close_rounded,
                    color: AppColors.error,
                    height: 44,
                    onPressed: () => _rejectDriver(id, name),
                  ),
                ),
              ])
            else
              Row(children: [
                if (double.tryParse(debt) != null && double.parse(debt) > 0)
                  Expanded(
                    child: AppButton(
                      label: 'Settle Debt',
                      icon: Icons.payments_outlined,
                      color: AppColors.warning,
                      textColor: AppColors.background,
                      height: 44,
                      onPressed: () => _settleDriver(id, name),
                    ),
                  ),
                if (double.tryParse(debt) != null && double.parse(debt) > 0)
                  const SizedBox(width: 10),
                _renameButton(id, name),
                ..._removePictureButton(id, driver['photoUrl'] as String?),
                const SizedBox(width: 10),
                Expanded(
                  child: AppButton(
                    label: isBlocked ? 'Unblock' : 'Block',
                    icon: isBlocked
                        ? Icons.lock_open_rounded
                        : Icons.block_rounded,
                    color: isBlocked ? AppColors.accent : AppColors.error,
                    textColor: isBlocked ? AppColors.background : null,
                    height: 44,
                    onPressed: () =>
                        isBlocked ? _unblockUser(id) : _blockUser(id, name),
                  ),
                ),
              ]),
          ],
        ),
      ),
    );
  }

  // Only when there is a picture, so an unsuitable one can be taken down.
  List<Widget> _removePictureButton(int id, String? photoUrl,
      {bool isCover = false}) {
    if (photoUrl == null || photoUrl.isEmpty) return const [];
    return [
      const SizedBox(width: 10),
      SizedBox(
        height: 44,
        width: 44,
        child: IconButton.outlined(
          tooltip: isCover ? 'Remove cover picture' : 'Remove picture',
          onPressed: () async {
            final confirmed = await _confirm(
              title: 'Remove this picture?',
              message: 'It is deleted for good. Only the store or driver can '
                  'add a new one.',
              picture: ProfileAvatar(
                  photoUrl: photoUrl, icon: Icons.person_rounded, size: 160),
            );
            if (!confirmed || !mounted) return;
            try {
              await ApiService.instance.delete(isCover
                  ? ApiConstants.adminUserCover(id)
                  : ApiConstants.adminUserPhoto(id));
              await _refreshCurrentTab();
              if (mounted) _showSuccess('Picture removed.');
            } catch (e) {
              if (mounted) _showError(ApiService.getErrorMessage(e));
            }
          },
          icon: const Icon(Icons.hide_image_outlined,
              color: AppColors.error, size: 20),
        ),
      ),
    ];
  }

  Widget _renameButton(int id, String name) {
    return SizedBox(
      height: 44,
      width: 44,
      child: IconButton.outlined(
        tooltip: 'Change name',
        onPressed: () => _editUserName(id, name),
        icon:
            const Icon(Icons.edit_outlined, color: AppColors.primary, size: 20),
      ),
    );
  }

  Color _verColor(String status) {
    switch (status) {
      case 'APPROVED':
        return AppColors.accent;
      case 'REJECTED':
        return AppColors.error;
      case 'SUBMITTED':
        return AppColors.warning;
      default:
        return AppColors.textHint;
    }
  }

  // ─── NEW — Driver document thumbnails ──────────────
  // Shows a small tappable thumbnail for each document the
  // driver has uploaded (booleans only come from the admin
  // user list — hasProfilePhoto etc. — never a raw file path).
  // Tapping fetches the actual bytes through the authenticated
  // admin endpoint and opens a full-screen viewer.
  static List<Map<String, String>> _documents(Map<String, dynamic> driver) => [
        if (driver['hasProfilePhoto'] == true)
          {'type': 'PROFILE_PHOTO', 'label': 'Photo'},
        if (driver['hasNationalId'] == true)
          {'type': 'NATIONAL_ID', 'label': 'ID'},
        if (driver['hasLicenseFront'] == true)
          {'type': 'LICENSE_FRONT', 'label': 'License F'},
        if (driver['hasLicenseBack'] == true)
          {'type': 'LICENSE_BACK', 'label': 'License B'},
      ];

  void _showDocuments(int id, String name, Map<String, dynamic> driver) {
    showDialog<void>(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: AppColors.surface,
        title: Text(name, style: AppTextStyles.headlineMedium),
        content: _driverDocThumbnails(id, driver),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx),
            child: const Text('Close'),
          ),
        ],
      ),
    );
  }

  Widget _driverDocThumbnails(int driverId, Map<String, dynamic> driver) {
    final docs = _documents(driver);

    if (docs.isEmpty) {
      return Text(
        'No documents uploaded yet',
        style: AppTextStyles.caption.copyWith(color: AppColors.textHint),
      );
    }

    return Wrap(
      runSpacing: 8,
      children: docs.map((doc) {
        return Padding(
          padding: const EdgeInsets.only(right: 10),
          child: Tappable(
            onTap: () =>
                _viewDriverDocument(driverId, doc['type']!, doc['label']!),
            child: Column(
              children: [
                ClipRRect(
                  borderRadius: BorderRadius.circular(8),
                  child: Container(
                    width: 48,
                    height: 48,
                    color: AppColors.glassWhite,
                    child: FutureBuilder<Uint8List>(
                      future: ApiService.instance.getBytes(
                        ApiConstants.adminDriverDocumentView(
                            driverId, doc['type']!),
                      ),
                      builder: (context, snapshot) {
                        if (snapshot.connectionState != ConnectionState.done) {
                          return const Center(
                            child: SizedBox(
                              width: 16,
                              height: 16,
                              child: CircularProgressIndicator(
                                  strokeWidth: 2, color: AppColors.primary),
                            ),
                          );
                        }
                        if (snapshot.hasError || snapshot.data == null) {
                          return const Icon(Icons.broken_image_outlined,
                              color: AppColors.textHint, size: 18);
                        }
                        return Image.memory(snapshot.data!, fit: BoxFit.cover);
                      },
                    ),
                  ),
                ),
                const SizedBox(height: 3),
                Text(doc['label']!,
                    style: AppTextStyles.caption
                        .copyWith(fontSize: 9, color: AppColors.textHint)),
              ],
            ),
          ),
        );
      }).toList(),
    );
  }

  // ─── Full-screen document viewer ──────────────────
  void _viewDriverDocument(int driverId, String docType, String label) {
    showDialog(
      context: context,
      barrierColor: Colors.black87,
      builder: (ctx) => Dialog(
        backgroundColor: Colors.transparent,
        insetPadding: const EdgeInsets.all(20),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            Container(
              padding: const EdgeInsets.all(12),
              decoration: BoxDecoration(
                color: AppColors.surface,
                borderRadius: BorderRadius.circular(16),
              ),
              child: Column(
                mainAxisSize: MainAxisSize.min,
                children: [
                  Row(
                    children: [
                      Expanded(
                        child: Text(label, style: AppTextStyles.headlineSmall),
                      ),
                      IconButton(
                        tooltip: 'Close',
                        icon: const Icon(Icons.close_rounded,
                            color: AppColors.textPrimary),
                        onPressed: () => Navigator.pop(ctx),
                      ),
                    ],
                  ),
                  const SizedBox(height: 8),
                  ClipRRect(
                    borderRadius: BorderRadius.circular(12),
                    child: FutureBuilder<Uint8List>(
                      future: ApiService.instance.getBytes(
                        ApiConstants.adminDriverDocumentView(driverId, docType),
                      ),
                      builder: (context, snapshot) {
                        if (snapshot.connectionState != ConnectionState.done) {
                          return const SizedBox(
                            height: 200,
                            child: Center(
                              child: CircularProgressIndicator(
                                  color: AppColors.primary),
                            ),
                          );
                        }
                        if (snapshot.hasError || snapshot.data == null) {
                          return const SizedBox(
                            height: 120,
                            child: Center(
                              child: Text('Could not load document',
                                  style: TextStyle(color: AppColors.textHint)),
                            ),
                          );
                        }
                        return InteractiveViewer(
                          child: Image.memory(snapshot.data!),
                        );
                      },
                    ),
                  ),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }

  // ═══════════════════════════════════════════════════
  // TAB 3 — MERCHANTS
  // ═══════════════════════════════════════════════════
  Widget _buildMerchantsTab() {
    if (_merchantsLoading) {
      return const Center(
          child: CircularProgressIndicator(color: AppColors.primary));
    }
    return RefreshIndicator(
      onRefresh: _loadMerchants,
      color: AppColors.primary,
      child: ListView(
        padding: const EdgeInsets.fromLTRB(24, 16, 24, 24),
        children: [
          _sectionHeader(
              'All Merchants', '${_merchants.length}', AppColors.merchantColor),
          if (_merchants.isEmpty)
            _emptyState('No merchants registered yet')
          else
            ..._merchants.map((m) => _merchantCard(m as Map<String, dynamic>)),
        ],
      ),
    );
  }

  Widget _merchantCard(Map<String, dynamic> merchant) {
    final id = merchant['id'] as int;
    final name = merchant['fullName'] as String? ?? 'Unknown';
    final isBlocked = merchant['isBlocked'] as bool? ?? false;
    final debt = merchant['debtAmount']?.toString() ?? '0.00';
    final hasDebt = double.tryParse(debt) != null && double.parse(debt) > 0;

    return Padding(
      padding: const EdgeInsets.only(bottom: 12),
      child: GlassCard(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(children: [
              Container(
                width: 44,
                height: 44,
                decoration: BoxDecoration(
                  color: AppColors.merchantColor.withValues(alpha: 0.1),
                  borderRadius: BorderRadius.circular(12),
                ),
                child: const Center(
                  child: Icon(Icons.store_outlined,
                      color: AppColors.merchantColor, size: 22),
                ),
              ),
              const SizedBox(width: 12),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(name, style: AppTextStyles.headlineSmall),
                    Text(
                      merchant['email'] as String? ?? '',
                      style: AppTextStyles.bodyMedium,
                    ),
                  ],
                ),
              ),
              if (isBlocked)
                _badge('BLOCKED', AppColors.error)
              else
                _badge('ACTIVE', AppColors.accent),
              _deleteIconButton(() => _deleteUser(id, name)),
            ]),
            _reason(merchant),
            if (hasDebt) ...[
              const SizedBox(height: 10),
              Container(
                padding:
                    const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
                decoration: BoxDecoration(
                  color: AppColors.warning.withValues(alpha: 0.1),
                  borderRadius: BorderRadius.circular(10),
                  border: Border.all(
                      color: AppColors.warning.withValues(alpha: 0.3)),
                ),
                child: Row(children: [
                  const Icon(Icons.account_balance_wallet_outlined,
                      color: AppColors.warning, size: 14),
                  const SizedBox(width: 6),
                  Expanded(
                      child: Text('Commission owed: ${money(debt)}',
                          style: AppTextStyles.caption.copyWith(
                              color: AppColors.warning,
                              fontWeight: FontWeight.w700))),
                ]),
              ),
            ],
            const SizedBox(height: 12),
            const Divider(color: AppColors.glassBorder, height: 1),
            const SizedBox(height: 12),
            Row(children: [
              if (hasDebt) ...[
                Expanded(
                  child: AppButton(
                    label: 'Settle',
                    icon: Icons.payments_outlined,
                    color: AppColors.warning,
                    textColor: AppColors.background,
                    height: 44,
                    onPressed: () => _settleMerchant(id, name),
                  ),
                ),
                const SizedBox(width: 10),
              ],
              _renameButton(id, name),
              ..._removePictureButton(id, merchant['photoUrl'] as String?),
              ..._removePictureButton(id, merchant['coverUrl'] as String?,
                  isCover: true),
              const SizedBox(width: 10),
              Expanded(
                child: AppButton(
                  label: isBlocked ? 'Unblock' : 'Block',
                  icon:
                      isBlocked ? Icons.lock_open_rounded : Icons.block_rounded,
                  color: isBlocked ? AppColors.accent : AppColors.error,
                  textColor: isBlocked ? AppColors.background : null,
                  height: 44,
                  onPressed: () =>
                      isBlocked ? _unblockUser(id) : _blockUser(id, name),
                ),
              ),
            ]),
          ],
        ),
      ),
    );
  }

  // ═══════════════════════════════════════════════════
  // TAB 4 — ORDERS
  // ═══════════════════════════════════════════════════
  Widget _buildOrdersTab() {
    if (_ordersLoading) {
      return const Center(
          child: CircularProgressIndicator(color: AppColors.primary));
    }
    return RefreshIndicator(
      onRefresh: _loadOrders,
      color: AppColors.primary,
      child: ListView(
        padding: const EdgeInsets.fromLTRB(24, 16, 24, 24),
        children: [
          // Disputed first — needs a decision now.
          if (_disputedOrders.isNotEmpty) ...[
            _sectionHeader(
                'Disputes', '${_disputedOrders.length}', AppColors.error),
            ..._disputedOrders.map(
                (o) => _orderCard(o as Map<String, dynamic>, isDisputed: true)),
            const SizedBox(height: 20),
          ],

          // NEW — these two were API-only (GET /api/admin/orders/
          // price-flagged and .../distance-flagged) with no admin UI at
          // all. Both are review queues, not blocks (see
          // PricingService.validateO2OPrice /
          // exceedsMaxDeliveryDistance) — admin reviews and decides
          // off-dashboard (call the merchant, block a repeat offender,
          // etc.); there's no "clear flag" action to wire up here.
          if (_priceFlaggedOrders.isNotEmpty) ...[
            _sectionHeader('Price Flagged', '${_priceFlaggedOrders.length}',
                AppColors.warning),
            ..._priceFlaggedOrders
                .map((o) => _orderCard(o as Map<String, dynamic>)),
            const SizedBox(height: 20),
          ],
          if (_distanceFlaggedOrders.isNotEmpty) ...[
            _sectionHeader('Distance Flagged',
                '${_distanceFlaggedOrders.length}', AppColors.warning),
            ..._distanceFlaggedOrders
                .map((o) => _orderCard(o as Map<String, dynamic>)),
            const SizedBox(height: 20),
          ],

          _sectionHeader('All Orders', _orderList.count, AppColors.primary),
          if (_orderList.items.isEmpty)
            _emptyState('No orders yet')
          else
            ..._orderList.items
                .map((o) => _orderCard(o as Map<String, dynamic>)),
          if (_orderList.hasMore)
            ShowOlderButton(list: _orderList, onLoaded: () => setState(() {})),
        ],
      ),
    );
  }

  Widget _orderCard(Map<String, dynamic> order, {bool isDisputed = false}) {
    final id = order['id'] as int;
    final tracking = order['trackingCode'] as String? ?? '';
    final status = order['status'] as String? ?? '';
    final total = order['grandTotal'];
    final address = order['deliveryAddress'] ??
        order['offlineCustomerLandmark'] ??
        'No address';

    return Padding(
      padding: const EdgeInsets.only(bottom: 12),
      child: GlassCard(
        padding: const EdgeInsets.all(16),
        borderColor: isDisputed ? AppColors.error.withValues(alpha: 0.4) : null,
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(children: [
              Expanded(
                  child: WrapRow(children: [
                Text(tracking,
                    style: AppTextStyles.labelLarge
                        .copyWith(color: AppColors.primary)),
                StatusBadge(
                  status: status,
                  isRide: order['orderType'] == 'MOBILITY',
                ),
              ])),
              _deleteIconButton(() => _deleteOrder(id, tracking)),
            ]),
            const SizedBox(height: 8),
            Row(children: [
              const Icon(Icons.location_on_outlined,
                  size: 13, color: AppColors.textHint),
              const SizedBox(width: 4),
              Expanded(
                child: Text(address.toString(),
                    style: AppTextStyles.bodyMedium,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis),
              ),
              Text(money(total), style: AppTextStyles.priceSmall),
            ]),
            if (order['disputeReason'] != null) ...[
              const SizedBox(height: 8),
              Container(
                padding: const EdgeInsets.all(10),
                decoration: BoxDecoration(
                  color: AppColors.error.withValues(alpha: 0.08),
                  borderRadius: BorderRadius.circular(8),
                  border:
                      Border.all(color: AppColors.error.withValues(alpha: 0.3)),
                ),
                child: Row(children: [
                  const Icon(Icons.warning_amber_rounded,
                      color: AppColors.error, size: 14),
                  const SizedBox(width: 6),
                  Expanded(
                    child: Text(
                      order['disputeReason'].toString(),
                      style: AppTextStyles.caption
                          .copyWith(color: AppColors.error),
                      maxLines: 2,
                      overflow: TextOverflow.ellipsis,
                    ),
                  ),
                ]),
              ),
            ],
            if (status == 'DISPUTED') ...[
              const SizedBox(height: 10),
              AppButton(
                label: 'Resolve Dispute',
                icon: Icons.gavel_rounded,
                color: AppColors.warning,
                textColor: AppColors.background,
                height: 44,
                onPressed: () => _resolveDispute(order),
              ),
            ],
            if (order['priceFlagReason'] != null)
              _flagReasonBanner(
                  Icons.price_change_outlined, order['priceFlagReason']),
            if (order['distanceFlagReason'] != null)
              _flagReasonBanner(
                  Icons.social_distance_outlined, order['distanceFlagReason']),
          ],
        ),
      ),
    );
  }

  // Shared by the price-flagged/distance-flagged reason notices above —
  // same look as the dispute-reason banner inline in _orderCard, minus
  // an action button since neither flag has a "clear" action to wire up.
  Widget _flagReasonBanner(IconData icon, dynamic reason) {
    return Padding(
      padding: const EdgeInsets.only(top: 8),
      child: Container(
        padding: const EdgeInsets.all(10),
        decoration: BoxDecoration(
          color: AppColors.warning.withValues(alpha: 0.08),
          borderRadius: BorderRadius.circular(8),
          border: Border.all(color: AppColors.warning.withValues(alpha: 0.3)),
        ),
        child: Row(children: [
          Icon(icon, color: AppColors.warning, size: 14),
          const SizedBox(width: 6),
          Expanded(
            child: Text(
              reason.toString(),
              style: AppTextStyles.caption.copyWith(color: AppColors.warning),
              maxLines: 2,
              overflow: TextOverflow.ellipsis,
            ),
          ),
        ]),
      ),
    );
  }

  // ═══════════════════════════════════════════════════
  // TAB 5 — LEDGER
  // ═══════════════════════════════════════════════════
  Widget _buildLedgerTab() {
    if (_ledgerLoading) {
      return const Center(
          child: CircularProgressIndicator(color: AppColors.primary));
    }
    return RefreshIndicator(
      onRefresh: _loadLedger,
      color: AppColors.primary,
      child: ListView(
        padding: const EdgeInsets.fromLTRB(24, 16, 24, 24),
        children: [
          _sectionHeader(
              'All Transactions', _ledgerList.count, AppColors.primary),
          if (_ledgerList.items.isEmpty)
            _emptyState('No transactions yet')
          else
            ..._ledgerList.items
                .map((entry) => _ledgerCard(entry as Map<String, dynamic>)),
          if (_ledgerList.hasMore)
            ShowOlderButton(list: _ledgerList, onLoaded: () => setState(() {})),
        ],
      ),
    );
  }

  Widget _ledgerCard(Map<String, dynamic> entry) {
    final type = entry['type'] as String? ?? '';
    final amount = entry['amount']?.toString() ?? '0';
    final category = entry['category'] as String? ?? '';
    final desc = entry['description'] as String? ?? '';
    final isDebit = type == 'DEBIT';
    final createdAt = entry['createdAt']?.toString() ?? '';
    final dateStr =
        createdAt.length >= 10 ? createdAt.substring(0, 10) : createdAt;

    return Padding(
      padding: const EdgeInsets.only(bottom: 10),
      child: GlassCard(
        padding: const EdgeInsets.all(14),
        child: Row(children: [
          Container(
            width: 40,
            height: 40,
            decoration: BoxDecoration(
              color: isDebit
                  ? AppColors.error.withValues(alpha: 0.1)
                  : AppColors.accent.withValues(alpha: 0.1),
              borderRadius: BorderRadius.circular(10),
            ),
            child: Center(
              child: Icon(
                isDebit
                    ? Icons.arrow_upward_rounded
                    : Icons.arrow_downward_rounded,
                color: isDebit ? AppColors.error : AppColors.accent,
                size: 18,
              ),
            ),
          ),
          const SizedBox(width: 12),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  _formatCategory(category),
                  style: AppTextStyles.labelLarge,
                ),
                Text(desc,
                    style: AppTextStyles.bodyMedium,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis),
                Text(dateStr, style: AppTextStyles.caption),
              ],
            ),
          ),
          Text(
            '${isDebit ? '+' : '-'}${money(amount)}',
            style: AppTextStyles.priceSmall.copyWith(
              color: isDebit ? AppColors.error : AppColors.accent,
            ),
          ),
        ]),
      ),
    );
  }

  String _formatCategory(String cat) {
    switch (cat) {
      case 'DRIVER_COMMISSION':
        return 'Driver Commission';
      case 'DRIVER_SETTLEMENT':
        return 'Driver Payment';
      case 'MERCHANT_COMMISSION':
        return 'Merchant Commission';
      case 'MERCHANT_SETTLEMENT':
        return 'Merchant Payment';
      case 'ADJUSTMENT':
        return 'Adjustment';
      case 'REFUND':
        return 'Refund';
      default:
        return cat;
    }
  }

  // ─── FEEDBACK TAB (NEW) ───────────────────────────
  // Every delivered order can have one feedback entry.
  // Unresolved negative feedback is sorted to the top so
  // admin sees what needs attention first, matching a
  // proper support-ticket-style priority queue.
  Widget _buildFeedbackTab() {
    if (_feedbackLoading) {
      return const Center(
          child: CircularProgressIndicator(color: AppColors.primary));
    }

    final items = List<Map<String, dynamic>>.from(
        _feedback.map((e) => e as Map<String, dynamic>));

    items.sort((a, b) {
      final aUrgent = _needsAttention(a);
      final bUrgent = _needsAttention(b);
      if (aUrgent && !bUrgent) return -1;
      if (!aUrgent && bUrgent) return 1;
      return (b['createdAt'] as String? ?? '')
          .compareTo(a['createdAt'] as String? ?? '');
    });

    final unresolvedCount = items.where(_needsAttention).length;

    return RefreshIndicator(
      onRefresh: _loadFeedback,
      color: AppColors.primary,
      child: ListView(
        padding: const EdgeInsets.fromLTRB(24, 16, 24, 24),
        children: [
          _sectionHeader('Needs Attention', '$unresolvedCount',
              unresolvedCount > 0 ? AppColors.error : AppColors.accent),
          const SizedBox(height: 4),
          if (items.isEmpty)
            _emptyState('No feedback yet')
          else
            ...items.map(_feedbackCard),
        ],
      ),
    );
  }

  // An open complaint about a driver, or a review somebody reported.
  static bool _needsAttention(Map<String, dynamic> entry) =>
      entry['driverThumbsUp'] == false && entry['resolved'] != true ||
      (entry['reviewReports'] as int? ?? 0) > 0;

  Future<void> _setReviewHidden(int id, bool hidden) async {
    try {
      await ApiService.instance
          .patch(ApiConstants.adminReview(id, hidden: hidden));
      await _loadFeedback();
      if (mounted) {
        _showSuccess(hidden ? 'Review hidden.' : 'Customers see this review.');
      }
    } catch (e) {
      if (mounted) _showError(ApiService.getErrorMessage(e));
    }
  }

  /// The public words about the store, and what an admin can do with them.
  Widget _publicReview(int id, Map<String, dynamic> entry) {
    final hidden = entry['reviewHidden'] == true;
    final reports = entry['reviewReports'] as int? ?? 0;
    return Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
      const SizedBox(height: 8),
      Text('"${entry['storeReview']}"',
          style:
              AppTextStyles.bodyMedium.copyWith(color: AppColors.textPrimary)),
      WrapRow(children: [
        Text(
          [
            hidden ? 'Hidden review' : 'Public review',
            if (reports > 0)
              'reported $reports ${reports == 1 ? 'time' : 'times'}',
          ].join(' · '),
          style: AppTextStyles.caption.copyWith(
              color:
                  reports > 0 || hidden ? AppColors.error : AppColors.textHint),
        ),
        Wrap(children: [
          // Keeping it also answers the reports.
          if (hidden || reports > 0)
            TextButton(
                onPressed: () => _setReviewHidden(id, false),
                child: Text(hidden ? 'Show review' : 'Keep review')),
          if (!hidden)
            TextButton(
                onPressed: () => _setReviewHidden(id, true),
                child: const Text('Hide review',
                    style: TextStyle(color: AppColors.error))),
        ]),
      ]),
    ]);
  }

  Widget _feedbackCard(Map<String, dynamic> entry) {
    final id = entry['id'] as int;
    final driverId = entry['driverId'];
    final driverName = entry['driverName'] as String?;
    final merchantId = entry['merchantId'];
    final merchantName = entry['merchantName'] as String?;
    final thumbsUp = entry['driverThumbsUp'] as bool?;
    final note = entry['negativeNote'] as String?;
    final driverStars = entry['driverStars'];
    final merchantStars = entry['merchantStars'];
    final resolved = entry['resolved'] == true;
    final isNegative = thumbsUp == false;
    final createdAt = entry['createdAt']?.toString() ?? '';
    final dateStr =
        createdAt.length >= 16 ? createdAt.substring(0, 16) : createdAt;

    return Padding(
      padding: const EdgeInsets.only(bottom: 10),
      child: GlassCard(
        padding: const EdgeInsets.all(14),
        borderColor: isNegative && !resolved
            ? AppColors.error.withValues(alpha: 0.5)
            : null,
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(children: [
              Icon(
                thumbsUp == true
                    ? Icons.thumb_up_alt_rounded
                    : thumbsUp == false
                        ? Icons.thumb_down_alt_rounded
                        : Icons.remove_circle_outline_rounded,
                color: thumbsUp == true
                    ? AppColors.accent
                    : thumbsUp == false
                        ? AppColors.error
                        : AppColors.textHint,
                size: 20,
              ),
              const SizedBox(width: 8),
              Expanded(
                child: Text(
                  driverId != null
                      ? (driverName ?? 'Driver #$driverId')
                      : 'Order Feedback',
                  style: AppTextStyles.headlineSmall,
                ),
              ),
              if (isNegative)
                _badge(resolved ? 'RESOLVED' : 'OPEN',
                    resolved ? AppColors.accent : AppColors.error),
            ]),
            if (note != null && note.isNotEmpty) ...[
              const SizedBox(height: 8),
              Container(
                padding: const EdgeInsets.all(10),
                decoration: BoxDecoration(
                  color: AppColors.error.withValues(alpha: 0.08),
                  borderRadius: BorderRadius.circular(8),
                ),
                child: Text(note, style: AppTextStyles.bodyMedium),
              ),
            ],
            if (driverStars != null || merchantStars != null) ...[
              const SizedBox(height: 8),
              Wrap(spacing: 14, runSpacing: 4, children: [
                for (final stars in [
                  if (driverStars != null) 'Driver: $driverStars/5',
                  if (merchantStars != null)
                    '${merchantName ?? (merchantId != null ? "Store #$merchantId" : "Store")}: $merchantStars/5',
                ])
                  Row(mainAxisSize: MainAxisSize.min, children: [
                    const Icon(Icons.star_rounded,
                        size: 14, color: AppColors.warning),
                    const SizedBox(width: 4),
                    Flexible(child: Text(stars, style: AppTextStyles.caption)),
                  ]),
              ]),
            ],
            if (entry['storeReview'] != null) _publicReview(id, entry),
            const SizedBox(height: 8),
            WrapRow(children: [
              Text(dateStr, style: AppTextStyles.caption),
              if (isNegative && !resolved)
                Tappable(
                  onTap: () => _resolveFeedback(id),
                  child: Container(
                    padding:
                        const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
                    decoration: BoxDecoration(
                      color: AppColors.accent,
                      borderRadius: BorderRadius.circular(8),
                    ),
                    child: Text('Mark Resolved',
                        style: AppTextStyles.caption.copyWith(
                            color: AppColors.background,
                            fontWeight: FontWeight.w700)),
                  ),
                ),
            ]),
          ],
        ),
      ),
    );
  }

  // ─── SHARED WIDGETS ───────────────────────────────
  Widget _sectionHeader(String title, String count, Color color) {
    return Padding(
      padding: const EdgeInsets.only(bottom: 12),
      child: Row(children: [
        Flexible(child: Text(title, style: AppTextStyles.headlineSmall)),
        const SizedBox(width: 8),
        Container(
          padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
          decoration: BoxDecoration(
            color: color.withValues(alpha: 0.15),
            borderRadius: BorderRadius.circular(8),
          ),
          child: Text(count,
              style: AppTextStyles.caption
                  .copyWith(color: color, fontWeight: FontWeight.w700)),
        ),
      ]),
    );
  }

  Widget _badge(String label, Color color) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
      decoration: BoxDecoration(
        color: color.withValues(alpha: 0.12),
        borderRadius: BorderRadius.circular(6),
        border: Border.all(color: color.withValues(alpha: 0.4)),
      ),
      child: Text(label,
          style: AppTextStyles.caption
              .copyWith(color: color, fontWeight: FontWeight.w700)),
    );
  }

  // Small, deliberately understated trash icon for a card header — a
  // full-width "Delete" button next to Block/Settle would make a rare,
  // irreversible action look as routine as the everyday ones beside it.
  Widget _deleteIconButton(VoidCallback onPressed) {
    return Padding(
      padding: const EdgeInsets.only(left: 8),
      child: Tappable(
        label: 'Delete',
        onTap: onPressed,
        child: Container(
          padding: const EdgeInsets.all(6),
          decoration: BoxDecoration(
            color: AppColors.error.withValues(alpha: 0.08),
            borderRadius: BorderRadius.circular(8),
          ),
          child: const Icon(Icons.delete_outline_rounded,
              color: AppColors.error, size: 16),
        ),
      ),
    );
  }

  Widget _emptyState(String msg) {
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 32),
      child: Center(
        child: Text(msg, style: AppTextStyles.bodyMedium),
      ),
    );
  }

  // ─── DIALOGS ──────────────────────────────────────
  // Null when the admin changed their mind.
  Future<String?> _askReason({
    required String title,
    required String text,
    required String hint,
    required String action,
  }) async {
    final ctrl = TextEditingController();
    return showDialog<String>(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: AppColors.surface,
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(20)),
        title: Text(title, style: AppTextStyles.headlineMedium),
        content: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            Text(text, style: AppTextStyles.bodyMedium),
            const SizedBox(height: 12),
            AppInput(
              controller: ctrl,
              hint: hint,
              label: 'Reason',
              // With our own words it still fits into two SMS.
              maxLength: 170,
              prefixIcon: Icons.message_outlined,
            ),
          ],
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx),
            child: Text('Cancel',
                style: AppTextStyles.labelLarge
                    .copyWith(color: AppColors.textHint)),
          ),
          TextButton(
            onPressed: () => Navigator.pop(ctx, ctrl.text.trim()),
            child: Text(action,
                style:
                    AppTextStyles.labelLarge.copyWith(color: AppColors.error)),
          ),
        ],
      ),
    );
  }

  // Why somebody is blocked, or a driver was refused.
  Widget _reason(Map<String, dynamic> user) {
    final reason = user['isBlocked'] == true
        ? user['blockReason']
        : user['verificationStatus'] == 'REJECTED'
            ? user['rejectionReason']
            : null;
    if (reason == null) return const SizedBox.shrink();
    return Padding(
      padding: const EdgeInsets.only(top: 8),
      child: Text('Reason: $reason',
          style: AppTextStyles.caption.copyWith(color: AppColors.error)),
    );
  }

  Future<Map<String, dynamic>?> _showSettleDialog(
      String name, String type) async {
    final amountCtrl = TextEditingController();
    final refCtrl = TextEditingController();
    final formKey = GlobalKey<FormState>();

    return showDialog<Map<String, dynamic>>(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: AppColors.surface,
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(20)),
        title: Text('Settle $name', style: AppTextStyles.headlineMedium),
        content: Form(
          key: formKey,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              Text(
                'Record payment received from this $type',
                style: AppTextStyles.bodyMedium,
              ),
              const SizedBox(height: 16),
              AppInput(
                controller: amountCtrl,
                hint: 'e.g. 20.00',
                label: 'Amount Paid (\$)',
                prefixIcon: Icons.attach_money_rounded,
                keyboardType:
                    const TextInputType.numberWithOptions(decimal: true),
                validator: (v) {
                  if (v == null || v.trim().isEmpty) {
                    return 'Required';
                  }
                  if (double.tryParse(v) == null) {
                    return 'Invalid amount';
                  }
                  return null;
                },
              ),
              const SizedBox(height: 12),
              AppInput(
                controller: refCtrl,
                hint: 'e.g. OMT-12345',
                label: 'Payment Reference',
                prefixIcon: Icons.receipt_outlined,
                validator: (v) {
                  if (v == null || v.trim().isEmpty) {
                    return 'Required';
                  }
                  return null;
                },
              ),
            ],
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx),
            child: Text('Cancel',
                style: AppTextStyles.labelLarge
                    .copyWith(color: AppColors.textHint)),
          ),
          TextButton(
            onPressed: () {
              if (!formKey.currentState!.validate()) {
                return;
              }
              Navigator.pop(ctx, {
                'amount': double.parse(amountCtrl.text.trim()),
                'ref': refCtrl.text.trim(),
              });
            },
            child: Text('Confirm',
                style:
                    AppTextStyles.labelLarge.copyWith(color: AppColors.accent)),
          ),
        ],
      ),
    );
  }

  // ─── TOASTS ───────────────────────────────────────
  void _showSuccess(String msg) {
    if (!mounted) return;
    AppToast.success(context, msg);
  }

  void _showError(String msg) {
    if (!mounted) return;
    AppToast.error(context, msg);
  }
}

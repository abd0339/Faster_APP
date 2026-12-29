import 'package:flutter/material.dart';

import '../../../core/constants/api_constants.dart';
import '../../../core/constants/app_colors.dart';
import '../../../core/constants/app_spacing.dart';
import '../../../core/constants/app_text_styles.dart';
import '../../../core/services/api_service.dart';
import '../../../core/utils/dates.dart';
import '../../../shared/widgets/app_empty_state.dart';
import '../../../shared/widgets/app_error_state.dart';

/// The messages of an order with a reported problem. The server refuses it
/// for other orders and records who has read them.
Future<void> showOrderChat(BuildContext context,
        {required int orderId, required String trackingCode}) =>
    showModalBottomSheet(
      context: context,
      isScrollControlled: true,
      backgroundColor: AppColors.surface,
      shape: const RoundedRectangleBorder(
        borderRadius: BorderRadius.vertical(top: Radius.circular(28)),
      ),
      builder: (_) =>
          _OrderChatSheet(orderId: orderId, trackingCode: trackingCode),
    );

class _OrderChatSheet extends StatefulWidget {
  final int orderId;
  final String trackingCode;

  const _OrderChatSheet({required this.orderId, required this.trackingCode});

  @override
  State<_OrderChatSheet> createState() => _OrderChatSheetState();
}

class _OrderChatSheetState extends State<_OrderChatSheet> {
  List<Map<String, dynamic>>? _messages;
  String? _error;

  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    setState(() => _error = null);
    try {
      final res = await ApiService.instance
          .get(ApiConstants.adminOrderChat(widget.orderId));
      if (!mounted) return;
      setState(() => _messages = (res.data as List).cast());
    } catch (e) {
      if (mounted) setState(() => _error = ApiService.getErrorMessage(e));
    }
  }

  @override
  Widget build(BuildContext context) => SafeArea(
        child: ConstrainedBox(
          constraints: BoxConstraints(
              maxHeight: MediaQuery.sizeOf(context).height * 0.85),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Padding(
                padding: const EdgeInsets.fromLTRB(AppSpacing.xl, AppSpacing.xl,
                    AppSpacing.xl, AppSpacing.md),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text('Chat of ${widget.trackingCode}',
                        style: AppTextStyles.headlineMedium),
                    Text('It is recorded that you have read it.',
                        style: AppTextStyles.bodySmall),
                  ],
                ),
              ),
              Flexible(child: _body()),
            ],
          ),
        ),
      );

  Widget _body() {
    if (_error != null) return AppErrorState(message: _error!, onRetry: _load);
    final messages = _messages;
    if (messages == null) {
      return const Padding(
        padding: EdgeInsets.all(AppSpacing.xxl),
        child: Center(
            child: CircularProgressIndicator(color: AppColors.primary)),
      );
    }
    if (messages.isEmpty) {
      return const AppEmptyState(
          icon: Icons.forum_outlined, message: 'They wrote no messages');
    }
    return ListView.separated(
      shrinkWrap: true,
      padding: const EdgeInsets.fromLTRB(
          AppSpacing.xl, 0, AppSpacing.xl, AppSpacing.xl),
      itemCount: messages.length,
      separatorBuilder: (_, __) => const SizedBox(height: AppSpacing.md),
      itemBuilder: (_, i) {
        final message = messages[i];
        final fromDriver = message['fromDriver'] == true;
        final at = localTime(message['sentAt']);
        return Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          Text(
            [
              message['sender'] ?? 'Unknown',
              fromDriver ? 'driver' : 'customer',
              if (at != null) moment(at),
            ].join(' · '),
            style: AppTextStyles.bodySmall.copyWith(
                color: fromDriver
                    ? AppColors.driverColor
                    : AppColors.customerText),
          ),
          SelectableText(message['text'] as String? ?? '',
              style: AppTextStyles.bodyLarge),
        ]);
      },
    );
  }
}

import 'package:flutter/material.dart';

import '../../core/constants/api_constants.dart';
import '../../core/constants/app_colors.dart';
import '../../core/constants/app_text_styles.dart';
import '../../core/services/api_service.dart';
import 'app_input.dart';
import 'app_toast.dart';

/// Whether a problem with this order can be reported: a driver has it, or
/// brought it at most three days ago. The server checks the same.
bool canReportProblem(Map<String, dynamic> order) {
  switch (order['status']) {
    case 'ACCEPTED' || 'PREPARING' || 'READY_FOR_PICKUP' || 'PICKED_UP':
      return true;
    case 'DELIVERED':
      final delivered = DateTime.tryParse('${order['deliveredAt']}');
      return delivered == null ||
          DateTime.now().difference(delivered) < const Duration(days: 3);
    default:
      return false;
  }
}

/// Sends what went wrong to the Faster team, who then decide about the order.
class ReportProblemButton extends StatelessWidget {
  final int orderId;
  final VoidCallback onReported;

  const ReportProblemButton({
    super.key,
    required this.orderId,
    required this.onReported,
  });

  Future<void> _open(BuildContext context) async {
    final sent = await showDialog<bool>(
      context: context,
      builder: (_) => _ReportDialog(orderId: orderId),
    );
    if (sent != true) return;
    if (context.mounted) {
      AppToast.success(context, 'Thank you. Our team will look at this order.');
    }
    onReported();
  }

  @override
  Widget build(BuildContext context) => TextButton.icon(
        onPressed: () => _open(context),
        icon: const Icon(Icons.flag_outlined, size: 18),
        label: const Text('Report a problem'),
      );
}

class _ReportDialog extends StatefulWidget {
  final int orderId;

  const _ReportDialog({required this.orderId});

  @override
  State<_ReportDialog> createState() => _ReportDialogState();
}

class _ReportDialogState extends State<_ReportDialog> {
  final _ctrl = TextEditingController();
  bool _isBusy = false;
  String? _error;

  @override
  void dispose() {
    _ctrl.dispose();
    super.dispose();
  }

  Future<void> _send() async {
    final text = _ctrl.text.trim();
    if (text.isEmpty) {
      setState(() => _error = 'Please tell us what went wrong.');
      return;
    }
    setState(() {
      _isBusy = true;
      _error = null;
    });
    try {
      await ApiService.instance.patch(
        ApiConstants.orderStatus(widget.orderId),
        data: {'status': 'DISPUTED', 'disputeReason': text},
      );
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
    return AlertDialog(
      backgroundColor: AppColors.surface,
      title: Text('Report a problem', style: AppTextStyles.headlineSmall),
      content: SingleChildScrollView(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(
                'Our team looks at it and decides. Until then the order is on '
                'hold, and everybody in it is told.',
                style: AppTextStyles.bodyMedium),
            const SizedBox(height: 12),
            AppInput(
              controller: _ctrl,
              hint: 'What went wrong?',
              maxLines: 4,
              maxLength: 1000,
            ),
            if (_error != null) ...[
              const SizedBox(height: 8),
              Text(_error!,
                  style: AppTextStyles.bodyMedium
                      .copyWith(color: AppColors.error)),
            ],
          ],
        ),
      ),
      actions: [
        TextButton(
          onPressed: _isBusy ? null : () => Navigator.pop(context),
          child: const Text('Close'),
        ),
        TextButton(
          onPressed: _isBusy ? null : _send,
          child: Text(_isBusy ? 'Sending...' : 'Send'),
        ),
      ],
    );
  }
}

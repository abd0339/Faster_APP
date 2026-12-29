import 'package:flutter/material.dart';

import '../../core/constants/app_colors.dart';
import '../../core/constants/app_spacing.dart';
import '../../core/constants/app_text_styles.dart';
import '../../core/services/order_chat.dart';
import '../../core/utils/dates.dart';
import '../../shared/widgets/app_empty_state.dart';
import '../../shared/widgets/app_error_state.dart';
import '../../shared/widgets/call_button.dart';
import '../../shared/widgets/profile_avatar.dart';
import '../../shared/widgets/tappable.dart';

const customerQuickReplies = [
  "I'm coming down",
  'Leave it at the door',
  "I'll pay in dollars",
  "I'll pay in LBP",
  'Do you have change?',
  'Where are you?',
  'Thank you!',
];

const driverQuickReplies = [
  "I'm on my way",
  "I'm at the store",
  "I'm outside",
  "I can't find the address",
  'Please come down',
  'I have no change',
  'Dollars or LBP?',
];

/// The chat that is on the screen now, so a tapped notification does not open
/// it a second time.
int? _openOrderId;

bool isChatOpen(int orderId) => _openOrderId == orderId;

Future<void> openChat(
  BuildContext context, {
  required OrderChat chat,
  required String trackingCode,
  required List<String> quickReplies,
  String? photoUrl,
  String? phone,
}) async {
  if (isChatOpen(chat.orderId)) return;
  await Navigator.push(
    context,
    MaterialPageRoute<void>(
      builder: (_) => ChatScreen(
        chat: chat,
        trackingCode: trackingCode,
        quickReplies: quickReplies,
        photoUrl: photoUrl,
        phone: phone,
      ),
    ),
  );
}

/// The messages between the customer and the driver of one order. [chat]
/// belongs to the screen below, which also hears about the order itself.
class ChatScreen extends StatefulWidget {
  final OrderChat chat;
  final String trackingCode;
  final List<String> quickReplies;
  final String? photoUrl;
  final String? phone;

  const ChatScreen({
    super.key,
    required this.chat,
    required this.trackingCode,
    required this.quickReplies,
    this.photoUrl,
    this.phone,
  });

  @override
  State<ChatScreen> createState() => _ChatScreenState();
}

class _ChatScreenState extends State<ChatScreen> {
  final _textCtrl = TextEditingController();
  late final AppLifecycleListener _lifecycle;

  @override
  void initState() {
    super.initState();
    _openOrderId = widget.chat.orderId;
    // A message is not read while the phone is locked.
    _lifecycle = AppLifecycleListener(
      onResume: () => widget.chat.watch(true),
      onHide: () => widget.chat.watch(false),
    );
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted) widget.chat.watch(true);
    });
  }

  @override
  void dispose() {
    if (isChatOpen(widget.chat.orderId)) _openOrderId = null;
    widget.chat.watch(false);
    _lifecycle.dispose();
    _textCtrl.dispose();
    super.dispose();
  }

  void _send() {
    final text = _textCtrl.text;
    if (text.trim().isEmpty) return;
    widget.chat.send(text);
    _textCtrl.clear();
  }

  @override
  Widget build(BuildContext context) {
    return ListenableBuilder(
      listenable: widget.chat,
      builder: (context, _) => Scaffold(
        backgroundColor: AppColors.background,
        body: SafeArea(
          child: Column(children: [
            _header(),
            Expanded(child: _body()),
            if (widget.chat.isOpen) _composer() else if (_isClosed) _closed(),
          ]),
        ),
      ),
    );
  }

  bool get _isClosed => widget.chat.isLoaded && !widget.chat.isOpen;

  Widget _header() {
    final phone = widget.chat.isOpen ? widget.phone : null;
    return Container(
      padding: const EdgeInsets.fromLTRB(8, 8, 12, 8),
      decoration: const BoxDecoration(
        color: AppColors.surface,
        border: Border(bottom: BorderSide(color: AppColors.glassBorder)),
      ),
      child: Row(children: [
        IconButton(
          tooltip: 'Back',
          onPressed: () => Navigator.pop(context),
          icon: const Icon(Icons.arrow_back_rounded,
              color: AppColors.textPrimary),
        ),
        ProfileAvatar(
          photoUrl: widget.photoUrl,
          icon: Icons.person_rounded,
          size: 40,
        ),
        const SizedBox(width: AppSpacing.md),
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(widget.chat.otherName ?? 'Chat',
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: AppTextStyles.labelLarge),
              Text('Order ${widget.trackingCode}',
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: AppTextStyles.bodySmall),
            ],
          ),
        ),
        if (phone != null)
          CallButton(
              phone: phone, label: 'Call ${widget.chat.otherName ?? ''}'),
      ]),
    );
  }

  Widget _body() {
    final chat = widget.chat;
    if (!chat.isLoaded) {
      return chat.error != null
          ? AppErrorState(message: chat.error!, onRetry: chat.load)
          : const Center(
              child: CircularProgressIndicator(color: AppColors.primary));
    }
    if (!chat.isOpen) return const SizedBox.shrink();
    final messages = chat.messages;
    // The newest at the bottom, and it stays in view when the keyboard opens.
    return ListView.builder(
      reverse: true,
      padding: const EdgeInsets.all(AppSpacing.lg),
      itemCount: messages.length + 1,
      itemBuilder: (_, i) {
        if (i == messages.length) return _rules(isEmpty: messages.isEmpty);
        final at = messages.length - 1 - i;
        final message = messages[at];
        return _Bubble(
          key: ValueKey(message.clientId),
          message: message,
          isRead: chat.isRead(message),
          startsGroup: at == 0 || messages[at - 1].isMine != message.isMine,
          onRetry: () => chat.retry(message),
        );
      },
    );
  }

  Widget _rules({required bool isEmpty}) => Padding(
        padding: const EdgeInsets.only(bottom: AppSpacing.lg),
        child: Column(children: [
          if (isEmpty)
            const AppEmptyState(
                icon: Icons.forum_outlined, message: 'Say hello'),
          Container(
            padding: const EdgeInsets.all(AppSpacing.md),
            decoration: BoxDecoration(
              color: AppColors.primary.withValues(alpha: 0.08),
              borderRadius: BorderRadius.circular(14),
            ),
            child: Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
              const Icon(Icons.lock_clock_rounded,
                  size: 18, color: AppColors.primary),
              const SizedBox(width: AppSpacing.sm),
              Expanded(
                child: Text(
                  'Only for this order. The chat closes when the order ends '
                  'and is deleted after 14 days. Never send card numbers or '
                  'passwords.',
                  style: AppTextStyles.bodySmall,
                ),
              ),
            ]),
          ),
        ]),
      );

  Widget _closed() => Container(
        width: double.infinity,
        padding: const EdgeInsets.all(AppSpacing.xl),
        color: AppColors.surface,
        child: Column(children: [
          const Icon(Icons.lock_rounded, color: AppColors.textHint, size: 28),
          const SizedBox(height: AppSpacing.sm),
          Text('This chat is closed', style: AppTextStyles.headlineSmall),
          const SizedBox(height: AppSpacing.xs),
          Text(
            'Nobody carries this order now, so the messages are hidden for '
            'both of you.',
            textAlign: TextAlign.center,
            style: AppTextStyles.bodyMedium,
          ),
        ]),
      );

  Widget _composer() {
    final failed = widget.chat.messages.any((m) => m.state == ChatState.failed);
    final error = widget.chat.sendError;
    return Container(
      decoration: const BoxDecoration(
        color: AppColors.surface,
        border: Border(top: BorderSide(color: AppColors.glassBorder)),
      ),
      padding: const EdgeInsets.only(top: AppSpacing.sm),
      child: Column(mainAxisSize: MainAxisSize.min, children: [
        if (failed && error != null)
          Padding(
            padding: const EdgeInsets.fromLTRB(16, 0, 16, 8),
            child: Text(error,
                style:
                    AppTextStyles.bodySmall.copyWith(color: AppColors.error)),
          ),
        SingleChildScrollView(
          scrollDirection: Axis.horizontal,
          padding: const EdgeInsets.symmetric(horizontal: AppSpacing.md),
          child: Row(children: [
            for (final reply in widget.quickReplies)
              Padding(
                padding: const EdgeInsets.only(right: AppSpacing.sm),
                child: ActionChip(
                  label: Text(reply),
                  labelStyle: AppTextStyles.bodySmall
                      .copyWith(color: AppColors.primary),
                  backgroundColor: AppColors.primary.withValues(alpha: 0.1),
                  side: BorderSide(
                      color: AppColors.primary.withValues(alpha: 0.35)),
                  shape: const StadiumBorder(),
                  onPressed: () => widget.chat.send(reply),
                ),
              ),
          ]),
        ),
        Padding(
          padding: const EdgeInsets.fromLTRB(12, 4, 8, 8),
          child: Row(crossAxisAlignment: CrossAxisAlignment.end, children: [
            Expanded(
              child: TextField(
                controller: _textCtrl,
                minLines: 1,
                maxLines: 4,
                maxLength: 500,
                textCapitalization: TextCapitalization.sentences,
                style: AppTextStyles.bodyLarge,
                decoration: const InputDecoration(
                    hintText: 'Write a message', counterText: ''),
              ),
            ),
            const SizedBox(width: AppSpacing.sm),
            IconButton(
              tooltip: 'Send',
              onPressed: _send,
              style: IconButton.styleFrom(
                backgroundColor: AppColors.primary,
                minimumSize: const Size(52, 52),
              ),
              icon: const Icon(Icons.send_rounded, color: AppColors.background),
            ),
          ]),
        ),
      ]),
    );
  }
}

class _Bubble extends StatelessWidget {
  final ChatMessage message;
  final bool isRead;

  /// The first of several from the same person has a corner.
  final bool startsGroup;
  final VoidCallback onRetry;

  const _Bubble({
    super.key,
    required this.message,
    required this.isRead,
    required this.startsGroup,
    required this.onRetry,
  });

  static final _rightToLeft = RegExp(r'^[^A-Za-z]*[\u0590-\u08FF]');

  @override
  Widget build(BuildContext context) {
    final mine = message.isMine;
    final failed = message.state == ChatState.failed;
    const round = Radius.circular(18);
    final corner = startsGroup ? const Radius.circular(4) : round;
    final color = failed
        ? AppColors.error
        : mine
            ? AppColors.primary
            : AppColors.textPrimary;
    final bubble = Container(
      constraints:
          BoxConstraints(maxWidth: MediaQuery.sizeOf(context).width * 0.78),
      margin: EdgeInsets.only(top: startsGroup ? 12 : 3),
      padding: const EdgeInsets.fromLTRB(14, 10, 14, 8),
      decoration: BoxDecoration(
        gradient: LinearGradient(colors: [
          color.withValues(alpha: mine ? 0.24 : 0.12),
          color.withValues(alpha: mine ? 0.12 : 0.07),
        ]),
        borderRadius: BorderRadius.only(
          topLeft: mine ? round : corner,
          topRight: mine ? corner : round,
          bottomLeft: round,
          bottomRight: round,
        ),
        border: Border.all(color: color.withValues(alpha: 0.22)),
      ),
      child: Column(crossAxisAlignment: CrossAxisAlignment.end, children: [
        Text(
          message.text,
          textDirection: _rightToLeft.hasMatch(message.text)
              ? TextDirection.rtl
              : TextDirection.ltr,
          style: AppTextStyles.bodyLarge,
        ),
        const SizedBox(height: 2),
        Row(mainAxisSize: MainAxisSize.min, children: [
          if (failed)
            Flexible(
              child: Text('Not sent. Tap to try again',
                  style:
                      AppTextStyles.bodySmall.copyWith(color: AppColors.error)),
            )
          else
            Text(clock(message.sentAt), style: AppTextStyles.caption),
          if (mine && !failed) ...[
            const SizedBox(width: 4),
            _state(),
          ],
        ]),
      ]),
    );
    return Align(
      alignment: mine ? Alignment.centerRight : Alignment.centerLeft,
      child:
          failed ? Tappable(onTap: onRetry, radius: 18, child: bubble) : bubble,
    );
  }

  Widget _state() {
    final (icon, label, color) = message.state == ChatState.sending
        ? (Icons.schedule_rounded, 'Sending', AppColors.textHint)
        : isRead
            ? (Icons.done_all_rounded, 'Read', AppColors.primary)
            : (Icons.done_rounded, 'Sent', AppColors.textHint);
    return Icon(icon, size: 14, color: color, semanticLabel: label);
  }
}

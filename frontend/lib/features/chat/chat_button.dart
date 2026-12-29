import 'package:badges/badges.dart' as badges;
import 'package:flutter/material.dart';

import '../../core/constants/app_colors.dart';
import '../../core/constants/app_text_styles.dart';
import '../../core/services/order_chat.dart';
import 'chat_screen.dart';

/// Opens the chat of an order and shows how many messages are new. Takes no
/// space while there is nobody to write to.
class ChatButton extends StatelessWidget {
  final OrderChat chat;

  /// Whom it is with, e.g. "Chat with your driver".
  final String label;
  final String trackingCode;
  final List<String> quickReplies;
  final String? photoUrl;

  /// A number to call from inside the chat.
  final String? phone;

  /// A button with words instead of a round one.
  final bool wide;

  const ChatButton({
    super.key,
    required this.chat,
    required this.label,
    required this.trackingCode,
    required this.quickReplies,
    this.photoUrl,
    this.phone,
    this.wide = false,
  });

  void _open(BuildContext context) => openChat(
        context,
        chat: chat,
        trackingCode: trackingCode,
        quickReplies: quickReplies,
        photoUrl: photoUrl,
        phone: phone,
      );

  @override
  Widget build(BuildContext context) => ListenableBuilder(
        listenable: chat,
        builder: (context, _) {
          if (!chat.isOpen) return const SizedBox.shrink();
          final unread = chat.unread;
          final says = unread == 0 ? label : '$label, $unread new';
          return Semantics(
            container: true,
            label: says,
            button: true,
            excludeSemantics: true,
            onTap: () => _open(context),
            child: badges.Badge(
              showBadge: unread > 0,
              badgeStyle: const badges.BadgeStyle(badgeColor: AppColors.error),
              badgeContent: Text(unread > 9 ? '9+' : '$unread',
                  style: const TextStyle(
                      color: AppColors.background,
                      fontSize: 10,
                      fontWeight: FontWeight.w700)),
              child: wide ? _wide(context) : _round(context, says),
            ),
          );
        },
      );

  Widget _round(BuildContext context, String says) => IconButton(
        tooltip: says,
        onPressed: () => _open(context),
        style: IconButton.styleFrom(
          backgroundColor: AppColors.primary,
          minimumSize: const Size(48, 48),
        ),
        icon: const Icon(Icons.forum_rounded, color: AppColors.background),
      );

  Widget _wide(BuildContext context) => SizedBox(
        width: double.infinity,
        child: ElevatedButton.icon(
          onPressed: () => _open(context),
          style: ElevatedButton.styleFrom(
            backgroundColor: AppColors.primary,
            foregroundColor: AppColors.background,
            minimumSize: const Size(0, 52),
            shape: RoundedRectangleBorder(
                borderRadius: BorderRadius.circular(14)),
          ),
          icon: const Icon(Icons.forum_rounded, size: 20),
          label: Text(label,
              textAlign: TextAlign.center, style: AppTextStyles.button),
        ),
      );
}

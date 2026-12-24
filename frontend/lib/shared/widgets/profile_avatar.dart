import 'package:flutter/material.dart';

import '../../core/constants/api_constants.dart';
import '../../core/constants/app_colors.dart';

/// A store's or driver's profile picture, or [icon] while there is none (or
/// it cannot be loaded).
class ProfileAvatar extends StatelessWidget {
  final String? photoUrl;
  final IconData icon;
  final double size;
  final Color color;

  const ProfileAvatar({
    super.key,
    required this.photoUrl,
    required this.icon,
    this.size = 52,
    this.color = AppColors.primary,
  });

  @override
  Widget build(BuildContext context) {
    final url = photoUrl;
    final placeholder = Icon(icon, color: color, size: size * 0.54);
    return Container(
      width: size,
      height: size,
      clipBehavior: Clip.antiAlias,
      decoration: BoxDecoration(
        color: color.withValues(alpha: 0.1),
        shape: BoxShape.circle,
      ),
      child: url == null || url.isEmpty
          ? Center(child: placeholder)
          : Image.network(
              '${ApiConstants.baseUrl}$url',
              width: size,
              height: size,
              fit: BoxFit.cover,
              errorBuilder: (_, __, ___) => Center(child: placeholder),
            ),
    );
  }
}

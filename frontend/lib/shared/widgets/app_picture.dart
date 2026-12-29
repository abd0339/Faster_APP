import 'package:flutter/material.dart';

import '../../core/constants/api_constants.dart';
import '../../core/constants/app_colors.dart';

/// A picture from the server that fills its place, or [icon] while there is
/// none (or it cannot be loaded).
class AppPicture extends StatelessWidget {
  final String? url;
  final IconData icon;

  const AppPicture({
    super.key,
    required this.url,
    this.icon = Icons.fastfood_outlined,
  });

  @override
  Widget build(BuildContext context) {
    final placeholder = ColoredBox(
      color: AppColors.glassWhite,
      child: Center(child: Icon(icon, color: AppColors.textHint, size: 28)),
    );
    final path = url;
    if (path == null || path.isEmpty) return placeholder;
    return LayoutBuilder(
      builder: (context, size) => Image.network(
        '${ApiConstants.baseUrl}$path',
        width: double.infinity,
        height: double.infinity,
        fit: BoxFit.cover,
        // Not kept in memory bigger than it is shown.
        cacheWidth: size.maxWidth.isFinite && size.maxWidth > 0
            ? (size.maxWidth * MediaQuery.devicePixelRatioOf(context)).ceil()
            : null,
        errorBuilder: (_, __, ___) => placeholder,
      ),
    );
  }
}

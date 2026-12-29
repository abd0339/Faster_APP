import 'dart:math';

import 'package:flutter/material.dart';

import '../../core/constants/app_colors.dart';
import '../../core/constants/app_motion.dart';

/// A glowing ring around a picture that fills up with the rating: closed
/// means 5 of 5.
class RatingRing extends StatelessWidget {
  /// 0 to 5.
  final double rating;
  final double size;
  final Widget child;

  const RatingRing({
    super.key,
    required this.rating,
    required this.child,
    this.size = 116,
  });

  @override
  Widget build(BuildContext context) => TweenAnimationBuilder<double>(
        tween: Tween(begin: 0, end: (rating / 5).clamp(0, 1)),
        duration: AppMotion.reduceMotion(context)
            ? Duration.zero
            : const Duration(milliseconds: 600),
        curve: Curves.easeOutCubic,
        builder: (_, filled, child) => CustomPaint(
          painter: _RingPainter(filled),
          child: SizedBox.square(
              dimension: size, child: Center(child: child)),
        ),
        child: child,
      );
}

class _RingPainter extends CustomPainter {
  final double filled;

  const _RingPainter(this.filled);

  @override
  void paint(Canvas canvas, Size size) {
    const width = 5.0;
    final circle = (Offset.zero & size).deflate(width);
    final line = Paint()
      ..style = PaintingStyle.stroke
      ..strokeWidth = width
      ..strokeCap = StrokeCap.round;
    canvas.drawArc(circle, 0, 2 * pi, false,
        Paint.from(line)..color = AppColors.glassBorder);
    if (filled <= 0) return;

    line.shader = const SweepGradient(
      colors: [AppColors.primary, AppColors.accent, AppColors.primary],
      transform: GradientRotation(-pi / 2),
    ).createShader(circle);
    for (final paint in [
      Paint.from(line)
        ..maskFilter = const MaskFilter.blur(BlurStyle.normal, 8),
      line,
    ]) {
      canvas.drawArc(circle, -pi / 2, 2 * pi * filled, false, paint);
    }
  }

  @override
  bool shouldRepaint(_RingPainter old) => old.filled != filled;
}

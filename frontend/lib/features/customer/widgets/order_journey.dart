import 'package:flutter/material.dart';

import '../../../core/constants/app_colors.dart';
import '../../../core/constants/app_motion.dart';

/// The way of an order as a glowing road: from the store to the door, with
/// the vehicle on it. [progress] goes from 0 to 1.
class OrderJourney extends StatefulWidget {
  final double progress;
  final IconData startIcon;
  final IconData endIcon;

  /// Null while nobody has taken the order.
  final IconData? vehicleIcon;

  /// Whether something still happens. Then the place of now pulses.
  final bool isActive;

  const OrderJourney({
    super.key,
    required this.progress,
    required this.startIcon,
    required this.endIcon,
    required this.vehicleIcon,
    required this.isActive,
  });

  @override
  State<OrderJourney> createState() => _OrderJourneyState();
}

class _OrderJourneyState extends State<OrderJourney>
    with SingleTickerProviderStateMixin {
  late final AnimationController _pulse = AnimationController(
      vsync: this, duration: const Duration(milliseconds: 1800));

  void _setPulse() {
    final moves = widget.isActive && !AppMotion.reduceMotion(context);
    if (moves == _pulse.isAnimating) return;
    moves ? _pulse.repeat() : _pulse.reset();
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    _setPulse();
  }

  @override
  void didUpdateWidget(OrderJourney old) {
    super.didUpdateWidget(old);
    _setPulse();
  }

  @override
  void dispose() {
    _pulse.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => ExcludeSemantics(
        child: RepaintBoundary(
          child: TweenAnimationBuilder<double>(
            tween: Tween(end: widget.progress.clamp(0, 1)),
            duration: AppMotion.reduceMotion(context)
                ? Duration.zero
                : const Duration(milliseconds: 900),
            curve: Curves.easeInOutCubic,
            builder: (_, progress, __) => AnimatedBuilder(
              animation: _pulse,
              builder: (_, __) => CustomPaint(
                size: const Size(double.infinity, 112),
                painter: _RoadPainter(
                  progress: progress,
                  pulse: _pulse.value,
                  startIcon: widget.startIcon,
                  endIcon: widget.endIcon,
                  vehicleIcon: widget.vehicleIcon,
                ),
              ),
            ),
          ),
        ),
      );
}

class _RoadPainter extends CustomPainter {
  final double progress;
  final double pulse;
  final IconData startIcon;
  final IconData endIcon;
  final IconData? vehicleIcon;

  const _RoadPainter({
    required this.progress,
    required this.pulse,
    required this.startIcon,
    required this.endIcon,
    required this.vehicleIcon,
  });

  static const _end = 20.0; // radius of the two places
  static const _vehicle = 17.0;

  @override
  void paint(Canvas canvas, Size size) {
    final w = size.width, h = size.height;
    final from = Offset(_end + 2, h * 0.70);
    final to = Offset(w - _end - 2, h * 0.32);
    final road = Path()
      ..moveTo(from.dx, from.dy)
      ..cubicTo(w * 0.30, h * 1.02, w * 0.36, h * 0.12, w * 0.55, h * 0.42)
      ..cubicTo(w * 0.70, h * 0.66, w * 0.78, h * 0.42, to.dx, to.dy);
    final way = road.computeMetrics().first;

    final line = Paint()
      ..style = PaintingStyle.stroke
      ..strokeCap = StrokeCap.round;
    // What is still to come, in short pieces.
    for (var at = way.length * progress; at < way.length; at += 12) {
      canvas.drawPath(
          way.extractPath(at, at + 5),
          Paint.from(line)
            ..color = AppColors.glassBorder
            ..strokeWidth = 3);
    }
    if (progress > 0) {
      final done = way.extractPath(0, way.length * progress);
      final neon = const LinearGradient(
        colors: [AppColors.primary, AppColors.accent],
      ).createShader(Offset.zero & size);
      canvas
        ..drawPath(
            done,
            Paint.from(line)
              ..shader = neon
              ..strokeWidth = 9
              ..maskFilter = const MaskFilter.blur(BlurStyle.normal, 9))
        ..drawPath(
            done,
            Paint.from(line)
              ..shader = neon
              ..strokeWidth = 4);
    }

    _place(canvas, from, startIcon, AppColors.primary, lit: true);
    _place(canvas, to, endIcon, AppColors.accent, lit: progress >= 1);

    final here = way.getTangentForOffset(way.length * progress)?.position;
    if (here == null || progress >= 1) return;
    if (pulse > 0) {
      canvas.drawCircle(
          here,
          _vehicle + 18 * pulse,
          Paint()
            ..color = AppColors.accent.withValues(alpha: 0.28 * (1 - pulse)));
    }
    final vehicle = vehicleIcon;
    if (vehicle == null) return;
    canvas
      ..drawCircle(
          here,
          _vehicle + 2,
          Paint()
            ..color = AppColors.accent.withValues(alpha: 0.5)
            ..maskFilter = const MaskFilter.blur(BlurStyle.normal, 8))
      ..drawCircle(here, _vehicle, Paint()..color = AppColors.accent);
    _icon(canvas, here, vehicle, AppColors.background, 20);
  }

  void _place(Canvas canvas, Offset at, IconData icon, Color color,
      {required bool lit}) {
    canvas
      ..drawCircle(at, _end, Paint()..color = AppColors.surface)
      ..drawCircle(
          at,
          _end,
          Paint()
            ..style = PaintingStyle.stroke
            ..strokeWidth = 2
            ..color = lit ? color : AppColors.glassBorder);
    _icon(canvas, at, icon, lit ? color : AppColors.textHint, 20);
  }

  void _icon(Canvas canvas, Offset at, IconData icon, Color color, double size) {
    final text = TextPainter(
      text: TextSpan(
        text: String.fromCharCode(icon.codePoint),
        style: TextStyle(
          fontFamily: icon.fontFamily,
          package: icon.fontPackage,
          fontSize: size,
          color: color,
        ),
      ),
      textDirection: TextDirection.ltr,
    )..layout();
    text.paint(canvas, at - Offset(text.width / 2, text.height / 2));
    text.dispose();
  }

  @override
  bool shouldRepaint(_RoadPainter old) =>
      old.progress != progress ||
      old.pulse != pulse ||
      old.vehicleIcon != vehicleIcon ||
      old.startIcon != startIcon ||
      old.endIcon != endIcon;
}

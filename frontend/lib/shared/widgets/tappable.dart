import 'package:flutter/material.dart';
import '../../core/constants/app_colors.dart';

/// Makes [child] something to press: by touch, mouse, keyboard (Tab, then
/// Enter or Space) and screen reader. The keyboard's place is shown by a
/// frame.
class Tappable extends StatefulWidget {
  final VoidCallback? onTap;
  final VoidCallback? onLongPress;

  /// What a screen reader says. Needed when [child] has no text that tells it.
  final String? label;

  /// Whether this is the chosen one of several.
  final bool? selected;

  /// The state of an on/off switch.
  final bool? toggled;

  /// Corners of the keyboard's frame.
  final double radius;

  final Widget child;

  const Tappable({
    super.key,
    required this.onTap,
    required this.child,
    this.onLongPress,
    this.label,
    this.selected,
    this.toggled,
    this.radius = 12,
  });

  @override
  State<Tappable> createState() => _TappableState();
}

class _TappableState extends State<Tappable> {
  bool _focused = false;

  Object? _press(Intent _) {
    widget.onTap?.call();
    return null;
  }

  @override
  Widget build(BuildContext context) {
    final enabled = widget.onTap != null;
    return Semantics(
      container: true,
      button: widget.toggled == null,
      enabled: enabled,
      label: widget.label,
      selected: widget.selected,
      toggled: widget.toggled,
      child: FocusableActionDetector(
        enabled: enabled,
        mouseCursor:
            enabled ? SystemMouseCursors.click : SystemMouseCursors.basic,
        onShowFocusHighlight: (focused) => setState(() => _focused = focused),
        actions: {
          ActivateIntent: CallbackAction<ActivateIntent>(onInvoke: _press),
          ButtonActivateIntent:
              CallbackAction<ButtonActivateIntent>(onInvoke: _press),
        },
        child: GestureDetector(
          onTap: widget.onTap,
          onLongPress: widget.onLongPress,
          child: DecoratedBox(
            position: DecorationPosition.foreground,
            decoration: _focused
                ? BoxDecoration(
                    border: Border.all(color: AppColors.textPrimary, width: 2),
                    borderRadius: BorderRadius.circular(widget.radius),
                  )
                : const BoxDecoration(),
            child: ExcludeSemantics(
              excluding: widget.label != null,
              child: widget.child,
            ),
          ),
        ),
      ),
    );
  }
}

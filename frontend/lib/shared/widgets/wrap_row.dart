import 'package:flutter/material.dart';

/// Things at the two ends of one line, such as a title and its button. They go
/// below each other when the line is too short: small phone, large text.
class WrapRow extends StatelessWidget {
  final List<Widget> children;

  const WrapRow({super.key, required this.children});

  @override
  Widget build(BuildContext context) => SizedBox(
        width: double.infinity,
        child: Wrap(
          alignment: WrapAlignment.spaceBetween,
          crossAxisAlignment: WrapCrossAlignment.center,
          spacing: 8,
          runSpacing: 8,
          children: children,
        ),
      );
}

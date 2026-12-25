import 'package:flutter/material.dart';

import 'app_button.dart';

/// Saves the form in a bottom sheet: shows progress, and closes the sheet
/// only when [onSave] returns true, so a refused form keeps what was typed.
class SaveButton extends StatefulWidget {
  final String label;
  final IconData icon;
  final Future<bool> Function() onSave;

  const SaveButton({
    super.key,
    required this.label,
    required this.icon,
    required this.onSave,
  });

  @override
  State<SaveButton> createState() => _SaveButtonState();
}

class _SaveButtonState extends State<SaveButton> {
  bool _isSaving = false;

  Future<void> _save() async {
    setState(() => _isSaving = true);
    final saved = await widget.onSave();
    if (!mounted) return;
    setState(() => _isSaving = false);
    // Not if the user already closed the sheet: that would close the screen.
    if (saved && (ModalRoute.of(context)?.isCurrent ?? false)) {
      Navigator.pop(context);
    }
  }

  @override
  Widget build(BuildContext context) => AppButton(
        label: widget.label,
        icon: widget.icon,
        isLoading: _isSaving,
        onPressed: _save,
      );
}

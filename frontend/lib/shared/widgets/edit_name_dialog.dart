import 'package:flutter/material.dart';

import '../../core/constants/app_colors.dart';
import '../../core/constants/app_spacing.dart';
import '../../core/constants/app_text_styles.dart';
import '../../core/services/api_service.dart';
import 'app_input.dart';

/// Same limits as the server (NameService).
const int kNameMinLength = 3;
const int kNameMaxLength = 50;

/// Trims and joins repeated spaces; null when the name can't be used.
String? cleanName(String raw) {
  final name = raw.trim().replaceAll(RegExp(r'\s+'), ' ');
  final length = name.runes.length;
  if (length < kNameMinLength || length > kNameMaxLength) return null;
  return name;
}

/// Asks for a new name and saves it with [save]. Returns the saved name,
/// or null when cancelled. [save] throws on failure; the error is shown in
/// the dialog.
Future<String?> showEditNameDialog(
  BuildContext context, {
  required String title,
  required String currentName,
  required Future<String> Function(String name) save,
}) {
  return showDialog<String>(
    context: context,
    builder: (_) => _EditNameDialog(title: title, currentName: currentName, save: save),
  );
}

class _EditNameDialog extends StatefulWidget {
  final String title;
  final String currentName;
  final Future<String> Function(String name) save;

  const _EditNameDialog({required this.title, required this.currentName, required this.save});

  @override
  State<_EditNameDialog> createState() => _EditNameDialogState();
}

class _EditNameDialogState extends State<_EditNameDialog> {
  late final TextEditingController _ctrl = TextEditingController(text: widget.currentName);
  bool _isBusy = false;
  String? _error;

  @override
  void dispose() {
    _ctrl.dispose();
    super.dispose();
  }

  Future<void> _save() async {
    final name = cleanName(_ctrl.text);
    if (name == null) {
      setState(() => _error =
          'Name must be between $kNameMinLength and $kNameMaxLength characters');
      return;
    }
    if (name == widget.currentName) {
      Navigator.pop(context);
      return;
    }
    setState(() {
      _isBusy = true;
      _error = null;
    });
    try {
      final saved = await widget.save(name);
      if (mounted) Navigator.pop(context, saved);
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
      title: Text(widget.title, style: AppTextStyles.headlineSmall),
      content: SingleChildScrollView(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            AppInput(
              controller: _ctrl,
              hint: 'Name',
              prefixIcon: Icons.badge_outlined,
              maxLength: kNameMaxLength,
            ),
            if (_error != null) ...[
              const SizedBox(height: AppSpacing.sm),
              Text(_error!,
                  style: AppTextStyles.bodyMedium.copyWith(color: AppColors.error)),
            ],
          ],
        ),
      ),
      actions: [
        TextButton(
          onPressed: _isBusy ? null : () => Navigator.pop(context),
          child: Text('Cancel',
              style: AppTextStyles.bodyMedium.copyWith(color: AppColors.textHint)),
        ),
        TextButton(
          onPressed: _isBusy ? null : _save,
          child: Text(_isBusy ? 'Saving…' : 'Save',
              style: AppTextStyles.bodyMedium.copyWith(color: AppColors.primary)),
        ),
      ],
    );
  }
}

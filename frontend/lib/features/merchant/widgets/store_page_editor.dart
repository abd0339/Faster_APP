import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:image_picker/image_picker.dart';

import '../../../core/constants/api_constants.dart';
import '../../../core/constants/app_colors.dart';
import '../../../core/constants/app_spacing.dart';
import '../../../core/constants/app_text_styles.dart';
import '../../../core/services/api_service.dart';
import '../../../shared/widgets/app_input.dart';
import '../../../shared/widgets/app_picture.dart';
import '../../../shared/widgets/app_toast.dart';
import '../../../shared/widgets/glass_card.dart';
import '../../../shared/widgets/image_source_sheet.dart';

/// The cover picture and the short text customers see on the store's page.
class StorePageEditor extends StatefulWidget {
  const StorePageEditor({super.key});

  @override
  State<StorePageEditor> createState() => _StorePageEditorState();
}

class _StorePageEditorState extends State<StorePageEditor> {
  final _textCtrl = TextEditingController();
  String? _coverUrl;
  bool _loaded = false;
  bool _isBusy = false;

  @override
  void initState() {
    super.initState();
    _load();
  }

  @override
  void dispose() {
    _textCtrl.dispose();
    super.dispose();
  }

  Future<void> _load() async {
    try {
      final res = await ApiService.instance.get(ApiConstants.storePage);
      if (!mounted) return;
      _textCtrl.text = (res.data as Map)['description'] as String? ?? '';
      setState(() {
        _coverUrl = (res.data as Map)['coverUrl'] as String?;
        _loaded = true;
      });
    } catch (_) {
      // Not shown then: saving would erase a text that was not loaded.
    }
  }

  Future<void> _run(Future<void> Function() action, String done) async {
    setState(() => _isBusy = true);
    try {
      await action();
      if (mounted) AppToast.success(context, done);
    } catch (e) {
      if (mounted) AppToast.error(context, ApiService.getErrorMessage(e));
    } finally {
      if (mounted) setState(() => _isBusy = false);
    }
  }

  Future<void> _chooseCover() async {
    final source = await showImageSourceSheet(context);
    if (source == null) return;
    final XFile? picked;
    try {
      picked = await ImagePicker().pickImage(
          source: source, maxWidth: 1600, maxHeight: 1200, imageQuality: 85);
    } on PlatformException catch (e) {
      if (mounted) AppToast.error(context, pictureErrorMessage(e));
      return;
    }
    if (picked == null || !mounted) return;
    final image = picked;
    await _run(() async {
      final res = await ApiService.instance.uploadImageBytes(
          ApiConstants.storeCover,
          await image.readAsBytes(),
          image.name,
          'image');
      _coverUrl = (res.data as Map)['coverUrl'] as String?;
    }, 'Cover picture saved');
  }

  Future<void> _removeCover() => _run(() async {
        await ApiService.instance.delete(ApiConstants.storeCover);
        _coverUrl = null;
      }, 'Cover picture removed');

  Future<void> _saveText() => _run(
      () => ApiService.instance.put(ApiConstants.storePage,
          data: {'description': _textCtrl.text.trim()}),
      'Text saved');

  @override
  Widget build(BuildContext context) {
    if (!_loaded) return const SizedBox.shrink();
    final hasCover = _coverUrl != null;
    return Padding(
      padding: const EdgeInsets.only(top: AppSpacing.lg),
      child: GlassCard(
        child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          Text('Your store page', style: AppTextStyles.headlineSmall),
          const SizedBox(height: AppSpacing.md),
          ClipRRect(
            borderRadius: BorderRadius.circular(12),
            child: SizedBox(
              height: 140,
              child: AppPicture(url: _coverUrl, icon: Icons.image_outlined),
            ),
          ),
          Wrap(children: [
            TextButton.icon(
              onPressed: _isBusy ? null : _chooseCover,
              icon: const Icon(Icons.photo_camera_outlined, size: 18),
              label:
                  Text(hasCover ? 'Change cover picture' : 'Add cover picture'),
            ),
            if (hasCover)
              TextButton(
                onPressed: _isBusy ? null : _removeCover,
                child: Text('Remove',
                    style: AppTextStyles.bodyMedium
                        .copyWith(color: AppColors.textHint)),
              ),
          ]),
          const SizedBox(height: AppSpacing.sm),
          AppInput(
            controller: _textCtrl,
            label: 'About your store',
            hint: 'e.g. Fresh Lebanese bread, baked every morning',
            maxLines: 3,
            maxLength: 300,
          ),
          Align(
            alignment: Alignment.centerRight,
            child: TextButton(
              onPressed: _isBusy ? null : _saveText,
              child: const Text('Save text'),
            ),
          ),
        ]),
      ),
    );
  }
}

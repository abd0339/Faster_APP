import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:image_picker/image_picker.dart';

import '../../../core/constants/api_constants.dart';
import '../../../core/constants/app_colors.dart';
import '../../../core/constants/app_spacing.dart';
import '../../../core/constants/app_text_styles.dart';
import '../../../core/services/api_service.dart';
import '../../../shared/widgets/app_toast.dart';
import '../../../shared/widgets/image_source_sheet.dart';
import '../../../shared/widgets/profile_avatar.dart';

/// Lets a store or a driver set, change or remove their profile picture.
class ProfilePhotoEditor extends StatefulWidget {
  final bool isStore;

  const ProfilePhotoEditor({super.key, required this.isStore});

  @override
  State<ProfilePhotoEditor> createState() => _ProfilePhotoEditorState();
}

class _ProfilePhotoEditorState extends State<ProfilePhotoEditor> {
  String? _photoUrl;
  bool _isBusy = false;

  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    try {
      final res = await ApiService.instance.get(ApiConstants.currentUser);
      if (mounted) {
        setState(() => _photoUrl = (res.data as Map)['photoUrl'] as String?);
      }
    } catch (_) {
      // The placeholder stays; choosing a picture still works.
    }
  }

  Future<void> _choose() async {
    final source = await showImageSourceSheet(context);
    if (source == null) return;
    final XFile? picked;
    try {
      picked = await ImagePicker().pickImage(
          source: source, maxWidth: 800, maxHeight: 800, imageQuality: 85);
    } on PlatformException catch (e) {
      if (!mounted) return;
      AppToast.error(
          context,
          e.code.endsWith('access_denied')
              ? 'Allow camera and photo access for Faster in your phone '
                  'settings, then try again.'
              : 'Could not open the picture. Please try another one.');
      return;
    }
    if (picked == null || !mounted) return;
    final image = picked;
    await _run(() async {
      final res = await ApiService.instance.uploadImageBytes(
          ApiConstants.myPhoto, await image.readAsBytes(), image.name, 'image');
      _photoUrl = (res.data as Map)['photoUrl'] as String?;
    }, 'Picture updated');
  }

  Future<void> _remove() => _run(() async {
        await ApiService.instance.delete(ApiConstants.myPhoto);
        _photoUrl = null;
      }, 'Picture removed');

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

  @override
  Widget build(BuildContext context) {
    return Column(children: [
      ProfileAvatar(
        photoUrl: _photoUrl,
        icon: widget.isStore ? Icons.store_rounded : Icons.person_rounded,
        size: 96,
      ),
      const SizedBox(height: AppSpacing.sm),
      Row(mainAxisAlignment: MainAxisAlignment.center, children: [
        TextButton.icon(
          onPressed: _isBusy ? null : _choose,
          icon: const Icon(Icons.photo_camera_outlined, size: 18),
          label: Text(_isBusy
              ? 'Saving…'
              : _photoUrl == null
                  ? 'Add picture'
                  : 'Change picture'),
        ),
        if (_photoUrl != null)
          TextButton(
            onPressed: _isBusy ? null : _remove,
            child: Text('Remove',
                style:
                    AppTextStyles.bodyMedium.copyWith(color: AppColors.textHint)),
          ),
      ]),
      Text('Customers can see this picture.', style: AppTextStyles.caption),
    ]);
  }
}

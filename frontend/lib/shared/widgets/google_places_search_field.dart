import 'dart:async';
import 'package:flutter/material.dart';
import '../../core/constants/api_constants.dart';
import '../../core/services/api_service.dart';
import 'package:latlong2/latlong.dart';
import '../../core/constants/app_colors.dart';
import '../../core/constants/app_text_styles.dart';
import 'map_picker_screen.dart';
import 'tappable.dart';

/// Shown when an address was only typed: a driver needs the exact place.
String choosePlaceMessage(String what) =>
    'Choose the $what from the list or on the map';

/// PlaceResult — returned after user picks an address
class PlaceResult {
  final String address;
  final double? lat;
  final double? lng;
  final String? placeId;

  const PlaceResult({
    required this.address,
    this.lat,
    this.lng,
    this.placeId,
  });
}

/// SmartAddressField (exported as GooglePlacesSearchField)
/// ─────────────────────────────────────────────────────────
/// Hybrid strategy:
///   TYPE → Google Places autocomplete (if key configured)
///   MAP  → OSM full-screen map picker (always free, always shown)
///
/// The map button is ALWAYS visible.
/// Even without a Google key, user can pick on map.
/// ─────────────────────────────────────────────────────────
///
/// The form keeps the point: it takes lat/lng from [onPlaceSelected] and hands
/// them back as [initialLat]/[initialLng]. When the text no longer names the
/// chosen place, [onPlaceSelected] is called without a point.
class GooglePlacesSearchField extends StatefulWidget {
  final String hint;
  final String label;
  final IconData prefixIcon;
  final ValueChanged<PlaceResult> onPlaceSelected;
  final TextEditingController? controller;
  final int maxLines;
  final double? initialLat;
  final double? initialLng;

  const GooglePlacesSearchField({
    super.key,
    required this.hint,
    required this.label,
    required this.onPlaceSelected,
    this.prefixIcon = Icons.location_on_outlined,
    this.controller,
    this.maxLines = 1,
    this.initialLat,
    this.initialLng,
  });

  @override
  State<GooglePlacesSearchField> createState() =>
      _GooglePlacesSearchFieldState();
}

class _GooglePlacesSearchFieldState extends State<GooglePlacesSearchField> {
  late TextEditingController _ctrl;
  Timer? _debounce;
  List<Map<String, dynamic>> _predictions = [];
  bool _isSearching = false;
  bool _showDropdown = false;
  final _focus = FocusNode();
  // The address the current point belongs to.
  String _placeText = '';
  // Lets a slow answer for an earlier choice be ignored.
  int _choiceId = 0;

  bool get _hasPoint => widget.initialLat != null && widget.initialLng != null;
  // H5 FIX: this widget used to call Google directly with an API
  // key passed in from the Flutter bundle. Anything in a web bundle
  // is public — the key was readable in DevTools and usable to run
  // up charges on our Google billing account.
  //
  // It now calls OUR backend, which holds the key server-side and
  // forwards the request. The key is no longer in the app at all.
  // Requests go through ApiService so they carry the user's JWT,
  // which also stops anonymous scrapers burning our quota.
  //
  // The response shape is unchanged (the proxy passes Google's JSON
  // straight through), so the parsing below still works as-is.

  @override
  void initState() {
    super.initState();
    _ctrl = widget.controller ?? TextEditingController();
    // The form may have set the point and the text itself, from the GPS.
    _focus.addListener(() {
      if (_focus.hasFocus && _hasPoint) _placeText = _ctrl.text;
    });
  }

  @override
  void dispose() {
    _debounce?.cancel();
    _focus.dispose();
    if (widget.controller == null) _ctrl.dispose();
    super.dispose();
  }

  // Adding a floor or a name keeps the place; another address does not.
  void _forgetPlaceUnlessIn(String value) {
    if (_placeText.trim().isNotEmpty && value.contains(_placeText)) return;
    _choiceId++;
    if (_hasPoint) widget.onPlaceSelected(PlaceResult(address: value));
  }

  void _onChanged(String value) {
    _forgetPlaceUnlessIn(value);
    setState(() {});
    _debounce?.cancel();
    if (value.length < 3) {
      setState(() {
        _predictions = [];
        _showDropdown = false;
      });
      return;
    }
    _debounce = Timer(const Duration(milliseconds: 400), () {
      _searchPlaces(value);
    });
  }

  Future<void> _searchPlaces(String query) async {
    if (!mounted) return;
    setState(() => _isSearching = true);
    try {
      final r = await ApiService.instance.get(
        '${ApiConstants.placesAutocomplete}?input=${Uri.encodeComponent(query)}',
      );
      // The text may have changed, or a place was chosen meanwhile.
      if (!mounted || query != _ctrl.text) return;
      final preds =
          (r.data['predictions'] as List?)?.cast<Map<String, dynamic>>() ?? [];
      setState(() {
        _predictions = preds;
        _showDropdown = preds.isNotEmpty;
      });
    } catch (_) {
      if (mounted)
        setState(() {
          _predictions = [];
          _showDropdown = false;
        });
    } finally {
      if (mounted) setState(() => _isSearching = false);
    }
  }

  Future<PlaceResult> _getPlaceDetails(String placeId, String desc) async {
    try {
      final r = await ApiService.instance.get(
        '${ApiConstants.placesDetails}?placeId=${Uri.encodeComponent(placeId)}',
      );
      final result = r.data['result'] as Map<String, dynamic>?;
      final loc = result?['geometry']?['location'];
      return PlaceResult(
        address: desc,
        lat: (loc?['lat'] as num?)?.toDouble(),
        lng: (loc?['lng'] as num?)?.toDouble(),
        placeId: placeId,
      );
    } catch (_) {
      return PlaceResult(address: desc, placeId: placeId);
    }
  }

  Future<void> _selectPrediction(Map<String, dynamic> pred) async {
    final desc = pred['description'] as String? ?? '';
    final placeId = pred['place_id'] as String? ?? '';
    final choice = ++_choiceId;
    _debounce?.cancel();
    _ctrl.text = desc;
    _placeText = desc;
    setState(() {
      _predictions = [];
      _showDropdown = false;
    });
    // The old point must not be sent with the new address meanwhile.
    widget.onPlaceSelected(PlaceResult(address: desc, placeId: placeId));
    final result = await _getPlaceDetails(placeId, desc);
    if (!mounted || choice != _choiceId) return;
    widget.onPlaceSelected(result);
  }

  // ─── Open OSM full-screen map picker ─────────────────
  Future<void> _openMapPicker() async {
    FocusScope.of(context).unfocus();

    final LatLng? initialLoc =
        (widget.initialLat != null && widget.initialLng != null)
            ? LatLng(widget.initialLat!, widget.initialLng!)
            : null;

    final result = await Navigator.push<MapPickResult>(
      context,
      MaterialPageRoute(
        builder: (_) => MapPickerScreen(
          title: widget.label,
          confirmLabel: 'Confirm ${widget.label}',
          initialLocation: initialLoc,
        ),
        fullscreenDialog: true,
      ),
    );

    if (result != null && mounted) {
      _choiceId++;
      _ctrl.text = result.address;
      _placeText = result.address;
      setState(() {
        _showDropdown = false;
        _predictions = [];
      });
      widget.onPlaceSelected(PlaceResult(
        address: result.address,
        lat: result.lat,
        lng: result.lng,
      ));
    }
  }

  @override
  Widget build(BuildContext context) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        // ─── Input + Map button row ───────────────────
        Row(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            // Text input
            Expanded(
              child: Container(
                decoration: BoxDecoration(
                  color: AppColors.glassWhite,
                  borderRadius: BorderRadius.circular(14),
                  border: Border.all(
                    color: _showDropdown
                        ? AppColors.primary
                        : AppColors.glassBorder,
                  ),
                ),
                child: TextField(
                  controller: _ctrl,
                  focusNode: _focus,
                  onChanged: _onChanged,
                  maxLines: widget.maxLines,
                  style: AppTextStyles.bodyMedium
                      .copyWith(color: AppColors.textPrimary),
                  decoration: InputDecoration(
                    hintText: widget.hint,
                    hintStyle: AppTextStyles.bodyMedium,
                    labelText: widget.label,
                    labelStyle: AppTextStyles.caption
                        .copyWith(color: AppColors.textHint),
                    prefixIcon: Icon(widget.prefixIcon,
                        color: AppColors.textHint, size: 18),
                    suffixIcon: _isSearching
                        ? const Padding(
                            padding: EdgeInsets.all(12),
                            child: SizedBox(
                                width: 16,
                                height: 16,
                                child: CircularProgressIndicator(
                                    color: AppColors.primary, strokeWidth: 2)))
                        : _ctrl.text.isNotEmpty
                            ? Tappable(
                                label: 'Clear',
                                onTap: () {
                                  _ctrl.clear();
                                  _debounce?.cancel();
                                  _forgetPlaceUnlessIn('');
                                  setState(() {
                                    _predictions = [];
                                    _showDropdown = false;
                                  });
                                },
                                child: const Icon(Icons.clear_rounded,
                                    color: AppColors.textHint, size: 18))
                            : null,
                    border: InputBorder.none,
                    contentPadding: const EdgeInsets.symmetric(
                        horizontal: 16, vertical: 14),
                  ),
                ),
              ),
            ),

            const SizedBox(width: 8),

            // ─── MAP BUTTON — always visible ─────────
            // This is the core of the hybrid strategy.
            // Tapping opens OSM full-screen map (free).
            // User drags, drops pin, confirms — address fills in.
            Tooltip(
              message: 'Pick on Map',
              child: Tappable(
                label: 'Choose on the map',
                onTap: _openMapPicker,
                child: Container(
                  width: 52,
                  height: 52,
                  decoration: BoxDecoration(
                    color: AppColors.primary,
                    borderRadius: BorderRadius.circular(14),
                    boxShadow: [
                      BoxShadow(
                        color: AppColors.primary.withValues(alpha: 0.35),
                        blurRadius: 8,
                        offset: const Offset(0, 3),
                      ),
                    ],
                  ),
                  child: const Icon(Icons.map_rounded,
                      color: Colors.white, size: 22),
                ),
              ),
            ),
          ],
        ),

        // ─── Autocomplete dropdown (only if Google key) ──
        if (_showDropdown && _predictions.isNotEmpty)
          Container(
            margin: const EdgeInsets.only(top: 4),
            decoration: BoxDecoration(
              color: AppColors.surface,
              borderRadius: BorderRadius.circular(12),
              border: Border.all(color: AppColors.glassBorder),
              boxShadow: [
                BoxShadow(
                    color: Colors.black.withValues(alpha: 0.3),
                    blurRadius: 12,
                    offset: const Offset(0, 4)),
              ],
            ),
            child: Column(
              children: _predictions.map((pred) {
                final main =
                    pred['structured_formatting']?['main_text'] as String? ??
                        pred['description'] as String? ??
                        '';
                final secondary = pred['structured_formatting']
                        ?['secondary_text'] as String? ??
                    '';
                return InkWell(
                  onTap: () => _selectPrediction(pred),
                  borderRadius: BorderRadius.circular(12),
                  child: Padding(
                    padding: const EdgeInsets.symmetric(
                        horizontal: 16, vertical: 12),
                    child: Row(children: [
                      Container(
                        width: 32,
                        height: 32,
                        decoration: BoxDecoration(
                          color: AppColors.primary.withValues(alpha: 0.1),
                          borderRadius: BorderRadius.circular(8),
                        ),
                        child: const Icon(Icons.location_on_outlined,
                            color: AppColors.primary, size: 16),
                      ),
                      const SizedBox(width: 12),
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(main,
                                style: AppTextStyles.labelLarge,
                                maxLines: 1,
                                overflow: TextOverflow.ellipsis),
                            if (secondary.isNotEmpty)
                              Text(secondary,
                                  style: AppTextStyles.caption,
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis),
                          ],
                        ),
                      ),
                      const Icon(Icons.north_west_rounded,
                          color: AppColors.textHint, size: 14),
                    ]),
                  ),
                );
              }).toList(),
            ),
          ),

        // ─── Helper hint ──────────────────────────────
        Padding(
          padding: const EdgeInsets.only(top: 5),
          child: Row(children: [
            const Icon(Icons.info_outline_rounded,
                size: 12, color: AppColors.textHint),
            const SizedBox(width: 4),
            Expanded(
              child: Text(
                'Type to search, or tap the map button to pick a spot',
                style:
                    AppTextStyles.caption.copyWith(color: AppColors.textHint),
              ),
            ),
          ]),
        ),
      ],
    );
  }
}

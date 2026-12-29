import 'dart:convert';
import 'dart:math' show max;
import 'package:dio/dio.dart' as dio;
import 'package:flutter/foundation.dart' show kIsWeb;
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:shared_preferences/shared_preferences.dart';
import '../../../core/constants/app_colors.dart';
import '../../../core/constants/app_spacing.dart';
import '../../../core/constants/app_text_styles.dart';
import '../../../core/constants/api_constants.dart';
import '../../../core/services/api_service.dart';
import '../../../core/services/order_sender.dart';
import '../../../core/services/location_service.dart';
import '../../../shared/widgets/glass_card.dart';
import '../../../shared/widgets/price.dart';
import '../../../core/utils/money.dart';
import '../../../core/utils/vehicle.dart';
import '../../../shared/widgets/app_button.dart';
import '../../../shared/widgets/app_input.dart';
import '../../../shared/widgets/google_places_search_field.dart';
import '../../../shared/widgets/app_toast.dart';
import '../../../shared/widgets/wrap_row.dart';
import '../../../shared/widgets/tappable.dart';
import 'customer_order_tracking_screen.dart';

// ─── Saved destination model ──────────────────────────
class SavedDestination {
  final String id;
  final String name;
  final String address;
  final String icon;
  double? lat;
  double? lng;

  SavedDestination({
    required this.id,
    required this.name,
    required this.address,
    required this.icon,
    this.lat,
    this.lng,
  });

  Map<String, dynamic> toJson() => {
        'id': id,
        'name': name,
        'address': address,
        'icon': icon,
        'lat': lat,
        'lng': lng,
      };

  factory SavedDestination.fromJson(Map<String, dynamic> j) => SavedDestination(
        id: j['id'] as String,
        name: j['name'] as String,
        address: j['address'] as String,
        icon: j['icon'] as String,
        lat: (j['lat'] as num?)?.toDouble(),
        lng: (j['lng'] as num?)?.toDouble(),
      );
}

class CustomerRideScreen extends StatefulWidget {
  const CustomerRideScreen({super.key});
  @override
  State<CustomerRideScreen> createState() => _CustomerRideScreenState();
}

class _CustomerRideScreenState extends State<CustomerRideScreen> {
  final _pickupCtrl = TextEditingController();
  final _dropoffCtrl = TextEditingController();
  final _notesCtrl = TextEditingController();
  bool _isLocating = false;

  double? _pickupLat, _pickupLng, _dropoffLat, _dropoffLng;
  bool _isRequesting = false;
  String _selectedVehicle = 'MOTO';
  List<SavedDestination> _saved = [];

  static const _vehicles = [
    {'value': 'MOTO', 'label': 'Moto'},
    {'value': 'CAR', 'label': 'Car'},
    {'value': 'TOKTOK', 'label': 'Toktok'},
  ];

  // Server-computed fare per vehicle for the current trip. Empty while a
  // quote is loading or has failed, so an outdated price is never shown.
  Map<String, double> _fares = {};
  bool _isQuoting = false;
  // Why the server gives no fare for this trip, e.g. it is too long.
  String? _fareProblem;
  // Lets a slow response for a previous trip be ignored.
  int _quoteRequestId = 0;

  double? get _fare => _fares[_selectedVehicle];

  bool get _hasTrip => _pickupLat != null && _dropoffLat != null;

  String _fareText(String vehicle) {
    final fare = _fares[vehicle];
    if (fare == null) return '—';
    // Until both places are known the server names the lowest fare.
    return '${_hasTrip ? '' : 'from '}${money(fare)}';
  }

  Future<void> _fetchFares() async {
    if (!mounted) return;
    final requestId = ++_quoteRequestId;
    setState(() {
      _fares = {};
      _isQuoting = true;
    });
    var fares = <String, double>{};
    String? problem;
    try {
      final res = await ApiService.instance.post(ApiConstants.quoteRide, data: {
        'pickupLat': _pickupLat,
        'pickupLng': _pickupLng,
        'deliveryLat': _dropoffLat,
        'deliveryLng': _dropoffLng,
      });
      fares = (res.data['fares'] as Map).map((vehicle, fare) =>
          MapEntry(vehicle as String, (fare as num).toDouble()));
    } catch (e) {
      // Left empty: requesting a ride asks for the quote again.
      problem = ApiService.refusal(e);
    }
    if (!mounted || requestId != _quoteRequestId) return;
    setState(() {
      _fares = fares;
      _fareProblem = problem;
      _isQuoting = false;
    });
  }

  @override
  void initState() {
    super.initState();
    _loadSaved();
    _fetchFares();
    if (!kIsWeb) _detectPickup();
  }

  @override
  void dispose() {
    _pickupCtrl.dispose();
    _dropoffCtrl.dispose();
    _notesCtrl.dispose();
    super.dispose();
  }

  Future<void> _loadSaved() async {
    try {
      final p = await SharedPreferences.getInstance();
      final raw = p.getString('saved_destinations') ?? '[]';
      final list = (jsonDecode(raw) as List)
          .map((e) => SavedDestination.fromJson(e as Map<String, dynamic>))
          .toList();
      if (mounted) setState(() => _saved = list);
    } catch (_) {}
  }

  Future<void> _persistSaved() async {
    try {
      final p = await SharedPreferences.getInstance();
      await p.setString('saved_destinations',
          jsonEncode(_saved.map((d) => d.toJson()).toList()));
    } catch (_) {}
  }

  // [asked]: the customer pressed the button and waits for an answer.
  Future<void> _detectPickup({bool asked = false}) async {
    setState(() => _isLocating = true);
    try {
      final pos = await LocationService.instance.getCurrentPosition();
      if (!mounted) return;
      if (pos == null) {
        if (asked) _showErr(noLocationMessage);
        return;
      }

      // Update coordinates
      _pickupLat = pos.latitude;
      _pickupLng = pos.longitude;
      _fetchFares();

      try {
        // Use Nominatim to get the address name
        final r = await dio.Dio().get(
          'https://nominatim.openstreetmap.org/reverse',
          queryParameters: {
            'format': 'json',
            'lat': pos.latitude.toString(),
            'lon': pos.longitude.toString(),
          },
          options: dio.Options(
            headers: {'Accept-Language': 'en', 'User-Agent': 'FasterApp/1.0'},
            receiveTimeout: const Duration(seconds: 5),
          ),
        );
        setState(
            () => _pickupCtrl.text = r.data?['display_name']?.toString() ?? '');
      } catch (_) {
        setState(() => _pickupCtrl.text =
            '${pos.latitude.toStringAsFixed(5)}, ${pos.longitude.toStringAsFixed(5)}');
      }
    } catch (_) {
    } finally {
      if (mounted) setState(() => _isLocating = false);
    }
  }

  void _useDestination(SavedDestination d) {
    if (!kIsWeb) HapticFeedback.selectionClick();
    setState(() {
      _dropoffCtrl.text = d.address;
      _dropoffLat = d.lat;
      _dropoffLng = d.lng;
    });
    _fetchFares();
    // Places saved by older versions of the app have no point.
    if (d.lat == null || d.lng == null) {
      _showErr('Hold "${d.name}" and choose its address again');
    }
  }

  Future<void> _showSaveSheet({SavedDestination? existing}) async {
    if (_saved.length >= 3 && existing == null) {
      _showErr('Max 3 saved places allowed');
      return;
    }
    final nameCtrl = TextEditingController(text: existing?.name ?? '');
    final addrCtrl = TextEditingController(text: existing?.address ?? '');
    double? lat = existing?.lat, lng = existing?.lng;
    String icon = existing?.icon ?? '📍';
    const icons = ['🏠', '💼', '☕', '🏋️', '🏥', '🏫', '🛒', '📍', '❤️', '⭐'];

    await showModalBottomSheet(
      context: context,
      backgroundColor: AppColors.surface,
      isScrollControlled: true,
      shape: const RoundedRectangleBorder(
          borderRadius: BorderRadius.vertical(top: Radius.circular(24))),
      builder: (ctx) => StatefulBuilder(
        builder: (ctx, ss) => Padding(
          padding: EdgeInsets.only(
              left: AppSpacing.xl,
              right: AppSpacing.xl,
              top: AppSpacing.xl,
              bottom: MediaQuery.of(ctx).viewInsets.bottom + AppSpacing.xl),
          child: Column(mainAxisSize: MainAxisSize.min, children: [
            Center(
                child: Container(
                    width: 40,
                    height: 4,
                    decoration: BoxDecoration(
                        color: AppColors.glassBorder,
                        borderRadius: BorderRadius.circular(2)))),
            const SizedBox(height: AppSpacing.xl),
            Text(existing == null ? 'Save New Place' : 'Edit Place',
                style: AppTextStyles.headlineMedium),
            const SizedBox(height: AppSpacing.lg),
            // Icon row
            SizedBox(
              height: 48,
              child: ListView.separated(
                  scrollDirection: Axis.horizontal,
                  itemCount: icons.length,
                  separatorBuilder: (_, __) =>
                      const SizedBox(width: AppSpacing.sm),
                  itemBuilder: (_, i) {
                    final sel = icon == icons[i];
                    return Tappable(
                        selected: icon == icons[i],
                        onTap: () => ss(() => icon = icons[i]),
                        child: AnimatedContainer(
                            duration: const Duration(milliseconds: 150),
                            width: 44,
                            height: 44,
                            decoration: BoxDecoration(
                                color: sel
                                    ? AppColors.primary.withValues(alpha: 0.2)
                                    : AppColors.glassWhite,
                                borderRadius: BorderRadius.circular(10),
                                border: Border.all(
                                    color: sel
                                        ? AppColors.primary
                                        : AppColors.glassBorder,
                                    width: sel ? 2 : 1)),
                            child: Center(
                                child: Text(icons[i],
                                    style: const TextStyle(fontSize: 20)))));
                  }),
            ),
            const SizedBox(height: AppSpacing.lg),
            AppInput(
                controller: nameCtrl,
                hint: 'Home, Office, Gym...',
                label: 'Name',
                prefixIcon: Icons.label_outline_rounded),
            const SizedBox(height: AppSpacing.md),
            GooglePlacesSearchField(
              controller: addrCtrl,
              hint: 'Full address or area',
              label: 'Address',
              maxLines: 2,
              initialLat: lat,
              initialLng: lng,
              onPlaceSelected: (place) => ss(() {
                lat = place.lat;
                lng = place.lng;
              }),
            ),
            const SizedBox(height: AppSpacing.xl),
            Row(children: [
              if (existing != null) ...[
                Expanded(
                    child: AppButton(
                        label: 'Delete',
                        icon: Icons.delete_outline_rounded,
                        color: AppColors.error,
                        onPressed: () {
                          Navigator.pop(ctx);
                          setState(() =>
                              _saved.removeWhere((d) => d.id == existing.id));
                          _persistSaved();
                        })),
                const SizedBox(width: AppSpacing.md),
              ],
              Expanded(
                  child: AppButton(
                      label: 'Save',
                      icon: Icons.save_outlined,
                      color: AppColors.accent,
                      textColor: AppColors.background,
                      onPressed: () {
                        if (nameCtrl.text.trim().isEmpty ||
                            addrCtrl.text.trim().isEmpty) {
                          return;
                        }
                        if (lat == null || lng == null) {
                          AppToast.error(ctx, choosePlaceMessage('address'));
                          return;
                        }
                        Navigator.pop(ctx);
                        final d = SavedDestination(
                          id: existing?.id ??
                              DateTime.now().millisecondsSinceEpoch.toString(),
                          name: nameCtrl.text.trim(),
                          address: addrCtrl.text.trim(),
                          icon: icon,
                          lat: lat,
                          lng: lng,
                        );
                        setState(() {
                          if (existing != null) {
                            final idx =
                                _saved.indexWhere((s) => s.id == existing.id);
                            if (idx >= 0) _saved[idx] = d;
                          } else {
                            _saved.add(d);
                          }
                        });
                        _persistSaved();
                      })),
            ]),
            const SizedBox(height: AppSpacing.sm),
          ]),
        ),
      ),
    );
  }

  Future<void> _requestRide() async {
    if (_pickupCtrl.text.trim().isEmpty) {
      _showErr('Set pickup location');
      return;
    }
    if (_dropoffCtrl.text.trim().isEmpty) {
      _showErr('Enter destination');
      return;
    }
    if (_pickupLat == null || _pickupLng == null) {
      _showErr(choosePlaceMessage('pickup point'));
      return;
    }
    if (_dropoffLat == null || _dropoffLng == null) {
      _showErr(choosePlaceMessage('destination'));
      return;
    }
    if (_fare == null) {
      if (!_isQuoting) _fetchFares();
      _showErr(_fareProblem ??
          'Calculating your fare. Please try again in a moment.');
      return;
    }
    if (!mounted) return;
    setState(() => _isRequesting = true);
    try {
      final vLabel =
          (_vehicles.firstWhere((v) => v['value'] == _selectedVehicle)['label']
              as String);
      final res = await OrderSender.send({
        'pickupAddress': _pickupCtrl.text.trim(),
        'pickupLat': _pickupLat,
        'pickupLng': _pickupLng,
        'deliveryAddress': _dropoffCtrl.text.trim(),
        'deliveryLat': _dropoffLat,
        'deliveryLng': _dropoffLng,
        'customerNotes': '[$vLabel] ${_notesCtrl.text.trim()}',
        'orderType': 'MOBILITY',
        'rideVehicle': _selectedVehicle,
        'isO2O': false,
        'hidePhone': true,
      });
      final orderData = res.data as Map<String, dynamic>;
      final orderId = orderData['id'] as int?;
      final tracking = orderData['trackingCode'] as String? ?? '';
      if (!mounted) return;
      Navigator.pushReplacement(
          context,
          MaterialPageRoute(
              builder: (_) => CustomerOrderTrackingScreen(
                  orderId: orderId ?? 0, trackingCode: tracking)));
    } catch (e) {
      if (mounted) _showErr(ApiService.getErrorMessage(e));
    } finally {
      if (mounted) setState(() => _isRequesting = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    // The vehicle cards grow with the text.
    final card = MediaQuery.textScalerOf(context).scale(96);
    return Scaffold(
      backgroundColor: AppColors.background,
      body: SafeArea(
        child: Column(children: [
          // Header
          Padding(
            padding: const EdgeInsets.fromLTRB(
                AppSpacing.xl, AppSpacing.lg, AppSpacing.xl, 0),
            child: Row(children: [
              Tappable(
                  label: 'Back',
                  onTap: () => Navigator.pop(context),
                  child: Container(
                      padding: const EdgeInsets.all(AppSpacing.md),
                      decoration: BoxDecoration(
                          color: AppColors.glassWhite,
                          borderRadius: BorderRadius.circular(12),
                          border: Border.all(color: AppColors.glassBorder)),
                      child: const Icon(Icons.arrow_back_rounded,
                          color: AppColors.textPrimary, size: 20))),
              const SizedBox(width: AppSpacing.lg),
              Expanded(
                  child: Text('Request a Ride',
                      style: AppTextStyles.headlineMedium)),
            ]),
          ),
          const SizedBox(height: AppSpacing.lg),

          // Vehicle selector
          SizedBox(
            height: card,
            child: LayoutBuilder(builder: (_, box) {
              // All of them side by side where there is room.
              final all = _vehicles.length;
              final width = ((box.maxWidth -
                          2 * AppSpacing.xl -
                          (all - 1) * AppSpacing.md) /
                      all)
                  .clamp(card, max(card, 160.0))
                  .toDouble();
              return ListView.separated(
                scrollDirection: Axis.horizontal,
                padding: const EdgeInsets.symmetric(horizontal: AppSpacing.xl),
                itemCount: _vehicles.length,
                separatorBuilder: (_, __) =>
                    const SizedBox(width: AppSpacing.md),
                itemBuilder: (_, i) {
                  final v = _vehicles[i];
                  final isSel = _selectedVehicle == v['value'];
                  return Tappable(
                    selected: isSel,
                    onTap: () {
                      if (!kIsWeb) HapticFeedback.selectionClick();
                      setState(() => _selectedVehicle = v['value']!);
                    },
                    child: AnimatedContainer(
                      duration: const Duration(milliseconds: 200),
                      width: width,
                      padding: const EdgeInsets.all(AppSpacing.sm),
                      decoration: BoxDecoration(
                          color: isSel
                              ? AppColors.primary.withValues(alpha: 0.15)
                              : AppColors.glassWhite,
                          borderRadius: BorderRadius.circular(16),
                          border: Border.all(
                              color: isSel
                                  ? AppColors.primary
                                  : AppColors.glassBorder,
                              width: isSel ? 2 : 1),
                          boxShadow: isSel
                              ? [
                                  BoxShadow(
                                      color: AppColors.primary
                                          .withValues(alpha: 0.2),
                                      blurRadius: 12)
                                ]
                              : null),
                      child: Column(
                          mainAxisAlignment: MainAxisAlignment.center,
                          children: [
                            Icon(vehicleIcon(v['value']),
                                size: 30,
                                color: isSel
                                    ? AppColors.primary
                                    : AppColors.textSecondary),
                            const SizedBox(height: AppSpacing.xs),
                            Text(v['label']!,
                                style: AppTextStyles.caption.copyWith(
                                    color: isSel
                                        ? AppColors.primary
                                        : AppColors.textPrimary,
                                    fontWeight: FontWeight.w700)),
                            FittedBox(
                              fit: BoxFit.scaleDown,
                              child: Text(_fareText(v['value']!),
                                  style: AppTextStyles.caption.copyWith(
                                      color: isSel
                                          ? AppColors.primary
                                          : AppColors.textHint)),
                            ),
                          ]),
                    ),
                  );
                },
              );
            }),
          ),
          const SizedBox(height: AppSpacing.sm),

          // Scrollable form
          Expanded(
              child: SingleChildScrollView(
            padding: const EdgeInsets.fromLTRB(
                AppSpacing.xl, AppSpacing.sm, AppSpacing.xl, AppSpacing.xxl),
            child:
                Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
              // Fare card
              GlassCard(
                  padding: const EdgeInsets.all(AppSpacing.md),
                  child: Row(children: [
                    const Icon(Icons.payments_outlined,
                        color: AppColors.accent, size: 20),
                    const SizedBox(width: AppSpacing.md),
                    Expanded(
                        child: WrapRow(children: [
                      Wrap(
                          crossAxisAlignment: WrapCrossAlignment.center,
                          children: [
                            Text('Cash fare: ',
                                style: AppTextStyles.bodyMedium),
                            Text(_fareText(_selectedVehicle),
                                style: AppTextStyles.price),
                          ]),
                      if (_fare case final fare?)
                        RateBuilder(
                          builder: (_, rate) => Text(
                            rate == null
                                ? ''
                                : 'or ${pounds(fare, rate)} (${rateText(rate)})',
                            style: AppTextStyles.bodyMedium,
                          ),
                        ),
                      Text('Cash to the driver on arrival',
                          style: AppTextStyles.caption),
                    ])),
                  ])),
              const SizedBox(height: AppSpacing.xl),

              // Pickup
              WrapRow(children: [
                Text('Pickup Location', style: AppTextStyles.headlineSmall),
                Tappable(
                  onTap: () => _detectPickup(asked: true),
                  child: Container(
                    padding: const EdgeInsets.symmetric(
                        horizontal: AppSpacing.md, vertical: AppSpacing.sm),
                    decoration: BoxDecoration(
                      color: AppColors.primary.withValues(alpha: 0.1),
                      borderRadius: BorderRadius.circular(8),
                      border: Border.all(
                          color: AppColors.primary.withValues(alpha: 0.3)),
                    ),
                    child: _isLocating
                        ? const SizedBox(
                            width: 14,
                            height: 14,
                            child: CircularProgressIndicator(
                                color: AppColors.primary, strokeWidth: 2))
                        : Row(mainAxisSize: MainAxisSize.min, children: [
                            const Icon(Icons.my_location_rounded,
                                color: AppColors.primary, size: 14),
                            const SizedBox(width: AppSpacing.xs),
                            Text('My GPS',
                                style: AppTextStyles.caption.copyWith(
                                    color: AppColors.primary,
                                    fontWeight: FontWeight.w600)),
                          ]),
                  ),
                ),
              ]),
              const SizedBox(height: AppSpacing.sm),
              GooglePlacesSearchField(
                controller: _pickupCtrl,
                hint: 'Your current location',
                label: 'Pickup Point',
                prefixIcon: Icons.radio_button_checked_rounded,
                maxLines: 2,
                initialLat: _pickupLat,
                initialLng: _pickupLng,
                onPlaceSelected: (result) {
                  _pickupLat = result.lat;
                  _pickupLng = result.lng;
                  _fetchFares();
                },
              ),

              const SizedBox(height: AppSpacing.xl),

              // Destination
              Row(children: [
                Text('Destination', style: AppTextStyles.headlineSmall),
                const Spacer(),
                if (_saved.length < 3)
                  Tappable(
                    onTap: () => _showSaveSheet(),
                    child: Container(
                      padding: const EdgeInsets.symmetric(
                          horizontal: AppSpacing.md, vertical: AppSpacing.sm),
                      decoration: BoxDecoration(
                          color: AppColors.accent.withValues(alpha: 0.1),
                          borderRadius: BorderRadius.circular(8),
                          border: Border.all(
                              color: AppColors.accent.withValues(alpha: 0.3))),
                      child: Row(mainAxisSize: MainAxisSize.min, children: [
                        const Icon(Icons.bookmark_add_outlined,
                            color: AppColors.accent, size: 14),
                        const SizedBox(width: AppSpacing.xs),
                        Text('Save',
                            style: AppTextStyles.caption.copyWith(
                                color: AppColors.accent,
                                fontWeight: FontWeight.w600)),
                      ]),
                    ),
                  ),
              ]),
              const SizedBox(height: AppSpacing.sm),

              // Saved destinations chips
              if (_saved.isNotEmpty) ...[
                SizedBox(
                  height: 64,
                  child: ListView.separated(
                    scrollDirection: Axis.horizontal,
                    itemCount: _saved.length,
                    separatorBuilder: (_, __) =>
                        const SizedBox(width: AppSpacing.md),
                    itemBuilder: (_, i) {
                      final d = _saved[i];
                      final isSel = _dropoffCtrl.text == d.address;
                      return Tappable(
                        onTap: () => _useDestination(d),
                        onLongPress: () => _showSaveSheet(existing: d),
                        child: AnimatedContainer(
                          duration: const Duration(milliseconds: 200),
                          padding: const EdgeInsets.symmetric(
                              horizontal: AppSpacing.md,
                              vertical: AppSpacing.sm),
                          decoration: BoxDecoration(
                              color: isSel
                                  ? AppColors.accent.withValues(alpha: 0.15)
                                  : AppColors.glassWhite,
                              borderRadius: BorderRadius.circular(12),
                              border: Border.all(
                                  color: isSel
                                      ? AppColors.accent
                                      : AppColors.glassBorder,
                                  width: isSel ? 2 : 1)),
                          child: Row(children: [
                            Text(d.icon, style: const TextStyle(fontSize: 18)),
                            const SizedBox(width: AppSpacing.sm),
                            Column(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                mainAxisAlignment: MainAxisAlignment.center,
                                children: [
                                  Text(d.name,
                                      style: AppTextStyles.caption.copyWith(
                                          fontWeight: FontWeight.w700,
                                          color: isSel
                                              ? AppColors.accent
                                              : AppColors.textPrimary)),
                                  SizedBox(
                                      width: 90,
                                      child: Text(d.address,
                                          style: AppTextStyles.caption,
                                          maxLines: 1,
                                          overflow: TextOverflow.ellipsis)),
                                ]),
                          ]),
                        ),
                      );
                    },
                  ),
                ),
                Text('Long press to edit a saved place',
                    style: AppTextStyles.caption),
                const SizedBox(height: AppSpacing.sm),
              ],

              GooglePlacesSearchField(
                hint: 'Where are you going?',
                label: 'Destination',
                prefixIcon: Icons.flag_rounded,
                controller: _dropoffCtrl,
                initialLat: _dropoffLat,
                initialLng: _dropoffLng,
                onPlaceSelected: (result) {
                  _dropoffLat = result.lat;
                  _dropoffLng = result.lng;
                  _fetchFares();
                },
              ),
              const SizedBox(height: AppSpacing.md),
              AppInput(
                  controller: _notesCtrl,
                  // The server allows 500, including the vehicle that is
                  // added in front when the ride is requested.
                  maxLength: 480,
                  hint: 'Notes for driver (optional)',
                  label: 'Notes',
                  prefixIcon: Icons.note_outlined),
              const SizedBox(height: AppSpacing.xl),

              if (_fareProblem case final problem?) ...[
                Text(problem,
                    style: AppTextStyles.bodyMedium
                        .copyWith(color: AppColors.error)),
                const SizedBox(height: AppSpacing.md),
              ],
              AppButton(
                label:
                    'Request ${(_vehicles.firstWhere((v) => v['value'] == _selectedVehicle)['label'] as String)}${_hasTrip ? ' — ${_fareText(_selectedVehicle)}' : ''}',
                icon: vehicleIcon(_selectedVehicle),
                isLoading: _isRequesting,
                color: AppColors.primary,
                textColor: AppColors.background,
                onPressed: _requestRide,
              ),
            ]),
          )),
        ]),
      ),
    );
  }

  void _showErr(String msg) {
    if (!mounted) return;
    AppToast.error(context, msg);
  }
}

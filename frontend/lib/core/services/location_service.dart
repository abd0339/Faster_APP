import 'package:flutter/foundation.dart'
    show TargetPlatform, defaultTargetPlatform, kIsWeb, visibleForTesting;
import 'package:geolocator/geolocator.dart';

/// For every "use my location" button that got no answer from the phone.
const noLocationMessage =
    'Could not get your location. Please allow location access.';

class LocationService {
  LocationService._();
  static final LocationService instance = LocationService._();

  // ─── Request permission ───────────────────────────
  Future<bool> requestPermission() async {
    // Web: browser handles permission prompt automatically
    if (kIsWeb) return true;

    LocationPermission permission = await Geolocator.checkPermission();

    if (permission == LocationPermission.denied) {
      permission = await Geolocator.requestPermission();
    }

    return permission == LocationPermission.always ||
        permission == LocationPermission.whileInUse;
  }

  // ─── Get current position ─────────────────────────
  // geolocator 10.1.1 — uses desiredAccuracy + timeLimit directly.
  // (locationSettings param only exists in geolocator ^13+)
  Future<Position?> getCurrentPosition() async {
    final hasPermission = await requestPermission();
    if (!hasPermission) return null;

    try {
      return await Geolocator.getCurrentPosition(
        desiredAccuracy: LocationAccuracy.high,
        timeLimit: const Duration(seconds: 10),
      );
    } catch (_) {
      return null;
    }
  }

  /// About where the phone is (to 1 km), to tell how long a delivery takes.
  /// Never asks for permission; null when it was not given before.
  Future<({double lat, double lng})?> roughPosition() async {
    try {
      final permission = await Geolocator.checkPermission();
      if (permission != LocationPermission.always &&
          permission != LocationPermission.whileInUse) {
        return null;
      }
      final position = (kIsWeb
              ? null // browsers do not remember it
              : await Geolocator.getLastKnownPosition()) ??
          await Geolocator.getCurrentPosition(
            desiredAccuracy: LocationAccuracy.low,
            timeLimit: const Duration(seconds: 3),
          );
      double round(double value) => (value * 100).roundToDouble() / 100;
      return (lat: round(position.latitude), lng: round(position.longitude));
    } catch (_) {
      return null;
    }
  }

  // ─── Stream live location (for driver) ────────────
  // getPositionStream uses LocationSettings in both 10.x and 13.x — no change
  //
  // [delivering]: a customer is following this driver on the map, so the
  // updates go on while the phone is locked or shows a navigation app. The
  // phone tells the driver so (blue mark on iPhone, notification on Android).
  Stream<Position> getLiveLocationStream({bool delivering = false}) {
    return Geolocator.getPositionStream(
        locationSettings: driverSettings(delivering: delivering));
  }

  @visibleForTesting
  static LocationSettings driverSettings({required bool delivering}) {
    const accuracy = LocationAccuracy.high;
    const metres = 10; // matches backend update interval
    if (delivering && !kIsWeb) {
      if (defaultTargetPlatform == TargetPlatform.iOS) {
        return AppleSettings(
          accuracy: accuracy,
          distanceFilter: metres,
          activityType: ActivityType.automotiveNavigation,
          allowBackgroundLocationUpdates: true,
          showBackgroundLocationIndicator: true,
        );
      }
      if (defaultTargetPlatform == TargetPlatform.android) {
        return AndroidSettings(
          accuracy: accuracy,
          distanceFilter: metres,
          foregroundNotificationConfig: const ForegroundNotificationConfig(
            notificationTitle: 'Delivery in progress',
            notificationText: 'The customer can follow you on the map.',
            notificationChannelName: 'Delivery in progress',
            enableWakeLock: true,
            setOngoing: true,
          ),
        );
      }
    }
    return const LocationSettings(accuracy: accuracy, distanceFilter: metres);
  }

  // ─── Check if location service is enabled ─────────
  Future<bool> isLocationEnabled() async {
    return Geolocator.isLocationServiceEnabled();
  }
}

import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:geolocator/geolocator.dart';
// ignore: depend_on_referenced_packages
import 'package:geolocator_android/geolocator_android.dart'
    show GeolocatorAndroid;
// ignore: depend_on_referenced_packages
import 'package:geolocator_apple/geolocator_apple.dart' show GeolocatorApple;
import 'package:faster_app/core/services/location_service.dart';

void main() {
  tearDown(() => debugDefaultTargetPlatformOverride = null);

  Map<String, dynamic> settings(TargetPlatform platform, bool delivering) {
    debugDefaultTargetPlatformOverride = platform;
    return LocationService.driverSettings(delivering: delivering).toJson();
  }

  test('an iPhone shares GPS in the background only during a delivery', () {
    final delivering = settings(TargetPlatform.iOS, true);
    expect(delivering['allowBackgroundLocationUpdates'], isTrue);
    expect(delivering['showBackgroundLocationIndicator'], isTrue);
    expect(settings(TargetPlatform.iOS, false)['allowBackgroundLocationUpdates'],
        isNull);
  });

  test('Android shows its notification only during a delivery', () {
    expect(settings(TargetPlatform.android, true)['foregroundNotificationConfig'],
        isNotNull);
    expect(
        LocationService.driverSettings(delivering: false), isNot(isA<AndroidSettings>()));
  });

  // The plugins keep their stream: it must really start again with the new
  // settings when the driver picks an order up.
  for (final (platform, plugin, channel, inBackground) in [
    (
      TargetPlatform.iOS,
      GeolocatorApple(),
      'flutter.baseflow.com/geolocator_updates_apple',
      (Map args) => args['allowBackgroundLocationUpdates'] == true,
    ),
    (
      TargetPlatform.android,
      GeolocatorAndroid(),
      'flutter.baseflow.com/geolocator_updates_android',
      (Map args) => args['foregroundNotificationConfig'] != null,
    ),
  ]) {
    test('picking up an order restarts the GPS on ${platform.name}', () async {
      TestWidgetsFlutterBinding.ensureInitialized();
      debugDefaultTargetPlatformOverride = platform;
      final before = GeolocatorPlatform.instance;
      GeolocatorPlatform.instance = plugin;
      addTearDown(() => GeolocatorPlatform.instance = before);
      final calls = <String>[];
      final messenger =
          TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
      final updates = MethodChannel(channel);
      messenger.setMockMethodCallHandler(updates, (call) async {
        final args = call.arguments;
        calls.add(call.method == 'listen' && inBackground(args as Map)
            ? '${call.method} in background'
            : call.method);
        return null;
      });
      addTearDown(() => messenger.setMockMethodCallHandler(updates, null));

      final gps = LocationService.instance;
      var sub = gps.getLiveLocationStream().listen((_) {});
      await pumpEventQueue();
      sub.cancel();
      sub = gps.getLiveLocationStream(delivering: true).listen((_) {});
      await pumpEventQueue();
      await sub.cancel();
      expect(calls,
          ['listen', 'cancel', 'listen in background', 'cancel']);
    });
  }
}

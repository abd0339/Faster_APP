import 'package:flutter/foundation.dart';
import '../constants/api_constants.dart';
import 'api_service.dart';

/// Where the map pictures come from.
///
/// OpenStreetMap's own server is free but may refuse an app that has become
/// big. The server can name another source, which then works without a new
/// version of the app.
class MapSource {
  final String tilesUrl;
  final String credit;

  const MapSource(this.tilesUrl, this.credit);

  static const openStreetMap = MapSource(
    'https://tile.openstreetmap.org/{z}/{x}/{y}.png',
    '© OpenStreetMap contributors',
  );

  static final current = ValueNotifier<MapSource>(openStreetMap);

  static DateTime? _askedAt;

  @visibleForTesting
  static void debugForget() => _askedAt = null;

  /// Asks the server again when a map opens and the last answer is old, or
  /// there was none.
  static Future<void> refresh() async {
    final asked = _askedAt;
    if (asked == null ||
        DateTime.now().difference(asked) > const Duration(hours: 6)) {
      await load();
    }
  }

  /// Asks the server. OpenStreetMap stays when it names nothing usable.
  static Future<void> load() async {
    try {
      final res = await ApiService.instance.get(ApiConstants.mapSource);
      final data = res.data as Map;
      _askedAt = DateTime.now();
      final url = data['tilesUrl'] as String? ?? '';
      final credit = data['attribution'] as String? ?? '';
      if (!url.startsWith('https://') ||
          !['{z}', '{x}', '{y}'].every(url.contains) ||
          // Any other placeholder would break every map.
          url.replaceAll(RegExp('{[zxyr]}'), '').contains('{')) {
        return;
      }
      current.value =
          MapSource(url, credit.isEmpty ? openStreetMap.credit : credit);
    } catch (_) {
      // Not worth a message: the maps work without it.
    }
  }
}

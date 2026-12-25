import 'package:cached_network_image/cached_network_image.dart';
import 'package:flutter/foundation.dart' show kIsWeb;
import 'package:flutter/material.dart';
import 'package:flutter_cache_manager/flutter_cache_manager.dart';
import 'package:flutter_map/flutter_map.dart';
import 'package:url_launcher/url_launcher.dart';
import '../../core/services/map_source.dart';

/// The map background every map in the app draws on.
class OsmTiles extends StatelessWidget {
  const OsmTiles({super.key});

  @override
  Widget build(BuildContext context) => ValueListenableBuilder(
        valueListenable: MapSource.current,
        builder: (_, source, __) => TileLayer(
          urlTemplate: source.tilesUrl,
          userAgentPackageName: 'com.faster.app',
          // A browser keeps the pictures by itself.
          tileProvider: kIsWeb ? NetworkTileProvider() : StoredTiles(),
        ),
      );
}

/// Keeps map pictures on the phone. People look at the same streets every
/// day: this saves their data, and OpenStreetMap asks apps to do it.
class StoredTiles extends TileProvider {
  // About 40 MB. The server says how long each picture is good for.
  static final _store = CacheManager(Config(
    'mapTiles',
    stalePeriod: const Duration(days: 30),
    maxNrOfCacheObjects: 2000,
  ));

  @override
  ImageProvider getImage(TileCoordinates coordinates, TileLayer options) =>
      CachedNetworkImageProvider(
        getTileUrl(coordinates, options),
        headers: headers,
        cacheManager: _store,
      );
}

/// The credit the map's licence asks for, in the map's corner.
class OsmAttribution extends StatelessWidget {
  const OsmAttribution({super.key});

  static final _licence = Uri.parse('https://www.openstreetmap.org/copyright');

  @override
  Widget build(BuildContext context) => Positioned(
        bottom: 4,
        right: 4,
        child: GestureDetector(
          onTap: () => launchUrl(_licence, mode: LaunchMode.externalApplication)
              .catchError((_) => false),
          child: Container(
            padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 2),
            color: Colors.white.withValues(alpha: 0.7),
            child: ValueListenableBuilder(
              valueListenable: MapSource.current,
              builder: (_, source, __) => Text(
                source.credit,
                style: const TextStyle(fontSize: 8, color: Colors.black54),
              ),
            ),
          ),
        ),
      );
}

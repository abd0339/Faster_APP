import 'dart:async';
import 'dart:ui' as ui;
import 'package:flutter/foundation.dart' show SynchronousFuture, kIsWeb;
import 'package:flutter/material.dart';
import 'package:flutter_map/flutter_map.dart';
import 'package:url_launcher/url_launcher.dart';
import '../../core/services/map_pictures.dart';
import '../../core/services/map_source.dart';

/// The map background every map in the app draws on.
class OsmTiles extends StatefulWidget {
  const OsmTiles({super.key});

  @override
  State<OsmTiles> createState() => _OsmTilesState();
}

class _OsmTilesState extends State<OsmTiles> {
  @override
  void initState() {
    super.initState();
    unawaited(MapSource.refresh());
  }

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

/// Map pictures from [MapPictures], kept on the phone.
class StoredTiles extends TileProvider {
  static final _pictures = MapPictures();

  @override
  bool get supportsCancelLoading => true;

  @override
  ImageProvider getImageWithCancelLoadingSupport(TileCoordinates coordinates,
          TileLayer options, Future<void> cancelLoading) =>
      StoredTile(getTileUrl(coordinates, options), headers, cancelLoading);
}

@immutable
class StoredTile extends ImageProvider<StoredTile> {
  final String url;
  final Map<String, String> headers;
  final Future<void> unwanted;

  const StoredTile(this.url, this.headers, this.unwanted);

  @override
  Future<StoredTile> obtainKey(ImageConfiguration configuration) =>
      SynchronousFuture(this);

  @override
  ImageStreamCompleter loadImage(
          StoredTile key, ImageDecoderCallback decode) =>
      OneFrameImageStreamCompleter(_load(decode));

  Future<ImageInfo> _load(ImageDecoderCallback decode) async {
    try {
      final bytes = await StoredTiles._pictures
          .get(url, headers: headers, unwanted: unwanted);
      final codec =
          await decode(await ui.ImmutableBuffer.fromUint8List(bytes));
      final frame = await codec.getNextFrame();
      codec.dispose();
      return ImageInfo(image: frame.image, debugLabel: url);
    } catch (_) {
      // Ask again the next time instead of remembering the failure.
      scheduleMicrotask(() => imageCache.evict(this));
      rethrow;
    }
  }

  @override
  bool operator ==(Object other) => other is StoredTile && other.url == url;

  @override
  int get hashCode => url.hashCode;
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

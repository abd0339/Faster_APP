import 'dart:convert';
import 'dart:io';
import 'package:cached_network_image/cached_network_image.dart';
import 'package:flutter/services.dart';
import 'package:flutter_map/flutter_map.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:faster_app/core/constants/api_constants.dart';
import 'package:faster_app/core/services/map_source.dart';
import 'package:faster_app/shared/widgets/osm_map.dart';

import '../../helpers/fake_http.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  Object answer = {};

  setUpAll(() => HttpOverrides.global =
      TestHttpOverrides(RoutingHttpClient((url) async {
        if (url.path != ApiConstants.mapSource) {
          throw const SocketException('Connection refused');
        }
        return FakeHttpClientRequest(FakeHttpClientResponse(jsonEncode(answer)));
      })));

  setUp(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
            const MethodChannel('plugins.it_nomads.com/flutter_secure_storage'),
            (_) async => null);
    MapSource.current.value = MapSource.openStreetMap;
  });

  test('the server can name another map source', () async {
    answer = {
      'tilesUrl': 'https://tiles.example.com/{z}/{x}/{y}.png?key=1',
      'attribution': '© Example © OpenStreetMap contributors',
    };
    await MapSource.load();
    expect(MapSource.current.value.tilesUrl, startsWith('https://tiles.exa'));
    expect(MapSource.current.value.credit, startsWith('© Example'));
  });

  test('OpenStreetMap stays without a usable one', () async {
    for (final url in ['', 'http://a.example/{z}/{x}/{y}.png', 'https://a.b/']) {
      answer = {'tilesUrl': url, 'attribution': 'x'};
      await MapSource.load();
      expect(MapSource.current.value, MapSource.openStreetMap, reason: url);
    }
    answer = 'not what we expect';
    await MapSource.load();
    expect(MapSource.current.value, MapSource.openStreetMap);
  });

  test('a map picture is kept on the phone and asked for by name', () async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
            const MethodChannel('plugins.flutter.io/path_provider'),
            (_) async => Directory.systemTemp.createTempSync('map').path);
    final tiles = StoredTiles();
    final layer = TileLayer(
      urlTemplate: MapSource.openStreetMap.tilesUrl,
      userAgentPackageName: 'com.faster.app',
      tileProvider: tiles,
    );
    final picture = tiles.getImage(const TileCoordinates(19617, 13103, 15), layer)
        as CachedNetworkImageProvider;
    expect(picture.url, 'https://tile.openstreetmap.org/15/19617/13103.png');
    expect(picture.headers!['User-Agent'], contains('com.faster.app'));
    expect(picture.cacheManager, isNotNull);
    await pumpEventQueue();
  });
}

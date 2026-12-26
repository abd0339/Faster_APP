import 'dart:async';
import 'dart:io';
import 'package:flutter/foundation.dart';
import 'package:flutter_cache_manager/flutter_cache_manager.dart';
import 'package:http/http.dart' as http;
import 'package:path_provider/path_provider.dart';

/// Loads map pictures and keeps them on the phone. People look at the same
/// streets every day: this saves their data, and OpenStreetMap asks apps to
/// do it.
class MapPictures {
  final http.Client _client;
  final Duration _timeout;

  /// Null when this phone cannot store anything. The map works without it.
  late final Future<CacheManager?> _store = _open();

  /// Done when the newest download is stored: the answer does not wait for it.
  @visibleForTesting
  Future<void> storing = Future.value();

  int _loading = 0;
  final _waiting = <Completer<void>>[];

  /// Downloads at the same time.
  static const slots = 8;

  /// OpenStreetMap's wish for a picture without a date of its own.
  static const _defaultAge = Duration(days: 7);

  MapPictures({
    http.Client? client,
    Duration timeout = const Duration(seconds: 15),
  })  : _client = client ?? http.Client(),
        _timeout = timeout;

  static Future<CacheManager?> _open() async {
    try {
      await getTemporaryDirectory();
      return CacheManager(Config(
        'mapTiles',
        stalePeriod: const Duration(days: 30),
        maxNrOfCacheObjects: 2000, // about 40 MB
      ));
    } catch (_) {
      return null;
    }
  }

  /// The picture at [url]: the stored one at once, also when it is old (it is
  /// then renewed for the next time), or else a download.
  ///
  /// When many wait for a download, the newest goes first: that is what is on
  /// the screen now. One that becomes [unwanted], because it left the screen,
  /// is dropped from the line.
  Future<Uint8List> get(
    String url, {
    Map<String, String> headers = const {},
    Future<void>? unwanted,
  }) async {
    try {
      final stored = await (await _store)?.getFileFromCache(url);
      if (stored != null) {
        final picture = await stored.file.readAsBytes();
        if (stored.validTill.isBefore(DateTime.now())) {
          _download(url, headers, unwanted).ignore();
        }
        return picture;
      }
    } catch (_) {
      // Not readable: load it again.
    }
    return _download(url, headers, unwanted);
  }

  Future<Uint8List> _download(
      String url, Map<String, String> headers, Future<void>? unwanted) async {
    if (_loading < slots) {
      _loading++;
    } else {
      final turn = Completer<void>();
      _waiting.add(turn);
      unwanted?.then((_) {
        if (_waiting.remove(turn)) turn.completeError(const _Unwanted());
      });
      await turn.future;
    }
    try {
      final answer = await _ask(url, headers);
      storing = _keep(url, answer)..ignore();
      return answer.bodyBytes;
    } finally {
      _waiting.isEmpty ? _loading-- : _waiting.removeLast().complete();
    }
  }

  // The limit is for silence, not for a slow line. Without it a few stuck
  // downloads would block all others.
  Future<http.Response> _ask(String url, Map<String, String> headers) async {
    final request = http.Request('GET', Uri.parse(url))
      ..headers.addAll(headers);
    final answer = await _client.send(request).timeout(_timeout);
    final bytes =
        await http.ByteStream(answer.stream.timeout(_timeout)).toBytes();
    if (answer.statusCode != 200) {
      throw HttpException('Map picture: ${answer.statusCode}');
    }
    return http.Response.bytes(bytes, 200, headers: answer.headers);
  }

  Future<void> _keep(String url, http.Response answer) async {
    final age = RegExp(r'max-age=(\d+)')
        .firstMatch(answer.headers['cache-control'] ?? '')
        ?.group(1);
    await (await _store)?.putFile(
      url,
      answer.bodyBytes,
      maxAge: age == null ? _defaultAge : Duration(seconds: int.parse(age)),
      fileExtension: 'png',
    );
  }

  Future<void> clear() async => (await _store)?.emptyCache();
}

class _Unwanted implements Exception {
  const _Unwanted();
}

import 'dart:async';
import 'dart:io';

import 'package:faster_app/core/services/map_pictures.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  late Directory phone;

  void phoneFolder(Future<Object?> Function() answer) =>
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(
              const MethodChannel('plugins.flutter.io/path_provider'),
              (_) => answer());

  setUp(() {
    phone = Directory.systemTemp.createTempSync('map');
    phoneFolder(() async => phone.path);
  });

  int stored() => phone
      .listSync(recursive: true)
      .whereType<File>()
      .where((f) => !f.path.endsWith('.json'))
      .length;

  test('a picture is loaded once and can be deleted from the phone', () async {
    var asked = 0;
    final pictures = MapPictures(client: MockClient((_) async {
      asked++;
      return http.Response.bytes([1, 2, 3], 200,
          headers: {'cache-control': 'max-age=1000'});
    }));

    expect(await pictures.get('https://t/1.png'), [1, 2, 3]);
    while (stored() == 0) {
      await Future<void>.delayed(const Duration(milliseconds: 20));
    }
    await Future<void>.delayed(const Duration(milliseconds: 200));
    expect(await pictures.get('https://t/1.png'), [1, 2, 3]);
    expect(asked, 1);
    expect(stored(), 1);

    await pictures.clear();
    expect(stored(), 0);
  });

  test('stuck downloads do not block the others for ever', () async {
    final pictures = MapPictures(
      timeout: const Duration(milliseconds: 100),
      client: MockClient((request) => request.url.path == '/good.png'
          ? Future.value(http.Response.bytes([7], 200))
          : Completer<http.Response>().future),
    );
    for (var i = 0; i < MapPictures.slots; i++) {
      unawaited(expectLater(
          pictures.get('https://t/$i.png'), throwsA(isA<TimeoutException>())));
    }
    expect(
        await pictures
            .get('https://t/good.png')
            .timeout(const Duration(seconds: 5)),
        [7]);
  });

  test('the map still shows when nothing can be stored', () async {
    phoneFolder(() async => throw PlatformException(code: 'full'));
    final pictures = MapPictures(
        client: MockClient((_) async => http.Response.bytes([9], 200)));
    expect(await pictures.get('https://t/1.png'), [9]);
  });

  test('what is on the screen now goes first, what left it is dropped',
      () async {
    final asked = <String>[];
    final answers = <Completer<http.Response>>[];
    final pictures = MapPictures(client: MockClient((request) {
      asked.add(request.url.path);
      answers.add(Completer());
      return answers.last.future;
    }));
    final first = [
      for (var i = 0; i < MapPictures.slots; i++)
        pictures.get('https://t/$i.png')
    ];
    final left = Completer<void>();
    final gone = expectLater(
        pictures.get('https://t/gone.png', unwanted: left.future),
        throwsA(anything));
    final old = pictures.get('https://t/old.png');
    final now = pictures.get('https://t/now.png');
    while (asked.length < MapPictures.slots) {
      await Future<void>.delayed(const Duration(milliseconds: 5));
    }
    left.complete();
    await gone;

    var next = 0;
    while (next < MapPictures.slots + 2) {
      if (next < answers.length) {
        answers[next++].complete(http.Response.bytes([1], 200));
      }
      await Future<void>.delayed(const Duration(milliseconds: 20));
    }
    await Future.wait([...first, old, now]);
    expect(asked.skip(MapPictures.slots), ['/now.png', '/old.png']);
  });
}

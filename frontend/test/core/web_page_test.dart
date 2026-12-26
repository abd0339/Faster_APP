import 'dart:convert';
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

/// What WhatsApp shows for a shared link, and the name of the installed app.
void main() {
  test('a shared link names Faster', () {
    final page = File('web/index.html').readAsStringSync();
    expect(page, contains('<title>Faster</title>'));
    for (final tag in ['og:title', 'og:description', 'og:image']) {
      expect(page, contains('property="$tag"'));
    }
    final manifest =
        jsonDecode(File('web/manifest.json').readAsStringSync()) as Map;
    expect(manifest['name'], 'Faster');
    expect(manifest['short_name'], 'Faster');
    expect('$page$manifest', isNot(contains('Flutter project')));
    expect('$page$manifest', isNot(contains('faster_app')));
  });
}

import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

/// The legal pages promise things that other files decide.
void main() {
  String read(String path) => File(path)
      .readAsStringSync()
      .replaceAll(RegExp('<[^>]+>'), '')
      .replaceAll(RegExp(r'\s+'), ' ');

  final privacy = read('web/privacy/index.html');
  final terms = read('web/terms/index.html');
  final support = read('web/support/index.html');

  String? setting(String script, String name) => RegExp('(?:^|\n)$name=(\\d+)')
      .firstMatch(File('../infra/backup/$script').readAsStringSync())
      ?.group(1);

  test('backups are kept as long as the policy says', () {
    final here = setting('backup-db.sh', 'RETENTION_DAYS');
    final away = setting('backup-offsite.sh', 'KEEP_DAYS');
    expect(privacy, contains('$here days on our server'));
    expect(privacy, contains('$away days on Google Drive'));
  });

  // The app stores this number with each sign-up as what was agreed to.
  test('both pages have the version of the app', () {
    final version = RegExp("version = '(.*)'")
        .firstMatch(File('lib/core/constants/legal.dart').readAsStringSync())
        ?.group(1);
    expect(privacy, contains('Version $version '));
    expect(terms, contains('Version $version '));
  });

  test('the policy names what OpenStreetMap receives', () {
    expect(
        privacy, contains('your position when the app looks up its address'));
  });

  test('both pages say that reviews are public', () {
    expect(privacy, contains('the first letter of your last name'));
    expect(terms, contains('Reviews are public'));
    final note = File('lib/features/customer/widgets/write_review_sheet.dart')
        .readAsStringSync();
    expect(note, contains('and the first letter of your last name'));
  });

  test('a problem is reported where the pages say', () {
    final button = File('lib/shared/widgets/report_problem_button.dart')
        .readAsStringSync();
    expect(button, contains("'Report a problem'"));
    for (final page in [terms, support]) {
      expect(page, contains('Report a problem'));
      expect(page, contains('3 days after'));
    }
  });
}

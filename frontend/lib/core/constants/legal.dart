import 'package:url_launcher/url_launcher.dart';

/// The published Terms and Privacy Policy (frontend/web/terms, /privacy).
class Legal {
  Legal._();

  /// Version shown at the top of both pages. Raise it together with them: it
  /// is stored with each registration as what the user agreed to.
  static const String version = '1.2';

  static Future<void> openTerms() => _open('https://faster-app.org/terms/');
  static Future<void> openPrivacy() => _open('https://faster-app.org/privacy/');

  static Future<void> _open(String url) async {
    await launchUrl(Uri.parse(url), mode: LaunchMode.externalApplication);
  }
}

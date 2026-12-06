import 'package:flutter/foundation.dart' show kIsWeb, kReleaseMode;

class AppConfig {
  AppConfig._();

  // Everything in a Flutter build is public, so configuration is compiled in
  // and never read from a bundled file that could contain secrets.
  // Override with: flutter run --dart-define=BACKEND_URL=http://10.0.2.2:8080
  static const String _backendOverride = String.fromEnvironment('BACKEND_URL');

  static String get backendUrl {
    if (_backendOverride.isNotEmpty) return _backendOverride;
    if (!kReleaseMode) return 'http://localhost:8080';
    // nginx serves the web app and the API from the same origin.
    return kIsWeb ? Uri.base.origin : 'https://faster-app.org';
  }

  static const double defaultDeliveryFee = 2.00;
  static const double searchRadiusKm = 5.0;
}

import 'dart:async' show StreamSubscription;
import 'dart:io' show Platform;
import 'package:firebase_messaging/firebase_messaging.dart';
import 'package:flutter/foundation.dart'
    show
        TargetPlatform,
        debugPrint,
        defaultTargetPlatform,
        kIsWeb,
        visibleForTesting;
import '../constants/api_constants.dart';
import 'api_service.dart';

/// PushNotificationService — Phase 4 (FCM)
/// ────────────────────────────────────────────────────
/// Purely ADDITIVE alongside the existing WebSocket
/// (real-time while app is open) and Twilio (WhatsApp/SMS)
/// channels — this adds actual OS-level push notifications
/// that arrive even when the app is closed/backgrounded.
///
/// Call [initialize] right after each successful login —
/// it requests permission, gets the device's FCM token,
/// registers it with the backend, and sets up listeners for
/// incoming pushes (foreground + tap-to-open).
class PushNotificationService {
  PushNotificationService._();
  static final PushNotificationService instance = PushNotificationService._();

  String? _currentToken;

  /// Listeners wired by [initialize]. Kept so a later [initialize] (the
  /// next login in the same app process) replaces them instead of stacking
  /// a second set, which would handle every push twice.
  final List<StreamSubscription<dynamic>> _subscriptions = [];

  /// Changes whenever listeners are replaced or removed, so slow setup work
  /// can tell that it belongs to an earlier login.
  int _session = 0;

  /// Called after every login. Wrapped so any failure here
  /// (permission denied, unsupported platform, etc.) can
  /// NEVER block login or break the rest of the app — push
  /// notifications are a nice-to-have, not a requirement.
  ///
  /// Safe to call repeatedly: listeners from an earlier call are
  /// cancelled first, so only the latest callbacks are ever active.
  Future<void> initialize({
    required void Function(Map<String, dynamic> data) onNotificationTap,
    // Despite the name, this fires for every message this class sees —
    // foreground, background-tap, and cold-start-tap alike (see each
    // call site below) — not just the foreground one. Logging only the
    // foreground path left a gap: a notification the user received
    // while the app was backgrounded or closed, then tapped, would open
    // its target screen but never appear in the notification center's
    // history.
    void Function(RemoteMessage message)? onForegroundMessage,
  }) async {
    _cancelSubscriptions();
    try {
      final messaging = FirebaseMessaging.instance;

      final settings = await messaging.requestPermission(
        alert: true,
        badge: true,
        sound: true,
      );

      if (settings.authorizationStatus == AuthorizationStatus.denied) {
        debugPrint('⚠️ Push notification permission denied by user');
        return;
      }

      // iOS hides notifications while the app is open unless asked not to.
      await messaging.setForegroundNotificationPresentationOptions(
        alert: true,
        badge: true,
        sound: true,
      );

      // Cancelled again here, with no await between this and the listen()
      // calls below, so two overlapping initialize() calls still end up
      // with exactly one set of listeners.
      _cancelSubscriptions();
      final session = _session;

      // ─── Token can rotate — re-register when it does ─
      _subscriptions.add(messaging.onTokenRefresh.listen((newToken) {
        _registerToken(newToken);
      }));

      // ─── Foreground messages ──────────────────────────
      // The OS doesn't show a system notification banner
      // automatically while the app is open — that's normal
      // FCM behavior. For now this just logs; a nicer
      // in-app banner can be added later without touching
      // any of the backend/registration logic above.
      _subscriptions
          .add(FirebaseMessaging.onMessage.listen((RemoteMessage message) {
        debugPrint('📬 Foreground push: ${message.notification?.title}');
        _logMessage(message, onForegroundMessage);
      }));

      // ─── User tapped a notification (app was in background) ─
      _subscriptions.add(
          FirebaseMessaging.onMessageOpenedApp.listen((RemoteMessage message) {
        _logMessage(message, onForegroundMessage);
        onNotificationTap(message.data);
      }));

      // ─── App was fully closed, opened via notification tap ─
      final initialMessage = await messaging.getInitialMessage();
      if (initialMessage != null) {
        _logMessage(initialMessage, onForegroundMessage);
        onNotificationTap(initialMessage.data);
      }

      // ─── Get and register the device token ──────────
      // Last, because on iOS it can take a while: Firebase has no token
      // until Apple has issued one, and asking earlier throws.
      if (!kIsWeb && defaultTargetPlatform == TargetPlatform.iOS) {
        if (!await waitForApnsToken(messaging.getAPNSToken)) {
          // Apple is slow (weak network): try again later instead of
          // leaving this phone without notifications until the next login.
          _retryRegistration(messaging, session);
          return;
        }
      }
      final token = await messaging.getToken();
      // Signed out, or signed in as someone else, while waiting.
      if (token != null && session == _session) {
        await _registerToken(token);
      }
    } catch (e) {
      debugPrint('⚠️ Push notification setup failed: $e');
    }
  }

  /// Waits until Apple has issued this device's push token. Gives up after
  /// [attempts]: if it arrives later, onTokenRefresh registers the device.
  @visibleForTesting
  static Future<bool> waitForApnsToken(
    Future<String?> Function() readToken, {
    int attempts = 10,
    Duration interval = const Duration(seconds: 1),
  }) async {
    for (var i = 0; i < attempts; i++) {
      if (await readToken() != null) return true;
      await Future<void>.delayed(interval);
    }
    return false;
  }

  /// Guarded on its own: each call site here runs well after
  /// initialize()'s own try/catch has already returned, so an exception
  /// in the caller's callback would otherwise surface as an uncaught
  /// async error instead of being swallowed like every other failure in
  /// this class.
  void _logMessage(RemoteMessage message,
      void Function(RemoteMessage message)? onForegroundMessage) {
    try {
      onForegroundMessage?.call(message);
    } catch (e) {
      debugPrint('⚠️ onForegroundMessage callback failed: $e');
    }
  }

  /// Later attempts for a phone whose Apple token was late.
  static const List<Duration> retryDelays = [
    Duration(seconds: 30),
    Duration(minutes: 2),
    Duration(minutes: 10),
  ];

  void _retryRegistration(FirebaseMessaging messaging, int session,
      [int attempt = 0]) {
    if (attempt >= retryDelays.length) return;
    Future<void>.delayed(retryDelays[attempt], () async {
      if (session != _session) return; // Signed out meanwhile.
      try {
        if (await messaging.getAPNSToken() == null) {
          _retryRegistration(messaging, session, attempt + 1);
          return;
        }
        final token = await messaging.getToken();
        if (token != null && session == _session) {
          await _registerToken(token);
        }
      } catch (e) {
        debugPrint('⚠️ Push registration retry failed: $e');
        _retryRegistration(messaging, session, attempt + 1);
      }
    });
  }

  Future<void> _registerToken(String token) async {
    try {
      _currentToken = token;
      await ApiService.instance.post(
        ApiConstants.registerDevice,
        data: {
          'fcmToken': token,
          'platform': _platformName(),
        },
      );
    } catch (e) {
      // Never let a registration failure surface to the
      // user — push is additive, not required.
      debugPrint('⚠️ Device token registration failed: $e');
    }
  }

  /// Cancels every listener wired by [initialize]. Fire-and-forget: the
  /// subscriptions stop delivering events as soon as cancel() is called.
  void _cancelSubscriptions() {
    _session++;
    for (final subscription in _subscriptions) {
      // ignore: discarded_futures
      subscription.cancel();
    }
    _subscriptions.clear();
  }

  /// Stops handling pushes when the server has already ended the sign-in,
  /// so it would refuse [unregister].
  void stop() {
    _cancelSubscriptions();
    _currentToken = null;
  }

  /// Called on logout — stops pushes from reaching a
  /// signed-out device, and detaches the listeners [initialize] wired so
  /// nothing is handled on behalf of the signed-out account.
  Future<void> unregister() async {
    _cancelSubscriptions();
    if (_currentToken == null) return;
    try {
      // FIX: FCM tokens can contain characters (like +, /, =)
      // that aren't safe raw in a URL query string — must be
      // percent-encoded, or Spring rejects the request with a
      // 400 "bad syntax" error before it even reaches our code.
      final encodedToken = Uri.encodeComponent(_currentToken!);
      await ApiService.instance
          .delete('${ApiConstants.unregisterDevice}?fcmToken=$encodedToken');
    } catch (e) {
      debugPrint('⚠️ Device token unregistration failed: $e');
    } finally {
      _currentToken = null;
    }
  }

  String _platformName() {
    if (kIsWeb) return 'WEB';
    if (Platform.isAndroid) return 'ANDROID';
    if (Platform.isIOS) return 'IOS';
    return 'UNKNOWN';
  }
}

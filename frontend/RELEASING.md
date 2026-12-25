# Releasing the apps

## Version and build number

`pubspec.yaml` holds `version: <name>+<build>`, e.g. `1.0.0+1`.

- **Google Play** refuses an upload whose build number (versionCode) was used
  before. Raise the number after `+` for **every** upload, even a test build:
  `1.0.0+1` → `1.0.0+2`. Raise the name (`1.0.1`) when users should see a new
  version.
- **iPhone / TestFlight** builds get their build number from the GitHub run
  number automatically (`.github/workflows/ios-testflight.yml`), so only the
  version name matters there.

## Android (Google Play)

Needs `android/key.properties` and the upload keystore (kept outside the
repository, see the keys folder).

```
flutter build appbundle --release
```

or, without editing pubspec.yaml, `flutter build appbundle --release --build-number=<next number>`.
Upload `build/app/outputs/bundle/release/app-release.aab` in Play Console.

Play Console asks why the app uses a **location foreground service**: while a
driver carries an order, the customer follows them on a map, also when the
driver's phone is locked. It starts when the driver presses Picked Up and stops
at Mark Delivered.

## iPhone (TestFlight)

GitHub → Actions → **iOS TestFlight** → Run workflow (branch `main`).

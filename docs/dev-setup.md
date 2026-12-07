# Development setup

## Flutter and Android

This setup was verified on Linux with Flutter **3.50.2 stable** (Dart 3.14.2), installed at `/home/coreys/sdk/flutter` from the official Linux stable archive. Add `/home/coreys/sdk/flutter/bin` to `PATH` to use `flutter` and `dart` directly. Flutter analytics are disabled for local commands with `FLUTTER_SUPPRESS_ANALYTICS=true`.

Android development uses the SDK at `/home/coreys/Android/Sdk`. Flutter doctor requires Android SDK 36 and Build Tools 28.0.3; the Gradle build also installs Build Tools 36 and CMake 3.22.1. Legacy Android keeps its pinned NDK 29.0.13113456 and CMake 3.31.6. Install the Flutter doctor packages and accept licenses with:

```sh
export ANDROID_HOME="$HOME/Android/Sdk"
export PATH="$PATH:$HOME/sdk/flutter/bin"
sdkmanager --sdk_root="$ANDROID_HOME" 'platforms;android-36' 'build-tools;28.0.3'
flutter doctor --android-licenses
```

The Flutter Android app has minSdk 28 and applicationId `com.scribegoblin.flutter` so it can be installed alongside the legacy Kotlin app (`com.scribegoblin`) on the same AVD. The iOS deployment target is 17.0.

Run the app checks from `app/`:

```sh
flutter pub get
dart run build_runner build --delete-conflicting-outputs
flutter analyze
flutter test
flutter build apk --debug
```

The Flutter SDK is available at [flutter.dev](https://docs.flutter.dev/get-started/install). The public repo can use free macOS GitHub Actions minutes for later iOS simulator work; concurrency limits apply. No signing or Apple Developer account is needed for simulator builds.

## Legacy Android

The Kotlin reference app remains in `legacy-android/` and builds with `cd legacy-android && ./gradlew assembleDebug`. Its applicationId remains `com.scribegoblin`.

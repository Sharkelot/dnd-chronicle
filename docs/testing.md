# Testing

Run `flutter analyze` and `flutter test` from `app/`. Android integration runs on the `chronicle34` AVD with `scripts/run_e2e_android.sh`; set `ANDROID_SERIAL` when an emulator is already running. The Flutter integration suite uses the fake recorder by default; run it again with `REAL_RECORDER=true` for the native recorder path. CI runs both paths. iOS simulator runs with `scripts/run_e2e_ios.sh` on macOS. Android artifacts include a legacy `dnd-chronicle-e2e/1` manifest, logs, and screenshot.

The iOS integration test calls each native engine's `nativeSmoke` method to verify the linked engine version/symbol without model files; this does not exercise model inference.

CI runs Android on Linux and simulator builds/tests on macOS. Standard GitHub-hosted runner usage is free for public repositories. GitHub currently caps standard macOS concurrency at 5 jobs for Free, Pro, and Team accounts (50 for Enterprise); the cap is shared with GitHub-hosted larger macOS runners. High demand can delay macOS starts. See [GitHub Actions billing](https://docs.github.com/en/actions/concepts/billing-and-usage) and [Actions limits](https://docs.github.com/en/actions/reference/limits). Do not treat a queued or cancelled workflow as a passing iOS check.

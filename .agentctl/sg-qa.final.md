## REPORT

- Updated Android AAC decode to use `MediaCodec` output PCM encoding, preserve float samples correctly, validate decoded PCM dimensions, and set explicit Whisper long-audio/thread parameters. Added a QA assertion that the 600-second AAC yields about 9.6 million 16 kHz samples.
- Android APK build passed: `HOME=/tmp/sgqa-home GRADLE_USER_HOME=/tmp/sg-gradle PUB_CACHE=/tmp/sg-pub-cache ANDROID_HOME=/home/coreys/Android/Sdk JAVA_TOOL_OPTIONS=-Duser.home=/tmp/sgqa-home /tmp/sg-qa-flutter/bin/flutter build apk --debug` — `Built build/app/outputs/flutter-apk/app-debug.apk`.
- `rtk proxy env HOME=/tmp/sgqa-home PUB_CACHE=/home/coreys/.pub-cache ANDROID_HOME=/home/coreys/Android/Sdk FLUTTER_SUPPRESS_ANALYTICS=true /tmp/sg-qa-flutter/bin/flutter test` — passed, 15 tests. `flutter analyze` remains red on pre-existing `app/integration_test/app_test.dart:32` (`FakeModelManager` is not assignable to `AppModelManager`). Shell syntax, evaluator byte compilation, JSON parsing, and `git diff --check` passed.
- Full real-audio QA did not run: `chronicle34` emulator launch exits with `A snapshot operation for 'chronicle34' is pending and timeout has expired`. Therefore post-fix WER, transcription time, cloud notes, and Gemma scores are unavailable. Prior baseline remains 559 words / 93.789% WER; host control was 12.233%. Evaluation JSON and QA doc record this limitation. The x86 emulator's prior local 1.5B notes timing remains only a limitation; it was not rerun.
- `ctxpack identify/build` could not write `/home/coreys/.cache/ctxpack/graph.json` (read-only filesystem). `git add` and commit were blocked because `.git/worktrees/sg-qa/index.lock` is read-only. No commit was created.
- Gemma model endpoints at 18080 and 18082 were queried only for model identity; no generation or judging request was sent.

## Lessons

- Decoded Android PCM encoding constants come from `AudioFormat`; `MediaFormat.KEY_PCM_ENCODING` supplies the decoder output format value.
- Android APK builds in this sandbox need writable `GRADLE_USER_HOME`, `PUB_CACHE`, and Java `user.home` paths.

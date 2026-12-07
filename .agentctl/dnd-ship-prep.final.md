# Phase C — Scribe Goblin 0.3.0-beta ship prep

## REPORT

### Files changed

- `app/build.gradle.kts`: versionName `0.3.0-beta`, versionCode `4`.
- `ModelManager.kt` and `ModelsScreen.kt`: show Failed / Retry actions only when the notes model file exists. Failed downloads retain Download and the error message.
- `README.md`: documents the llama.cpp/Qwen migration, upgrade behavior, model readiness UI, build prerequisites, emulator test model and timing, and license facts.
- `PRIVACY.md`: updates the runtime model filename, Hugging Face URL, size, and licenses; local zero-telemetry/data-flow claims remain unchanged.
- No third-party notices file exists in this repository.

### Commits

- `2daa97c` — fix: gate failed model retry on existing file
- `c572659` — docs: describe llama.cpp notes migration
- `af09c4c` — chore: bump version to 0.3.0-beta
- No push performed.

### Verification

- `./gradlew :app:testDebugUnitTest` — **BUILD SUCCESSFUL** (26 actionable tasks; 14 executed, 12 up-to-date).
- `./gradlew assembleDebug` — **BUILD SUCCESSFUL** for arm64-v8a and x86_64 (42 actionable tasks; 9 executed, 33 up-to-date).
- `./scripts/run_e2e.sh` — **14 passed, 0 failed, 0 skipped**, `BUILD SUCCESSFUL`, 17m32s (1021.48 s). Artifacts: `build/e2e-artifacts/20261207-073206`.
- Debug APK: `app/build/outputs/apk/debug/app-debug.apk`, **111,486,786 bytes**.
- `git diff --check` — passed.
- `ctxpack identify` / `build` completed. `rag-query --json --all` queried `codebase`; `ctxpack sync` ingested 6 files. `graphify explain` / `path` unavailable because this repo has no `graphify-out/graph.json`.

### Open questions

- Production Qwen2.5 1.5B model performance and memory use on a phone remain unmeasured. The emulator real-engine tests use the 0.5B test model; its roughly two-minute transcript chunk took about six minutes on x86_64.

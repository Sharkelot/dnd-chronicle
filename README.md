# Scribe Goblin (beta 0.3.0)

Scribe Goblin — record your D&D 5e/5.5 sessions; tabletop RPG session notes. It records long sessions,
transcribes them and writes notes for the whole session plus per-player notes. **Local-first:** it works out
of the box with no account and no API keys, and in the default local mode your audio, transcripts and notes
never leave your device. See [PRIVACY.md](PRIVACY.md).

## Release notes 0.2.0-beta

- Renamed to **Scribe Goblin** (from D&D Chronicle).
- **BREAKING:** new application id `com.scribegoblin` — sideloaded 0.1.0 betas must be uninstalled and
  reinstalled. App data does not carry over, so export anything you want to keep before upgrading.

## Engine migration (0.3.0-beta)

Local notes now use **llama.cpp b13032**, built from source, with the ungated
[Qwen2.5-1.5B-Instruct-GGUF](https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF) model in Q4_K_M
format (`qwen2.5-1.5b-instruct-q4_k_m.gguf`, 1,117,320,736 bytes, about 1.1 GB). This replaces
MediaPipe tasks-genai and its 1.6 GB `.task` model, which was incompatible with the tasks-genai runtime.
The old `llm.task` file is deleted automatically. Upgrade users must download the notes model again.

After download, the model card shows **Checking model…** and only shows **Ready ✓** after an on-device
test generation succeeds. If it fails, the card offers **Retry**, **Re-download**, and **Switch to Cloud**.

## Features

- **Record** multi-hour sessions in a foreground service (works with the screen off). Pause/resume, and an
  automatic pause when a phone call takes the microphone. Audio is AAC, mono, 16 kHz, 32 kbps (~14 MB/hour),
  saved as 10-minute segments, so a crash or a killed app loses at most the current segment. After a crash the
  session is marked paused — tap Resume to continue; recording never restarts on its own (Android 14 forbids
  starting a microphone service from the background).
- **Library:** list, search (title + notes), rename and delete sessions.
- **Transcribe:**
  - *Local (default):* on-device speech recognition with [Vosk](https://alphacephei.com/vosk/)
    (small English model, ~40 MB, downloaded on first use).
  - *Cloud (optional):* any OpenAI-compatible `/audio/transcriptions` endpoint (OpenAI, a LAN whisper server, …).

  Each 10-minute segment is one chunk and is saved as soon as it is transcribed, so an interrupted job resumes
  where it stopped. Speaker labels are manual: edit the transcript text.
- **Notes:**
  - *Local (default):* an on-device LLM via llama.cpp (Qwen2.5-1.5B-Instruct, Q4_K_M, ~1.1 GB,
    downloaded on first use).
  - *Cloud (optional):* any OpenAI-compatible `/chat/completions` endpoint.

  Produces session notes (Summary, Scenes, NPCs, Locations, Plot threads, Decisions, Loot) and one note per
  participant (`Player: Character`, one per line). All notes are editable markdown.
- **Your data:** export a session (zip with JSON, markdown and audio) or the whole library (JSON and markdown) to
  any location you pick. Delete a session, or wipe everything. No analytics, telemetry or crash reporting.

## D&D knowledge pack

The app includes a 508-entry vocabulary pack for D&D rules terms, common creatures and spells, and bare proper
names. It helps notes prompts retain relevant terminology and offers reviewable transcript suggestions. Suggestions
never apply automatically; saved edits keep the original recognized transcript available through **Restore original
transcript**. Matching uses normalized edit distance up to 0.22 for terms at least five characters long, ignores
short/common words, and offers at most three suggestions at a time.

Rules vocabulary is based on the official [System Reference Document 5.2](https://www.dndbeyond.com/srd), licensed
under CC-BY-4.0. The app includes this required attribution:

> This work includes material from the System Reference Document 5.2 (“SRD 5.2”) by Wizards of the Coast LLC, available at https://www.dndbeyond.com/srd. The SRD 5.2 is licensed under the Creative Commons Attribution 4.0 International License, available at https://creativecommons.org/licenses/by/4.0/legalcode.

The pack contains vocabulary from the official [System Reference Document 5.2](https://www.dndbeyond.com/srd), licensed under CC-BY-4.0. Its SRD attribution appears in the app. The app uses glossary terms as notes-prompt hints and offers transcript suggestions for review; suggestions never apply automatically.

Rebuild the pack (downloads the pinned official SRD 5.2 PDF, checks its SHA-256, needs Poppler `pdftotext`):
`python3 scripts/knowledge_pack/build.py` → `app/src/main/assets/knowledge/dnd-glossary-v1.json`, validated by `scripts/knowledge_pack/check_pack.py`.

### Local vs cloud quality (the tradeoff)

| | Local (default) | Cloud (optional) |
|---|---|---|
| Privacy | Nothing leaves the device | Audio and/or transcript go to the endpoint you configure |
| Cost | Free after the model download | Whatever your provider charges |
| Transcription | Vosk small model: understandable, but misses words, names and fantasy terms; English only | Whisper-class models are much more accurate |
| Notes | 1.5B model, 4K-token window: the transcript is summarised in pieces, then merged. Expect a decent summary but missed details, occasional made-up facts, and weaker per-player notes | Large models give much better structure and recall |
| Speed | Transcription is slower than real time on mid-range phones; notes for a 4-hour session can take a long time. Plug the phone in | Depends on network and provider |
| Requirements | arm64 phone; ~2 GB free storage; 6 GB+ RAM recommended for local notes | Internet |

You can mix modes: for example, local transcription with cloud notes (only the transcript text is sent), or the reverse.

## Install the beta

1. Get `app-debug.apk` (see Build below) or a release APK.
2. On the phone, allow "Install unknown apps" for your file manager or browser, then open the APK.
   Or, with USB debugging on: `adb install -r app/build/outputs/apk/debug/app-debug.apk`.
3. Requirements: Android 9 (API 28) or newer, 64-bit ARM (arm64-v8a); this covers virtually every phone from the last several years.

## First run

1. The app opens the **Models** screen. Download the **speech model** (~40 MB) and, preferably on Wi-Fi, the
   **notes model** (~1.1 GB). Both downloads resume if interrupted and are checked against pinned SHA-256 hashes.
2. Tap **+** to start recording; allow the microphone and notification permissions.
3. Stop the recording, open the session, add participants (`Alice: Thorin`, one per line), then tap
   **Transcribe**. Notes are generated automatically after transcription (or tap **Generate notes**).
4. Optional: **Settings → Cloud** lets you set a base URL (e.g. `https://api.openai.com/v1` or
   `http://192.168.1.10:8000/v1`), an API key and model names, then switch transcription and/or notes to Cloud.

## Build

Requirements: JDK 17+ (built with 21) and an Android SDK with `platforms;android-35`, `build-tools;35.0.0`,
NDK `29.0.13113456`, and CMake `3.31.6`. The first build fetches the pinned llama.cpp source.

```sh
echo "sdk.dir=$HOME/Android/Sdk" > local.properties   # or export ANDROID_HOME
./gradlew assembleDebug             # -> app/build/outputs/apk/debug/app-debug.apk
```

### Release signing (keystore is never committed)

```sh
keytool -genkeypair -v -keystore ~/keys/chronicle-release.jks -alias chronicle -keyalg RSA -keysize 4096 -validity 10000
```

Then add the following to `~/.gradle/gradle.properties` (your user file, not the repo):

```properties
CHRONICLE_STORE_FILE=/home/you/keys/chronicle-release.jks
CHRONICLE_STORE_PASSWORD=...
CHRONICLE_KEY_ALIAS=chronicle
CHRONICLE_KEY_PASSWORD=...
```

Run `./gradlew assembleRelease`. Without these properties the release build is signed with the debug key, which
is fine for beta sideloading but not for Play. `*.jks` and `*.keystore` are git-ignored.

## Testing

Public verification commands:

```sh
./gradlew assembleDebug
./gradlew testDebugUnitTest
./scripts/run_e2e.sh
```

The instrumented end-to-end suite runs on the `chronicle34` emulator and uses `scripts/mock_openai.py` for
cloud-mode tests. Real-engine emulator tests use a 0.5B test GGUF. The production 1.5B model has not yet been
validated on a phone. A smoke run processing one roughly two-minute transcript chunk took about six minutes
on the x86_64 emulator with the 0.5B model; phone performance is unmeasured. The emulator test build includes
x86_64 because Vosk's arm64 code crashes under ARM translation.

QA/evaluation methodology—including the Gemma judge harness, real-audio QA, design audit, and knowledge-pack
curation—lives in a private companion repository, available to beta testers on request.

## Project layout

`app/src/main/java/com/scribegoblin/`: `record/` (recording service), `transcribe/` (Vosk, OpenAI, transcription
service), `notes/` (local and cloud LLM clients, map-reduce notes pipeline), `models/` (model downloads),
`data/` (Room), `settings/` (encrypted settings), `export/` (zip export), `ui/` (Compose screens).

## License

Source public for audit; [PolyForm Noncommercial 1.0.0](LICENSE) — build your own, do not copy ours.
The app builds [llama.cpp](https://github.com/ggml-org/llama.cpp) (MIT) from source. The Qwen2.5 model
(Apache-2.0) is downloaded at runtime and is not included in the app package.

## Not in this beta

Play Store publishing, payments, cloud sync, accounts, iOS, automatic speaker diarization, non-English local models.

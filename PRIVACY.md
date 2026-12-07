# Scribe Goblin — Privacy

> The details below describe the legacy Android implementation in `legacy-android/`. The Flutter app is under development and may not yet provide every listed feature. Review this notice as Flutter capabilities are added.

Short version: **everything stays on your phone.** In the default local mode your audio, transcripts and notes
**never leave the device**. There is no account, no server of ours, and no analytics, telemetry, advertising or
crash reporting of any kind.

## What is stored, and where

All of it is in the app's private storage (`/data/data/com.scribegoblin/`), which other apps can't read.

| Data | Location | Format |
|---|---|---|
| Session audio | `files/sessions/<session id>/seg_NNN.m4a` | AAC, 10-minute segments |
| Sessions, participants, transcripts, session notes, per-player notes | `databases/scribe-goblin.db` | SQLite (Room) |
| Settings: local/cloud mode, cloud base URL, **API key**, model names | `shared_prefs/scribe-goblin-settings.xml` | Encrypted with EncryptedSharedPreferences (AES-256-GCM values, AES-256-SIV keys), with the master key held in the Android Keystore. Never stored in plain text and never logged |
| Downloaded models | `files/models/` (Vosk speech model, `llm.gguf` notes model) | Public model files, no personal data |

Android backup is disabled (`allowBackup=false`, and the data-extraction rules exclude everything), so none of this goes to Google
Drive or device-to-device transfer. The app never writes to shared storage on its own: exports go only where you choose.

## When the app uses the network

1. **Model downloads (both modes), only when you tap Download:**
   - `https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip` (speech model)
   - `https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/91cad51170dc346986eccefdc2dd33a9da36ead9/qwen2.5-1.5b-instruct-q4_k_m.gguf` (notes model, 1,117,320,736 bytes, about 1.1 GB; Apache-2.0)

   These are plain file downloads. No audio, transcript, note or identifier is sent, but like any download the
   host sees your IP address and a standard HTTP user agent. Files are checked against pinned SHA-256 hashes.
2. **Cloud mode (optional, off by default).** Only if you switch a step to Cloud in Settings and configure an endpoint:
   - *Cloud transcription:* each audio segment is uploaded to `<your base URL>/audio/transcriptions`.
   - *Cloud notes:* transcript text (and the participant names you entered) is sent to `<your base URL>/chat/completions`.

   Data goes only to the endpoint you entered, authenticated with your own API key. That provider's privacy policy
   then applies. If you point it at a server on your own network (e.g. a local whisper server), nothing leaves your
   network. Plain `http://` is allowed so LAN servers work; use `https://` for anything on the internet.

In local mode (the default for both steps) the app makes no network requests apart from the model downloads above.

Local notes run with llama.cpp, built into the app from source under the MIT license. The model itself is downloaded
only when requested and is not bundled in the app.

## Your controls

- **Export:** a session exports as a zip (`session.json`, `transcript.md`, `notes.md`, `players/*.md`, and the audio
  segments); the whole library exports as JSON and markdown. You choose where the file is saved.
- **Delete a session:** removes its database rows (transcript, notes, player notes) and its audio folder.
- **Wipe all data (Settings):** first asks Android to clear app storage. If Android refuses, the app closes and deletes
  the Room database (including its WAL/SHM files), encrypted settings, their Android Keystore master key, and the
  files, cache and no-backup directories. It reports any deletion failures and restarts after you acknowledge the
  result. A successful Android clear is performed by the OS; fallback deletion cannot guarantee removal of storage
  blocks managed by flash storage hardware.
- **Uninstall:** Android deletes all of the above.

## Permissions

| Permission | Why |
|---|---|
| `RECORD_AUDIO`, `FOREGROUND_SERVICE_MICROPHONE` | Record sessions, including with the screen off |
| `FOREGROUND_SERVICE_DATA_SYNC`, `WAKE_LOCK` | Keep long recordings, transcription and notes generation running |
| `POST_NOTIFICATIONS` | Show recording and progress notifications, with pause and stop buttons |
| `INTERNET` | Model downloads and the optional cloud mode only |

## Contact

Beta software, provided as-is. Report issues to the developer through the channel you received the beta from.

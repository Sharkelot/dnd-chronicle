# D&D Chronicle

Android app that records long D&D sessions, transcribes them, and generates
notes for the whole session plus per-player notes. Local-first: players and DMs
keep control of their data (export, delete, no telemetry, bring-your-own API
keys). Designed to be sellable on Google Play.

## Product scope (beta)

- Record multi-hour sessions: foreground service, pause/resume, screen-off safe,
  battery-friendly encoding, resumable after interruptions.
- Session library: list, rename, search recordings and notes.
- Transcription: pluggable transcriber; MVP implementation targets any
  OpenAI-compatible `/audio/transcriptions` endpoint (works with local whisper
  servers and cloud), with chunking for long audio and progress UI.
- Notes: after transcription, generate (a) session notes — summary, scenes,
  NPCs, locations, plot threads, decisions, loot — and (b) per-player notes
  keyed by participant/character, via an OpenAI-compatible chat endpoint with a
  user-supplied key. Notes are editable markdown.
- Data control: export everything (markdown/JSON/zip), delete per session or
  wipe all, API keys stored in Android Keystore-backed encrypted prefs, no
  analytics or telemetry.
- Beta packaging: signed build + install instructions; no Play Store upload yet.

## Status

Scaffold — implementation in progress (orchestrated build).

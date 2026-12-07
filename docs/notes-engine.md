# Phase 3 transcription and notes engines

## Transcription

The bake-off selected whisper.cpp `base.en-q8_0`, pinned at model repository revision `5359861c739e955e79d9a303bcbc70fb988958b1` with SHA-256 `a4d4a0768075e13cfd7e19df3ae2dbc4a68d37d36a7dad45e8410c9a34f8c87e`. The local `sg_stt` plugin builds whisper.cpp commit `d1be6fde11ac6e0407606b4e42fe72d34add8037` (v1.9.5) and uses Android `MediaExtractor`/`MediaCodec` to decode AAC, downmix, and resample to 16 kHz mono PCM before native inference. Segment transcripts are persisted individually, and the existing glossary correction port is applied to the recognized text.

The bake-off's suggested `whisper_ggml` 2.14.0 wrapper was resolved and inspected. It brings `ffmpeg_kit_flutter_new_min`, which bundles LGPL-3.0 FFmpeg binaries. That package is excluded because the app will not ship those FFmpeg binaries with its PolyForm Noncommercial distribution. `pubspec.lock` must remain free of `ffmpeg_kit` entries. The app builds whisper.cpp directly and uses platform decoders (`MediaCodec` on Android and `AVAudioFile`/`AVAudioConverter` on iOS), avoiding FFmpeg in the shipped app.

## Local notes

`sg_llama` wraps the legacy Android JNI/CMake engine at the pinned llama.cpp commit `845648f8a0a74c018feeb2209df046b16cb7522a`. A thin method channel is used instead of Dart FFI: it reuses the tested legacy JNI bridge and keeps model ownership, cancellation, generation, and close ordering on one native executor. The model is Qwen2.5-1.5B-Instruct Q4_K_M, pinned URL and SHA in `app/lib/core/services.dart`. The native bridge enforces ChatML, a 4096-token context, up to 768 generated tokens, and a 7000-byte input ceiling.

Both Android plugins build GGML as private static libraries and hide engine symbols by default. Their engine libraries have distinct names (`libscribegoblin_whisper.so` and `libscribegoblin_llama.so`) and do not load a shared GGML `.so`; inspection confirmed neither library exports `ggml_*`, `whisper_*`, or `llama_*` symbols. This prevents duplicate GGML symbols or filenames when both engines load in one process.

The wipe service awaits both engine close hooks before removing model files. Retry closes and awaits the local model before starting another preflight. Preflight generation identity prevents a superseded job from publishing Ready. Local note generation is gated on Ready; the OpenAI-compatible cloud client can be selected in Settings with a base URL, model name, and key stored in secure storage.

## iOS engines

The iOS CocoaPods script phases fetch and verify the same pinned whisper.cpp and llama.cpp revisions as Android, then compile static Metal enabled libraries for the active simulator/device architecture. Their GGML symbols are hidden in the final app so the two engines can coexist. Swift serializes model ownership and inference per engine, exposes cancellation and `closeAndAwait`, and the integration test calls both native smoke methods to check a linked engine version and native symbol invocation without downloading model files.

Apple Foundation Models are not wired in: they require iOS 26 and would be a separate notes backend, so they do not provide a small fallback for the pinned cross-platform llama.cpp engine.

Third-party licensing and pinned source revisions are listed in [`THIRD_PARTY_NOTICES.md`](../THIRD_PARTY_NOTICES.md).

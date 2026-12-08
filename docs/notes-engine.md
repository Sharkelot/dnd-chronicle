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

## On-device model decision and measurement status

Qwen2.5-1.5B Q4_K_M is the default unless phone data says otherwise. Keep BYO cloud as the fast path. Choose 0.5B as the low-end fallback only if judged quality holds. Qwen3-4B-Instruct Q4_K_M is a quality-ceiling option only when phone measurements justify its roughly 2.5 GB download and RAM cost. No comparative owner-phone results or model-quality judgment are recorded yet.

Owner estimates put 1.5B at 6–15 tok/s on mid-range CPUs, roughly 3–10 minutes for 3–5 map chunks capped at 768 tokens; 0.5B is estimated 2–3x faster. These are not measurements from this app. Llama 3.2 3B Q4 (~2.2 GB) is roughly twice the Qwen2.5-1.5B Q4_K_M download (~1.1 GB) and is expected to be slower on the same hardware, so it is not a speed upgrade.

Keep map-reduce at `n_ctx=4096`. Single-pass 32k/128k context on a phone is likely KV-cache-OOM territory, and prefill is compute-bound: a 30k-token prompt can take minutes before the first note token. Qwen3 receives `/no_think` at the end of each user message; the Dart local client also strips any `<think>...</think>` block before notes reach the UI.

## Native build audit

Android QA APKs now explicitly build the llama.cpp native library as CMake Release with interprocedural optimization enabled, including debug APK runs. `GGML_NATIVE=OFF` remains intentional to avoid build-host CPU assumptions. The pinned b13032 source supports `GGML_CPU_ALL_VARIANTS` with ARM dotprod/i8mm variants, but requires dynamic backend loading; the current plugin uses static private libraries, so runtime CPU variant dispatch is not enabled and the generic arm64 path is used. No sanitizer flags are enabled. Verify the actual compiler and LTO flags from Android generated compile commands before crediting performance gains.

iOS `sg_llama` builds llama.cpp from the pinned source and exposes the native model lifecycle and generation bridge. This Linux host cannot compile the iOS target; simulator and device inference still need validation with a staged model. Audit the linked engine, arm64 Release optimization, Accelerate/Metal configuration, and CPU fallback in the Xcode build before release.

## GPU backend feasibility (report only)

The pinned b13032 llama.cpp commit includes Vulkan and Metal backends. Android Vulkan is feasible for arm64 in principle, but requires Vulkan loader/headers, shader compilation, NDK integration, and device-driver validation. iOS Metal needs a native Xcode/CMake target and framework linkage absent from the stub. GPU offload should help prompt prefill most; generation remains constrained by weight bandwidth and memory. No device-specific speedup can be claimed without measurements. Neither backend is implemented.

## Phone benchmark follow-up

Run `scripts/qa/notes_device_bench.sh [-s ANDROID_SERIAL] [0.5|1.5|4]` with one connected Android phone (default model: 1.5). It downloads the selected pinned GGUF on the host, checks SHA-256, builds the app, installs the model, and runs the Flutter `NotesPipeline` against `scripts/qa/fixtures/notes-bench-transcript.txt` through the same `sg_llama` JNI engine. Output JSON and build logs go under `build/notes-device-bench/<UTC timestamp>/`. Each generation step records prompt-eval tokens and tok/s, generated tokens and tok/s, and wall time; results also include total wall time and Android process peak RSS from `VmHWM`. The native plugin builds llama.cpp as Release with IPO even for the debug APK.

Pins: Qwen2.5-0.5B Q4_K_M at revision `9217f5db79a29953eb74d5343926648285ec7e67`, SHA-256 `74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db`; Qwen2.5-1.5B Q4_K_M at revision `91cad51170dc346986eccefdc2dd33a9da36ead9`, SHA-256 `6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e`; Qwen3-4B Q4_K_M from the official Apache-2.0 `Qwen/Qwen3-4B-GGUF` repository at revision `bc640142c66e1fdd12af0bd68f40445458f3869b`, SHA-256 `7485fe6f11af29433bc51cab58009521f205840f5b4ae3a32fa7f92e8534fdf5`.

Use the physical phone for model timing comparisons. The chronicle34 AVD has 1536 MiB and is suitable only for the 0.5B script smoke test; its timing is not representative, and 1.5B/4B are not emulator benchmarks. Score note quality separately with the established Gemma judge harness before deciding whether faster 0.5B notes or higher-quality 4B notes justify changing the default. No iOS local-engine equivalent exists yet, and simulator speed would not represent a phone.

Third-party licensing and pinned source revisions are listed in [`THIRD_PARTY_NOTICES.md`](../THIRD_PARTY_NOTICES.md).

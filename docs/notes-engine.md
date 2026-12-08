# Phase 3 transcription and notes engines

## Transcription

The bake-off selected whisper.cpp `base.en-q8_0`, pinned at model repository revision `5359861c739e955e79d9a303bcbc70fb988958b1` with SHA-256 `a4d4a0768075e13cfd7e19df3ae2dbc4a68d37d36a7dad45e8410c9a34f8c87e`. The local `sg_stt` plugin builds whisper.cpp commit `d1be6fde11ac6e0407606b4e42fe72d34add8037` (v1.9.5) and uses Android `MediaExtractor`/`MediaCodec` to decode AAC, downmix, and resample to 16 kHz mono PCM before native inference. Segment transcripts are persisted individually, and the existing glossary correction port is applied to the recognized text.

The bake-off's suggested `whisper_ggml` 2.14.0 wrapper was resolved and inspected. It brings `ffmpeg_kit_flutter_new_min`, which bundles LGPL-3.0 FFmpeg binaries. That package is excluded because the app will not ship those FFmpeg binaries with its PolyForm Noncommercial distribution. `pubspec.lock` must remain free of `ffmpeg_kit` entries. The app builds whisper.cpp directly and uses platform decoders (Android `MediaCodec`; iOS implementation is still pending), avoiding FFmpeg in the shipped app.

## Local notes

`sg_llama` wraps the legacy Android JNI/CMake engine at the pinned llama.cpp commit `845648f8a0a74c018feeb2209df046b16cb7522a`. A thin method channel is used instead of Dart FFI: it reuses the tested legacy JNI bridge and keeps model ownership, cancellation, generation, and close ordering on one native executor. The model is Qwen2.5-1.5B-Instruct Q4_K_M, pinned URL and SHA in `app/lib/core/services.dart`. The native bridge enforces ChatML, a 4096-token context, up to 768 generated tokens, and a 7000-byte input ceiling.

Both Android plugins build GGML as private static libraries and hide engine symbols by default. Their engine libraries have distinct names (`libscribegoblin_whisper.so` and `libscribegoblin_llama.so`) and do not load a shared GGML `.so`; inspection confirmed neither library exports `ggml_*`, `whisper_*`, or `llama_*` symbols. This prevents duplicate GGML symbols or filenames when both engines load in one process.

The wipe service awaits both engine close hooks before removing model files. Retry closes and awaits the local model before starting another preflight. Preflight generation identity prevents a superseded job from publishing Ready. Local note generation is gated on Ready; the OpenAI-compatible cloud client can be selected in Settings with a base URL, model name, and key stored in secure storage.

## Current platform limit

Android has the real local whisper and llama.cpp implementations. Both iOS plugin classes currently return unavailable for inference; iOS uses the cloud notes engine when selected, and local transcription/notes are not yet available. The iOS plugins and podspecs have not been compiled on this Linux host.

## On-device model decision and measurement status

Default to Qwen2.5-1.5B Q4_K_M unless data says otherwise; keep BYO cloud as the fast path. Choose 1.5B when a mid-range phone completes a 10-minute session within 15 minutes and Gemma judges quality acceptable. Otherwise, use 0.5B only if its judged quality holds. Qwen3-4B-Instruct Q4_K_M is a quality-ceiling candidate only if phone measurements justify its download and RAM cost. These defaults are pending owner phone data. This checkout has no valid comparative AVD run or model-quality judgment to report. The existing AVD has 1536 MiB RAM; the previously observed 47-minute incomplete 1.5B run is not representative. The emulator benchmark remains 0.5B vs 1.5B; 4B will not fit.

Owner estimates put 1.5B at 6–15 tok/s on mid-range CPUs, roughly 3–10 minutes for 3–5 map chunks capped at 768 tokens; 0.5B is estimated 2–3x faster. These are not measurements from this app. Llama 3.2 3B Q4 (~2.2 GB) is roughly twice the Qwen2.5-1.5B Q4_K_M download (~1.1 GB) and is expected to be slower on the same hardware, so it is not a speed upgrade.

Keep map-reduce at `n_ctx=4096`. Single-pass 32k/128k context on a phone is likely KV-cache-OOM territory, and prefill is compute-bound: a 30k-token prompt can take minutes before the first note token. Qwen3 templates support `/no_think` as a user-message suffix, but the current JNI bridge constructs ChatML itself and does not add the directive or filter thinking output. Do not evaluate Qwen3 with it until `/no_think` is implemented and tested.

## Native build audit

Android QA APKs now explicitly build the llama.cpp native library as CMake Release with interprocedural optimization enabled, including debug APK runs. `GGML_NATIVE=OFF` remains intentional to avoid build-host CPU assumptions. The pinned b13032 source supports `GGML_CPU_ALL_VARIANTS` with ARM dotprod/i8mm variants, but requires dynamic backend loading; the current plugin uses static private libraries, so runtime CPU variant dispatch is not enabled and the generic arm64 path is used. No sanitizer flags are enabled. Verify the actual compiler and LTO flags from Android generated compile commands before crediting performance gains.

iOS `sg_llama` remains a stub; there is no llama.cpp build to audit. When implementing it, use the same pinned GGUF and engine commit, arm64 Release `-O3`, Accelerate and Metal where supported, plus a CPU fallback. The Flutter project has Debug/Release configurations, but no iOS local notes engine is implemented and this Linux host cannot compile the iOS target.

## GPU backend feasibility (report only)

The pinned b13032 llama.cpp commit includes Vulkan and Metal backends. Android Vulkan is feasible for arm64 in principle, but requires Vulkan loader/headers, shader compilation, NDK integration, and device-driver validation. iOS Metal needs a native Xcode/CMake target and framework linkage absent from the stub. GPU offload should help prompt prefill most; generation remains constrained by weight bandwidth and memory. No device-specific speedup can be claimed without measurements. Neither backend is implemented.

## Phone benchmark follow-up

The physical-device ADB benchmark script, committed transcript fixture, model download/checksum pins for all three candidates, and prompt-eval/generation/RSS reporting remain to be implemented. The required iOS equivalent follows the real iOS engine; simulator speed is not device-representative.

Third-party licensing and pinned source revisions are listed in [`THIRD_PARTY_NOTICES.md`](../THIRD_PARTY_NOTICES.md).

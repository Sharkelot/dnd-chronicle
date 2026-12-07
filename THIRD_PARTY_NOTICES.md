# Third-party notices

## whisper.cpp

The Android transcription engine uses [whisper.cpp](https://github.com/ggml-org/whisper.cpp), commit `d1be6fde11ac6e0407606b4e42fe72d34add8037` (v1.9.5), licensed under the MIT License. Its bundled GGML source is statically linked into the private `sg_stt` native library. The upstream MIT license is available at [`LICENSE`](https://github.com/ggml-org/whisper.cpp/blob/d1be6fde11ac6e0407606b4e42fe72d34add8037/LICENSE).

## llama.cpp

The Android local notes engine uses [llama.cpp](https://github.com/ggml-org/llama.cpp), commit `845648f8a0a74c018feeb2209df046b16cb7522a`, licensed under the MIT License. Its bundled GGML source is statically linked into the private `sg_llama` native library. The upstream MIT license is available at [`LICENSE`](https://github.com/ggml-org/llama.cpp/blob/845648f8a0a74c018feeb2209df046b16cb7522a/LICENSE).

## FFmpeg

FFmpeg is not shipped. The evaluated `whisper_ggml` Flutter package pulls in `ffmpeg_kit_flutter_new_min`, which bundles FFmpeg under LGPL-3.0. That dependency is excluded from this PolyForm Noncommercial app; AAC decoding uses platform media APIs.

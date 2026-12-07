# Scribe Goblin transcription bake-off

## REPORT

Measured CPU-only on Linux x86_64 against the same 600-second `qa-audio/real-dnd.m4a` clip; WER reference was the YouTube final snapshot captions in `qa-audio/jL1xWl7udUk.en-orig.vtt` (1,594 words). Full detail: `docs/transcription-bakeoff.md` and `docs/bakeoff/results.json`.

| Engine/model | Wall | RTF | Peak RSS | Size | WER |
|---|---:|---:|---:|---:|---:|
| Vosk small-en-us-0.15 | 38.14 s | .0636 | 410 MiB | 39.3 MiB zip | 24.09% |
| whisper tiny.en-q5_1 | 11.94 s | .0199 | 277 MiB | 30.7 MiB | 18.51% |
| whisper tiny.en-q8_0 | 10.53 s | .0176 | 290 MiB | 41.5 MiB | 18.88% |
| whisper base.en-q5_1 | 26.01 s | .0434 | 347 MiB | 57.0 MiB | 12.48% |
| whisper base.en-q8_0 | 19.68 s | .0328 | 365 MiB | 78.0 MiB | 12.23% |

**Recommendation:** whisper.cpp `base.en-q8_0` for Android and iOS, integrated through Flutter `whisper_ggml`. It had the best WER, remains well below real time on this host, and has one native engine across both platforms. `base.en-q5_1` is the smaller fallback. Vosk's legacy Android AAR is available; its common Flutter plugin is Android-only and stale, while upstream Vosk says iOS binaries are available on request. Apple Speech is iOS-only and unmeasured here.

Pinned models (SHA-256):

- Vosk: `https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip` — `30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498`
- whisper tiny q5: `https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-tiny.en-q5_1.bin` — `c77c5766f1cef09b6b7d47f21b546cbddd4157886b3b5d6d4f709e91e66c7c2b`
- whisper tiny q8: `https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-tiny.en-q8_0.bin` — `5bc2b3860aa151a4c6e7bb095e1fcce7cf12c7b020ca08dcec0c6d018bb7dd94`
- whisper base q5: `https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-base.en-q5_1.bin` — `4baf70dd0d7c4247ba2b81fafd9c01005ac77c2f9ef064e00dcf195d0e2fdd2f`
- whisper base q8 (recommended): `https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-base.en-q8_0.bin` — `a4d4a0768075e13cfd7e19df3ae2dbc4a68d37d36a7dad45e8410c9a34f8c87e`

Commands run: `git clone --depth 1 --branch v1.9.5 https://github.com/ggml-org/whisper.cpp.git /tmp/sg-bakeoff/src/whisper.cpp`; CMake Release build with `-DGGML_NATIVE=ON`; `ffmpeg ... -ac 1 -ar 16000 -c:a pcm_s16le`; Vosk Python recognizer at 16 kHz; whisper CLI `-l en -t 8 -nt -np -otxt`; and WER script against captions. Audio/model files remained in `/tmp` or ignored `qa-audio/`.

Verification: `python3 -m py_compile scripts/bakeoff/wer.py` passed; `python3 -m json.tool docs/bakeoff/results.json` passed; WER run for base q8 returned `reference_words=1594 hypothesis_words=1518 edits=195 WER=0.12233`; identical-text self-check returned `WER=0.00000`; `git diff --check` passed.

Open questions: real Android/iOS device speed, RAM, thermals; verify the new `whisper_ggml` package builds with the app's eventual toolchain and AAC path; Apple Speech on-device support and accuracy vary by iOS device. Host measurements and automatic captions are approximate proxies, not phone metrics or human-ground-truth accuracy.

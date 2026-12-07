# Phase 3 transcription bake-off

Measured 2026-12-07 on the Linux x86_64 host (12 CPU threads, 61 GiB RAM), using CPU only. The test audio was the same 600-second `qa-audio/real-dnd.m4a` segment used by the prior real-audio QA. It was converted once to mono 16 kHz signed 16-bit PCM WAV for every engine. This isolates recognition cost; it is a host proxy and does not predict phone speed or memory exactly.

## Results

WER compares normalized words against the final 10 ms snapshot cues in `qa-audio/jL1xWl7udUk.en-orig.vtt` from 600 to 1200 seconds. This avoids counting YouTube's overlapping rolling caption cues twice. The caption file is an imperfect automatic reference. Model sizes are downloaded bytes; Vosk reports both archive and unpacked model size. Peak RAM is process peak RSS; whisper was sampled every 100 ms, so a short-lived peak may be missed.

| Engine | Model size | Wall time | RTF | Peak RAM | WER |
|---|---:|---:|---:|---:|---:|
| Vosk small-en-us-0.15 | 39.3 MiB zip / 68 MiB unpacked | 38.14 s | 0.0636 | 410 MiB | 24.09% |
| whisper.cpp tiny.en-q5_1 | 30.7 MiB | 11.94 s | 0.0199 | 277 MiB | 18.51% |
| whisper.cpp tiny.en-q8_0 | 41.5 MiB | 10.53 s | 0.0176 | 290 MiB | 18.88% |
| whisper.cpp base.en-q5_1 | 57.0 MiB | 26.01 s | 0.0434 | 347 MiB | 12.48% |
| whisper.cpp base.en-q8_0 | 78.0 MiB | 19.68 s | 0.0328 | 365 MiB | 12.23% |

Full measurements and byte counts are in [results.json](bakeoff/results.json). Lower WER is better. The base models substantially improved recognition on this D&D dialogue; q8_0 was slightly better and faster than q5_1 in this single host run, at 21 MiB additional storage and about 19 MiB additional process RSS.

## Recommendation

Use **whisper.cpp `base.en-q8_0` on Android and iOS** as the first Flutter implementation. It had the lowest measured WER (12.23%), ran at 0.033 RTF on this host, and the same native engine is available cross-platform. If device profiling later shows 78 MiB model storage or roughly 365 MiB host peak working set is too costly, `base.en-q5_1` is the tested fallback: similar WER (12.48%) and smaller model (57 MiB). These Linux memory values are not phone memory guarantees. Keep model load/unload bounded around transcription work.

`whisper_ggml` is the most direct current Flutter integration candidate: pub.dev lists Android (API 24+) and iOS (15.6+) support, wraps whisper.cpp v1.9.5, supports 16 kHz PCM WAV directly, and handles other audio formats through its FFmpeg dependency. Version 2.14.0 was published two days before this bake-off and is MIT licensed; its recent release and package claims still need validation in the app's Android build and macOS simulator CI. Native integration is maintained by the plugin, so app-side work is model download/hash pinning, lifecycle management, and Dart API wiring. [Package and platform docs](https://pub.dev/packages/whisper_ggml), [versions](https://pub.dev/packages/whisper_ggml/versions), [changelog](https://pub.dev/packages/whisper_ggml/changelog).

Vosk remains a reasonable smaller Android-only fallback. The legacy app pins its Android AAR dependency (`com.alphacephei:vosk-android:0.3.47`) and small English model, but the common `vosk_flutter` package is Android-only, unverified-publisher, Apache-2.0, and last published three years ago. A newer `vosk_flutter_service` 0.1.3 (Apache-2.0, published two months ago) advertises Android and iOS and provides a CLI to install platform binaries, but it is a young, lightly used package. Upstream Vosk documents Android Maven artifacts and says its iOS build is available on request, so a direct iOS integration carries binary sourcing/build work. [Vosk install notes](https://alphacephei.com/vosk/install), [vosk_flutter](https://pub.dev/packages/vosk_flutter), [vosk_flutter_service](https://pub.dev/packages/vosk_flutter_service).

Apple Speech is a possible iOS-only system option and was not measurable on this Linux host. The app must check `supportsOnDeviceRecognition` before requiring on-device recognition; Apple documents that on-device recognition can be less accurate. It cannot cover Android. [Apple on-device request documentation](https://developer.apple.com/documentation/speech/sfspeechrecognitionrequest/requiresondevicerecognition).

## Pinned downloads

All SHA-256 hashes below were calculated over downloaded bytes on this host. The Vosk hash matches the legacy `ModelManager` constant. Whisper model URLs pin the Hugging Face repository revision `5359861c739e955e79d9a303bcbc70fb988958b1`; use the full commit revision rather than `main`.

| Asset | Pinned URL | SHA-256 |
|---|---|---|
| Vosk small English 0.15 zip | `https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip` | `30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498` |
| whisper.cpp `tiny.en-q5_1` | `https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-tiny.en-q5_1.bin` | `c77c5766f1cef09b6b7d47f21b546cbddd4157886b3b5d6d4f709e91e66c7c2b` |
| whisper.cpp `tiny.en-q8_0` | `https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-tiny.en-q8_0.bin` | `5bc2b3860aa151a4c6e7bb095e1fcce7cf12c7b020ca08dcec0c6d018bb7dd94` |
| whisper.cpp `base.en-q5_1` | `https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-base.en-q5_1.bin` | `4baf70dd0d7c4247ba2b81fafd9c01005ac77c2f9ef064e00dcf195d0e2fdd2f` |
| whisper.cpp `base.en-q8_0` (recommended) | `https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-base.en-q8_0.bin` | `a4d4a0768075e13cfd7e19df3ae2dbc4a68d37d36a7dad45e8410c9a34f8c87e` |

Whisper upstream is MIT licensed; the Flutter wrapper is MIT. The model repository identifies its upstream Whisper models and lists SHA identifiers, but the SHA-256 values here are locally computed and are the app's integrity pins. Vosk's Android package is Apache-2.0 and the legacy model archive hash is retained verbatim.

## Reproduction

The selected source revision is whisper.cpp v1.9.5, resolved commit `d1be6fde11ac6e0407606b4e42fe72d34add8037`. Build used CMake Release with `-DGGML_NATIVE=ON`, tests off, examples on. Audio preprocessing:

```sh
ffmpeg -hide_banner -loglevel error -y -i qa-audio/real-dnd.m4a \
  -ac 1 -ar 16000 -c:a pcm_s16le /tmp/clip.wav
```

Whisper invocation per model (model argument and text-output prefix varied):

```sh
whisper-cli -m /tmp/models/ggml-base.en-q8_0.bin -f /tmp/clip.wav \
  -l en -t 8 -nt -np -otxt -of /tmp/base-q8
```

Vosk used the pinned Python package binding for host CPU measurement, streaming 8,000 PCM frames per call into `KaldiRecognizer` at 16 kHz; the legacy app uses the matching Vosk model with Android's AAR. WER command:

```sh
python3 scripts/bakeoff/wer.py --hyp /tmp/base-q8.txt \
  --vtt /path/to/qa-audio/jL1xWl7udUk.en-orig.vtt --start 600 --end 1200
```

The WER helper also accepts `--ref plain-text-file`. It reports reference and hypothesis token counts, edit count, and WER; normalization lowercases, strips punctuation, and retains apostrophes in contractions.

## Open questions

- Validate native memory, speed, thermal behavior, and transcription quality on target Android phones and iOS simulators/devices.
- Confirm current `whisper_ggml` 2.14.0 builds cleanly with the eventual Flutter app's SDK/toolchain versions and its AAC decoding path.
- Apple Speech availability, downloadable language assets, and WER depend on the iOS device and language configuration; no cross-platform parity is possible.
- The reference is YouTube auto-captioning rather than human ground truth, so absolute WER is approximate; relative comparisons share the same clip/reference.

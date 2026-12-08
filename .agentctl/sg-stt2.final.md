## REPORT

Fixed the Android Whisper bug: 32-bit overflow in the resampler's `out * sampleRate` expression corrupted PCM after about 8.4 seconds at 16 kHz. Converting the output index to `Double` before multiplication fixed the decoded stream. Added a 20-second synthetic 440 Hz AAC regression, opt-in decoded-WAV dump, and updated the QA results.

- Full device QA: **12.798% WER** (204 edits / 1,594 reference words), **1,865.454 s** transcription; host control was 12.233% WER. Host Whisper on the device-decoded WAV scored **12.547% WER** in **16.475 s**.
- PCM check: device and ffmpeg WAVs both 600 s, 16 kHz mono, 9,600,000 samples; correlation **0.99999998**, mean absolute difference **0.064**.
- Cloud notes: 47.003 s. Gemma scores: transcript 9, speaker plausibility 6, usefulness 10, D&D terms 9, overall **8.5/10**.
- Checks: `QA_PCM_ONLY=1 bash scripts/qa/run_flutter_real_audio.sh` — passed; `QA_NOTES_MODE=cloud bash scripts/qa/run_flutter_real_audio.sh` — passed; `cd app && /home/coreys/sdk/flutter/bin/flutter test` — all 15 tests passed; `git diff --check` — passed.
- Evaluation and QA method: [flutter-real-audio-eval.json](../docs/qa/flutter-real-audio-eval.json), [flutter-real-audio-test.md](../docs/flutter-real-audio-test.md).
- Fix commit: `59809a7` (`fix(stt): prevent long-audio resampler overflow`).

## Lessons

- Keep resampler index multiplication in floating point or a wide integer; 16 kHz frame indices overflow 32-bit multiplication after roughly 8.4 seconds.
- A short tone regression must exceed the observed failure duration to catch long-audio index overflow.

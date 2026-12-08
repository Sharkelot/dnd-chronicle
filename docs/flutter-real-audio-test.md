# Flutter real-audio QA (Phase 5)

Run date: 2026-12-07 (local); full post-fix run completed 2026-12-08 UTC on headless AVD `chronicle34` (API 34, x86_64).

## Method and result

The test uses the 600-second `real-dnd.m4a` clip (the 10:00–20:00 section of [the referenced D&D session](https://www.youtube.com/watch?v=jL1xWl7udUk)). It stages the AAC in the app sandbox, decodes it through Android `MediaCodec`, transcribes it with the pinned on-device Whisper base.en-q8_0 model, then generates cloud notes and evaluates them with Gemma.

The device produced 1,526 words with 12.798% WER (204 edits / 1,594 reference words) in 1,865.454 seconds. The prior host control scored 12.233% WER; a host `whisper-cli` run against the device-decoded WAV scored 12.547% WER (200 edits, 1,501 words) in 16.475 seconds. Device and host ffmpeg PCM were both 600 s, 16 kHz mono, 9.6 million samples, with correlation 0.99999998 and mean absolute difference 0.064 sample units. Captions remain an imperfect proxy for ground truth.

The root cause was integer overflow in the linear resampler's frame-position expression: `out * sampleRate` multiplied as 32-bit integers before division. At 16 kHz, it overflowed after about 8.4 seconds, causing clamped and corrupted PCM blocks. The multiplication now converts the output index to `Double` first. `scripts/qa/fixtures/pcm-regression-440hz.m4a` is a committed 20-second 440 Hz AAC fixture; Android integration QA checks decoded frame count, RMS, and tone frequency, including the former failure window.

Reproduce the full run with `QA_NOTES_MODE=cloud bash scripts/qa/run_flutter_real_audio.sh`. The run pulls `decoded.wav` to its artifact directory. Run the Gemma evaluator with `python3 scripts/qa/evaluate_flutter_real_audio.py <run-directory>`; see [the evaluation JSON](qa/flutter-real-audio-eval.json) for PCM comparisons, WER, timing, terminology coverage, and judge scores.

## Notes and limits

Cloud notes took 47.003 seconds. Gemma scores: transcript accuracy 9/10, speaker separation plausibility 6/10, notes usefulness/structure 10/10, D&D terminology 9/10, overall 8.5/10. Legacy 0.2.x Gemma scores remain 8/10, 3/10, 9/10, 7/10, overall 6/10. No physical-device or iOS run was performed; captions are not verified ground truth.

# Flutter real-audio QA (Phase 5)

Run date: 2026-12-07. Device: headless Android AVD `chronicle34` (API 34, x86_64). The baseline below is retained; post-fix device QA could not complete. The original AVD refused startup with `A snapshot operation for 'chronicle34' is pending and timeout has expired`; its empty `multiinstance.lock` is outside the writable sandbox. A clean temporary AVD started in software TCG mode, but without `/dev/kvm` Android never started its package manager or completed boot.

## Method

Used the 600-second `real-dnd.m4a` clip (the 10:00–20:00 section of [the referenced D&D session](https://www.youtube.com/watch?v=jL1xWl7udUk)). The test stages AAC in the app sandbox and runs the pinned on-device Whisper base.en-q8_0 engine. Host control produced 1,513 words at 12.233% WER. The prior Android run returned 559 words and scored 93.789% WER (1,495 edits / 1,594 reference words); captions are an imperfect proxy for ground truth.

The Android decoder now follows the output PCM encoding (PCM16 or float), and Whisper's long-audio and thread settings are explicit. The QA driver asserts that the 600-second AAC decodes to within one second of 9.6 million 16 kHz samples. This post-fix device assertion has not run. The baseline is substantially worse than legacy 0.2.x Vosk (25.282% WER, 403 edits, 1,519 hypothesis words). Repro: `bash scripts/qa/run_flutter_real_audio.sh`, then `python3 scripts/bakeoff/wer.py --hyp <run>/transcript.txt --vtt /home/coreys/Projects/dnd-chronicle/qa-audio/jL1xWl7udUk.en-orig.vtt --start 600 --end 1200`.

## Notes and judge

The prior Qwen2.5 1.5B attempt did not complete within about 47 minutes; the 0.5B fallback did not produce notes in its configured evaluation window. Post-fix cloud/BYO notes and Gemma judging were not completed because the emulator did not start. No post-fix note scores are available. Legacy 0.2.x Gemma scores were transcript accuracy 8/10, speaker plausibility 3/10, notes usefulness 9/10, D&D terminology 7/10, overall 6/10. The QA script supports `QA_NOTES_MODE=cloud` and `CLOUD_PORT` for a cloud run.

## Limits and follow-up

The emulator launch failed before transcription, so current WER, transcription wall time, and judged note scores remain unverified. The 1.5B on-device notes timing remains the prior x86 emulator result without GPU acceleration and was not rerun. Captions are not verified ground truth; no physical-device or iOS run was performed. See [the evaluation JSON](qa/flutter-real-audio-eval.json) for baseline metrics.

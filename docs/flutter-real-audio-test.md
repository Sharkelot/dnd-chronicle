# Flutter real-audio QA (Phase 5)

Run date: 2026-12-07. Device: headless Android AVD `chronicle34` (API 34, x86_64).

## Method

Used the 600-second `real-dnd.m4a` clip (the 10:00–20:00 section of [the referenced D&D session](https://www.youtube.com/watch?v=jL1xWl7udUk)). The test staged the AAC into the app sandbox and invoked the app's on-device Whisper base.en-q8_0 engine, pinned per [notes-engine.md](notes-engine.md). Its transcript was scored against the bake-off VTT captions with the same normalized word edit-distance method. The captions are an imperfect proxy for ground truth.

The host control used the identical staged AAC and pinned Whisper model. It produced 1,513 words at 12.233% WER; this confirms the file and model can produce a full transcript outside the Android app path. The Android run returned only 559 words, repeated opening phrases, and scored 93.789% WER (1,495 edits / 1,594 reference words). This is substantially worse than the legacy 0.2.x Vosk baseline (25.282% WER, 403 edits, 1,519 hypothesis words). The discrepancy points to a defect in the Android app's native audio decode/transcription path; it is not a model quality comparison. Repro: run `bash scripts/qa/run_flutter_real_audio.sh` against the supplied clip and calculate WER with `python3 scripts/bakeoff/wer.py --hyp <run>/transcript.txt --vtt /home/coreys/Projects/dnd-chronicle/qa-audio/jL1xWl7udUk.en-orig.vtt --start 600 --end 1200`.

## Notes and judge

The pinned Qwen2.5-1.5B q4_k_m attempt did not produce a completed note set within about 47 minutes of observed generation; the fallback 0.5B run was also allowed to run for the configured evaluation window. It did not yield notes before capture, so no note or player-note score is reported. The local cloud/BYO notes route was not exercised: the supplied MASTER instructions reserve the Gemma service for judging. Therefore there is no cloud notes result to compare.

Gemma-judged scores, when available, are recorded with rationales and prompt/rubric versions in [the machine-readable evaluation](qa/flutter-real-audio-eval.json). Legacy 0.2.x Gemma scores were transcript accuracy 8/10, speaker separation plausibility 3/10, notes usefulness/structure 9/10, D&D terminology 7/10, overall 6/10. Current transcript scoring is not directly comparable as a quality win: it reflects a broken/short Android output. No diarization is provided by this pipeline.

## Limits and follow-up

This is one clip on an emulator, not a physical Android device. Automatic captions are not verified ground truth. The Android transcript has a severe short-output/repetition failure; investigate the native `sg_stt` AAC decode and Whisper path before treating Flutter real-audio quality as acceptable. Per task scope, no fix was made because the suspected code is outside `app/lib/`. Local note generation exceeded practical duration for both model sizes; no notes usefulness conclusion can be drawn. iOS was not evaluated.

Legacy 0.2.x reference: transcription 34.043 s, cloud notes 116.115 s, Gemma overall 6/10. The earlier bake-off host base.en-q8_0 WER was 12.23% in 19.68 s; the identical-file host control in this test was 12.233% (timing not retained). Full current metrics and any judge scores are in the JSON file.

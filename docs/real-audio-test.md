# Real D&D audio QA

**Path:** File-based. The test stages the AAC clip as a Room `SegmentEntity`, then starts the app's real
`TranscriptionService`: `MediaCodec` decode → local Vosk transcription → cloud `NotesPipeline` using the
configured shared Gemma service. Host microphone routing was not used; file staging exercises the same
recorder-format decode and downstream production services without audio-device setup.

**Source:** *D&D Forgotten Realms Official One Shot - Adventures in Faerûn w/ Dungeon Master Aabria Iyengar*
([YouTube](https://www.youtube.com/watch?v=jL1xWl7udUk)), 00:10:00–00:20:00. Ten minutes of AAC audio and
the full auto-captions were kept in ignored `qa-audio/` for internal QA only and are not included in this repo.
The run script converts the source clip to recorder format (AAC, mono, 16 kHz, 32 kbps).

**Run:** `./scripts/run_real_audio.sh` · **Run ID:** `20261207-033953` · **Emulator:** chronicle34, API 34,
x86_64 · **Instrumented result:** 1 test passed, 0 skipped. The test now exits successfully when the service
reaches `DONE` (it previously threw its timeout error unconditionally after the wait loop).

| Stage | Time |
|---|---:|
| Audio duration | 600 s |
| Local Vosk transcription | 34.04 s (RTF 0.057) |
| Cloud notes and player notes | 52.05 s |
| End-to-end pipeline | 86.09 s |

## Excerpts

Transcript excerpt (one line):

> I've got all the things that you have less oh my home I've been working on that just talk k on this year … tiny little black leather pouch … cube made entirely of lake labrador …

Session-notes excerpt:

> Bram presents a pouch that expands into a chest of equipment, including a glowing hellfire dagger. A distressed figure undergoes a violent transformation, and a pale robed woman emerges; the party enters combat.

The app transcript misspells or garbles several fantasy names and phrases (for example, “Labradorite” became
“lake labrador”). The generated notes are readable and structured, though they also include some unsupported
action details and uncertain names.

## Before and after: accuracy and Gemma evaluation

English auto-captions were compared using only YouTube's short final snapshot cues to avoid counting the
overlapping rolling-caption cues twice. Word normalization lowercases text and removes punctuation; the
result is a deterministic WER, not a claim that captions are ground truth.

| Metric | Before | After |
|---|---:|---:|
| WER vs captions | 25.60% (408/1,594 edits; 1,519 words) | 25.16% (401/1,594 edits; 1,527 words) |
| D&D terms found in reference and recognized | 3/3 (*initiative*, *spell*, *bard*) | 10/11 glossary-selected terms |
| Gemma transcript accuracy | 8/10 | 8/10 |
| Gemma speaker separation plausibility | 4/10 | 3/10 |
| Gemma notes usefulness/structure | 9/10 | 9/10 |
| Gemma D&D terminology accuracy | not scored | 9/10 |
| Gemma overall | 7/10 | 6.75/10 |

The before and after deterministic term lists differ: the original check used three fixed terms, while the new
check selects glossary entries present in the reference captions. One selected term, *friends*, is ambiguous in
ordinary speech and appears in the caption as a conversational word, not the spell; treat 10/11 as a rough
vocabulary check rather than a strict spell-recognition score. The WER improved by 0.44 percentage points.
Notes usefulness/structure was unchanged at 9/10. Gemma scores are qualitative and may vary; the lower overall
score reflects speaker attribution uncertainty and the added terminology rubric.

The new judge prompt included 26 relevant glossary entries and used an estimated 8,643 tokens of the 32,768-token
context, with no transcript, caption, session-note, or player-note truncation. The judge request took 24.52 s.
Transcript corrections are suggestion-only, so no corrected WER applies to this run. The raw WER is reported.

Scores, rationales, term hits, timing and truncation metadata are in [real-audio-eval.json](real-audio-eval.json).

## Limitations

- Vosk small-en is fast on this emulator but still garbles names and conversational wording. The WER depends on
  auto-captions, which can themselves be wrong.
- The app has no diarization. Player-level attribution is based on provided `Player: Character` context and
  the model's inference, not speaker labels in the audio.
- This is emulator performance, not a phone benchmark; a phone's speed, thermals, and microphone capture can
  differ. This file-based test does not measure the recording service or acoustic mic routing.
- Audio was normalized to the recorder's 16 kHz mono AAC format before staging. No software was installed.

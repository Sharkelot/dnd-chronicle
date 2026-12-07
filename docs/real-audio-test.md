# Real D&D audio QA

**Path:** File-based. The test stages the AAC clip as a Room `SegmentEntity`, then starts the app's real
`TranscriptionService`: `MediaCodec` decode → local Vosk transcription → cloud `NotesPipeline` using the
configured shared Gemma service. Host microphone routing was not used; file staging exercises the same
recorder-format decode and downstream production services without audio-device setup.

**Source:** *D&D Forgotten Realms Official One Shot - Adventures in Faerûn w/ Dungeon Master Aabria Iyengar*
([YouTube](https://www.youtube.com/watch?v=jL1xWl7udUk)), 00:10:00–00:20:00. Ten minutes of AAC audio and
the full auto-captions were kept in ignored `qa-audio/` for internal QA only and are not included in this repo.
The run script converts the source clip to recorder format (AAC, mono, 16 kHz, 32 kbps).

**Runs:** v1.0 `20261207-033953`; v1.1 `20261207-035206` · **Emulator:** chronicle34, API 34,
x86_64 · **Instrumented result:** 1 test passed, 0 skipped for each run. The test exits successfully when
the service reaches `DONE` (it previously threw its timeout error unconditionally after the wait loop).

| Stage | Time |
|---|---:|
| Audio duration | 600 s |
| Local Vosk transcription | 34.04 s (RTF 0.057) |
| Cloud notes and player notes | 116.11 s |
| End-to-end pipeline | 150.16 s |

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

| Metric | Before | v1.0 | v1.1 |
|---|---:|---:|---:|
| WER vs captions | 25.60% (408/1,594 edits; 1,519 words) | 25.16% (401/1,594 edits; 1,527 words) | 25.28% (403/1,594 edits; 1,519 words) |
| D&D terms found in reference and recognized | 3/3 (*initiative*, *spell*, *bard*) | 10/11 glossary-selected terms | 10/11 glossary-selected terms |
| Gemma transcript accuracy | 8/10 | 8/10 | 8/10 |
| Gemma speaker separation plausibility | 4/10 | 3/10 | 3/10 |
| Gemma notes usefulness/structure | 9/10 | 9/10 | 9/10 |
| Gemma D&D terminology accuracy | not scored | 9/10 | 7/10 |
| Gemma overall | 7/10 | 6.75/10 | 6/10 |
| Notes stage | not measured | 52.05 s | 116.11 s |

The before and after deterministic term lists differ: the original check used three fixed terms, while the new
check selects glossary entries present in the reference captions. One selected term, *friends*, is ambiguous in
ordinary speech and appears in the caption as a conversational word, not the spell; treat 10/11 as a rough
vocabulary check rather than a strict spell-recognition score. The v1.0 run reduced WER by 0.44 percentage points versus the original baseline. v1.1 WER is 0.12 points
higher than v1.0; matched D&D-term hits are unchanged. Notes usefulness/structure stayed at 9/10, while
Gemma terminology scored 7/10. The v1.1 notes stage took 116.11 s versus 52.05 s in v1.0. These are single
runs, and Gemma scores are qualitative and may vary.

The v1.0 judge prompt included 26 relevant glossary entries and used an estimated 8,643 tokens; v1.1 included
29 entries and used 9,704 tokens of the 32,768-token context. Neither run truncated transcript, captions,
session notes, or player notes. The v1.1 judge request took 26.26 s.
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

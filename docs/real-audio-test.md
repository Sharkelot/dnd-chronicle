# Real D&D audio QA

**Path:** File-based. The test stages the AAC clip as a Room `SegmentEntity`, then starts the app's real
`TranscriptionService`: `MediaCodec` decode → local Vosk transcription → cloud `NotesPipeline` using the
configured shared Gemma service. Host microphone routing was not used; file staging exercises the same
recorder-format decode and downstream production services without audio-device setup.

**Source:** *D&D Forgotten Realms Official One Shot - Adventures in Faerûn w/ Dungeon Master Aabria Iyengar*
([YouTube](https://www.youtube.com/watch?v=jL1xWl7udUk)), 00:10:00–00:20:00. Ten minutes of AAC audio and
the full auto-captions were kept in ignored `qa-audio/` for internal QA only and are not included in this repo.
The run script converts the source clip to recorder format (AAC, mono, 16 kHz, 32 kbps).

**Run:** `./scripts/run_real_audio.sh` · **Run ID:** `20261207-010256` · **Emulator:** chronicle34, API 34,
x86_64 · **Instrumented result:** 1 test passed, 0 skipped.

| Stage | Time |
|---|---:|
| Audio duration | 600 s |
| Local Vosk transcription | 35.04 s (RTF 0.058) |
| Cloud notes and player notes | 41.04 s |
| End-to-end pipeline | 76.08 s |

## Excerpts

Transcript excerpt (one line):

> I've got all the things that you have less oh my home I've been working on that just talk k on this year … tiny little black leather pouch … cube made entirely of lake labrador …

Session-notes excerpt:

> Bram presents a pouch that expands into a chest of equipment, including a glowing hellfire dagger. A distressed figure undergoes a violent transformation, and a pale robed woman emerges; the party enters combat.

The app transcript misspells or garbles several fantasy names and phrases (for example, “Labradorite” became
“lake labrador”). The generated notes are readable and structured, though they also include some unsupported
action details and uncertain names.

## Accuracy and Gemma evaluation

English auto-captions were compared using only YouTube's short final snapshot cues to avoid counting the
overlapping rolling-caption cues twice. Word normalization lowercases text and removes punctuation; the
result is a deterministic WER, not a claim that captions are ground truth.

- WER: **25.6%** (408 edit operations / 1,594 reference words; 1,519 recognized words).
- D&D-term hits: **3/3** terms present in this caption section were also recognized: *initiative*, *spell*,
  *bard*. This small set is a hit list, not a broad fantasy vocabulary benchmark.
- Gemma `gemma-4-e4b-it`, temperature 0: transcript accuracy **8/10**, speaker-separation plausibility
  **4/10**, notes usefulness/structure **9/10**, overall **7/10**. The judge praised the captured event flow
  and notes structure, while noting action attribution cannot be verified without diarization. Its transcript
  score is more favorable than the deterministic WER, so the score should be read as a qualitative opinion.
- Judge input estimate: **7,290 tokens** of the 32,768-token context; transcript, captions, session notes, and
  both player notes fit without truncation. Judge request took **20.31 s**.

Scores, rationales, term hits, timing and truncation metadata are in [real-audio-eval.json](real-audio-eval.json).

## Limitations

- Vosk small-en is fast on this emulator but still garbles names and conversational wording. The WER depends on
  auto-captions, which can themselves be wrong.
- The app has no diarization. Player-level attribution is based on provided `Player: Character` context and
  the model's inference, not speaker labels in the audio.
- This is emulator performance, not a phone benchmark; a phone's speed, thermals, and microphone capture can
  differ. This file-based test does not measure the recording service or acoustic mic routing.
- Audio was normalized to the recorder's 16 kHz mono AAC format before staging. No software was installed.

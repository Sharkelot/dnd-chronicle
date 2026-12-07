#!/usr/bin/env python3
"""Compare a Flutter real-audio run with its caption reference and Gemma judge it."""
import argparse
import html
import json
import re
import time
import urllib.request
from pathlib import Path

ENDPOINT = "http://127.0.0.1:18080"
RUBRIC = "dnd-chronicle-real-audio-rubric/2"
PROMPTS = "dnd-chronicle-real-audio-prompts/2"


def seconds(value):
    h, m, s = value.replace(",", ".").split(":")
    return int(h) * 3600 + int(m) * 60 + float(s)


def captions(path, start=600, end=1200):
    lines = []
    for block in path.read_text(errors="replace").replace("\r", "").split("\n\n"):
        cue = block.splitlines()
        index = next((i for i, line in enumerate(cue) if "-->" in line), None)
        if index is None:
            continue
        left, right = [part.strip().split()[0] for part in cue[index].split("-->")]
        if seconds(right) < start or seconds(left) > end or seconds(right) - seconds(left) > .02:
            continue
        value = html.unescape(re.sub(r"<[^>]+>", "", " ".join(cue[index + 1:]))).strip()
        if value:
            lines.append(value)
    return " ".join(lines)


def words(text):
    return re.findall(r"[a-z0-9]+(?:'[a-z0-9]+)?", text.casefold())


def wer(reference, hypothesis):
    ref, hyp = words(reference), words(hypothesis)
    previous = list(range(len(hyp) + 1))
    for i, left in enumerate(ref, 1):
        current = [i]
        for j, right in enumerate(hyp, 1):
            current.append(min(current[-1] + 1, previous[j] + 1,
                               previous[j - 1] + (left != right)))
        previous = current
    return {"reference_words": len(ref), "hypothesis_words": len(hyp),
            "edit_distance": previous[-1], "wer": previous[-1] / len(ref) if ref else None}


def normalized(text):
    return " ".join(re.findall(r"[a-z0-9]+", text.casefold()))


def contains(name, text):
    needle = normalized(name)
    return bool(needle and re.search(rf"(?<![a-z0-9]){re.escape(needle)}(?![a-z0-9])", normalized(text)))


def api_json(url, payload=None):
    request = urllib.request.Request(
        url, data=None if payload is None else json.dumps(payload).encode(),
        headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(request, timeout=300) as response:
        return json.load(response)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("run", type=Path)
    parser.add_argument("--captions", type=Path, default=Path("/home/coreys/Projects/dnd-chronicle/qa-audio/jL1xWl7udUk.en-orig.vtt"))
    parser.add_argument("--output", type=Path, default=Path("docs/qa/flutter-real-audio-eval.json"))
    args = parser.parse_args()
    run = args.run.resolve()
    transcript = (run / "transcript.txt").read_text()
    notes = (run / "notes.md").read_text()
    player_notes = json.loads((run / "player-notes.json").read_text())
    reference = captions(args.captions)
    metric = wer(reference, transcript)
    glossary = json.loads(Path("app/assets/knowledge/dnd-glossary-v1.json").read_text())["entries"]
    candidates = [entry for entry in glossary
                  if any(contains(name, reference) for name in [entry.get("term", ""), *entry.get("aliases", [])])]
    hits = [entry["term"] for entry in candidates
            if any(contains(name, transcript) for name in [entry.get("term", ""), *entry.get("aliases", [])])]
    terms = {"reference_terms": [entry["term"] for entry in candidates], "hits": hits,
             "misses": [entry["term"] for entry in candidates if entry["term"] not in hits]}
    included, used = [], 0
    for entry in candidates:
        cost = (len(json.dumps(entry, ensure_ascii=False)) + 2) // 3
        if used + cost <= 2048:
            included.append(entry)
            used += cost
    prompt = {
        "rubric_version": RUBRIC, "prompt_version": PROMPTS,
        "task": "Judge a real D&D audio capture pipeline. There is no speaker diarization; assess whether notes/player notes attribute actions plausibly. Assess D&D term/name accuracy against the reference captions and note usefulness/structure.",
        "transcript": transcript, "reference_captions": reference,
        "session_notes": notes,
        "player_notes": [{"player": name, "markdown": body} for name, body in player_notes.items()],
        "dnd_glossary_relevant_entries": included,
        "instruction": "Return JSON only. Use only evidence provided. Scores are 0-10. Captions can differ from the audio; no actual speaker diarization is present.",
        "output_schema": {"rubric_scores": {key: {"score": "0-10", "rationale": "..."} for key in
            ["transcript_accuracy", "speaker_separation_plausibility", "notes_usefulness_structure", "dnd_terminology_accuracy"]},
            "overall_score": "0-10", "overall_rationale": "..."}}
    max_chars = int(32768 * 3 * .78)
    truncation = {}
    for key in ("transcript", "reference_captions", "session_notes"):
        truncation[key] = {"original_chars": len(prompt[key]), "included_chars": len(prompt[key]), "truncated": False}
    truncation["player_notes"] = [{"original_chars": len(item["markdown"]), "included_chars": len(item["markdown"]), "truncated": False} for item in prompt["player_notes"]]
    while len(json.dumps(prompt, ensure_ascii=False)) > max_chars:
        keys = ["transcript", "reference_captions", "session_notes"]
        key = max(keys, key=lambda item: len(prompt[item]))
        if len(prompt[key]) > max((len(row["markdown"]) for row in prompt["player_notes"]), default=0):
            prompt[key] = prompt[key][:int(len(prompt[key]) * .9)]
            truncation[key]["included_chars"] = len(prompt[key])
            truncation[key]["truncated"] = True
        else:
            largest = max(prompt["player_notes"], key=lambda item: len(item["markdown"]))
            largest["markdown"] = largest["markdown"][:int(len(largest["markdown"]) * .9)]
            i = prompt["player_notes"].index(largest)
            truncation["player_notes"][i]["included_chars"] = len(largest["markdown"])
            truncation["player_notes"][i]["truncated"] = True
    models = api_json(ENDPOINT + "/v1/models").get("data", [])
    model = models[0].get("id") if models else None
    if model != "gemma-4-e4b-it":
        raise SystemExit(f"Expected gemma-4-e4b-it at judge endpoint, got {model}")
    payload = {"model": model, "messages": [{"role": "user", "content": json.dumps(prompt, ensure_ascii=False)}],
               "temperature": 0, "seed": 42, "max_tokens": 3000, "response_format": {"type": "json_object"}}
    started = time.monotonic()
    raw = api_json(ENDPOINT + "/v1/chat/completions", payload)["choices"][0]["message"]["content"]
    judgment = json.loads(raw)
    required = ["transcript_accuracy", "speaker_separation_plausibility", "notes_usefulness_structure", "dnd_terminology_accuracy"]
    if not isinstance(judgment.get("rubric_scores"), dict) or any(key not in judgment["rubric_scores"] for key in required):
        raise ValueError("Gemma judgment omitted a required rubric score")
    judge_seconds = round(time.monotonic() - started, 3)
    timing = json.loads((run / "timings.json").read_text())
    result = {
        "schema": "dnd-chronicle-real-audio-evaluation/2",
        "source": {"title": "D&D Forgotten Realms Official One Shot - Adventures in Faerûn w/ Dungeon Master Aabria Iyengar",
                   "url": "https://www.youtube.com/watch?v=jL1xWl7udUk", "section_start": "00:10:00", "section_end": "00:20:00"},
        "runtime": {"platform": "Android emulator chronicle34, API 34, x86_64", "audio_duration_seconds": 600,
                    "transcription_engine": "whisper.cpp base.en-q8_0, pinned", "notes_engine": timing.get("notes_engine"),
                    "timings_seconds": timing},
        "deterministic": {"wer_vs_captions": metric, "dnd_term_comparison": terms},
        "judge": {"model": model, "endpoint": ENDPOINT, "temperature": 0, "rubric_version": RUBRIC,
                  "prompt_version": PROMPTS, "judge_seconds": judge_seconds,
                  "glossary_entries_included": len(included), "glossary_entries_truncated": len(candidates) - len(included),
                  "estimated_prompt_tokens": (len(json.dumps(prompt, ensure_ascii=False)) + 2) // 3,
                  "context_limit_tokens": 32768, "truncation": truncation},
        "judge_result": judgment,
        "legacy_0_2_x": {"wer": 0.25282308657465496, "edit_distance": 403, "reference_words": 1594,
                         "hypothesis_words": 1519, "transcription_seconds": 34.043, "notes_seconds": 116.115,
                         "gemma_scores": {"transcript_accuracy": 8, "speaker_separation_plausibility": 3,
                                          "notes_usefulness_structure": 9, "dnd_terminology_accuracy": 7, "overall": 6}}
    }
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(result, indent=2, ensure_ascii=False) + "\n")
    print(json.dumps({"output": str(args.output), "wer": metric, "terms": f"{len(hits)}/{len(candidates)}",
                      "judge_seconds": judge_seconds, "scores": judgment.get("rubric_scores"),
                      "overall": judgment.get("overall_score")}, indent=2))


if __name__ == "__main__":
    main()

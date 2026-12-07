#!/usr/bin/env python3
"""Score a real-audio run against YouTube captions with the shared local Gemma judge."""
import argparse
import html
import importlib.util
import json
import re
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location("evaluate_e2e", HERE / "evaluate_e2e.py")
helpers = importlib.util.module_from_spec(spec)
spec.loader.exec_module(helpers)
RUBRIC_VERSION = "dnd-chronicle-real-audio-rubric/2"
PROMPT_VERSION = "dnd-chronicle-real-audio-prompts/2"
TERMS = ["Aabria", "Faerun", "Forgotten Realms", "D&D", "d20", "initiative", "saving throw", "spell", "wizard", "cleric", "bard", "fighter", "paladin", "sorcerer", "warlock", "rogue", "ranger", "druid", "barbarian", "dragon", "goblin", "kobold", "orc", "gnome", "elf", "dwarf", "hit points", "armor class"]

def seconds(stamp):
    h, m, s = stamp.replace(",", ".").split(":")
    return int(h) * 3600 + int(m) * 60 + float(s)

def captions(path, start, end):
    out = []
    for block in path.read_text(errors="replace").replace("\r", "").split("\n\n"):
        lines = block.splitlines()
        cue = next((i for i, line in enumerate(lines) if "-->" in line), None)
        if cue is None:
            continue
        left, right = [x.strip().split()[0] for x in lines[cue].split("-->")]
        if seconds(right) < start or seconds(left) > end:
            continue
        # YouTube's VTT interleaves rolling word-level cues with final snapshots; the 10 ms cues are the non-duplicated reference lines.
        if seconds(right) - seconds(left) > .02:
            continue
        text = " ".join(lines[cue + 1:])
        text = html.unescape(re.sub(r"<[^>]+>", "", text)).strip()
        if text:
            out.append(text)
    return " ".join(out)

def words(text):
    return re.findall(r"[a-z0-9]+(?:'[a-z0-9]+)?", text.lower())

def wer(reference, hypothesis):
    a, b = words(reference), words(hypothesis)
    prev = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        cur = [i]
        for j, y in enumerate(b, 1):
            cur.append(min(cur[-1] + 1, prev[j] + 1, prev[j - 1] + (x != y)))
        prev = cur
    return {"reference_words": len(a), "hypothesis_words": len(b), "edit_distance": prev[-1], "wer": prev[-1] / len(a) if a else None}

def dnd_term_comparison(entries, reference, transcript):
    found = [entry for entry in entries if any(helpers._normalized(name) and re.search(rf"(?<![a-z0-9]){re.escape(helpers._normalized(name))}(?![a-z0-9])", helpers._normalized(reference)) for name in [entry.get("term", ""), *entry.get("aliases", [])])]
    found_terms = [entry["term"] for entry in found]
    return {"reference_terms": found_terms,
            "hits": [entry["term"] for entry in found if any(re.search(rf"(?<![a-z0-9]){re.escape(helpers._normalized(name))}(?![a-z0-9])", helpers._normalized(transcript)) for name in [entry.get("term", ""), *entry.get("aliases", [])])],
            "misses": [entry["term"] for entry in found if not any(re.search(rf"(?<![a-z0-9]){re.escape(helpers._normalized(name))}(?![a-z0-9])", helpers._normalized(transcript)) for name in [entry.get("term", ""), *entry.get("aliases", [])])]}

def validate_judgment(value):
    if not isinstance(value, dict) or not isinstance(value.get("rubric_scores"), dict) or not isinstance(value.get("overall_score"), (int, float)):
        raise ValueError("rubric_scores/overall_score missing")
    for key in ("transcript_accuracy", "speaker_separation_plausibility", "notes_usefulness_structure", "dnd_terminology_accuracy"):
        score = value["rubric_scores"].get(key)
        if not isinstance(score, dict) or not isinstance(score.get("score"), (int, float)) or not 0 <= score["score"] <= 10 or not isinstance(score.get("rationale"), str):
            raise ValueError(f"invalid rubric score: {key}")
    if not 0 <= value["overall_score"] <= 10:
        raise ValueError("overall score must be 0-10")

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("run", type=Path)
    parser.add_argument("--captions", type=Path, default=Path("qa-audio/jL1xWl7udUk.en-orig.vtt"))
    parser.add_argument("--start", type=int, default=600)
    parser.add_argument("--end", type=int, default=1200)
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    run = args.run.resolve()
    transcript = (run / "output/transcript.txt").read_text()
    reference = captions(args.captions, args.start, args.end)
    metric = wer(reference, transcript)
    glossary_entries = helpers.load_glossary()
    terminology = dnd_term_comparison(glossary_entries, reference, transcript)
    notes = (run / "output/notes.md").read_text()
    player_notes = json.loads((run / "output/player-notes.json").read_text())
    glossary = helpers.select_glossary_entries(glossary_entries, "\n".join([reference, transcript, notes, json.dumps(player_notes, ensure_ascii=False)]))
    max_ctx = 32768
    prompt = {"rubric_version": RUBRIC_VERSION, "prompt_version": PROMPT_VERSION, "task": "Judge a real D&D audio capture pipeline. The app has no speaker diarization; assess whether notes/player notes attribute actions plausibly from evidence. Assess D&D term/name accuracy by comparing the app transcript against the reference captions. Score note usefulness and structure.", "transcript": transcript, "reference_captions": reference, "session_notes": notes, "player_notes": player_notes, "dnd_glossary_relevant_entries": glossary["entries"], "dnd_glossary_budget": {"included": glossary["included_count"], "truncated": glossary["truncated_count"]}, "output_schema": {"rubric_scores": {"transcript_accuracy": {"score": "0-10", "rationale": "..."}, "speaker_separation_plausibility": {"score": "0-10", "rationale": "..."}, "notes_usefulness_structure": {"score": "0-10", "rationale": "..."}, "dnd_terminology_accuracy": {"score": "0-10", "rationale": "..."}}, "overall_score": "0-10", "overall_rationale": "..."}, "instruction": "Return JSON only. Use only the provided evidence. Scores are 0-10. Note that captions may differ from exact audio and no actual speaker diarization is present. Glossary entries are limited to terms found in the evidence; proper nouns are bare names."}
    original_chars = {k: len(prompt[k]) for k in ("transcript", "reference_captions", "session_notes")}
    original_player_chars = [len(item.get("markdown", "")) for item in prompt["player_notes"]]
    ctx_budget = int(max_ctx * .78)
    while helpers.estimate_tokens(json.dumps(prompt, ensure_ascii=False)) > ctx_budget:
        key = max(original_chars, key=lambda k: len(prompt[k]))
        if prompt[key]:
            prompt[key] = prompt[key][: max(1, len(prompt[key]) * 9 // 10)]
        else:
            notes = prompt["player_notes"]
            if not notes:
                raise ValueError("rubric cannot fit within 32K context")
            largest = max(notes, key=lambda item: len(item.get("markdown", "")))
            largest["markdown"] = largest.get("markdown", "")[: max(1, len(largest.get("markdown", "")) * 9 // 10)]
    truncated = {k: {"original_chars": original_chars[k], "included_chars": len(prompt[k]), "truncated": len(prompt[k]) < original_chars[k]} for k in original_chars}
    truncated["player_notes"] = [{"original_chars": n, "included_chars": len(prompt["player_notes"][i].get("markdown", "")), "truncated": n > len(prompt["player_notes"][i].get("markdown", ""))} for i, n in enumerate(original_player_chars)]
    endpoint = "http://127.0.0.1:18080"
    model, ctx = helpers.model_info(endpoint)
    if model != "gemma-4-e4b-it":
        raise SystemExit(f"Expected gemma-4-e4b-it, found {model}")
    start = time.monotonic()
    result, _raw = helpers.ask_json(endpoint, model, [{"role": "user", "content": json.dumps(prompt, ensure_ascii=False)}], 3000, validate_judgment)
    elapsed = time.monotonic() - start
    output = {"schema": "dnd-chronicle-real-audio-evaluation/1", "judge": {"model": model, "endpoint": endpoint, "context_tokens": ctx or max_ctx, "temperature": 0, "rubric_version": RUBRIC_VERSION, "prompt_version": PROMPT_VERSION}, "source": json.loads((run / "manifest.json").read_text())["source"], "deterministic": {"wer_vs_captions": metric, "dnd_term_comparison": terminology}, "prompt_budget": {"estimated_tokens": helpers.estimate_tokens(json.dumps(prompt, ensure_ascii=False)), "context_limit": ctx or max_ctx, "glossary_entries_included": glossary["included_count"], "glossary_entries_truncated": glossary["truncated_count"], "truncation": truncated}, "judge_result": result, "judge_seconds": round(elapsed, 3)}
    dest = args.output or (run / "evaluation.json")
    dest.parent.mkdir(parents=True, exist_ok=True)
    dest.write_text(json.dumps(output, indent=2, ensure_ascii=False) + "\n")
    print(json.dumps({"evaluation": str(dest), "wer": metric, "judge_scores": result.get("rubric_scores"), "judge_seconds": round(elapsed, 3), "prompt_budget": output["prompt_budget"]}, indent=2))

if __name__ == "__main__":
    main()

#!/usr/bin/env python3
"""Evaluate a Scribe Goblin e2e run with the local Gemma judges."""
from __future__ import annotations

import argparse
import base64
import json
import re
import shutil
import time
import urllib.error
import urllib.request
from pathlib import Path

RUBRIC_VERSION = "dnd-chronicle-e2e-rubric/2"
PROMPT_VERSION = "dnd-chronicle-e2e-prompts/3"
TEXT_URL = "http://127.0.0.1:18080"
VISION_URL = "http://127.0.0.1:18082"
APP_DESCRIPTION = "Scribe Goblin is a local-first Android tabletop session recorder for D&D 5e/5.5 sessions. It records segmented audio, manages sessions, transcribes locally with Vosk or optionally through a configured cloud endpoint, generates structured session/player notes locally or through cloud, exports chosen data, and supports deleting sessions or wiping all app data. No telemetry."
REQUIRED_FLOWS = {
    "launch": ("launch", "open app", "mainactivity"),
    "session_create": ("create", "new session"),
    "session_rename": ("rename",),
    "session_delete": ("delete",),
    "record_start": ("record start", "start recording", "recording"),
    "record_pause": ("pause",),
    "record_resume": ("resume",),
    "record_stop": ("stop",),
    "open_session": ("open session", "session detail"),
    "transcribe": ("transcrib", "vosk"),
    "generate_notes_cloud_mock": ("notes", "cloud", "mock"),
    "export": ("export",),
    "wipe": ("wipe", "clear data"),
    "real_vosk_native_path": ("vosk", "native", "real"),
}
# Explicit test -> flow map (by method name); keyword matching above is only a fallback for unmapped tests.
TEST_FLOWS = {
    "test01LaunchLibrary": ["launch"],
    "test02CreateRenameDelete": ["session_create", "record_start", "record_pause", "record_resume", "record_stop", "open_session", "session_rename", "session_delete"],
    "test03TranscribeAndGenerateCloudNotes": ["open_session", "transcribe", "generate_notes_cloud_mock"],
    "test97ExportContent": ["export"],
    "test98ExportIntentLaunch": ["export"],
    "test99Wipe": ["wipe"],
    "transcribesRecorderFormatAndStereo44k": ["real_vosk_native_path"],
}
RUBRIC = {
    "functional_coverage": "Which required flows were exercised and passed; distinguish runner verdicts from judge assessment.",
    "ux_design_quality": "Material 3 look, hierarchy, and designed empty/error states, using screenshots.",
    "accessibility": "Contrast, touch target size, visible labels in screenshots, and semantics-based test evidence.",
    "failure_analysis": "Evidence-based root-cause hypotheses for failures using failure text and relevant logcat excerpts.",
    "dnd_terminology_accuracy": "Accuracy of D&D terms and names in transcript and notes, using only relevant glossary entries as reference.",
}
MAX_IMAGE_SIDE = 768
VISION_CONTEXT = 16384
TEXT_CONTEXT = 32768
GLOSSARY_PATH = Path(__file__).resolve().parents[1] / "app/src/main/assets/knowledge/dnd-glossary-v1.json"
GLOSSARY_TOKEN_BUDGET = 2048


def load_glossary(path: Path = GLOSSARY_PATH) -> list[dict]:
    if not path.is_file():
        return []
    value = json.loads(path.read_text())
    if not isinstance(value.get("entries"), list):
        raise ValueError("glossary must contain an entries array")
    return value["entries"]


def _normalized(text: str) -> str:
    return " ".join(re.findall(r"[a-z0-9]+", text.casefold()))


def _occurs(phrase: str, text: str) -> bool:
    needle, haystack = _normalized(phrase), _normalized(text)
    if not needle or not haystack:
        return False
    if re.search(rf"(?<![a-z0-9]){re.escape(needle)}(?![a-z0-9])", haystack):
        return True
    target, tokens = needle.split(), haystack.split()
    if len(target) == 1 and len(target[0]) < 5:
        return False
    for width in {len(target) - 1, len(target), len(target) + 1}:
        for i in range(max(0, len(tokens) - width + 1)) if width > 0 else ():
            candidate = " ".join(tokens[i:i + width])
            if len(candidate.replace(" ", "")) >= 5 and _edit_distance(needle, candidate) / max(len(needle), len(candidate)) <= .2:
                return True
    return False


def _edit_distance(left: str, right: str) -> int:
    previous = list(range(len(right) + 1))
    for i, a in enumerate(left, 1):
        current = [i]
        for j, b in enumerate(right, 1):
            current.append(min(current[-1] + 1, previous[j] + 1, previous[j - 1] + (a != b)))
        previous = current
    return previous[-1]


def select_glossary_entries(entries: list[dict], evidence: str, token_budget: int = GLOSSARY_TOKEN_BUDGET) -> dict:
    matches = [entry for entry in entries if any(_occurs(name, evidence) for name in [entry.get("term", ""), *entry.get("aliases", [])])]
    included, used = [], 0
    for entry in matches:
        cost = estimate_tokens(json.dumps(entry, ensure_ascii=False))
        if used + cost <= token_budget:
            included.append(entry)
            used += cost
    return {"entries": included, "included_count": len(included), "truncated_count": len(matches) - len(included)}


def extract_json(text: str):
    """Extract a JSON object/array from plain or fenced judge output."""
    text = re.sub(r"^\s*```(?:json)?\s*|\s*```\s*$", "", text.strip(), flags=re.I)
    decoder = json.JSONDecoder()
    for i, char in enumerate(text):
        if char in "[{":
            try:
                value, _ = decoder.raw_decode(text[i:])
                return value
            except json.JSONDecodeError:
                continue
    raise ValueError("response contained no valid JSON")


def estimate_tokens(text: str) -> int:
    """Conservative text budget estimate (roughly 1 token per 3 chars)."""
    return (len(text) + 2) // 3


def coverage_map(tests: list[dict]) -> dict:
    result = {}
    for flow, terms in REQUIRED_FLOWS.items():
        matches = []
        for test in tests:
            label = f"{test.get('class', '')}.{test.get('name', '')}".lower().replace("_", " ")
            mapped = TEST_FLOWS.get(test.get("name", ""))
            if (flow in mapped) if mapped is not None else any(term in label for term in terms):
                matches.append({"test": f"{test.get('class', '')}.{test.get('name', '')}", "verdict": test.get("verdict", "unknown"), "passed": test.get("verdict") == "pass"})
        result[flow] = {"tests": matches, "exercised": bool(matches), "passed": any(x["passed"] for x in matches)}
    return result


def api_json(url: str, payload=None):
    req = urllib.request.Request(url, data=None if payload is None else json.dumps(payload).encode(), headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=180) as response:
        return json.load(response)


def model_info(base: str):
    data = api_json(base + "/v1/models")
    models = data.get("data") or data.get("models") or []
    model_id = models[0].get("id") or models[0].get("name") if models else "unknown"
    ctx = next((m.get("meta", {}).get("n_ctx") for m in models if (m.get("id") or m.get("name")) == model_id), None)
    try:
        props = api_json(base + "/props")
    except Exception:
        props = {}
    return model_id, ctx or props.get("n_ctx")


def chat(base: str, model: str, messages: list, max_tokens: int):
    payload = {"model": model, "messages": messages, "temperature": 0, "seed": 42, "max_tokens": max_tokens, "response_format": {"type": "json_object"}}
    try:
        return api_json(base + "/v1/chat/completions", payload).get("choices", [{}])[0].get("message", {}).get("content", "")
    except (urllib.error.HTTPError, urllib.error.URLError, TimeoutError):
        payload.pop("response_format", None)
        try:
            return api_json(base + "/v1/chat/completions", payload).get("choices", [{}])[0].get("message", {}).get("content", "")
        except Exception:
            raise


def ask_json(base, model, messages, max_tokens, validate, names=None):
    raw = []
    for attempt in range(2):
        content = chat(base, model, messages, max_tokens)
        raw.append(content)
        try:
            value = extract_json(content)
            validate(value)
            return value, raw
        except (ValueError, TypeError, KeyError) as exc:
            if attempt:
                raise ValueError(f"judge returned invalid JSON/schema after retry: {exc}; response starts {content[:800]!r}") from exc
            test_ids = [f"{t.get('class', '')}.{t.get('name', '')}" for t in names] if names else []
            missing = "required fields per_test, rubric_scores, and overall_score; provide all rubric categories with score and rationale, including dnd_terminology_accuracy"
            if test_ids:
                missing += "; per_test exactly once for: " + ", ".join(test_ids)
            if "per_test" in str(exc):
                missing += f"; validation details: {exc}"
            messages = messages + [{"role": "user", "content": f"Your last response was invalid ({exc}). Return only valid JSON matching the requested schema. Include {missing}."}]
    raise AssertionError("unreachable")


def resize_image(path: Path, cache: Path) -> Path:
    try:
        from PIL import Image
    except ImportError:
        return path
    cache.mkdir(parents=True, exist_ok=True)
    target = cache / (path.stem + "-768.jpg")
    with Image.open(path) as image:
        image.thumbnail((MAX_IMAGE_SIDE, MAX_IMAGE_SIDE))
        image.convert("RGB").save(target, "JPEG", quality=80)
    return target


def screenshots_for(run: Path, tests: list[dict]):
    paths = []
    for test in tests:
        for rel in test.get("screenshots", []):
            path = (run / rel).resolve()
            if path.is_relative_to(run.resolve()) and path.is_file() and path not in paths:
                paths.append(path)
    return paths


def vision_observations(run: Path, tests: list[dict], model: str, ctx: int):
    paths = screenshots_for(run, tests)
    observations, raws, timing = [], [], []
    # Three images fit comfortably in the 16K vision context after thumbnailing.
    for start in range(0, len(paths), 3):
        batch = paths[start:start + 3]
        content = [{"type": "text", "text": "Describe only visible evidence for each app screenshot: M3 styling, hierarchy, empty/error states, visible labels, contrast and apparent target sizing. Output JSON {\"observations\":[{\"artifact\":\"relative path\",\"observation\":\"...\"}]}. Screenshots: " + ", ".join(p.relative_to(run).as_posix() for p in batch)}]
        for path in batch:
            img = resize_image(path, run / "evaluation" / ".thumbs")
            content.append({"type": "text", "text": "Screenshot artifact: " + path.relative_to(run.resolve()).as_posix()})
            content.append({"type": "image_url", "image_url": {"url": "data:image/jpeg;base64," + base64.b64encode(img.read_bytes()).decode()}})
        # Base64 payload length is not a useful image-token estimate; budget each
        # 768px image at 2K tokens and count the surrounding text separately.
        budget = estimate_tokens(content[0]["text"]) + len(batch) * 2000
        if budget > min(ctx or VISION_CONTEXT, VISION_CONTEXT) * .80:
            raise ValueError("vision batch exceeds conservative context budget")
        started = time.monotonic()
        value, raw = ask_json(VISION_URL, model, [{"role": "user", "content": content}], 1200, lambda v: v["observations"])
        timing.append(time.monotonic() - started)
        observations.extend(value["observations"])
        raws.extend(raw)
    return observations, raws, timing


def excerpt(run: Path, artifact: str | None, needles: list[str], limit=1200):
    if not artifact:
        return ""
    path = (run / artifact).resolve()
    if not path.is_relative_to(run.resolve()) or not path.is_file():
        return ""
    lines = path.read_text(errors="replace").splitlines()
    hits = [i for i, line in enumerate(lines) if any(n.lower() in line.lower() for n in needles)]
    selected = set()
    for i in hits[-5:]:
        selected.update(range(max(0, i - 2), min(len(lines), i + 3)))
    return "\n".join(lines[i] for i in sorted(selected))[-limit:]


def evidence_for(run: Path, manifest: dict):
    artifacts = manifest.get("artifacts", {})
    logcat = artifacts.get("logcat")
    evidence = []
    for test in manifest.get("tests", []):
        failures = [test.get("failure_message") or ""]
        logs = excerpt(run, logcat, [test.get("name", ""), "FATAL EXCEPTION", "Exception", "Error"]) if test.get("verdict") == "fail" else ""
        evidence.append({"class": test.get("class", ""), "name": test.get("name", ""), "verdict": test.get("verdict", "unknown"), "duration_s": test.get("duration_s"), "failure_text": failures[0][:2000] or None, "relevant_logcat_excerpt": logs, "screenshots": test.get("screenshots", []), "junit_xml": test.get("junit_xml")})
    return evidence


def validate_final(value, names):
    if not isinstance(value, dict) or not isinstance(value.get("per_test"), list) or not isinstance(value.get("rubric_scores"), dict) or not isinstance(value.get("overall_score"), (int, float)):
        raise ValueError("required final fields missing")
    required_scores = set(RUBRIC)
    if not 0 <= value["overall_score"] <= 10 or not required_scores.issubset(value["rubric_scores"]):
        raise ValueError("overall_score must be 0-10 and all rubric categories are required")
    for category in required_scores:
        score = value["rubric_scores"][category]
        if not isinstance(score, dict) or not isinstance(score.get("score"), (int, float)) or not 0 <= score["score"] <= 10 or not isinstance(score.get("rationale"), str):
            raise ValueError(f"invalid rubric score: {category}")
    expected = [f"{t.get('class', '')}.{t.get('name', '')}" for t in names]
    allowed = set(expected)
    actual = [result.get("test") if isinstance(result, dict) else None for result in value["per_test"]]
    missing = sorted(allowed - set(actual))
    duplicates = sorted({ident for ident in actual if actual.count(ident) > 1})
    unexpected = sorted({ident for ident in actual if ident not in allowed})
    if missing or duplicates or unexpected or len(actual) != len(expected):
        raise ValueError(f"per_test must contain each manifest test exactly once; missing={missing}, duplicate={duplicates}, unexpected={unexpected}")
    for result in value["per_test"]:
        ident = result.get("test")
        if result.get("judge_verdict") not in {"pass", "fail", "skip"} or not isinstance(result.get("cited_evidence"), list) or not result.get("cited_evidence") or not isinstance(result.get("rationale"), str) or not result.get("rationale").strip():
            raise ValueError(f"invalid per-test verdict schema for {ident}")


def run_evaluation(run: Path, out: Path | None = None):
    manifest_path = run / "manifest.json"
    manifest = json.loads(manifest_path.read_text())
    if manifest.get("schema") != "dnd-chronicle-e2e/1" or not isinstance(manifest.get("tests"), list):
        raise ValueError("expected dnd-chronicle-e2e/1 manifest and tests array")
    coverage = coverage_map(manifest["tests"])
    text_model, text_ctx = model_info(TEXT_URL)
    vision_model, vision_ctx = model_info(VISION_URL)
    vision, vision_raw, vision_times = vision_observations(run, manifest["tests"], vision_model, vision_ctx or VISION_CONTEXT)
    evidence = evidence_for(run, manifest)
    glossary = select_glossary_entries(load_glossary(), json.dumps({"tests": evidence, "screenshots": vision}, ensure_ascii=False))
    prompt = {"rubric_version": RUBRIC_VERSION, "prompt_version": PROMPT_VERSION, "app_description": APP_DESCRIPTION, "required_flows": REQUIRED_FLOWS, "rubric": RUBRIC, "dnd_glossary_relevant_entries": glossary["entries"], "dnd_glossary_budget": {"included": glossary["included_count"], "truncated": glossary["truncated_count"]}, "runner_totals": manifest.get("totals"), "deterministic_coverage": {k: {"exercised": v["exercised"], "passed": v["passed"], "tests": [t["test"] for t in v["tests"]]} for k, v in coverage.items()}, "limitations": manifest.get("limitations", []), "tests": evidence, "vision_observations": vision, "output_schema": {"per_test": [{"test": "Class.name from manifest", "judge_verdict": "pass|fail|skip", "agrees_with_runner": True, "cited_evidence": ["test name and artifact path"], "rationale": "..."}], "rubric_scores": {"functional_coverage": {"score": "0-10", "rationale": "..."}, "ux_design_quality": {}, "accessibility": {}, "failure_analysis": {}, "dnd_terminology_accuracy": {}}, "overall_score": "0-10", "overall_rationale": "..."}, "instruction": "There are " + str(len(REQUIRED_FLOWS)) + " required flows; use deterministic_coverage as ground truth for which flows each test exercised and call out any flow not exercised. Judge only tests present in the manifest. Cite test names and artifact paths. Use screenshot observations for visual claims; do not infer invisible UI properties. Glossary contains only entries whose terms or aliases occur in evidence; proper nouns are bare names."}
    prompt_text = json.dumps(prompt, ensure_ascii=False)
    if estimate_tokens(prompt_text) > (text_ctx or TEXT_CONTEXT) * .80:
        raise ValueError("text evidence exceeds conservative judge context budget; shorten source artifacts")
    started = time.monotonic()
    final, final_raw = ask_json(TEXT_URL, text_model, [{"role": "user", "content": prompt_text}], 4500, lambda v: validate_final(v, manifest["tests"]), manifest["tests"])
    text_seconds = time.monotonic() - started
    result = {"schema": "dnd-chronicle-evaluation/1", "run_id": manifest.get("run_id"), "judge_models": {"text": {"id": text_model, "endpoint": TEXT_URL, "context_tokens": text_ctx or TEXT_CONTEXT}, "vision": {"id": vision_model, "endpoint": VISION_URL, "context_tokens": vision_ctx or VISION_CONTEXT}}, "params": {"temperature": 0, "seed": 42, "response_format": "json_object with retry fallback", "max_tokens": {"text": 4500, "vision": 1200}}, "rubric_version": RUBRIC_VERSION, "prompt_version": PROMPT_VERSION, "dnd_glossary_budget": {"included": glossary["included_count"], "truncated": glossary["truncated_count"]}, "deterministic_coverage": coverage, "judge": final, "vision_observations": vision, "timings_s": {"vision_requests": vision_times, "text_request": text_seconds, "total": sum(vision_times) + text_seconds}, "raw_responses": {"vision": vision_raw, "text": final_raw}}
    dest = run / "evaluation"
    dest.mkdir(parents=True, exist_ok=True)
    (dest / "evaluation.json").write_text(json.dumps(result, indent=2, ensure_ascii=False) + "\n")
    md = ["# Scribe Goblin e2e evaluation", "", f"Run: `{manifest.get('run_id', run.name)}` · Judge: `{text_model}` · Vision: `{vision_model}`", "", "## Coverage", "", "| Flow | Deterministic | Judge view |", "|---|---|---|"]
    for flow, item in coverage.items():
        md.append(f"| {flow} | {'passed' if item['passed'] else 'failed' if item['exercised'] else 'not exercised'} ({len(item['tests'])}) | see rubric |")
    md += ["", "## Tests", "", "| Test | Runner | Judge | Rationale |", "|---|---|---|---|"]
    runner_verdicts = {f"{e['class']}.{e['name']}": e["verdict"] for e in evidence}
    for t in final.get("per_test", []):
        md.append(f"| {t.get('test')} | {runner_verdicts.get(t.get('test'), '—')} | {t.get('judge_verdict')} | {str(t.get('rationale','')).replace('|','/')} |")
    md += ["", "## Scores", "", "| Area | Score | Rationale |", "|---|---:|---|"]
    for key, score in final.get("rubric_scores", {}).items():
        if isinstance(score, dict): md.append(f"| {key} | {score.get('score','—')} | {str(score.get('rationale','')).replace('|','/')} |")
    md += ["", f"Overall: **{final.get('overall_score', '—')}/10** — {final.get('overall_rationale', '')}", ""]
    (dest / "evaluation.md").write_text("\n".join(md))
    shutil.rmtree(dest / ".thumbs", ignore_errors=True)
    if out:
        out.mkdir(parents=True, exist_ok=True)
        shutil.copy2(dest / "evaluation.json", out / "evaluation.json")
        shutil.copy2(dest / "evaluation.md", out / "evaluation.md")
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("run_dir", nargs="?", default="build/e2e-artifacts/latest")
    parser.add_argument("--out", type=Path, help="also copy evaluation.json and evaluation.md here")
    args = parser.parse_args()
    result = run_evaluation(Path(args.run_dir).resolve(), args.out)
    print(f"Wrote {Path(args.run_dir) / 'evaluation/evaluation.json'} and evaluation.md")
    print(f"Models: text={result['judge_models']['text']['id']} ({result['judge_models']['text']['context_tokens']} ctx), vision={result['judge_models']['vision']['id']} ({result['judge_models']['vision']['context_tokens']} ctx)")
    print(f"Requests: {len(result['raw_responses']['vision']) + len(result['raw_responses']['text'])}; wall time: {result['timings_s']['total']:.1f}s")


if __name__ == "__main__":
    main()

import importlib.util
import json
import unittest
from pathlib import Path
from unittest.mock import patch

SCRIPT = Path(__file__).with_name("evaluate_e2e.py")
spec = importlib.util.spec_from_file_location("evaluate_e2e", SCRIPT)
evaluate = importlib.util.module_from_spec(spec)
spec.loader.exec_module(evaluate)


class EvaluateE2ETests(unittest.TestCase):
    def valid_judgment(self, per_test):
        return {
            "per_test": per_test,
            "rubric_scores": {key: {"score": 8, "rationale": "evidence"} for key in evaluate.RUBRIC},
            "overall_score": 8,
        }

    def test_requires_exactly_one_result_per_manifest_test(self):
        names = [{"class": "e2e.C", "name": name} for name in ("one", "two")]
        row = {"test": "e2e.C.one", "judge_verdict": "pass", "cited_evidence": ["e2e.C.one"], "rationale": "ok"}
        with self.assertRaisesRegex(ValueError, "missing=.*e2e.C.two"):
            evaluate.validate_final(self.valid_judgment([row]), names)
        with self.assertRaisesRegex(ValueError, "duplicate=.*e2e.C.one"):
            evaluate.validate_final(self.valid_judgment([row, dict(row), {**row, "test": "e2e.C.two"}]), names)
        with self.assertRaisesRegex(ValueError, "unexpected=.*extra"):
            evaluate.validate_final(self.valid_judgment([row, {**row, "test": "e2e.C.two"}, {**row, "test": "extra"}]), names)

    def test_extracts_fenced_or_prefixed_json(self):
        self.assertEqual(evaluate.extract_json('Here you go:\n```json\n{"ok": true}\n```'), {"ok": True})
        self.assertEqual(evaluate.extract_json('[{"x": 1}]'), [{"x": 1}])

    def test_estimate_tokens_is_conservative_char_budget(self):
        self.assertEqual(evaluate.estimate_tokens("abcd"), 2)
        self.assertGreaterEqual(evaluate.estimate_tokens("x" * 99), 33)

    def test_glossary_selection_matches_aliases_and_fuzzy_terms(self):
        entries = [
            {"term": "initiative", "aliases": ["init"], "category": "mechanic"},
            {"term": "Faerun", "aliases": [], "category": "proper_noun", "subtype": "place"},
            {"term": "spell", "aliases": [], "category": "other"},
        ]
        selected = evaluate.select_glossary_entries(entries, "Roll for init, then travel across Faeruun.")
        self.assertEqual([entry["term"] for entry in selected["entries"]], ["initiative", "Faerun"])

    def test_glossary_selection_reports_budget_truncation(self):
        entries = [{"term": f"creature term {i}", "aliases": [], "short_def": "A" * 90} for i in range(3)]
        selected = evaluate.select_glossary_entries(entries, " ".join(entry["term"] for entry in entries), token_budget=20)
        self.assertEqual(selected["included_count"] + selected["truncated_count"], 3)
        self.assertGreater(selected["truncated_count"], 0)

    def test_validator_requires_terminology_subscore(self):
        valid = self.valid_judgment([])
        evaluate.validate_final(valid, [])
        del valid["rubric_scores"]["dnd_terminology_accuracy"]
        with self.assertRaisesRegex(ValueError, "all rubric categories"):
            evaluate.validate_final(valid, [])

    def test_schema_retry_includes_manifest_test_names(self):
        names = [{"class": "e2e.C", "name": "one"}]
        row = {"test": "e2e.C.one", "judge_verdict": "pass", "cited_evidence": ["e2e.C.one"], "rationale": "ok"}
        valid = self.valid_judgment([row])
        with patch.object(evaluate, "chat", side_effect=["{}", json.dumps(valid)]) as chat:
            value, _ = evaluate.ask_json("unused", "model", [], 10, lambda result: evaluate.validate_final(result, names), names)
        self.assertEqual(value, valid)
        self.assertIn("e2e.C.one", chat.call_args_list[1].args[2][-1]["content"])

    def test_coverage_maps_only_matching_manifest_tests(self):
        tests = [
            {"class": "e2e.LaunchTest", "name": "launch", "verdict": "pass"},
            {"class": "e2e.SessionTest", "name": "createRenameDelete", "verdict": "pass"},
            {"class": "e2e.VoskNativeTest", "name": "realVosk", "verdict": "fail"},
        ]
        mapped = evaluate.coverage_map(tests)
        self.assertTrue(mapped["launch"]["passed"])
        self.assertEqual(len(mapped["session_create"]["tests"]), 1)
        self.assertTrue(mapped["session_rename"]["passed"])
        self.assertTrue(mapped["session_delete"]["passed"])
        self.assertTrue(mapped["real_vosk_native_path"]["exercised"])
        self.assertFalse(mapped["real_vosk_native_path"]["passed"])

    def test_explicit_flow_map_overrides_keywords(self):
        tests = [{"class": "e2e.ScribeGoblinE2ETest", "name": "test02CreateRenameDelete", "verdict": "pass"}]
        mapped = evaluate.coverage_map(tests)
        self.assertTrue(mapped["record_pause"]["passed"])
        self.assertTrue(mapped["open_session"]["passed"])
        self.assertFalse(mapped["export"]["exercised"])


if __name__ == "__main__":
    unittest.main()

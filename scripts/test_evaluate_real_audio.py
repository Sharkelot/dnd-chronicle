import importlib.util
import unittest
from pathlib import Path

SCRIPT = Path(__file__).with_name("evaluate_real_audio.py")
spec = importlib.util.spec_from_file_location("evaluate_real_audio", SCRIPT)
evaluate = importlib.util.module_from_spec(spec)
spec.loader.exec_module(evaluate)


class EvaluateRealAudioTests(unittest.TestCase):
    def test_terminology_comparison_uses_glossary_terms(self):
        entries = [
            {"term": "initiative", "aliases": ["init"]},
            {"term": "Faerun", "aliases": []},
        ]
        comparison = evaluate.dnd_term_comparison(entries, "Roll initiative before traveling to Faerun.", "Roll initiative before traveling onward.")
        self.assertEqual(comparison["reference_terms"], ["initiative", "Faerun"])
        self.assertEqual(comparison["hits"], ["initiative"])
        self.assertEqual(comparison["misses"], ["Faerun"])

    def test_judge_schema_requires_terminology_score(self):
        keys = ("transcript_accuracy", "speaker_separation_plausibility", "notes_usefulness_structure", "dnd_terminology_accuracy")
        judgment = {"overall_score": 8, "rubric_scores": {key: {"score": 8, "rationale": "evidence"} for key in keys}}
        evaluate.validate_judgment(judgment)
        del judgment["rubric_scores"]["dnd_terminology_accuracy"]
        with self.assertRaisesRegex(ValueError, "dnd_terminology_accuracy"):
            evaluate.validate_judgment(judgment)


if __name__ == "__main__":
    unittest.main()

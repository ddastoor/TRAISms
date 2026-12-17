"""MySms's on-device SMS intent classifier: the training script and the app must agree.

The model is trained by scripts/train_sms_intent_litert.py (pure Python) and run by LiteRtSmsIntentClassifier.kt
(LiteRT on a phone, Kotlin in JVM tests). These checks keep the two in step: labels and their order, the "bill"
labels and cut-off the amount parser uses, the feature regexes, the shipped files, and that the held-out test
messages were never trained on.
"""

from __future__ import annotations

import ast
import importlib.util
import json
import re
import struct
import sys
import unittest
from pathlib import Path

REPO = Path(__file__).resolve().parents[3]
SCRIPTS = REPO / "scripts"
TRAIN = SCRIPTS / "train_sms_intent_litert.py"
DATA = SCRIPTS / "sms_intent_training_data.py"
MODELS = REPO / "app" / "src" / "main" / "assets" / "models"
CLASSIFIER_KT = REPO / "app" / "src" / "main" / "java" / "com" / "example" / "domain" / "classifier" / "LiteRtSmsIntentClassifier.kt"
PARSER_KT = REPO / "app" / "src" / "main" / "java" / "com" / "example" / "domain" / "finance" / "MoneyTextParser.kt"
FIXTURE = REPO / "app" / "src" / "test" / "resources" / "sms_intent_parity_fixture.json"


def _load(path: Path, name: str):
    spec = importlib.util.spec_from_file_location(name, path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


class SmsIntentClassifierSpec(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.train = _load(TRAIN, "train_sms_intent_litert_spec")
        cls.data = cls.train.DATA
        cls.kotlin = CLASSIFIER_KT.read_text(encoding="utf-8")
        cls.parser = PARSER_KT.read_text(encoding="utf-8")

    def _kotlin_enum(self) -> list[str]:
        body = re.search(r"enum class SmsSemanticIntent \{(.*?);\s*companion object", self.kotlin, re.S).group(1)
        body = re.sub(r"/\*\*.*?\*/", "", body, flags=re.S)
        return [name.strip() for name in body.split(",") if name.strip()]

    def _kotlin_set(self, name: str) -> set[str]:
        body = re.search(rf"val {name}: Set<SmsSemanticIntent> = setOf\((.*?)\)", self.kotlin, re.S).group(1)
        return {n.strip() for n in body.split(",") if n.strip()}

    def test_labels_match_the_kotlin_enum_in_order(self) -> None:
        self.assertEqual(self.data.INTENT_LABELS, self._kotlin_enum())

    def test_bill_group_and_cutoff_match_the_amount_parser(self) -> None:
        self.assertEqual(set(self.train.BILL_LABELS), self._kotlin_set("BILL"))
        self.assertFalse(set(self.train.RECEIPT_LABELS) & set(self.train.BILL_LABELS))
        cutoff = float(re.search(r"LITERT_FUTURE_PREDEBIT_CONFIDENCE = ([0-9.]+)f", self.parser).group(1))
        self.assertAlmostEqual(self.train.PREDEBIT_MIN_BILL, cutoff)
        # The model is asked only when the regexes can't tell; a completed debit is never a future one.
        self.assertIn("if (explicitCompletedDebitRegex.containsMatchIn(body)) return false", self.parser)
        self.assertIn("pred.probabilityOf(SmsSemanticIntent.BILL) >= LITERT_FUTURE_PREDEBIT_CONFIDENCE", self.parser)
        fixture = json.loads(FIXTURE.read_text(encoding="utf-8"))
        self.assertEqual(fixture["bill_labels"], self.train.BILL_LABELS)
        self.assertAlmostEqual(fixture["predebit_min_bill"], self.train.PREDEBIT_MIN_BILL)
        # The "settled" group only served the removed Money & Bills overrule.
        self.assertNotIn("SETTLED", self.kotlin)

    def test_every_feature_regex_is_mirrored_exactly_in_kotlin(self) -> None:
        for name, pattern in self.train.SIGNAL_PATTERNS:
            self.assertIn(f'Regex("""{pattern}""")', self.kotlin, name)
            self.assertIn(f'"{name}" to ', self.kotlin, name)
        for py, kt in [
            (r"[^\x20-\x7e]", 'Regex("""[^\\x20-\\x7e]""")'),
            (r"[^a-z0-9/+-]+", 'Regex("""[^a-z0-9/+-]+""")'),
            (r"[-/]+", 'Regex("""[-/]+""")'),
        ]:
            self.assertIn(kt, self.kotlin, py)
        self.assertIn('text.replace("\\u20B9", " rs ")', self.kotlin)

    def test_shipped_model_files_agree_with_each_other(self) -> None:
        vocab = [line for line in (MODELS / "sms_intent_vocab.txt").read_text(encoding="utf-8").split("\n") if line]
        self.assertEqual(len(vocab), len(set(vocab)))
        tflite = (MODELS / "sms_intent_classifier.tflite").read_bytes()
        self.assertEqual(tflite[4:8], b"TFL3")
        self.assertLess(len(tflite), 400_000)
        weights = (MODELS / "sms_intent_weights.bin").read_bytes()
        self.assertEqual(weights[:4], b"MSIW")
        version, features, hidden, classes = struct.unpack("<IIII", weights[4:20])
        self.assertEqual((version, features, classes), (1, len(vocab), len(self.data.INTENT_LABELS)))
        self.assertEqual(len(weights), 20 + 4 * (hidden * features + hidden + classes * hidden + classes))
        self.assertFalse((MODELS / "sms_intent_weights.json").exists(), "the JSON weights were replaced by the .bin")
        fixture = json.loads(FIXTURE.read_text(encoding="utf-8"))
        self.assertEqual(fixture["labels"], self.data.INTENT_LABELS)
        self.assertEqual(fixture["num_features"], len(vocab))
        self.assertEqual({c["split"] for c in fixture["cases"]}, {"eval", "test", "train", "edge"})

    def test_held_out_messages_were_never_trained_on(self) -> None:
        def norm(text: str) -> str:
            return " ".join(text.lower().split())

        trained = {norm(body) for _sender, body, _label, _t in self.data.generate_training_examples()}
        trained |= {norm(body) for body, _label in self.data.CURATED_EXAMPLES}
        for name in ("EVAL_SET", "TEST_SET"):
            rows = getattr(self.data, name)
            self.assertGreaterEqual(len(rows), 60, name)
            for _sender, body, label in rows:
                self.assertIn(label, self.data.INTENT_LABELS)
                self.assertNotIn(norm(body), trained, f"{name} message is in the training data: {body}")
        self.assertFalse({norm(b) for _s, b, _l in self.data.EVAL_SET} & {norm(b) for _s, b, _l in self.data.TEST_SET})

    def test_training_is_standard_library_only_and_offline(self) -> None:
        allowed = set(sys.stdlib_module_names) | {"__future__"}
        for path in (TRAIN, DATA):
            tree = ast.parse(path.read_text(encoding="utf-8"))
            for node in ast.walk(tree):
                if isinstance(node, ast.Import):
                    names = [a.name.split(".")[0] for a in node.names]
                elif isinstance(node, ast.ImportFrom):
                    names = [(node.module or "").split(".")[0]]
                else:
                    continue
                for name in names:
                    self.assertIn(name, allowed, f"{path.name} imports {name}")
        # The app reads the model from its own assets; nothing is downloaded.
        self.assertNotRegex(self.kotlin, r"https?://|URL\(|HttpURLConnection|downloadModel")


if __name__ == "__main__":
    unittest.main()

"""Run from repository root: python -m unittest discover -s Docs/ai-agent/phase10-nlu-audit -p test_regex_3b.py"""
import csv
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path


class Regex3bInventoryTest(unittest.TestCase):
    def test_retired_grammar_and_current_counts(self):
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory) / "inventory.tsv"
            subprocess.run([sys.executable, "Docs/ai-agent/phase10-nlu-audit/regex_inventory.py", str(output)], check=True)
            with output.open(encoding="utf-8") as stream:
                rows = list(csv.DictReader(stream, delimiter="\t"))
        self.assertEqual(259, len(rows), "origin/master 263; 3b removes four sites")
        self.assertEqual(64, sum(row["group"] == "C" for row in rows), "baseline C=68")
        source = Path("ai-agent-service/src/main/java/com/example/aiagent")
        self.assertNotIn("NIGHTS_REPLY", (source / "nlu/RelativeDateResolver.java").read_text(encoding="utf-8"))
        self.assertNotIn("stayCompletion(", (source / "orchestration/AgentOrchestrator.java").read_text(encoding="utf-8"))

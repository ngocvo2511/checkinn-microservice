"""Run from repository root: python -m unittest discover -s Docs/ai-agent/phase10-nlu-audit -p test_regex_batch2.py

Phase 10 step 3 batch 2: origin/master ceed8350 has 268 inventoried sites (C=64). Batch 2 removes two group C sites:
R118 (reset sentences) and R128 (relative price). It adds none. R028, R029 and R030 (comparison pair grammar) were removed
first and restored as in ceed8350 after the live probe (probe-batch2-v1): HYBRID v4 read "rẻ hơn" / "giá và đánh giá" in
those comparisons as an unsupported SORT and refused the whole sentence.
"""
import csv
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path


class RegexBatch2InventoryTest(unittest.TestCase):
    def test_counts_and_retired_grammar(self):
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory) / "inventory.tsv"
            subprocess.run([sys.executable, "Docs/ai-agent/phase10-nlu-audit/regex_inventory.py", str(output)], check=True)
            with output.open(encoding="utf-8") as stream:
                rows = list(csv.DictReader(stream, delimiter="\t"))
        self.assertEqual(266, len(rows), "origin/master ceed8350 has 268; batch 2 removes two sites")
        self.assertEqual(62, sum(row["group"] == "C" for row in rows), "origin/master C=64")
        regexes = {row["regex"] for row in rows}
        for retired in ("tim lai tu dau|bat dau tim khach san moi|xoa cac tieu chi tim kiem truoc",
                        "(giam|tang) muc gia (toi da|toi thieu)"):
            self.assertFalse(any(retired in r for r in regexes), retired)
        source = Path("ai-agent-service/src/main/java/com/example/aiagent/nlu")
        comparison = (source / "ComparisonRouting.java").read_text(encoding="utf-8")
        # Restored after the live probe: R028 (ordinal pair), R029/R030 (name pair).
        self.assertIn(") hay (", comparison)
        self.assertIn("String ORDINAL", comparison)
        self.assertEqual((Path("ai-agent-service/src/main/java/com/example/aiagent/nlu/ComparisonRouting.java")).read_bytes(),
                         subprocess.run(["git", "show", "ceed8350:ai-agent-service/src/main/java/com/example/aiagent/nlu/ComparisonRouting.java"],
                                        check=True, capture_output=True).stdout, "ComparisonRouting is restored as in ceed8350")
        # Kept on purpose (no v4 reading with the same effect): R026, R027, R124, R127.
        self.assertIn("hai khach san dau tien", comparison)
        resolver = (source / "VietnameseContextResolver.java").read_text(encoding="utf-8")
        self.assertIn("(muon hon|som hon|them)", resolver)
        self.assertIn("doi ca ngay nhan va tra phong som hon", resolver)


if __name__ == "__main__":
    unittest.main()

"""Run from repository root: python -m unittest discover -s Docs/ai-agent/phase10-nlu-audit -p test_regex_batch2.py

Phase 10 step 3 batch 2: origin/master ceed8350 has 268 inventoried sites (C=64). Batch 2 removes two group C sites:
R118 (reset sentences) and R128 (relative price). It adds none. R028, R029 and R030 (comparison pair grammar) were removed
first and restored as in ceed8350 after the live probe (probe-batch2-v1): HYBRID v4 read "rẻ hơn" / "giá và đánh giá" in
those comparisons as an unsupported SORT and refused the whole sentence.

Updated by phase 10 contract C1 (test_regex_c1.py): C1 removes R026-R030, R124 and R127 (with the dead R025 in
ComparisonRouting.parse), so the counts below are the C1 counts (266 -> 258, C 62 -> 55) and the "restored as in
ceed8350" / "kept on purpose" assertions are replaced by their C1 counterparts. The batch 2 removals are still checked.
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
        # Batch 2 left 266 (C=62); contract C1 then removes eight more (see test_regex_c1.py).
        self.assertEqual(246, len(rows), "origin/master ceed8350 has 268; batch 2 removes two sites, contract C1 eight, C2 twelve")
        self.assertEqual(44, sum(row["group"] == "C" for row in rows), "origin/master C=64; batch 2 C=62; contract C1 C=55, C2 C=44")
        regexes = {row["regex"] for row in rows}
        for retired in ("tim lai tu dau|bat dau tim khach san moi|xoa cac tieu chi tim kiem truoc",
                        "(giam|tang) muc gia (toi da|toi thieu)"):
            self.assertFalse(any(retired in r for r in regexes), retired)
        source = Path("ai-agent-service/src/main/java/com/example/aiagent/nlu")
        comparison = (source / "ComparisonRouting.java").read_text(encoding="utf-8")
        # Contract C1: the restored pair grammar (R028-R030) and the forms batch 2 kept (R026, R027, R124, R127) are
        # retired; HYBRID v4 reads them (compare, group references, SHIFT_DAYS).
        self.assertNotIn(") hay (", comparison)
        self.assertNotIn("String ORDINAL", comparison)
        self.assertNotIn("hai khach san dau tien", comparison)
        resolver = (source / "VietnameseContextResolver.java").read_text(encoding="utf-8")
        self.assertNotIn("(muon hon|som hon|them)", resolver)
        self.assertNotIn("doi ca ngay nhan va tra phong som hon", resolver)


if __name__ == "__main__":
    unittest.main()

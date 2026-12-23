"""Run from repository root: python -m unittest discover -s Docs/ai-agent/phase10-nlu-audit -p test_regex_c1.py

Phase 10 contract C1: origin/master 62370716 has 266 inventoried sites (C=62). C1 removes R026, R027 (with the literals
without an ordinal that ComparisonRouting.parse answered), R028, R029, R030, R124 and R127: seven group C sites. With them
goes the whole of ComparisonRouting.parse, which also held one group A site (R025, the trailing punctuation strip
"[.?!]+$" used only by that parse), so the count falls by eight: 266 -> 258, C 62 -> 55.

C1 adds no site. One existing group B site changes: ExtractionValidator.SHIFT_LATER gains the word "them" (a word added to
an existing validator list, allowed by the 2026-12-19 decision; documented in AI_AGENT_PHASE10_CONTRACT_C1_V1.md). The new
validator helpers (groupMismatch, bareThem) tokenize with a character loop, not a regex.

The master inventory is computed from `git archive 62370716`, so the commit must be present in the local clone.
"""
import csv
import io
import subprocess
import sys
import tarfile
import tempfile
import unittest
from collections import Counter
from pathlib import Path

BASE = "62370716"
MERGED_C2 = "5e9b21af"  # batch 3c changes the tree after C2, so "after" is read from the C2 merge, not the working tree
INVENTORY = Path("Docs/ai-agent/phase10-nlu-audit/regex_inventory.py").resolve()


def inventory(root):
    with tempfile.TemporaryDirectory() as directory:
        output = Path(directory) / "inventory.tsv"
        subprocess.run([sys.executable, str(INVENTORY), str(output)], check=True, cwd=root)
        with output.open(encoding="utf-8") as stream:
            return list(csv.DictReader(stream, delimiter="\t"))


def committed(commit):
    """Inventory of the service sources of a commit (git archive; the commit must be in the local clone)."""
    archive = subprocess.run(["git", "archive", commit, "ai-agent-service/src/main/java"], check=True, capture_output=True).stdout
    with tempfile.TemporaryDirectory() as directory:
        with tarfile.open(fileobj=io.BytesIO(archive)) as tar:
            tar.extractall(directory, filter="data")
        return inventory(Path(directory))


def key(row):
    return row["file"], row["member"], row["kind"], row["group"], row["regex"]


class RegexC1InventoryTest(unittest.TestCase):
    def test_counts_removed_sites_and_no_new_site(self):
        after = committed(MERGED_C2)
        before = committed(BASE)
        self.assertEqual(266, len(before), "origin/master 62370716")
        self.assertEqual(62, sum(r["group"] == "C" for r in before))
        self.assertEqual(246, len(after), "C1 removes eight sites, C2 twelve")
        self.assertEqual(44, sum(r["group"] == "C" for r in after))

        removed = Counter(map(key, before)) - Counter(map(key, after))
        added = Counter(map(key, after)) - Counter(map(key, before))
        # C2 removes eleven additional group C sites checked individually in test_regex_c2.py.
        removed_c = [k for k in removed if k[3] == "C"]
        self.assertEqual(18, len(removed_c))
        with Path(__file__).with_name("regex-inventory-v1.tsv").open(encoding="utf-8") as stream:
            c2 = {key(row) for row in csv.DictReader(stream, delimiter="\t")
                  if row["id"] in {"R073", "R074", "R075", "R079", "R080", "R081", "R082", "R083", "R115", "R116", "R117"}}
        self.assertTrue(c2.issubset(removed_c))
        removed_c = [k for k in removed_c if k not in c2]
        self.assertEqual(7, len(removed_c), removed_c)
        self.assertEqual({"nlu/ComparisonRouting.java": 5, "nlu/VietnameseContextResolver.java": 2},
                         dict(Counter(k[0] for k in removed_c)))
        self.assertIn(("nlu/ComparisonRouting.java", "parse()", "String.replaceAll", "A", "[.?!]+$"), removed)
        # 0 new sites: the only "added" row is SHIFT_LATER, the same site (file, member, kind) with "them" in its list.
        self.assertEqual(1, len(added), added)
        (changed,) = added
        self.assertEqual(("nlu/ExtractionValidator.java", "SHIFT_LATER", "Pattern.compile", "B"), changed[:4])
        self.assertIn("|them)", changed[4])
        self.assertIn(changed[:4], {k[:4] for k in removed})

        source = Path("ai-agent-service/src/main/java/com/example/aiagent/nlu")
        comparison = (source / "ComparisonRouting.java").read_text(encoding="utf-8")
        for retired in ("hai khach san dau tien", "vua tim", ") hay (", "String ORDINAL", "parse("):
            self.assertNotIn(retired, comparison, retired)
        resolver = (source / "VietnameseContextResolver.java").read_text(encoding="utf-8")
        for retired in ("(muon hon|som hon|them)", "doi ca ngay nhan va tra phong som hon", "ComparisonRouting.parse"):
            self.assertNotIn(retired, resolver, retired)


if __name__ == "__main__":
    unittest.main()

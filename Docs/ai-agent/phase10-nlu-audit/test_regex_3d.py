"""Run from repository root: python -X utf8 -m unittest discover -s Docs/ai-agent/phase10-nlu-audit -p test_regex_3d.py

Phase 10 step 3 batch 3d against the merged 3c tree 69a0535f: 236 -> 230 sites, group C 34 -> 33. Seven sites leave the code:
R034, R039, R040, R174, R235, R237 and R129 (the copy of R174 in VietnameseExtraction.corroborate, group C). One shared site
is added, NluVocabulary.wholePhrase. The words moved to nlu/vietnamese-vocabulary-v1.json; the system still uses all of them.
"""
import csv
import json
import subprocess
import unittest
from collections import Counter
from pathlib import Path

from test_regex_c1 import committed, key

MOVED = ("R034", "R039", "R040", "R174", "R235", "R237", "R129")
MERGED_3D = "68ca5f56"  # the validator merge changes the tree and the file after 3d, so both are read from the 3d merge
VOCABULARY = "ai-agent-service/src/main/resources/nlu/vietnamese-vocabulary-v1.json"


class Regex3dInventoryTest(unittest.TestCase):
    def test_moved_ids_and_one_shared_site(self):
        with Path(__file__).with_name("regex-inventory-v1.tsv").open(encoding="utf-8") as stream:
            audit = {r["id"]: key(r) for r in csv.DictReader(stream, delimiter="\t")}
        before = Counter(map(key, committed("69a0535f")))
        after = Counter(map(key, committed(MERGED_3D)))
        self.assertEqual(236, before.total())
        self.assertEqual(230, after.total())
        self.assertEqual(Counter(audit[i] for i in MOVED), before - after)
        added = after - before
        self.assertEqual(1, added.total(), added)
        self.assertEqual(("nlu/NluVocabulary.java", "wholePhrase()", "Pattern.compile", "D"), next(iter(added))[:4])
        self.assertEqual(34, sum(n for site, n in before.items() if site[3] == "C"))
        self.assertEqual(33, sum(n for site, n in after.items() if site[3] == "C"))

    def test_word_counts(self):
        words = json.loads(subprocess.run(["git", "show", f"{MERGED_3D}:{VOCABULARY}"], check=True, capture_output=True).stdout)
        self.assertEqual({"destinations": 8, "fillers": 25, "unsupportedCriteria": 8, "guestGroups": 6, "soloGuests": 2},
                         {name: len(values) for name, values in words.items() if name != "version"})


if __name__ == "__main__":
    unittest.main()

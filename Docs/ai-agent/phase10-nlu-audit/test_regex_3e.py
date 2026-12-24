"""Run from repository root: python -X utf8 -m unittest discover -s Docs/ai-agent/phase10-nlu-audit -p test_regex_3e.py

Phase 10 batch 3e against the merged validator tree 3a788048 and the stable IDs of the original audit: 215 -> 205 sites, group C
33 -> 24, no new site. R132 ("chỗ nghỉ") was removed first and restored after the live probe (gate U2, 2/6). R130, R131 and R136 leave the service with the offline extraction path and the fixed-sentence rewrites;
R206 stays with one alternative less, so its source text changes on both sides.
"""
import csv
import subprocess
import unittest
from collections import Counter
from pathlib import Path

from test_regex_c1 import committed, key

BASE = "3a788048"
MERGED_3E = "160d3ccc"  # the price and day range fix edits three sites after this merge, so "after" is the merged tree
REMOVED = ("R130", "R131", "R133", "R134", "R136", "R137", "R138", "R161", "R177", "R186")
KEPT = ("R076", "R077", "R132", "R135", "R153", "R154", "R164", "R166", "R168", "R169", "R170", "R175", "R176", "R180", "R195", "R204")
DROPPED_PART = "(?:bo|xoa|khong can) (?:bo loc )?(?:dia diem|ten khach san|gia|so sao)|"


class Regex3eInventoryTest(unittest.TestCase):
    def test_removed_ids_and_no_additions(self):
        with Path(__file__).with_name("regex-inventory-v1.tsv").open(encoding="utf-8") as stream:
            audit = {r["id"]: key(r) for r in csv.DictReader(stream, delimiter="\t")}
        before = Counter(map(key, committed(BASE)))
        after = Counter(map(key, committed(MERGED_3E)))
        self.assertEqual(215, before.total())
        self.assertEqual(205, after.total())
        old = audit["R206"]
        slim = tuple(part.replace(DROPPED_PART, "") for part in old)
        self.assertNotEqual(old, slim)
        self.assertEqual(Counter([audit[i] for i in REMOVED] + [old]), before - after)
        self.assertEqual(Counter([slim]), after - before)
        self.assertEqual(33, sum(n for site, n in before.items() if site[3] == "C"))
        self.assertEqual(24, sum(n for site, n in after.items() if site[3] == "C"))
        for i in KEPT:
            self.assertEqual(before[audit[i]], after[audit[i]], i)
            self.assertGreater(after[audit[i]], 0, i)

    def test_word_file_is_unchanged(self):
        """No phrase was moved from a regex to a word list."""
        path = "ai-agent-service/src/main/resources/nlu/vietnamese-vocabulary-v1.json"
        old, new = (subprocess.run(["git", "show", f"{commit}:{path}"], check=True, capture_output=True).stdout for commit in (BASE, MERGED_3E))
        self.assertEqual(old, new)


if __name__ == "__main__":
    unittest.main()

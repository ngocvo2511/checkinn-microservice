"""Run from repository root: python -X utf8 -m unittest discover -s Docs/ai-agent/phase10-nlu-audit -p test_regex_3c.py

Phase 10 step 3 batch 3c against the merged C2 tree 5e9b21af and the stable IDs of the original audit: 246 -> 236 sites,
group C 44 -> 34, no new site. Ten parser phrasing sites go. R154, R164, R166 and R180 were in the planned scope and stay:
- R154: without it "muốn tìm một phòng ở X" is read with rooms = 1 instead of being asked;
- R164: removed first, restored after the live probe (0/6, the model marks "giá tham khảo" as unsupported);
- R166/R180: two destinations in one sentence throw before the turn can be routed to the model.
"""
import csv
import unittest
from collections import Counter
from pathlib import Path

from test_regex_c1 import committed, key

REMOVED = ("R155", "R156", "R157", "R158", "R159", "R160", "R165", "R167", "R179", "R181")
MERGED_3C = "69a0535f"  # batch 3d moves word lists out of the code, so "after" is the 3c merge, not the working tree
KEPT = ("R154", "R164", "R166", "R180", "R175", "R176", "R177", "R178")


class Regex3cInventoryTest(unittest.TestCase):
    def test_removed_ids_and_no_additions(self):
        with Path(__file__).with_name("regex-inventory-v1.tsv").open(encoding="utf-8") as stream:
            audit = {r["id"]: key(r) for r in csv.DictReader(stream, delimiter="\t")}
        before = Counter(map(key, committed("5e9b21af")))
        after = Counter(map(key, committed(MERGED_3C)))
        self.assertEqual(246, before.total())
        self.assertEqual(236, after.total())
        self.assertEqual(Counter(audit[i] for i in REMOVED), before - after)
        self.assertFalse(after - before, after - before)
        self.assertEqual(44, sum(n for site, n in before.items() if site[3] == "C"))
        self.assertEqual(34, sum(n for site, n in after.items() if site[3] == "C"))
        for i in KEPT:
            self.assertEqual(before[audit[i]], after[audit[i]], i)
            self.assertGreater(after[audit[i]], 0, i)

    def test_filler_words_are_unchanged(self):
        """No phrase was moved from a regex to the word list the validator shares."""
        import subprocess
        path = "ai-agent-service/src/main/java/com/example/aiagent/nlu/VietnameseParser.java"
        show = lambda commit: subprocess.run(["git", "show", commit + ":" + path], check=True, capture_output=True).stdout.decode("utf-8")
        old, new = show("5e9b21af"), show(MERGED_3C)
        line = lambda text: next(x.strip() for x in text.splitlines() if "Set<String> FILLERS" in x)
        self.assertEqual(line(old), line(new))
        self.assertNotIn("keepFilter", new)


if __name__ == "__main__":
    unittest.main()

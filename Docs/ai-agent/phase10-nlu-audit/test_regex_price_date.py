"""Run from repository root: python -X utf8 -m unittest discover -s Docs/ai-agent/phase10-nlu-audit -p test_regex_price_date.py

Price and day range fix against the merged 3e tree 160d3ccc: still 205 sites and 24 of group C. Two format sites (group A) are edited
in place, nothing is added or removed: the last replacement of normalizeGrammar and SHORT_RANGE.
"""
import subprocess
import unittest
from collections import Counter
from pathlib import Path

from test_regex_c1 import committed, inventory, key

BASE = "160d3ccc"
EDITED = {("nlu/VietnameseNumbers.java", "normalizeGrammar()"), ("nlu/RelativeDateResolver.java", "SHORT_RANGE")}
WORDS = "ai-agent-service/src/main/resources/nlu/vietnamese-vocabulary-v1.json"


class RegexPriceDateInventoryTest(unittest.TestCase):
    def test_two_format_sites_are_edited_in_place(self):
        before, after = Counter(map(key, committed(BASE))), Counter(map(key, inventory(Path.cwd())))
        self.assertEqual(205, before.total())
        self.assertEqual(205, after.total())
        for gone in (before - after, after - before):
            self.assertEqual(2, gone.total())
            self.assertEqual(EDITED, {(file, member) for file, member, *_ in gone})
            self.assertEqual({"A"}, {group for _, _, _, group, _ in gone})
        for sites in (before, after):
            self.assertEqual(24, sum(n for site, n in sites.items() if site[3] == "C"))

    def test_word_file_is_unchanged(self):
        old = subprocess.run(["git", "show", f"{BASE}:{WORDS}"], check=True, capture_output=True).stdout
        self.assertEqual(old.replace(b"\r\n", b"\n"), Path(WORDS).read_bytes().replace(b"\r\n", b"\n"))


if __name__ == "__main__":
    unittest.main()

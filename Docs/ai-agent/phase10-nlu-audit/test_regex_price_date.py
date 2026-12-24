"""Run from repository root: python -X utf8 -m unittest discover -s Docs/ai-agent/phase10-nlu-audit -p test_regex_price_date.py

Price and day range fix (faults A-G) against the merged 3e tree 160d3ccc: still 205 sites and 24 of group C, none added or removed.
Six sites are edited in place: the last replacement of normalizeGrammar, SHORT_RANGE, SHORT_MILLION ("1 triệu 5"), the count of
people and rooms with its remover (now one shared expression), and the "d đến d/M/yyyy" rewrite (not after "từ 1 triệu").
"""
import subprocess
import unittest
from collections import Counter
from pathlib import Path

from test_regex_c1 import committed, key

BASE = "160d3ccc"
HEAD = "eb5175dc"  # the last commit of this fix, before master (with the itinerary feature) was merged into its branch
EDITED = Counter({("nlu/VietnameseNumbers.java", "normalizeGrammar()", "A"): 1, ("nlu/RelativeDateResolver.java", "SHORT_RANGE", "A"): 1,
                  ("nlu/ExtractionValidator.java", "SHORT_MILLION", "B"): 1, ("nlu/VietnameseExtraction.java", "literalUtterance()", "A"): 1,
                  ("nlu/VietnameseParser.java", "extract()", "A"): 1, ("nlu/VietnameseParser.java", "extract()", "C"): 1})
WORDS = "ai-agent-service/src/main/resources/nlu/vietnamese-vocabulary-v1.json"


class RegexPriceDateInventoryTest(unittest.TestCase):
    def test_six_sites_are_edited_in_place(self):
        before, after = Counter(map(key, committed(BASE))), Counter(map(key, committed(HEAD)))
        self.assertEqual(205, before.total())
        self.assertEqual(205, after.total())
        for gone in (before - after, after - before):
            self.assertEqual(EDITED, Counter((file, member, group) for file, member, _, group, _ in gone.elements()))
        for sites in (before, after):
            self.assertEqual(24, sum(n for site, n in sites.items() if site[3] == "C"))

    def test_word_file_is_unchanged(self):
        old = subprocess.run(["git", "show", f"{BASE}:{WORDS}"], check=True, capture_output=True).stdout
        self.assertEqual(old.replace(b"\r\n", b"\n"), Path(WORDS).read_bytes().replace(b"\r\n", b"\n"))


if __name__ == "__main__":
    unittest.main()

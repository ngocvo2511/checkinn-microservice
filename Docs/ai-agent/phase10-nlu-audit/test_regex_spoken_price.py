"""Run from repository root: python -X utf8 -m unittest discover -s Docs/ai-agent/phase10-nlu-audit -p test_regex_spoken_price.py

Prices and counts in words (faults H, I, J) against master 81334ed3: still 251 sites and 24 of group C, none added or removed.
Five sites are edited in place: two replacements of normalizeGrammar ("triệu … nghìn/ngàn/k", "number + unit"), the approximate price,
the number words of an amount, and SHORT_MILLION ("1 triệu tư"). The 46 sites of the itinerary feature are not touched.
"""
import subprocess
import unittest
from collections import Counter
from pathlib import Path

from test_regex_c1 import committed, inventory, key

BASE = "81334ed3"
EDITED = Counter({("nlu/VietnameseNumbers.java", "normalizeGrammar()", "A"): 2, ("nlu/ExtractionValidator.java", "SHORT_MILLION", "B"): 1,
                  ("nlu/PriceExpressions.java", "NUMBER_WORDS", "A"): 1, ("nlu/PriceExpressions.java", "APPROXIMATE_PRICE", "A"): 1})
WORDS = "ai-agent-service/src/main/resources/nlu/vietnamese-vocabulary-v1.json"


class RegexSpokenPriceInventoryTest(unittest.TestCase):
    def test_five_sites_are_edited_in_place(self):
        before, after = Counter(map(key, committed(BASE))), Counter(map(key, inventory(Path.cwd())))
        self.assertEqual(251, before.total())
        self.assertEqual(251, after.total())
        for gone in (before - after, after - before):
            self.assertEqual(EDITED, Counter((file, member, group) for file, member, _, group, _ in gone.elements()))
        for sites in (before, after):
            self.assertEqual(24, sum(n for site, n in sites.items() if site[3] == "C"))

    def test_word_file_is_unchanged(self):
        old = subprocess.run(["git", "show", f"{BASE}:{WORDS}"], check=True, capture_output=True).stdout
        self.assertEqual(old.replace(b"\r\n", b"\n"), Path(WORDS).read_bytes().replace(b"\r\n", b"\n"))


if __name__ == "__main__":
    unittest.main()

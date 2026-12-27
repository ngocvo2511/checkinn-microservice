"""Run from repository root: python -X utf8 -m unittest discover -s Docs/ai-agent/phase10-nlu-audit -p test_regex_preference_fix.py

Preference search fix against master 4ed2d85d: the two refusal patterns leave ExtractionValidator (their words are vocabulary now),
nothing is added or edited. test_regex_closing_fix.py stays as the evidence of d0243fad and fails since PR #91 added sites.
"""
import unittest
from collections import Counter
from pathlib import Path

from test_regex_c1 import committed, inventory, key


class RegexPreferenceFixInventoryTest(unittest.TestCase):
    def test_only_the_two_refusal_patterns_are_removed(self):
        before, after = Counter(map(key, committed("4ed2d85d"))), Counter(map(key, inventory(Path.cwd())))
        removed, added = before - after, after - before
        self.assertEqual(Counter(), added)
        self.assertEqual({("ExtractionValidator", "REFUSAL"): 1, ("ExtractionValidator", "STARTS_REFUSED"): 1},
                         dict(Counter((Path(site[0]).stem, site[1]) for site in removed.elements())))


if __name__ == "__main__":
    unittest.main()

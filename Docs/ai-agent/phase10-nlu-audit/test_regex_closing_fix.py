"""Run from repository root: python -X utf8 -m unittest discover -s Docs/ai-agent/phase10-nlu-audit -p test_regex_closing_fix.py

Closing fix (P1-P4) against master d0243fad: still 251 sites and 24 of group C, none added, removed or edited.
"""
import unittest
from collections import Counter
from pathlib import Path

from test_regex_c1 import committed, inventory, key


class RegexClosingFixInventoryTest(unittest.TestCase):
    def test_no_site_changes(self):
        before, after = Counter(map(key, committed("d0243fad"))), Counter(map(key, inventory(Path.cwd())))
        self.assertEqual(251, before.total())
        self.assertEqual((Counter(), Counter()), (before - after, after - before))
        self.assertEqual(24, sum(n for site, n in after.items() if site[3] == "C"))


if __name__ == "__main__":
    unittest.main()

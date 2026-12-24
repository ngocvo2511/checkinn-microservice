"""Run from repository root: python -X utf8 -m unittest discover -s Docs/ai-agent/phase10-nlu-audit -p test_regex_validator.py

Phase 10 validator merge against the merged 3d tree 68ca5f56: 230 -> 215 sites, group C stays 33 (the same sites). No rule is
dropped: 15 sites become 4 shared ones, 3 go to code that was already there and one word list moves to the vocabulary file; a site that only changed its place or its
source text (its words now come from the file) is counted on both sides.
"""
import json
import subprocess
import unittest
from collections import Counter

from test_regex_c1 import committed, key

MERGED_VALIDATOR = "3a788048"  # batch 3e removes sites after this merge, so "after" is the merged tree, not the working tree
VOCABULARY = "ai-agent-service/src/main/resources/nlu/vietnamese-vocabulary-v1.json"
VALIDATOR, DATES, NUMBERS = "nlu/ExtractionValidator.java", "nlu/RelativeDateResolver.java", "nlu/VietnameseNumbers.java"
# shared site -> the sites it replaces
MERGED = {
    (NUMBERS, "counted()"): [(VALIDATOR, "ADULTS"), (VALIDATOR, "CHILDREN"), (VALIDATOR, "ROOMS"), (VALIDATOR, "GENERIC_PEOPLE"),
                             (DATES, "IN_DAYS"), (DATES, "NIGHTS")],
    (DATES, "Day()"): [(DATES, "TODAY"), (DATES, "TOMORROW"), (DATES, "DAY_AFTER"), (DATES, "dayInside()"), (DATES, "mentionsDate()")],
    (DATES, "NAMES_A_DAY"): [(DATES, "dayInside()"), (DATES, "dayRightAfter()")],
    (VALIDATOR, "onlyFillers()"): [(VALIDATOR, "noFilterContent()"), (VALIDATOR, "withoutGenericTypes()")],
}
# replaced by code that was already there: words() and the compiled patterns of DestinationLabels
REUSED = [(VALIDATOR, "ordinalIn()"), (VALIDATOR, "ordinalIn()"), (VALIDATOR, "unreportedDestination()")]
TO_DATA = [(VALIDATOR, "PII_WORDS")]
RENAMED = {(DATES, "BARE_TOMORROW"): (DATES, "mentionsDate()")}


def place(row):
    return row["file"], row["member"]


class RegexValidatorMergeTest(unittest.TestCase):
    def test_every_site_is_accounted_for(self):
        before, after = committed("68ca5f56"), committed(MERGED_VALIDATOR)
        self.assertEqual(230, len(before))
        self.assertEqual(215, len(after))
        old, new = Counter(map(place, before)), Counter(map(place, after))
        gone = Counter(p for sites in MERGED.values() for p in sites) + Counter(REUSED) + Counter(TO_DATA) + Counter(RENAMED.values())
        self.assertEqual(gone, old - new)
        self.assertEqual(Counter(MERGED.keys()) + Counter(RENAMED.keys()), new - old)
        self.assertEqual(33, sum(r["group"] == "C" for r in after))
        self.assertEqual(Counter(key(r) for r in before if r["group"] == "C"), Counter(key(r) for r in after if r["group"] == "C"))
        self.assertEqual({"A": 91, "B": 81, "C": 33, "D": 1, "E": 23, "I": 1}, dict(Counter(r["group"] for r in before)))
        self.assertEqual({"A": 88, "B": 78, "C": 33, "D": 1, "E": 14, "I": 1}, dict(Counter(r["group"] for r in after)))

    def test_word_counts(self):
        words = json.loads(subprocess.run(["git", "show", f"{MERGED_VALIDATOR}:{VOCABULARY}"], check=True, capture_output=True).stdout)
        self.assertEqual({"destinations": 8, "fillers": 25, "unsupportedCriteria": 8, "guestGroups": 6, "soloGuests": 2,
                          "positionWords": 3, "reportedWords": 2, "reportedFragments": 7, "distanceWords": 17, "contactWords": 21,
                          "accommodationNouns": 12}, {name: len(values) for name, values in words.items() if name != "version"})


if __name__ == "__main__":
    unittest.main()

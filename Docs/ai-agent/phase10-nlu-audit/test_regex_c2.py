"""Check C2 against the merged C1 tree and stable IDs in the original audit."""
import csv
import io
import subprocess
import tarfile
import tempfile
import unittest
from collections import Counter
from pathlib import Path

from test_regex_c1 import committed, inventory, key


class RegexC2InventoryTest(unittest.TestCase):
    def test_removed_ids_and_no_additions(self):
        with Path(__file__).with_name("regex-inventory-v1.tsv").open(encoding="utf-8") as stream:
            audit = {r["id"]: key(r) for r in csv.DictReader(stream, delimiter="\t")}
        ids = ("R073", "R074", "R075", "R078", "R079", "R080", "R081", "R082", "R083", "R115", "R116", "R117")
        archive = subprocess.check_output(["git", "archive", "189c00bc", "ai-agent-service/src/main/java"])
        with tempfile.TemporaryDirectory() as directory:
            with tarfile.open(fileobj=io.BytesIO(archive)) as tar:
                tar.extractall(directory, filter="data")
            before = Counter(map(key, inventory(Path(directory))))
        # The C2 merge, not the working tree: batch 3c removes more sites (test_regex_3c.py).
        after = Counter(map(key, committed("5e9b21af")))
        self.assertEqual(258, before.total())
        self.assertEqual(246, after.total())
        self.assertEqual(Counter(audit[i] for i in ids), before - after)
        self.assertFalse(after - before, after - before)
        self.assertEqual(44, sum(n for site, n in after.items() if site[3] == "C"))


if __name__ == "__main__":
    unittest.main()

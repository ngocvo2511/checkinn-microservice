import hashlib
import importlib.util
from pathlib import Path
import tempfile
import unittest
import zipfile


spec = importlib.util.spec_from_file_location("agent_evidence", Path(__file__).parents[1] / "agent-evidence.py")
evidence = importlib.util.module_from_spec(spec)
spec.loader.exec_module(evidence)


class AgentEvidenceTest(unittest.TestCase):
    def bundle(self, root, entries):
        archive = root / "evidence.zip"
        with zipfile.ZipFile(archive, "w") as output:
            for name, content in entries.items():
                output.writestr(name, content)
        manifest = {"archive": {"bytes": archive.stat().st_size,
                               "sha256": hashlib.sha256(archive.read_bytes()).hexdigest()},
                    "files": [{"path": name, "bytes": len(content),
                               "sha256": hashlib.sha256(content).hexdigest()}
                              for name, content in entries.items()]}
        return archive, manifest

    def test_verified_restore_preserves_bytes_and_is_idempotent(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            content = {"Docs/ai-agent/run/output.json": b'{"status":"FAIL"}\r\n'}
            archive, manifest = self.bundle(root, content)
            files = evidence.verified_files(archive, manifest)
            self.assertEqual(1, evidence.restore(files, root / "restored"))
            self.assertEqual(0, evidence.restore(files, root / "restored"))
            self.assertEqual(content[next(iter(content))], (root / "restored" / next(iter(content))).read_bytes())

    def test_corrupt_archive_and_member_digests_are_rejected(self):
        with tempfile.TemporaryDirectory() as directory:
            archive, manifest = self.bundle(Path(directory), {"Docs/ai-agent/x.json": b"{}"})
            manifest["files"][0]["sha256"] = "0" * 64
            with self.assertRaises(ValueError):
                evidence.verified_files(archive, manifest)
            archive.write_bytes(archive.read_bytes() + b"corruption")
            with self.assertRaises(ValueError):
                evidence.verified_files(archive, manifest)

    def test_traversal_and_unexpected_members_are_rejected(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            archive, manifest = self.bundle(root, {"Docs/ai-agent/../../../escape.json": b"{}"})
            with self.assertRaises(ValueError):
                evidence.verified_files(archive, manifest)
            archive, manifest = self.bundle(root, {"Docs/ai-agent/x.json": b"{}"})
            manifest["files"] = []
            with self.assertRaises(ValueError):
                evidence.verified_files(archive, manifest)

    def test_conflict_prevents_all_restore_writes(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            existing = root / "Docs/ai-agent/existing.json"
            existing.parent.mkdir(parents=True)
            existing.write_bytes(b"keep local edits")
            files = {"Docs/ai-agent/new.json": b"{}", "Docs/ai-agent/existing.json": b"archived"}
            with self.assertRaises(ValueError):
                evidence.restore(files, root)
            self.assertFalse((root / "Docs/ai-agent/new.json").exists())
            self.assertEqual(b"keep local edits", existing.read_bytes())


if __name__ == "__main__":
    unittest.main()

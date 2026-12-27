"""Candidate entry safety without Gradle, downloads or player data."""
import json
import hashlib
from pathlib import Path
import tempfile
import unittest
from types import SimpleNamespace
from unittest.mock import patch
from tools import gradle4a


class GradleCandidateSafety(unittest.TestCase):
    def setUp(self):
        self.work = tempfile.TemporaryDirectory()
        self.addCleanup(self.work.cleanup)
        self.root = Path(self.work.name).resolve()
        self.base = self.root / "build" / "gradle-4a"
        self.patcher = patch.multiple(gradle4a, ROOT=self.root,
                                      ROOT_BUILD=self.root / "build", OWNED=self.base)
        self.patcher.start()
        self.addCleanup(self.patcher.stop)

    def test_unowned_output_preserved(self):
        self.base.mkdir(parents=True)
        sentinel = self.base / "foreign.txt"
        sentinel.write_bytes(b"foreign")
        with self.assertRaises(ValueError):
            gradle4a.workspace()
        self.assertEqual(sentinel.read_bytes(), b"foreign")
        self.assertFalse((self.base / "owner").exists())

    def test_prior_receipt_not_success_after_preflight_failure(self):
        gradle4a.workspace()
        old = self.base / "project" / "previous.jar"
        old.write_bytes(b"old")
        receipt = self.base / "last-run.json"
        receipt.write_text(json.dumps({"status": "completed", "artifact": "old"}), encoding="utf8")
        # Missing wrapper fails before a JVM starts.
        with self.assertRaises(OSError):
            gradle4a.run(SimpleNamespace(task=["assemble"], pack_dir=None))
        state = json.loads(receipt.read_text(encoding="utf8"))
        self.assertEqual(state["status"], "failed")
        self.assertNotIn("artifact", state)
        self.assertEqual(old.read_bytes(), b"old")

    def test_wrong_owner_not_cleaned(self):
        gradle4a.workspace()
        target = self.base / "project" / ".owner"
        target.write_bytes(b"foreign")
        with self.assertRaises(ValueError):
            gradle4a.workspace()
        self.assertEqual(target.read_bytes(), b"foreign")

    def test_distribution_mutation_rejected(self):
        distribution = self.root / "dist"
        distribution.mkdir()
        artifact = distribution / "bin.txt"
        artifact.write_bytes(b"pinned")
        (self.root / "gradle").mkdir()
        manifest = {"fileCount": 1, "totalBytes": 6, "treeSha256": hashlib.sha256(("bin.txt\0" + gradle4a.digest(artifact) + "\n").encode()).hexdigest()}
        (self.root / "gradle" / "distribution-files.json").write_text(json.dumps(manifest), encoding="utf8")
        gradle4a.verify_distribution(distribution)
        artifact.write_bytes(b"wrong!")
        with self.assertRaises(ValueError):
            gradle4a.verify_distribution(distribution)
        artifact.write_bytes(b"pinned")
        extra = distribution / "extra"
        extra.write_bytes(b"extra")
        with self.assertRaises(ValueError):
            gradle4a.verify_distribution(distribution)
        extra.unlink()
        artifact.rename(distribution / "renamed")
        with self.assertRaises(ValueError):
            gradle4a.verify_distribution(distribution)


if __name__ == "__main__":
    unittest.main()

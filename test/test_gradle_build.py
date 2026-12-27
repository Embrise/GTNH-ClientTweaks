"""Candidate entry safety without Gradle, downloads or player data."""
import json
import hashlib
from pathlib import Path
import tempfile
import unittest
from types import SimpleNamespace
from unittest.mock import patch
from tools import gradle_build


class GradleCandidateSafety(unittest.TestCase):
    def setUp(self):
        self.work = tempfile.TemporaryDirectory()
        self.addCleanup(self.work.cleanup)
        self.root = Path(self.work.name).resolve()
        self.base = self.root / "build" / "gradle"
        self.patcher = patch.multiple(gradle_build, ROOT=self.root,
                                      ROOT_BUILD=self.root / "build", OWNED=self.base)
        self.patcher.start()
        self.addCleanup(self.patcher.stop)

    def test_result_is_this_run_not_the_last_status_file(self):
        gradle_build.workspace()
        status = self.base / "last-run.json"
        status.write_text(json.dumps({"status": "completed", "artifact": "old"}), encoding="utf8")

        def successful(args, base, receipt, summary):
            self.assertEqual(json.loads(receipt.read_text("utf8"))["status"], "running")
            summary.update(status="completed", artifact="new", result="full" if args.task == ["fullVerification"] else None)
            gradle_build.write_status(base, receipt, summary)
            return 0

        with patch.object(gradle_build, "execute", side_effect=successful):
            self.assertEqual(gradle_build.build_result()["artifact"], "new")
            result = gradle_build.build_result(full=True, candidate=True, pack_dir=self.root)
            self.assertEqual(result["result"], "full")
        with patch.object(gradle_build, "execute", return_value=1):
            with self.assertRaisesRegex(ValueError, "this call"):
                gradle_build.build_result()
        self.assertNotEqual(json.loads(status.read_text("utf8"))["status"], "completed")

    def test_unowned_output_preserved(self):
        self.base.mkdir(parents=True)
        sentinel = self.base / "foreign.txt"
        sentinel.write_bytes(b"foreign")
        with self.assertRaises(ValueError):
            gradle_build.workspace()
        self.assertEqual(sentinel.read_bytes(), b"foreign")
        self.assertFalse((self.base / "owner").exists())

    def test_prior_receipt_not_success_after_preflight_failure(self):
        gradle_build.workspace()
        old = self.base / "project" / "previous.jar"
        old.write_bytes(b"old")
        receipt = self.base / "last-run.json"
        receipt.write_text(json.dumps({"status": "completed", "artifact": "old"}), encoding="utf8")
        # Missing wrapper fails before a JVM starts.
        with self.assertRaises(OSError):
            gradle_build.run(SimpleNamespace(task=["assemble"], pack_dir=None))
        state = json.loads(receipt.read_text(encoding="utf8"))
        self.assertEqual(state["status"], "failed")
        self.assertNotIn("artifact", state)
        self.assertEqual(old.read_bytes(), b"old")

    def test_wrong_owner_not_cleaned(self):
        gradle_build.workspace()
        target = self.base / "project" / ".owner"
        target.write_bytes(b"foreign")
        with self.assertRaises(ValueError):
            gradle_build.workspace()
        self.assertEqual(target.read_bytes(), b"foreign")

    def test_distribution_mutation_rejected(self):
        distribution = self.root / "dist"
        distribution.mkdir()
        artifact = distribution / "bin.txt"
        artifact.write_bytes(b"pinned")
        (self.root / "gradle").mkdir()
        manifest = {"fileCount": 1, "totalBytes": 6, "treeSha256": hashlib.sha256(("bin.txt\0" + gradle_build.digest(artifact) + "\n").encode()).hexdigest()}
        (self.root / "gradle" / "distribution-files.json").write_text(json.dumps(manifest), encoding="utf8")
        gradle_build.verify_distribution(distribution)
        artifact.write_bytes(b"wrong!")
        with self.assertRaises(ValueError):
            gradle_build.verify_distribution(distribution)
        artifact.write_bytes(b"pinned")
        extra = distribution / "extra"
        extra.write_bytes(b"extra")
        with self.assertRaises(ValueError):
            gradle_build.verify_distribution(distribution)
        extra.unlink()
        artifact.rename(distribution / "renamed")
        with self.assertRaises(ValueError):
            gradle_build.verify_distribution(distribution)


if __name__ == "__main__":
    unittest.main()

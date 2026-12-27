"""Candidate entry safety without Gradle, downloads or player data."""
import json
import hashlib
import os
from pathlib import Path
import tempfile
import zipfile
import unittest
from types import SimpleNamespace
from unittest.mock import patch
from tools import gradle_build, product_checks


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

    def fake_wrapper(self, raw):
        wrapper = self.root / "gradle/wrapper/gradle-wrapper.jar"
        wrapper.parent.mkdir(parents=True)
        wrapper.write_bytes(b"synthetic wrapper")
        wrapper.with_name("gradle-wrapper.properties").write_bytes(raw)
        return patch.object(gradle_build, "WRAPPER_SHA", hashlib.sha256(wrapper.read_bytes()).hexdigest())

    def test_offline_wrapper_rejects_unverified_properties_before_java(self):
        with self.fake_wrapper(b"distributionUrl=unverified-distribution"), \
                patch.object(gradle_build.subprocess, "run") as invoke:
            with self.assertRaisesRegex(ValueError, "Wrapper distribution configuration"):
                gradle_build.run(SimpleNamespace(task=["assemble"], pack_dir=None))
            invoke.assert_not_called()

    def test_offline_wrapper_rejects_wrong_cache_key_before_java(self):
        props = (Path(__file__).resolve().parents[1] / "gradle/wrapper/gradle-wrapper.properties").read_bytes()
        with self.fake_wrapper(props), patch.dict(os.environ, {k: "synthetic" for k in
                    ("JAVA_HOME", "JDK8_HOME")}, clear=True), \
                patch.object(gradle_build.subprocess, "run") as invoke:
            base = gradle_build.workspace()
            wrong = base / "user-home/wrapper/dists/gradle-9.7.1-bin/wrong"
            (wrong / "gradle-9.7.1").mkdir(parents=True)
            (wrong / "gradle-9.7.1-bin.zip.ok").write_bytes(b"")
            with self.assertRaisesRegex(ValueError, "Expected verified offline Gradle distribution"):
                gradle_build.run(SimpleNamespace(task=["assemble"], pack_dir=None))
            invoke.assert_not_called()

    def test_interrupted_preparation_preserves_partial_and_retries_from_empty_home(self):
        props = (Path(__file__).resolve().parents[1] / "gradle/wrapper/gradle-wrapper.properties").read_bytes()
        args = SimpleNamespace(task=["assemble"], prepare=True, pack_dir=None)
        with self.fake_wrapper(props), patch.dict(os.environ, {"JAVA_HOME": "jdk25", "JDK8_HOME": "jdk8"}, clear=True):
            base = gradle_build.workspace()
            home = base / "user-home"
            def fail_download(cmd, *, cwd, env, check):
                self.assertNotIn("JDK17_HOME", env)
                self.assertEqual(Path(env["GRADLE_USER_HOME"]), home)
                self.assertEqual(list(home.iterdir()), [home / ".owner"])
                (home / "partial").write_bytes(b"partial cache")
                raise OSError("interrupted")
            with patch.object(gradle_build.subprocess, "run", side_effect=fail_download) as invoke:
                with self.assertRaisesRegex(OSError, "interrupted"):
                    gradle_build.run(args)
                (home / "foreign").write_bytes(b"unknown")
                with self.assertRaisesRegex(ValueError, "unused sibling name"):
                    gradle_build.run(args)
                self.assertEqual(invoke.call_count, 1)
                retained = base / "user-home.failed-1"
                home.rename(retained)
                with self.assertRaisesRegex(OSError, "interrupted"):
                    gradle_build.run(args)
                self.assertEqual(invoke.call_count, 2)
                self.assertEqual((retained / "partial").read_bytes(), b"partial cache")
                self.assertEqual((retained / "foreign").read_bytes(), b"unknown")
                self.assertFalse((home / "foreign").exists())

    def test_product_verification_keeps_bytecode_and_shadow_checks(self):
        classes = self.root / "classes"
        classes.mkdir()
        header = bytes.fromhex("cafebabe00000034")
        product = {"mcmod.info": b"{}", "META-INF/MANIFEST.MF": b"manifest",
                   "station.bin": header, "gtnhclienttweaks/Plugin.class": header,
                   "gtnhclienttweaks/common/BuildVersion.class": header,
                   "gtnhclienttweaks/update/UpdateApplier.class": header}
        jar = self.root / "fixture.jar"
        def check(entries):
            with zipfile.ZipFile(jar, "w") as z:
                for name, raw in entries.items():
                    z.writestr(name, raw)
            with zipfile.ZipFile(jar) as z:
                product_checks.check_product_entries(z, classes)
        check(product)
        for change, message in (({"station.bin": header[:-1]}, "Non-Java-8"),
                                ({"external/Fixture.class": header}, "external or test")):
            with self.assertRaisesRegex(ValueError, message):
                check({**product, **change})
        with self.assertRaisesRegex(ValueError, "required production entries"):
            check({k: v for k, v in product.items() if k != "station.bin"})
        stub = classes / "gtnhclienttweaks/Plugin.class"
        stub.parent.mkdir()
        stub.write_bytes(header)
        with self.assertRaisesRegex(ValueError, "shadow"):
            check(product)

    def test_full_requires_packs_and_does_not_claim_normal_checks(self):
        cases = [(SimpleNamespace(task=["fullVerification"], pack_dir=None), "fullVerification requires"),
                 (SimpleNamespace(task=["assemble"], pack_dir=self.root), "fullVerification requires"),
                 (SimpleNamespace(task=["fullVerification", "check"], pack_dir=self.root), "own task")]
        with patch.object(gradle_build.subprocess, "run") as invoke:
            for args, message in cases:
                with self.assertRaisesRegex(ValueError, message):
                    gradle_build.run(args)
            invoke.assert_not_called()
        self.assertFalse((self.base / "results").exists())
        required = ["--jar", "fixture.jar", "--classes", "classes", "--srg", "srg.jar",
                    "--classpath", "deps", "--java", "java", "--work-root", "work"]
        for extra in (["--full", "--pack-dir", "packs"], ["--full", "--result-dir", "result"],
                      ["--result-dir", "result"], ["--pack-dir", "packs"]):
            with patch("sys.argv", ["product_checks", *required, *extra]):
                with self.assertRaises(SystemExit) as failure:
                    product_checks.main()
                self.assertEqual(failure.exception.code, 2)

    def test_full_preview_is_reopened_and_matches_after_the_runner(self):
        result = self.root / "result"
        (result / "pages").mkdir(parents=True)
        jar = result / "candidate.jar"
        first, second = result / "candidate-preview.html", result / "pages/index.html"
        first.write_bytes(b"")
        second.write_bytes(b"")
        with self.assertRaises(ValueError):
            gradle_build.verify_persistent_preview(result, jar)
        first.write_bytes(b"original")
        with self.assertRaises(ValueError):
            gradle_build.verify_persistent_preview(result, jar)
        second.write_bytes(b"original")
        gradle_build.verify_persistent_preview(result, jar)
        second.unlink()
        with self.assertRaises(OSError):
            gradle_build.verify_persistent_preview(result, jar)


if __name__ == "__main__":
    unittest.main()

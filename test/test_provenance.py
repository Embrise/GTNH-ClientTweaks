"""Offline synthetic coverage for internal artifact provenance."""
import hashlib
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
import zipfile

from tools import provenance as p
from tools.release_identity import release_identity

VERSION = "2.9-0.4.1-beta3-dev4"
BASE = "2.9-0.4.1-beta2"


def put(root, name, data):
    path = root / name
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data if isinstance(data, bytes) else data.encode("utf-8"))


def machine(root, version):
    put(root, "mcmod.info", json.dumps([{"version": version}]))


def source_files(root):
    for name in p.RECIPE:
        put(root, name, "synthetic recipe")
    put(root, "src/Test.java", "class Test {}")
    put(root, "assets/test.lang", "test=value")
    put(root, ".gitignore", "/build/\n")
    put(root, "README.md", "Guide")
    machine(root, VERSION)


def item(version):
    identity = release_identity(version)
    return {"version": version, "schemaVersion": 1, "track": "2.9", "size": 1,
            "sha256": "a" * 64, "fileName": identity.file_name,
            "releaseUrl": identity.release_url, "downloadUrl": identity.download_url}


def inputs():
    return {"compilerRuntime": "25+1-LTS-5", "compilerVendor": "Synthetic Vendor",
            "files": [{"role": role, "name": name, "size": 10,
                       "sha256": hashlib.sha256((role + name).encode()).hexdigest()}
                      for role, name in (("srg", "srg.jar"), ("patched", "patched.jar"),
                                         *(("dep", f"synthetic:dependency{i}:1") for i in range(10)),
                                         ("jdk:release", "release"), ("jdk:javac", "javac"), ("jdk:modules", "modules"), ("jdk:ctsym", "ct.sym"))]}


class ProvenanceTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory(prefix="provenance-")
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name).resolve()
        source_files(self.root)
        self.git("init", "-b", "dev/2.9")
        self.git("config", "user.name", "Synthetic tester")
        self.git("config", "user.email", "tester@example.invalid")
        machine(self.root, BASE)
        self.commit("base")
        self.base = self.git("rev-parse", "HEAD")
        self.git("tag", "v" + BASE)
        self.git("update-ref", "refs/remotes/origin/2.9", self.base)
        self.git("checkout", "-b", "pages-fixture")
        data = item("2.9-0.4.0")
        data["prerelease"] = item(BASE)
        put(self.root, "update/2.9/v1.json", json.dumps(data))
        self.commit("synthetic pages")
        self.git("update-ref", "refs/remotes/origin/gh-pages", self.git("rev-parse", "HEAD"))
        self.git("checkout", "dev/2.9")
        machine(self.root, VERSION)
        self.commit("development")
        self.ws = self.root / "build/gradle-4a"
        put(self.ws, "owner", p.MARKER)
        self.jar = self.ws / ("project/product/GTNH-ClientTweaks-" + VERSION + ".jar")
        self.make_jar(b"first")

    def git(self, *args):
        env = {k: v for k, v in os.environ.items() if not k.upper().startswith("GIT_")}
        env.update(GIT_CONFIG_NOSYSTEM="1", GIT_CONFIG_GLOBAL=os.devnull, GIT_NO_LAZY_FETCH="1",
                   GIT_TERMINAL_PROMPT="0", GIT_OPTIONAL_LOCKS="0")
        return subprocess.check_output(["git", "-C", str(self.root), *args], env=env,
                                       stderr=subprocess.DEVNULL).decode("utf8").strip()

    def commit(self, message):
        self.git("add", "--all")
        self.git("commit", "-m", message)

    def make_jar(self, payload):
        self.jar.parent.mkdir(parents=True, exist_ok=True)
        with zipfile.ZipFile(self.jar, "w") as jar:
            jar.writestr("mcmod.info", (self.root / "mcmod.info").read_bytes())
            jar.writestr("test-fixture", payload)

    def record(self, info=None):
        snap = p.snapshot(self.root)
        return p.record_artifact(self.root, self.ws / "receipts", self.jar, snap, snap,
                                 inputs() if info is None else info)

    def test_cached_release_base_and_dirty(self):
        clean = p.snapshot(self.root)
        self.assertEqual(clean["base"]["status"], "cached-local-evidence")
        self.assertEqual(clean["base"]["version"], BASE)
        self.assertEqual(clean["base"]["commit"], self.base)
        self.assertEqual(clean["base"]["distance"], 1)
        self.assertNotIn("2.9-0.4.1", clean["display"])
        self.assertTrue(clean["display"].endswith("(base 0.4.1-beta2)"))
        self.assertFalse(clean["source"]["dirty"])
        self.assertTrue(clean["production"]["complete"])
        put(self.root, "src/Extra.java", "class Extra {}")
        dirty = p.snapshot(self.root)
        self.assertTrue(dirty["source"]["dirty"])
        self.assertIn("+dirty", dirty["display"])
        self.assertNotEqual(clean["production"]["sha256"], dirty["production"]["sha256"])

    def test_public_machine_versions_cannot_be_internal_candidates(self):
        for version in ("2.9-0.4.1", "2.9-0.4.1-beta3", "2.9-0.4.2-preview1", "2.9-0.4.1-rc1"):
            put(self.root, "mcmod.info", json.dumps([{"version": version}]))
            with self.subTest(version=version), self.assertRaisesRegex(ValueError, "dev machine version"):
                p.snapshot(self.root)

    def test_same_source_no_op_keeps_existing_receipt(self):
        path, built = self.record()
        current = p.snapshot(self.root)
        count = len(list((self.ws / "receipts").glob("*.json")))
        reused_path, reused = p.reuse_candidate(self.root, self.jar, current, inputs())
        self.assertEqual((reused_path, reused), (path, built))
        self.assertEqual(len(list((self.ws / "receipts").glob("*.json"))), count)

    def test_doc_change_reuse_keeps_original_source_and_sha(self):
        path, built = self.record()
        put(self.root, "README.md", "New guide")
        self.commit("documentation only")
        current = p.snapshot(self.root)
        self.assertNotEqual(built["source"]["source"]["commit"], current["source"]["commit"])
        self.assertEqual(built["source"]["production"], current["production"])
        reused_path, reused = p.record_reuse(self.root, path, current, inputs())
        self.assertNotEqual(path, reused_path)
        self.assertEqual(reused["source"], built["source"])
        self.assertEqual(reused["currentReview"], current)
        self.assertEqual(reused["artifact"], built["artifact"])
        self.assertEqual(p.verify_receipt(self.root, reused_path), reused)

    def test_dirty_documentation_review_keeps_original_source(self):
        path, built = self.record()
        put(self.root, "README.md", "Uncommitted guide review")
        current = p.snapshot(self.root)
        self.assertTrue(current["source"]["dirty"])
        _, reused = p.record_reuse(self.root, path, current, inputs())
        self.assertEqual(reused["source"], built["source"])
        self.assertEqual(reused["currentReview"], current)
        self.assertTrue(reused["currentReview"]["source"]["dirty"])

    def test_parallel_distance_is_not_identity_or_sort_order(self):
        start = self.git("rev-parse", "HEAD")
        put(self.root, "README.md", "branch A")
        self.commit("a")
        a = p.snapshot(self.root)
        self.git("checkout", "-b", "other", start)
        put(self.root, "README.md", "branch B")
        self.commit("b")
        b = p.snapshot(self.root)
        self.assertEqual(a["base"]["distance"], b["base"]["distance"])
        self.assertNotEqual(a["source"]["commit"], b["source"]["commit"])
        self.assertEqual(a["production"], b["production"])

    def test_missing_tag_shallow_and_source_archive_unknown(self):
        self.git("tag", "-d", "v" + BASE)
        self.assertEqual(p.snapshot(self.root)["base"]["status"], "unknown")
        self.git("tag", "v" + BASE, self.base)
        put(self.root, ".git/shallow", self.git("rev-parse", "HEAD") + "\n")
        shallow = p.snapshot(self.root)
        self.assertTrue(shallow["source"]["shallow"])
        self.assertEqual(shallow["base"]["status"], "unknown")
        # Even an archive nested inside an existing repository cannot inherit its identity.
        archive = self.root / "build/archive"
        source_files(archive)
        unknown = p.snapshot(archive)
        self.assertEqual(unknown["source"]["kind"], "unknown")
        self.assertEqual(unknown["base"]["status"], "unknown")
        self.assertIn("dev-unknown", unknown["display"])

    def test_repeat_same_bytes_dedup_and_different_sha_no_overwrite(self):
        one_path, one = self.record()
        two_path, two = self.record()
        self.assertNotEqual(one_path, two_path)
        self.assertEqual(one["artifact"], two["artifact"])
        kept = self.root / one["artifact"]["path"]
        old_bytes = kept.read_bytes()
        self.make_jar(b"second")
        three_path, three = self.record()
        self.assertNotEqual(one["artifact"]["sha256"], three["artifact"]["sha256"])
        self.assertEqual(kept.read_bytes(), old_bytes)
        self.assertEqual(p.verify_receipt(self.root, one_path), one)
        self.assertEqual(p.verify_receipt(self.root, three_path), three)

    def test_changed_sources_compiler_order_and_incomplete_inputs_refuse_reuse(self):
        path, _ = self.record()
        current = p.snapshot(self.root)
        changed = inputs()
        changed["files"][2], changed["files"][3] = changed["files"][3], changed["files"][2]
        with self.assertRaises(ValueError):
            p.record_reuse(self.root, path, current, changed)
        with self.assertRaises(ValueError):
            p.record_reuse(self.root, path, current, None)
        put(self.root, "src/Test.java", "class Test {int x;}")
        self.commit("production change")
        updated = p.snapshot(self.root)
        with self.assertRaises(ValueError):
            p.record_reuse(self.root, path, updated, inputs())
        with self.assertRaises(ValueError):
            p.record_artifact(self.root, self.ws / "receipts", self.jar, current, updated, inputs())

    def test_up_to_date_reuses_prior_receipt_not_current_commit(self):
        path, built = self.record()
        put(self.root, "README.md", "Another guide")
        self.commit("documentation review")
        current = p.snapshot(self.root)
        _, reused = p.reuse_candidate(self.root, self.jar, current, inputs())
        self.assertEqual(reused["kind"], "reused")
        self.assertEqual(reused["source"], built["source"])
        self.assertEqual(reused["originalReceipt"], built["runId"])
        self.make_jar(b"unrecognized scratch bytes")
        with self.assertRaises(ValueError):
            p.reuse_candidate(self.root, self.jar, current, inputs())

    def test_corrupt_retained_path_not_overwritten(self):
        path, old = self.record()
        target = self.root / old["artifact"]["path"]
        target.write_bytes(b"foreign")
        with self.assertRaises(ValueError):
            p.verify_receipt(self.root, path)
        with self.assertRaises(ValueError):
            self.record()
        self.assertEqual(target.read_bytes(), b"foreign")

    def test_linked_retained_artifact_rejected(self):
        path, old = self.record()
        target = self.root / old["artifact"]["path"]
        second = target.parent / "other.bin"
        try:
            os.link(target, second)
        except OSError:
            self.skipTest("hardlink unavailable in this test environment")
        with self.assertRaises(ValueError):
            p.verify_receipt(self.root, path)
        with self.assertRaises(ValueError):
            self.record()


if __name__ == "__main__":
    unittest.main()

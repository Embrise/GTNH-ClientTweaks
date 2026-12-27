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

VERSION = "2.9-0.4.1-beta3-dev4"


def fixture_io(path):
    # Independently verify long outputs through the Win32 extended namespace,
    # not through the production helper under test.
    path = Path(path).absolute()
    if os.name != "nt":
        return path
    text = str(path)
    prefix = chr(92) * 2 + "?" + chr(92)
    if text.startswith(prefix):
        return path
    if text.startswith(chr(92) * 2):
        return Path(prefix + "UNC" + chr(92) + text[2:])
    return Path(prefix + text)


def put(root, name, data):
    path = fixture_io(root / name)
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data if isinstance(data, bytes) else data.encode("utf-8"))


def machine(root, version):
    put(root, "mcmod.info", json.dumps([{"version": version, "modid": "gtnhclienttweaks"}]))


def source_files(root):
    for name in p.RECIPE:
        put(root, name, "synthetic recipe")
    put(root, "src/Test.java", "class Test {}")
    put(root, "assets/test.lang", "test=value")
    put(root, ".gitignore", "/build/\n")
    put(root, "README.md", "Guide")
    machine(root, VERSION)


def inputs(dep_count=10):
    return {"compilerRuntime": "25+1-LTS-5", "compilerVendor": "Synthetic Vendor",
            "files": [{"role": role, "name": name, "size": 10,
                       "sha256": hashlib.sha256((role + name).encode()).hexdigest()}
                      for role, name in (("srg", "srg.jar"), ("patched", "patched.jar"),
                                         *(("dep", f"synthetic:dependency{i}:1") for i in range(dep_count)),
                                         ("jdk:release", "release"), ("jdk:javac", "javac"), ("jdk:modules", "modules"), ("jdk:ctsym", "ct.sym"))]}


class ProvenanceTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory(prefix="provenance-", dir=fixture_io(tempfile.gettempdir()))
        self.addCleanup(self.tmp.cleanup)
        ordinary = self.tmp.name
        if os.name == "nt":
            prefix = chr(92) * 2 + "?" + chr(92)
            if ordinary.startswith(prefix + "UNC" + chr(92)):
                ordinary = chr(92) * 2 + ordinary[8:]
            elif ordinary.startswith(prefix):
                ordinary = ordinary[4:]
        self.root = Path(ordinary).resolve()
        source_files(self.root)
        self.git("init", "-b", "dev/2.9")
        self.git("config", "user.name", "Synthetic tester")
        self.git("config", "user.email", "tester@example.invalid")
        self.commit("development")
        self.ws = self.root / "build/gradle"
        put(self.ws, "owner", p.MARKER)
        self.jar = self.ws / ("project/product/GTNH-ClientTweaks-" + VERSION + ".jar")
        self.make_jar(b"first")

    def git(self, *args):
        env = {k: v for k, v in os.environ.items() if not k.upper().startswith("GIT_")}
        env.update(GIT_CONFIG_NOSYSTEM="1", GIT_CONFIG_GLOBAL=os.devnull, GIT_NO_LAZY_FETCH="1",
                   GIT_TERMINAL_PROMPT="0", GIT_OPTIONAL_LOCKS="0")
        return subprocess.check_output(["git", "-c", "core.longpaths=true", "-C", str(self.root), *args], env=env,
                                       stderr=subprocess.DEVNULL).decode("utf8").strip()

    def commit(self, message):
        self.git("add", "--all")
        self.git("commit", "-m", message)

    def make_jar(self, payload, *, jar_path=None, version=VERSION, metadata=None, manifest_version=None):
        jar_path = self.jar if jar_path is None else jar_path
        manifest_version = version if manifest_version is None else manifest_version
        fixture_io(jar_path).parent.mkdir(parents=True, exist_ok=True)
        if metadata is None:
            metadata = fixture_io(self.root / "mcmod.info").read_bytes()
        manifest = ("Manifest-Version: 1.0\r\n"
                    f"Implementation-Version: {manifest_version}\r\n"
                    "FMLCorePlugin: gtnhclienttweaks.Plugin\r\n"
                    "FMLCorePluginContainsFMLMod: true\r\n\r\n")
        with zipfile.ZipFile(fixture_io(jar_path), "w") as jar:
            jar.writestr("mcmod.info", metadata)
            jar.writestr("META-INF/MANIFEST.MF", manifest)
            jar.writestr("test-fixture", payload)
            for name in ("Plugin", "ClientTweaks"):
                jar.writestr("gtnhclienttweaks/" + name + ".class", bytes.fromhex("cafebabe"))

    def record(self, info=None):
        snap = p.snapshot(self.root)
        return p.record_artifact(self.root, self.ws / "receipts", self.jar, snap, snap,
                                 inputs() if info is None else info)

    def test_install_uses_current_gradle_result_not_last_run_or_older_same_name(self):
        from unittest.mock import patch
        import install
        from tools import gradle_build

        first_path, first = self.record()
        self.make_jar(b"second real package contents")
        second_path, second = self.record()
        self.assertNotEqual(first["artifact"]["path"], second["artifact"]["path"])
        root = self.root
        receipt = self.ws / "last-run.json"
        put(root, receipt.relative_to(root).as_posix(), json.dumps(dict(status="completed", artifact=first["artifact"]["path"])))
        selected = dict(second["artifact"], status="completed", artifact=second["artifact"]["path"],
                        provenance=second_path.relative_to(root).as_posix(), machineVersion=VERSION)
        with patch.object(gradle_build, "ROOT", root), patch.object(gradle_build, "build_result", return_value=selected):
            self.assertEqual(install.resolve_jar(root, run_build=True),
                             root / second["artifact"]["path"])
        with patch.object(gradle_build, "ROOT", root), patch.object(gradle_build, "build_result", side_effect=ValueError("build failed")):
            with self.assertRaisesRegex(ValueError, "build failed"):
                install.resolve_jar(root, run_build=True)
        for invalid in (dict(selected, status="failed"), dict(selected, machineVersion="2.9-0.4.1-beta2-dev1"),
                        dict(selected, sha256=first["artifact"]["sha256"]),
                        dict(selected, size=second["artifact"]["size"] + 1)):
            with patch.object(gradle_build, "ROOT", root), patch.object(gradle_build, "build_result", return_value=invalid):
                with self.assertRaises(ValueError):
                    install.resolve_jar(root, run_build=True)
        selected["provenance"] = first_path.relative_to(root).as_posix()
        with patch.object(gradle_build, "ROOT", root), patch.object(gradle_build, "build_result", return_value=selected):
            with self.assertRaisesRegex(ValueError, "differs"):
                install.resolve_jar(root, run_build=True)
        self.assertEqual(p.file_info(root / first["artifact"]["path"])["sha256"], first["artifact"]["sha256"])
        self.assertEqual(p.file_info(root / second["artifact"]["path"])["sha256"], second["artifact"]["sha256"])

    def test_main_build_installs_verified_bytes_and_preserves_old_on_failure(self):
        from unittest.mock import patch
        from contextlib import redirect_stdout, redirect_stderr
        from io import StringIO
        import install
        from tools import gradle_build

        root = self.root
        first_path, first = self.record()
        self.make_jar(b"latest package")
        second_path, second = self.record()
        target = root / "build" / "instances" / "Synthetic" / ".minecraft" / "mods"
        target.mkdir(parents=True)
        active = target / self.jar.name
        prior = fixture_io(root / first["artifact"]["path"]).read_bytes()
        active.write_bytes(prior)
        expected = fixture_io(root / second["artifact"]["path"]).read_bytes()
        selected = dict(second["artifact"], status="completed", artifact=second["artifact"]["path"],
                        provenance=second_path.relative_to(root).as_posix(), machineVersion=VERSION)
        args = ["--instances-dir", str(root / "build" / "instances"), "--build", "Synthetic"]
        with patch.object(install, "ROOT", root), patch.object(install, "list_java_processes", return_value=[]), \
                patch.object(gradle_build, "ROOT", root):
            with patch.object(gradle_build, "build_result", side_effect=ValueError("build failed")):
                with self.assertRaisesRegex(ValueError, "build failed"):
                    install.main(args)
            self.assertEqual(active.read_bytes(), prior)
            with patch.object(gradle_build, "build_result", return_value=selected):
                with redirect_stdout(StringIO()):
                    self.assertEqual(install.main(args), 0)
            self.assertEqual(active.read_bytes(), expected)
            # A valid but modified JAR appearing after receipt verification is
            # not a new expected digest that may silently replace active bytes.
            self.make_jar(b"third package")
            third_path, third = self.record()
            third_result = dict(third["artifact"], status="completed", artifact=third["artifact"]["path"],
                                provenance=third_path.relative_to(root).as_posix(), machineVersion=VERSION)
            original = install._build_artifact
            def replaced_after_check(root):
                verified = original(root)
                self.make_jar(b"foreign package")
                fixture_io(verified[0]).write_bytes(fixture_io(self.jar).read_bytes())
                return verified
            with patch.object(gradle_build, "build_result", return_value=third_result), \
                    patch.object(install, "_build_artifact", side_effect=replaced_after_check):
                with redirect_stderr(StringIO()), self.assertRaisesRegex(RuntimeError, "Staged JAR SHA-256 mismatch"):
                    install.main(args)
            self.assertEqual(active.read_bytes(), expected)
            self.assertEqual(fixture_io(root / first["artifact"]["path"]).read_bytes(), prior)
            self.assertEqual(fixture_io(root / second["artifact"]["path"]).read_bytes(), expected)
            self.assertEqual(list(target.glob("*.jar")), [active])

    def test_actual_source_identity_and_dirty_without_cached_publication(self):
        clean = p.snapshot(self.root)
        self.assertEqual(clean["source"]["kind"], "git")
        self.assertEqual(clean["source"]["commit"], self.git("rev-parse", "HEAD"))
        self.assertEqual(clean["source"]["tree"], self.git("rev-parse", "HEAD^{tree}"))
        self.assertNotIn("base", clean)
        self.assertNotIn("display", clean)
        self.assertNotIn("track", clean)
        self.assertFalse(clean["source"]["dirty"])
        self.assertTrue(clean["production"]["complete"])
        put(self.root, "src/Extra.java", "class Extra {}")
        dirty = p.snapshot(self.root)
        self.assertTrue(dirty["source"]["dirty"])
        self.assertNotEqual(clean["production"]["sha256"], dirty["production"]["sha256"])

    def test_public_source_derives_internal_version_without_mutating_source(self):
        for version in ("2.9-0.4.1", "2.9-0.4.1-beta3", "2.9-0.4.2-preview1", "2.9-0.4.1-rc1", "2.9-0.4.1-pre1"):
            with self.subTest(version=version):
                source = [{"version": version, "name": "Fixture", "enabled": True, "value": 1.0}]
                raw = json.dumps(source).encode()
                put(self.root, "mcmod.info", raw)
                internal = p.snapshot(self.root)
                public = p.snapshot(self.root, public_candidate=True)
                self.assertEqual(internal["sourceVersion"], version)
                self.assertEqual(internal["machineVersion"], version + "-dev1")
                self.assertEqual(public["machineVersion"], version)
                self.assertEqual(public["mode"], "public-candidate")
                derived = internal["machineVersion"]
                internal_jar = self.ws / ("project/product/GTNH-ClientTweaks-" + derived + ".jar")
                source[0]["version"] = derived
                self.make_jar(b"derived", jar_path=internal_jar, version=derived,
                              metadata=json.dumps(source, separators=(",", ":")).encode())
                self.assertEqual(p.validate_candidate(self.root, internal_jar, internal), p.file_info(internal_jar))
                # Internal receipt is allowed despite the unchanged public source file.
                _, receipt = p.record_artifact(self.root, self.ws / "receipts", internal_jar, internal, internal, inputs())
                self.assertEqual(receipt["source"]["sourceVersion"], version)
                self.assertEqual(receipt["source"]["machineVersion"], derived)
                public_jar = self.ws / ("project/product/GTNH-ClientTweaks-" + version + ".jar")
                self.make_jar(b"public", jar_path=public_jar, version=version)
                self.assertEqual(p.validate_candidate(self.root, public_jar, public), p.file_info(public_jar))
                with self.assertRaisesRegex(ValueError, "Only an internal"):
                    p.record_artifact(self.root, self.ws / "receipts", public_jar, public, public, inputs())
                with self.assertRaisesRegex(ValueError, "Only an internal"):
                    p.reuse_candidate(self.root, public_jar, public, inputs())
                self.assertEqual(fixture_io(self.root / "mcmod.info").read_bytes(), raw)

    def test_candidate_metadata_and_manifest_reject_nonversion_change(self):
        version = "2.9-0.4.1"
        put(self.root, "mcmod.info", json.dumps([{"version": version, "enabled": True}]))
        internal = p.snapshot(self.root)
        derived = internal["machineVersion"]
        jar = self.ws / ("project/product/GTNH-ClientTweaks-" + derived + ".jar")
        self.make_jar(b"changed", jar_path=jar, version=derived,
                      metadata=json.dumps([{"version": derived, "enabled": 1}]))
        with self.assertRaisesRegex(ValueError, "fields other than version"):
            p.validate_candidate(self.root, jar, internal)
        self.make_jar(b"bad manifest", jar_path=jar, version=derived, manifest_version=version,
                      metadata=json.dumps([{"version": derived, "enabled": True}]))
        with self.assertRaisesRegex(ValueError, "Manifest identity"):
            p.validate_candidate(self.root, jar, internal)
        self.make_jar(b"duplicate JSON", jar_path=jar, version=derived,
                      metadata='[{"version":"' + derived + '","enabled":true,"enabled":true}]')
        with self.assertRaisesRegex(ValueError, "Duplicate JSON"):
            p.validate_candidate(self.root, jar, internal)
        machine(self.root, VERSION)
        with self.assertRaisesRegex(ValueError, "requires a public"):
            p.snapshot(self.root, public_candidate=True)

    def test_dynamic_actual_inputs_order_and_jdk_roles(self):
        for count in (1, 8, 10, 12):
            self.assertTrue(p.actual_input_evidence(inputs(count))["complete"])
        self.assertFalse(p.actual_input_evidence(inputs(0))["complete"])
        actual = inputs(7)
        reordered = inputs(7)
        reordered["files"][3], reordered["files"][4] = reordered["files"][4], reordered["files"][3]
        self.assertNotEqual(p.actual_input_evidence(actual)["sha256"], p.actual_input_evidence(reordered)["sha256"])
        actual["files"].pop()
        self.assertFalse(p.actual_input_evidence(actual)["complete"])
        actual = inputs()
        actual["files"][0], actual["files"][1] = actual["files"][1], actual["files"][0]
        self.assertFalse(p.actual_input_evidence(actual)["complete"])

    def test_same_source_no_op_keeps_existing_receipt(self):
        path, built = self.record()
        current = p.snapshot(self.root)
        count = len(list((self.ws / "receipts").glob("*.json")))
        reused_path, reused = p.reuse_candidate(self.root, self.jar, current, inputs())
        self.assertEqual((reused_path, reused), (path, built))
        self.assertEqual(len(list((self.ws / "receipts").glob("*.json"))), count)

    def test_doc_change_reuse_keeps_original_receipt_and_sha(self):
        path, built = self.record()
        put(self.root, "README.md", "New guide")
        self.commit("documentation only")
        current = p.snapshot(self.root)
        self.assertNotEqual(built["source"]["source"]["commit"], current["source"]["commit"])
        self.assertEqual(built["source"]["production"], current["production"])
        self.assertEqual(p.reuse_candidate(self.root, self.jar, current, inputs()), (path, built))
        self.assertEqual(p.verify_receipt(self.root, path), built)
        self.assertEqual(len(list(fixture_io(self.ws / "receipts").glob("*.json"))), 1)

    def test_dirty_documentation_keeps_original_receipt(self):
        path, built = self.record()
        put(self.root, "README.md", "Uncommitted guide review")
        current = p.snapshot(self.root)
        self.assertTrue(current["source"]["dirty"])
        self.assertEqual(p.reuse_candidate(self.root, self.jar, current, inputs()), (path, built))

    def test_parallel_commits_have_distinct_source_identity(self):
        start = self.git("rev-parse", "HEAD")
        put(self.root, "README.md", "branch A")
        self.commit("a")
        a = p.snapshot(self.root)
        self.git("checkout", "-b", "other", start)
        put(self.root, "README.md", "branch B")
        self.commit("b")
        b = p.snapshot(self.root)
        self.assertNotEqual(a["source"]["commit"], b["source"]["commit"])
        self.assertEqual(a["production"], b["production"])

    def test_shallow_and_source_archive_do_not_guess_identity(self):
        put(self.root, ".git/shallow", self.git("rev-parse", "HEAD") + "\n")
        shallow = p.snapshot(self.root)
        self.assertTrue(shallow["source"]["shallow"])
        # An archive nested inside a repository cannot inherit that repository's identity.
        archive = self.root / "build/archive"
        source_files(archive)
        unknown = p.snapshot(archive)
        self.assertEqual(unknown["source"]["kind"], "unknown")
        self.assertNotIn("commit", unknown["source"])

    def test_repeat_same_bytes_dedup_and_different_sha_no_overwrite(self):
        one_path, one = self.record()
        two_path, two = self.record()
        self.assertEqual(one_path, two_path)
        self.assertEqual(one["artifact"], two["artifact"])
        kept = self.root / one["artifact"]["path"]
        old_bytes = fixture_io(kept).read_bytes()
        self.make_jar(b"second")
        three_path, three = self.record()
        self.assertNotEqual(one["artifact"]["sha256"], three["artifact"]["sha256"])
        self.assertEqual(fixture_io(kept).read_bytes(), old_bytes)
        self.assertEqual(p.verify_receipt(self.root, one_path), one)
        self.assertEqual(p.verify_receipt(self.root, three_path), three)

    def test_changed_sources_compiler_order_and_incomplete_inputs_refuse_reuse(self):
        path, _ = self.record()
        current = p.snapshot(self.root)
        changed = inputs()
        changed["files"][2], changed["files"][3] = changed["files"][3], changed["files"][2]
        with self.assertRaises(ValueError):
            p.reuse_candidate(self.root, self.jar, current, changed)
        with self.assertRaises(ValueError):
            p.reuse_candidate(self.root, self.jar, current, None)
        put(self.root, "src/Test.java", "class Test {int x;}")
        self.commit("production change")
        updated = p.snapshot(self.root)
        with self.assertRaises(ValueError):
            p.reuse_candidate(self.root, self.jar, updated, inputs())
        with self.assertRaises(ValueError):
            p.record_artifact(self.root, self.ws / "receipts", self.jar, current, updated, inputs())

    def test_up_to_date_reuses_prior_receipt_not_current_commit(self):
        path, built = self.record()
        put(self.root, "README.md", "Another guide")
        self.commit("documentation review")
        current = p.snapshot(self.root)
        self.assertEqual(p.reuse_candidate(self.root, self.jar, current, inputs()), (path, built))
        self.make_jar(b"unrecognized scratch bytes")
        with self.assertRaises(ValueError):
            p.reuse_candidate(self.root, self.jar, current, inputs())

    @unittest.skipUnless(os.name == "nt", "Windows extended-length provenance paths")
    def test_long_retention_first_reuse_and_collision(self):
        base = self.root / "build"
        root = base / ("long-" + "x" * max(8, 205 - len(str(base))))
        source_files(root)
        ws = root / "build/gradle"
        put(ws, "owner", p.MARKER)
        jar = ws / ("project/product/GTNH-ClientTweaks-" + VERSION + ".jar")
        fixture_io(jar).parent.mkdir(parents=True, exist_ok=True)
        def candidate(payload):
            with zipfile.ZipFile(fixture_io(jar), "w") as z:
                z.writestr("mcmod.info", fixture_io(root / "mcmod.info").read_bytes())
                z.writestr("META-INF/MANIFEST.MF", ("Manifest-Version: 1.0\r\n"
                           f"Implementation-Version: {VERSION}\r\n"
                           "FMLCorePlugin: gtnhclienttweaks.Plugin\r\n"
                           "FMLCorePluginContainsFMLMod: true\r\n\r\n"))
                z.writestr("test-fixture", payload)
        candidate(b"known")
        current = p.snapshot(root)
        path, receipt = p.record_artifact(root, ws / "receipts", jar, current, current, inputs())
        retained = root / receipt["artifact"]["path"]
        self.assertGreater(len(str(retained)), 260)
        self.assertGreater(len(str(path)), 260)
        self.assertEqual(p.verify_receipt(root, path), receipt)
        self.assertEqual(p.reuse_candidate(root, jar, current, inputs()), (path, receipt))
        old = fixture_io(retained).read_bytes()
        candidate(b"new")
        digest = hashlib.sha256(fixture_io(jar).read_bytes()).hexdigest()
        foreign = ws / "artifacts" / digest / jar.name
        put(foreign.parent, foreign.name, b"independent conflict")
        with self.assertRaises(ValueError):
            p.record_artifact(root, ws / "receipts", jar, current, current, inputs())
        self.assertEqual(fixture_io(retained).read_bytes(), old)
        self.assertEqual(fixture_io(foreign).read_bytes(), b"independent conflict")
        self.assertEqual(len(list(fixture_io(ws / "receipts").glob("*.json"))), 1)

    def test_corrupt_retained_path_not_overwritten(self):
        path, old = self.record()
        target = self.root / old["artifact"]["path"]
        fixture_io(target).write_bytes(b"foreign")
        with self.assertRaises(ValueError):
            p.verify_receipt(self.root, path)
        with self.assertRaises(ValueError):
            self.record()
        self.assertEqual(fixture_io(target).read_bytes(), b"foreign")

    def test_linked_retained_artifact_rejected(self):
        path, old = self.record()
        target = self.root / old["artifact"]["path"]
        second = target.parent / "other.bin"
        try:
            os.link(fixture_io(target), fixture_io(second))
        except OSError:
            self.skipTest("hardlink unavailable in this test environment")
        with self.assertRaises(ValueError):
            p.verify_receipt(self.root, path)
        with self.assertRaises(ValueError):
            self.record()


if __name__ == "__main__":
    unittest.main()

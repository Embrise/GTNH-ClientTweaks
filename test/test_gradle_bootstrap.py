"""First-preparation safety, no network or author cache."""
import hashlib
import os
import io
import json
from pathlib import Path
import stat
import tempfile
import unittest
from unittest.mock import patch
import zipfile
from tools import gradle_bootstrap as b, privacy_check


def archive(entries):
    stream = io.BytesIO()
    with zipfile.ZipFile(stream, "w") as z:
        for name, value in entries:
            if isinstance(name, str):
                # Write the raw name even on Windows, where ZipInfo normalizes '\'.
                info = zipfile.ZipInfo(name)
                info.filename = name
            else:
                info = name
            z.writestr(info, value)
    return stream.getvalue()


class BootstrapTests(unittest.TestCase):
    def test_pinned_projection_and_sources(self):
        root = Path(__file__).resolve().parents[1]
        data = json.loads((root / "gradle/rfg-offline-inputs.json").read_text(encoding="utf8"))
        first = data["files"][0]
        b.verify_bytes(b.INDEX, dict(first["alternative"], path=first["path"]))
        d = json.loads(b.INDEX)
        self.assertEqual([x["id"] for x in d["versions"]], ["1.7.10"])
        self.assertEqual(d["versions"][0]["url"], b.VERSION_URL)
        with self.assertRaises(ValueError):
            b.verify_bytes(b.INDEX + b" ", dict(first["alternative"], path=first["path"]))
        for url in b.URLS:
            self.assertTrue(b.allowed_url(url))
        for url in ("http://example.com/file", "https://example.com/file",
                    "https:" + "//example.com" + "@" + "piston-meta.mojang.com/file"):
            self.assertFalse(b.allowed_url(url))

    def test_zip_boundaries_and_expected_tree(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            target = root / "tree"
            b.extract(archive([("x.txt", b"hello"), ("dir/y", b"world")]), target)
            b.extract(archive([("x.txt", b"hello")]), target)
            rows = [("dir/y", b"world"), ("x.txt", b"hello")]
            h = hashlib.sha256()
            for name, raw in rows:
                h.update((name + "\0" + hashlib.sha256(raw).hexdigest() + "\n").encode("utf8"))
            entry = {"path": "synthetic", "files": 2, "bytes": 10, "treeSha256": h.hexdigest()}
            b.verify_tree(target, entry)
            for name in ("../outside", "/outside", "a/../outside", "back\\slash", "a:escape", "NUL.txt", "COM1/file", "a/CON", "a/ctrl"+chr(1)):
                with self.subTest(name=name), self.assertRaises(ValueError):
                    b.extract(archive([(name, b"bad")]), target)
            link = zipfile.ZipInfo("link")
            link.create_system = 3
            link.external_attr = (stat.S_IFLNK | 0o777) << 16
            with self.assertRaises(ValueError):
                b.extract(archive([(link, b"target")]), target)
            with self.assertRaises(ValueError):
                b.extract(archive([("dupe", b"a"), ("DUPE", b"b")]), root / "duplicates")
            with self.assertRaises(ValueError):
                b.extract(archive([("x.txt", b"changed")]), target)
            b.verify_tree(target, entry)
            self.assertFalse((root / "outside").exists())
            outside = root / "outside-dir"
            outside.mkdir()
            redirected = target / "redirected"
            try:
                redirected.symlink_to(outside, target_is_directory=True)
            except OSError:
                # Windows can deny creation without Developer Mode.
                pass
            else:
                with self.assertRaises(ValueError):
                    b.extract(archive([("redirected/no-write", b"bad")]), target)
                self.assertEqual(list(outside.iterdir()), [])
                redirected.unlink()
            (target / "x.txt").write_bytes(b"other")
            with self.assertRaises(ValueError):
                b.verify_tree(target, entry)

    def test_pinned_forge_duplicate_only(self):
        import warnings
        with warnings.catch_warnings():
            warnings.simplefilter("ignore", UserWarning)
            raw = archive([("one", b"first"), ("one", b"last"), ("ordinary", b"x")])
            extra = archive([("one", b"first"), ("one", b"last"), ("two", b"a"), ("two", b"b")])
        with tempfile.TemporaryDirectory() as tmp:
            base = Path(tmp)
            with self.assertRaises(ValueError):
                b.extract(raw, base / "generic")
            expected = {"one": (4, hashlib.sha256(b"last").hexdigest())}
            with patch.multiple(b, FORGE_USERDEV_BYTES=len(raw), FORGE_USERDEV_SHA=b.digest(raw),
                                FORGE_DUPLICATES=expected):
                b.extract(raw, base / "approved", forge_userdev=True)
                self.assertEqual((base / "approved" / "one").read_bytes(), b"last")
                self.assertEqual((base / "approved" / "ordinary").read_bytes(), b"x")
                with self.assertRaises(ValueError):
                    b.extract(raw + b" ", base / "changed", forge_userdev=True)
                with patch.object(b, "FORGE_DUPLICATES", {"one": (4, b.digest(b"fake"))}), self.assertRaises(ValueError):
                    b.extract(raw, base / "wrong-member", forge_userdev=True)
            with patch.multiple(b, FORGE_USERDEV_BYTES=len(extra), FORGE_USERDEV_SHA=b.digest(extra),
                                FORGE_DUPLICATES=expected), self.assertRaises(ValueError):
                b.extract(extra, base / "extra-duplicate", forge_userdev=True)

    def test_preparation_tree_is_not_the_final_tree(self):
        with tempfile.TemporaryDirectory() as tmp:
            base = Path(tmp)
            def entry(rows):
                return {"path": "synthetic", "files": len(rows), "bytes": sum(len(v) for _, v in rows),
                        "treeSha256": b.digest("".join(n + "\0" + b.digest(v) + "\n" for n, v in sorted(rows)).encode())}
            original = [("original", b"pinned")]
            derived = ("srgs/mcp.exc", b"generated")
            b.extract(archive(original), base)
            b.verify_tree(base, entry(original))
            with self.assertRaises(ValueError):
                b.verify_tree(base, entry(original + [derived]))
            b.extract(archive([derived]), base)
            b.verify_tree(base, entry(original + [derived]))
            with self.assertRaises(ValueError):
                b.verify_tree(base, entry(original))

    def test_prepare_only_accepts_explicit_prepare_option(self):
        for argv in ([], ["assemble"], ["--prepare", "assemble"], ["--prepare", "--pack-dir", "other"],
                     ["--prepare", "--seed-cache", "other"], ["--candidate"]):
            with patch("sys.argv", ["gradle_bootstrap", *argv]), patch.object(b, "prepare") as prepare:
                with self.assertRaises(SystemExit) as failure:
                    b.main()
                self.assertEqual(failure.exception.code, 2)
                prepare.assert_not_called()
        with patch("sys.argv", ["gradle_bootstrap", "--prepare"]), patch.object(b, "prepare") as prepare:
            self.assertEqual(b.main(), 0)
            prepare.assert_called_once_with(b.ROOT)

    def test_explicit_gradle_preflight_and_interrupted_cache(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp).resolve()
            base = b.workspace(root)
            home = base / "user-home"
            wrapper = root / "gradle/wrapper/gradle-wrapper.jar"
            wrapper.parent.mkdir(parents=True)
            wrapper.write_bytes(b"fixture")
            props = wrapper.with_name("gradle-wrapper.properties")
            with patch.object(privacy_check, "WRAPPER_SHA", b.digest(b"fixture")), \
                    patch.dict(os.environ, {"JAVA_HOME":"jdk25", "JDK8_HOME":"jdk8"}, clear=True), \
                    patch.object(b.subprocess, "run") as invoke:
                props.write_bytes(b"distributionUrl=invalid")
                with self.assertRaises(ValueError):
                    b.local_gradle(root, "assemble")
                props.write_bytes((b.ROOT / "gradle/wrapper/gradle-wrapper.properties").read_bytes())
                with self.assertRaises(OSError):
                    b.local_gradle(root, "assemble")
                invoke.assert_not_called()
            def interrupted(*args, **kwargs):
                (home / "partial").write_bytes(b"partial")
                raise OSError("interrupted")
            with patch.object(b, "local_gradle", side_effect=interrupted) as invoke:
                with self.assertRaisesRegex(OSError, "interrupted"):
                    b.prepare(root)
                (home / "foreign").write_bytes(b"unknown")
                with self.assertRaisesRegex(ValueError, "renaming"):
                    b.prepare(root)
                invoke.assert_called_once()
                previous = base / "user-home.failed"
                home.rename(previous)
                with self.assertRaisesRegex(OSError, "interrupted"):
                    b.prepare(root)
                self.assertEqual((previous / "foreign").read_bytes(), b"unknown")
                self.assertEqual((previous / "partial").read_bytes(), b"partial")

    def test_unowned_workspace_preserved(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp).resolve()
            base = root / "build/gradle"
            base.mkdir(parents=True)
            sentinel = base / "foreign"
            sentinel.write_bytes(b"unknown")
            with self.assertRaises(ValueError):
                b.workspace(root)
            self.assertEqual(sentinel.read_bytes(), b"unknown")

    def test_wrapper_would_download_if_cache_incomplete(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp).resolve()
            base = b.workspace(root)
            cache = base / "user-home/wrapper/dists/gradle-9.7.1-bin/1w1c7tv4s851m17nbqdsro2tv"
            lib = cache / "gradle-9.7.1/lib"
            lib.mkdir(parents=True)
            wrapper = root / "gradle/wrapper/gradle-wrapper.jar"
            wrapper.parent.mkdir(parents=True)
            wrapper.write_bytes(b"fixture")
            wrapper.with_name("gradle-wrapper.properties").write_bytes(
                (b.ROOT / "gradle/wrapper/gradle-wrapper.properties").read_bytes())
            marker = cache / "gradle-9.7.1-bin.zip.ok"
            launcher = lib / "gradle-launcher-9.7.1.jar"
            launcher.write_bytes(b"launcher")
            with (
                patch.object(privacy_check, "WRAPPER_SHA", b.digest(b"fixture")),
                patch.dict(os.environ, {"JAVA_HOME":"jdk25", "JDK8_HOME":"jdk8"}, clear=True),
                patch.object(b.subprocess, "run") as invoke,
            ):
                with self.assertRaises(OSError):
                    b.local_gradle(root, "assemble")
                marker.touch()
                launcher.rename(lib / "other.jar")
                with self.assertRaises(OSError):
                    b.local_gradle(root, "assemble")
                (lib / "other.jar").rename(launcher)
                extra = cache / "unexpected"
                extra.mkdir()
                with self.assertRaisesRegex(ValueError, "Incomplete"):
                    b.local_gradle(root, "assemble")
                invoke.assert_not_called()
                extra.rmdir()
                b.local_gradle(root, "assemble")
                invoke.assert_called_once()
                self.assertIn("--offline", invoke.call_args.args[0])

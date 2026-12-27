"""First-preparation safety, no network or author cache."""
import hashlib
import io
import json
from pathlib import Path
import stat
import tempfile
import unittest
from unittest.mock import patch
import zipfile
from tools import gradle_build, gradle_bootstrap as b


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

    def test_prepare_is_explicit_and_cannot_mix_arguments(self):
        for argv in (["--prepare", "assemble"], ["--prepare", "--pack-dir", "other"]):
            with patch("sys.argv", ["gradle_build.py", *argv]), patch.object(gradle_build, "run") as run:
                self.assertEqual(gradle_build.main(), 1)
                run.assert_not_called()
        with patch("sys.argv", ["gradle_build.py", "--prepare"]), patch.object(gradle_build, "run", return_value=0) as run:
            self.assertEqual(gradle_build.main(), 0)
            self.assertTrue(run.call_args.args[0].prepare)
            self.assertEqual(run.call_args.args[0].task, ["assemble"])
        with patch("sys.argv", ["gradle_build.py", "assemble"]), patch.object(gradle_build, "run", return_value=0) as run:
            self.assertEqual(gradle_build.main(), 0)
            self.assertFalse(run.call_args.args[0].prepare)

    def test_retired_flags_are_not_recognized(self):
        for argv in (["--seed-cache", "other"], ["--seed-wrapper", "other"],
                     ["--prepare", "--seed-cache", "other"],
                     ["--seed-cache", "other", "--seed-wrapper", "other"],
                     ["--candidate"], ["--prepare", "--candidate"]):
            with patch("sys.argv", ["gradle_build.py", *argv]), patch.object(gradle_build, "run") as run:
                with self.assertRaises(SystemExit) as failure:
                    gradle_build.main()
                self.assertEqual(failure.exception.code, 2)
                run.assert_not_called()

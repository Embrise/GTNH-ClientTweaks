import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import Mock, patch
import zipfile

import release as r


class ReleaseTest(unittest.TestCase):
    def test_reject_dev(self):
        with self.assertRaises(ValueError):
            r.publish("2.9-0.2.1-beta5-dev1")

    def test_stable(self):
        version = "2.9-0.2.1"
        item = self.item(version, b"test")
        self.assertEqual(item, r.verify_files(version, {}, item, b"test", False))
        with self.assertRaises(ValueError):
            r.verify_files(version, {}, dict(item, prerelease={}), b"test", False)

    def item(self, version, raw):
        name = "GTNH-ClientTweaks-" + version + ".jar"
        return dict(track="2.9", schemaVersion=1, version=version, fileName=name, size=len(raw), sha256=r.digest(raw),
                    releaseUrl=r.ORIGIN + "/releases/tag/v" + version,
                    downloadUrl=r.ORIGIN + "/releases/download/v" + version + "/" + name, summary="ok")

    def test_retry_after_failed_upload(self):
        # No network or real Git repositories. Simulate an interrupted draft and delayed Pages.
        version = "2.9-0.2.1-beta5"
        tag = "v" + version
        before = dict(track="2.9", version="2.9-0.2.0", schemaVersion=1)
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            build = root / "build"
            path = build / "pages/update/2.9/v1.json"
            path.parent.mkdir(parents=True)
            (root / "releases").mkdir()
            (root / "CHANGELOG.md").write_text("")
            (root / "releases" / (version + ".md")).write_text("ok")
            (root / "mcmod.info").write_text(json.dumps([dict(version=version)]))
            jar = build / ("GTNH-ClientTweaks-" + version + ".jar")
            with zipfile.ZipFile(jar, "w") as z:
                z.write(root / "mcmod.info", "mcmod.info")
            jar.with_name(jar.stem + "-release.md").write_text("ok\n")
            (build / "pages/index.html").write_text("preview")
            raw = jar.read_bytes()
            item = dict(self.item(version, raw), history={})
            manifest = dict(before, prerelease=item)
            path.write_text(json.dumps(manifest))
            with self.assertRaises(ValueError):
                r.verify_files(version, before, dict(manifest, version="wrong"), raw, True)

            tags = []
            events = []

            def git(cmd, *args):
                if cmd == "tag":
                    if args[0] == "--list":
                        return b"tag" if tags else b""
                    tags.append(args[0])
                if cmd == "push":
                    events.append("source")
                return {"branch": b"2.9", "remote": r.ORIGIN.encode(), "rev-parse": b"abc",
                        "show": json.dumps(before).encode()}.get(cmd, b"")

            draft = dict(id=1, draft=True, prerelease=True, body="ok", tag_name=tag, assets=[])
            asset = dict(name=jar.name, size=len(raw), digest="sha256:" + r.digest(raw), state="uploaded")
            live = dict(draft, draft=False, html_url=item["releaseUrl"], assets=[asset])
            request = Mock(side_effect=[[], draft, TimeoutError(), [draft], asset, live,
                                        {"tag_name": "v" + before["version"]}])
            answers = iter([json.dumps(before).encode(), raw, json.dumps(before).encode(), path.read_bytes()])

            def read(url, limit):
                if url == item["downloadUrl"]:
                    events.append("download")
                return next(answers)

            with patch.multiple(r, ROOT=root, BUILD=build, git=git, github=lambda: request,
                                check_build=Mock(), download=read, push_pages=lambda *_: events.append("pages")), \
                    patch.object(r.time, "sleep"), patch("builtins.print"):
                with self.assertRaises(TimeoutError):
                    r.publish(version)
                self.assertEqual(events, ["source"])
                r.publish(version)
                self.assertEqual(tags, [tag])
                self.assertEqual(events, ["source", "source", "download", "pages"])
                r.check_build.assert_called_once()
                jar.write_bytes(b"changed")
                with self.assertRaises(ValueError):
                    r.publish(version)

    def test_bad_digest_stops_before_publish(self):
        raw = b"jar"
        item = self.item("2.9-0.2.1-rc1", raw)
        request = Mock(side_effect=[[], dict(id=1, draft=True, prerelease=True, body="ok", assets=[]),
                                    dict(name=item["fileName"], size=3, state="uploaded", digest="bad")])
        with self.assertRaises(ValueError):
            r.publish_jar(request, item, "ok", raw, True)
        self.assertEqual(request.call_count, 3)

    def test_pages_tree_isolated(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            (root / "mcmod.info").write_text('[{"version":"2.9-1.0.0"}]')
            original = r.git
            commits = []

            def local(*args, **kwargs):
                if args[0] == "push":
                    commits.append(args[2].split(":")[0])
                    return b""
                return original(*args, **kwargs)

            with patch.multiple(r, ROOT=root, BUILD=root, git=local):
                local("init", "-q")
                local("config", "user.name", "Fixture")
                local("config", "user.email", "fixture@example.invalid")
                local("add", "mcmod.info")
                tree = local("write-tree").decode().strip()
                parent = local("commit-tree", tree, "-m", "fixture").decode().strip()
                local("update-ref", "HEAD", parent)
                local("read-tree", parent)
                r.push_pages(parent, {"index.html": b"html", "update/2.9/v1.json": b"{}"})
                self.assertEqual(local("show", commits[0] + ":index.html"), b"html")
                self.assertEqual(local("show", commits[0] + ":update/2.9/v1.json"), b"{}")
                self.assertEqual(local("write-tree").decode().strip(), tree)
                self.assertEqual(local("rev-parse", "HEAD").decode().strip(), parent)

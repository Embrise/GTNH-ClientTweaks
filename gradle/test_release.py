"""Offline release tests. Git fixtures have no remotes. GitHub calls use in-memory responses."""
from contextlib import redirect_stdout
import hashlib
import io
import json
import os
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZipFile

sys.path.insert(0, str(Path(__file__).resolve().parent))
import release
import snapshot

TAG = "2.9/snapshot-fixture"
BASE = "2.9-0.4.2-beta1"
TEXT = "这次修复了换包失败后的提示。\n\n请在副本上复核。"


class Fixture(unittest.TestCase):
    def setUp(self):
        Path("build").mkdir(exist_ok=True)
        tmp = tempfile.TemporaryDirectory(dir="build")
        self.addCleanup(tmp.cleanup)
        self.addCleanup(os.chdir, Path.cwd())
        os.chdir(tmp.name)


class SnapshotTest(Fixture):
    def test_preview_and_tagged_jar_share_the_snapshot_notice(self):
        head = "abcdef0123" * 4
        tag = "2.9/snapshot-abcdef0-UTC+8-202703011504"
        Path("temp").mkdir()
        Path("temp/snapshot.md").write_text(TEXT, encoding="utf-8")
        Path("tag-object.txt").write_text("object")
        with ZipFile("snapshot.jar", "w") as jar:
            jar.writestr("META-INF/MANIFEST.MF", f"GTNH-Update-Base: {BASE}\r\n")
        output = io.StringIO()
        with patch.object(snapshot, "git", return_value=head), redirect_stdout(output):
            snapshot.local("offline", tag, BASE)
            with patch.object(snapshot, "annotation", return_value=TEXT):
                snapshot.stage(tag)
        body = Path("notes.md").read_text(encoding="utf-8")
        self.assertEqual(output.getvalue().split("\n", 3)[3], body + "\n")
        self.assertTrue(body.startswith("> [!IMPORTANT]\n> "))
        config = snapshot.ROOT / "releases/2.9/compatibility.json"
        pack_range = json.loads(config.read_text(encoding="utf-8"))["gtnhRange"]
        self.assertIn(f"| 适用版本 | GTNH {pack_range} |", body)
        self.assertIn("| 基于版本 | `v0.4.2-beta1` |", body)
        self.assertIn("| 构建时间 | 2027-03-01 15:04（UTC+8） |", body)
        self.assertIn(f"[`abcdef0`]({snapshot.WEB}/commit/{head})", body)
        self.assertIn("**手动安装**", body)
        self.assertIn("**后续更新**", body)
        self.assertIn("## 快照说明\n\n" + TEXT + "\n\n---", body)
        self.assertIn("[全部版本]", body)
        self.assertIn("`v0.4.2+rev1`", snapshot.body(tag, head, "2.9-0.4.2-rev1", TEXT))
        with self.assertRaises(SystemExit):
            snapshot.body(tag, head, "2.8-0.4.2", TEXT)
        with self.assertRaises(SystemExit):
            snapshot.body(tag, "b" * 40, BASE, TEXT)

    def test_notes_are_nonempty_and_follow_privacy_rules(self):
        for text in ("   \n", TEXT + "\0", TEXT + "\n10." + "0.0.1"):
            with self.assertRaises(SystemExit):
                snapshot.notes(text)
        self.assertEqual(TEXT, snapshot.notes("  " + TEXT + "\n"))
        self.assertEqual("Fix NEI bookmarks", snapshot.notes("Fix NEI bookmarks"))

    def test_local_push_failure_reuses_annotated_object_without_touching_other_refs(self):
        run = snapshot.git
        env = {k: v for k, v in os.environ.items() if not k.startswith("GIT_")}
        with patch.dict(os.environ, env, clear=True, GIT_CONFIG_NOSYSTEM="1", GIT_CONFIG_GLOBAL=os.devnull):
            run("init", "-b", "2.9")
            run("config", "user.name", "Test")
            run("config", "user.email", "test@example.invalid")
            run("commit", "--allow-empty", "-m", "fixture")
            head = run("rev-parse", "HEAD")
            tag = "2.9/snapshot-" + head[:7] + "-UTC+8-202703011504"
            Path(".git/info").mkdir(exist_ok=True)
            Path(".git/info/exclude").write_text("/temp/\n")
            Path("temp").mkdir()
            notes = Path("temp/snapshot.md")
            notes.write_text(TEXT, encoding="utf-8-sig")
            pushes = []

            def git(command, *args, **kw):
                if command == "remote":
                    return snapshot.WEB + ".git"
                if command == "ls-remote":
                    return head + "\trefs/heads/2.9"
                if command == "push":
                    pushes.append(args)
                    raise OSError("offline")
                return run(command, *args, **kw)

            with patch.object(snapshot, "git", git), patch.object(snapshot, "workflow") as workflow, \
                    redirect_stdout(io.StringIO()) as output:
                snapshot.local("preview", tag, BASE)
                self.assertFalse(run("tag"))
                workflow.side_effect = SystemExit()
                with self.assertRaises(SystemExit):
                    snapshot.local("publish", tag, BASE)
                self.assertFalse(run("tag"))
                workflow.side_effect = None
                for name in (tag, tag[:-1] + "5"):
                    with self.assertRaises(OSError):
                        snapshot.local("publish", name, BASE)
                self.assertNotIn("15:05", output.getvalue())
                oid = run("rev-parse", tag)
                self.assertEqual([("--no-follow-tags", "origin", oid + ":refs/tags/" + tag)] * 2, pushes)
                self.assertEqual(TEXT, snapshot.annotation(tag, head, oid))
                notes.write_text("已经修改的快照说明", encoding="utf-8")
                with self.assertRaises(SystemExit):
                    snapshot.local("publish", tag, BASE)
                run("tag", "light")
                with self.assertRaises(SystemExit):
                    snapshot.annotation("light", head, run("rev-parse", "light"))
                Path("dirty").touch()
                with self.assertRaisesRegex(SystemExit, "clean"):
                    snapshot.local("publish", tag, BASE)

    def test_remote_requires_exact_mainline_and_annotated_tag(self):
        main = "head\trefs/heads/2.9\n"
        tag = "object\trefs/tags/" + TAG + "\nhead\trefs/tags/" + TAG + "^{}"
        with patch.object(snapshot, "git", return_value=main + tag) as git:
            self.assertEqual(TAG, snapshot.remote("2.9", "head", "new"))
            snapshot.remote("2.9", "head", TAG, "object")
            git.return_value += "\nhead\trefs/tags/2.9/snapshot-other"
            snapshot.remote("2.9", "head", TAG, "object")
            for refs in (tag, main, main + tag.replace("object", "head"), main + tag.replace("head\trefs/tags", "x\trefs/tags")):
                git.return_value = refs
                with self.assertRaises(SystemExit):
                    snapshot.remote("2.9", "head", TAG, "object")

    def test_failed_unrelated_and_incomplete_runs_do_not_authorize_release(self):
        good = dict(head_branch="2.9", head_sha="head", event="push", html_url="url",
                    status="completed", conclusion="success")
        with patch.dict(os.environ, GITHUB_ACTIONS=""), patch.object(snapshot, "urlopen") as get:
            for change in (dict(event="pull_request"), dict(head_branch=TAG), dict(head_sha="other"),
                           dict(status="in_progress"), dict(conclusion="failure")):
                get.return_value = io.StringIO(json.dumps({"workflow_runs": [good | change]}))
                with self.assertRaises(SystemExit):
                    snapshot.workflow("head", "2.9", "build-and-test", False)
            get.return_value = io.StringIO(json.dumps({"workflow_runs": [good]}))
            snapshot.workflow("head", "2.9", "build-and-test", False)


class ReleaseTest(Fixture):
    def setUp(self):
        super().setUp()
        Path("release-channel.txt").write_text("snapshot")
        Path("release-title.txt").write_text(TAG)
        Path("notes.md").write_text(TEXT, encoding="utf-8")
        Path("tag-object.txt").write_text("object")
        jar = Path("test.jar")
        jar.write_bytes(b"tested")
        checksum = Path("test.jar.sha256")
        checksum.write_bytes((hashlib.sha256(jar.read_bytes()).hexdigest() + "  test.jar\n").encode())
        self.assets = [dict(id=i, name=f.name, state="uploaded", size=f.stat().st_size,
                            digest="sha256:" + hashlib.sha256(f.read_bytes()).hexdigest(), browser_download_url=f.name)
                       for i, f in enumerate((jar, checksum))]
        self.release = dict(id=7, tag_name=TAG, name=TAG, body=TEXT, assets=self.assets,
                            draft=True, prerelease=True, html_url="https://example.invalid/release")

    def prepare(self, write=None, fresh=False):
        def public(url, limit):
            return json.dumps(self.release).encode() if url.startswith("https:") else Path(url).read_bytes()

        def api(path, *args):
            if "PATCH" in args:
                self.assertTrue(self.release["draft"])
                self.assertIn("make_latest=false", args)
                self.assertIn("prerelease=true", args)
                self.release["draft"] = False
                return self.release
            if "--paginate" in args:
                nonlocal fresh
                if fresh:
                    fresh = False
                    return [[]]
                return [[self.release]]
            return self.release

        with patch.object(snapshot, "workflow"), patch.object(snapshot, "remote"), \
                patch.object(snapshot, "git", return_value="object\trefs/tags/" + TAG), \
                patch.object(release, "read_public", public), patch.object(release, "api", api), \
                patch.object(release.subprocess, "run", side_effect=write or AssertionError("Unexpected write")):
            return release.prepare(TAG, "head")

    def test_only_snapshot_is_published_and_retry_only_verifies(self):
        def create(command, check):
            self.assertEqual(command[:4], ["gh", "release", "create", TAG])
            self.assertTrue({"--draft", "--verify-tag", "--prerelease=true", "test.jar", "test.jar.sha256"} <= set(command))
            self.assertEqual(TAG, command[command.index("--title") + 1])

        self.assertIn(self.release["html_url"], self.prepare(create, fresh=True))
        self.assertFalse(self.release["draft"])
        self.assertFalse(Path("draft.json").exists())
        self.assertIn(self.release["html_url"], self.prepare())
        self.assets[1]["browser_download_url"] = "test.jar"
        with self.assertRaisesRegex(SystemExit, "Anonymous"):
            self.prepare()

    def test_partial_draft_only_uploads_the_missing_file(self):
        def upload(command, check):
            self.assertEqual(command, ["gh", "release", "upload", TAG, "--repo", snapshot.REPO, "test.jar.sha256"])
            self.release["assets"] = self.assets

        self.release["assets"] = [self.assets[0] | {"digest": "wrong"}]
        with self.assertRaisesRegex(SystemExit, "attachment"):
            self.prepare()
        self.release["assets"] = [self.assets[0]]
        self.prepare(upload)
        self.assertFalse(self.release["draft"])

    def test_wrong_metadata_or_digest_cannot_be_published(self):
        for change in (dict(name="other"), dict(prerelease=False), dict(body="other"),
                       dict(assets=[self.assets[0], self.assets[1] | {"digest": "wrong"}])):
            with patch.dict(self.release, change), self.assertRaises(SystemExit):
                self.prepare()
            self.assertTrue(self.release["draft"])

    def test_regular_release_remains_a_draft(self):
        Path("release-channel.txt").write_text("prerelease")
        Path("release-entry.json").write_text(json.dumps(dict(fileName="test.jar", size=6,
            sha256=self.assets[0]["digest"].split(":")[1])))
        with patch.dict(os.environ, GITHUB_RUN_ID="42"):
            self.assertIn("42", self.prepare())
        self.assertTrue(self.release["draft"])
        self.assertTrue(Path("draft.json").exists())


if __name__ == "__main__":
    unittest.main()

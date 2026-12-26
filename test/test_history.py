"""Local Git fixtures for history mapping and explicit history privacy checks."""
import contextlib
import json
import os
from pathlib import Path
import shutil
import stat
import subprocess
import sys
import tempfile
import unittest

import release as r


ROOT = Path(__file__).resolve().parent.parent


class HistoryFixture:
    def __init__(self, folder):
        self.root = Path(folder) / "repo"
        self.root.mkdir()
        self.trace = Path(folder) / "history-git-trace.jsonl"
        self.env = dict(os.environ, GIT_CONFIG_GLOBAL=os.devnull, GIT_CONFIG_NOSYSTEM="1",
                        GIT_CONFIG_COUNT="0", GIT_CONFIG_PARAMETERS="",
                        GIT_TERMINAL_PROMPT="0", PYTHONDONTWRITEBYTECODE="1")
        self.git("init", "--initial-branch=2.9")
        self.git("config", "user.name", "History Fixture")
        self.git("config", "user.email", "fixture@example.invalid")
        self.git("config", "core.autocrlf", "false")
        (self.root / ".gitignore").write_bytes(b"__pycache__/\n")
        (self.root / ".gitattributes").write_bytes(b"* text eol=lf\n")
        shutil.copyfile(ROOT / "release.py", self.root / "release.py")
        (self.root / "tools").mkdir()
        for n in ("release_notes.py", "privacy_check.py", "version.py", "release_identity.py"):
            shutil.copyfile(ROOT / "tools" / n, self.root / "tools" / n)
        self.state = self.root / "state.txt"
        self.state.write_bytes(b"base\n")
        self.git("add", ".")
        self.git("commit", "-m", "fixture common public base")
        self.base = self.oid("HEAD")
        self.git("update-ref", "refs/remotes/origin/2.9", self.base)
        self.git("switch", "-c", "dev/2.9")
        self.state.write_bytes(b"draft\n")
        self.secret = "ghp_" + "x" * 36  # deliberate fake credential, never printed
        private_blob = self.root / "history-sample.txt"
        private_blob.write_bytes(self.secret.encode())
        self.git("add", ".")
        self.git("commit", "-m", "fixture raw draft")
        self.draft = self.oid("HEAD")
        self.secret_blob = self.oid("HEAD:history-sample.txt")
        private_blob.unlink()
        self.state.write_bytes(b"final\n")
        self.git("add", ".")
        self.git("commit", "-m", "fixture raw completed")
        self.raw = self.oid("HEAD")
        self.git("switch", "2.9")
        self.state.write_bytes(b"final\n")
        self.git("add", "state.txt")
        self.git("commit", "-m", "fixture curated completed")
        self.curated = self.oid("HEAD")

    def git(self, *args):
        return subprocess.run(["git", *args], cwd=self.root, env=self.env, check=True,
                              stdout=subprocess.PIPE, stderr=subprocess.PIPE).stdout

    def oid(self, revision):
        return self.git("rev-parse", revision).decode().strip()

    def refs(self):
        return self.git("for-each-ref", "--format=%(refname) %(objectname)")

    def call(self, script, *args, cwd=None):
        if self.trace.exists():
            self.trace.unlink()
        return subprocess.run([sys.executable, "-B", script, *args], cwd=cwd or self.root,
                              env=dict(self.env, GIT_TRACE2_EVENT=str(self.trace)), stdout=subprocess.PIPE,
                              stderr=subprocess.STDOUT, text=True, encoding="utf8", errors="replace", timeout=30)

    def check(self, raw=None, curated=None, base=None):
        return self.call("release.py", "--check-history", raw or self.raw, curated or self.curated,
                         "--base", base or self.base)

    def assert_only_read_commands(self, test):
        commands = [json.loads(line).get("argv")[1:] for line in self.trace.read_text("utf8").splitlines()
                    if json.loads(line).get("event") == "start" and json.loads(line).get("argv")]
        test.assertTrue(commands)
        allowed = {"rev-parse", "merge-base", "rev-list", "diff", "for-each-ref", "check-ref-format",
                   "show-ref", "fsck", "status", "ls-tree", "ls-files", "cat-file"}
        for command in commands:
            if command[:2] in (["refs", "verify"], ["commit-graph", "verify"], ["multi-pack-index", "verify"]):
                continue
            test.assertIn(command[0], allowed, command)


class HistoryChecks(unittest.TestCase):
    @contextlib.contextmanager
    def fixture(self):
        with tempfile.TemporaryDirectory(prefix="ct-history-cli-") as tmp:
            yield HistoryFixture(tmp)

    def test_actual_local_cli_boundary_and_protection(self):
        with self.fixture() as f:
            refs = f.refs()
            result = f.check("refs/heads/dev/2.9", f.curated[:10], f.base)
            self.assertEqual(result.returncode, 0, result.stdout)
            self.assertIn("commits: 2", result.stdout)
            self.assertIn("commits: 1", result.stdout)
            self.assertIn("Actual diff: empty", result.stdout)
            self.assertIn("Selected Git object connectivity: PASS", result.stdout)
            self.assertIn("no live remote check", result.stdout)
            self.assertIn("not publishing approval", result.stdout)
            f.assert_only_read_commands(self)
            self.assertEqual(f.refs(), refs)

            self.assertNotEqual(f.check(base=f.raw).returncode, 0)
            self.assertNotEqual(f.check(curated=f.draft).returncode, 0)
            for bad in ("HEAD~1", f.raw + "^{tree}", "refs/heads/dev/2.9:state.txt", "-bad", "deadbeef"):
                result = f.check(raw=bad)
                self.assertNotEqual(result.returncode, 0, result.stdout)
            self.assertNotEqual(f.call("release.py", "--check-history", f.raw, f.curated).returncode, 0)
            self.assertNotEqual(f.call("release.py", "--base", f.base).returncode, 0)
            self.assertEqual(f.refs(), refs)

            f.git("branch", "unrelated", f.raw)
            f.git("update-ref", "-d", "refs/heads/dev/2.9", f.raw)
            result = f.check()
            self.assertNotEqual(result.returncode, 0, result.stdout)
            self.assertIn("lacks an exact dev branch", result.stdout)
            history = "2.9/v0.4.1/beta2-history"
            f.git("tag", history, f.raw)
            self.assertNotEqual(f.check().returncode, 0)  # lightweight tag is not the expected fixed History
            f.git("tag", "-d", history)
            f.git("tag", "-am", "fixture fixed history", history, f.raw)
            # Simulate a later cached public source descending the curated point.
            f.git("update-ref", "refs/remotes/origin/2.9", f.curated, f.base)
            expected = f.refs()
            result = f.check("refs/tags/" + history)
            self.assertEqual(result.returncode, 0, result.stdout)
            self.assertIn("refs/tags/" + history, result.stdout)
            f.assert_only_read_commands(self)
            self.assertEqual(f.refs(), expected)
            self.assertEqual(f.git("status", "--porcelain"), b"")

    def test_actual_diff_and_missing_reachable_object(self):
        with self.fixture() as f:
            f.git("switch", "-c", "other-curated", f.base)
            f.state.write_bytes(b"not the raw final tree\n")
            f.git("add", "state.txt")
            f.git("commit", "-m", "different fixture tree")
            result = f.check(curated="refs/heads/other-curated")
            self.assertNotEqual(result.returncode, 0, result.stdout)
            self.assertIn("trees differ", result.stdout)
            f.git("switch", "2.9")

            missing_blob = f.root / ".git" / "objects" / f.secret_blob[:2] / f.secret_blob[2:]
            self.assertTrue(missing_blob.is_file())  # freshly-created private fixture object only
            self.assertEqual(missing_blob.resolve(), missing_blob)
            self.assertIn(f.root / ".git" / "objects", missing_blob.parents)
            missing_blob.chmod(stat.S_IREAD | stat.S_IWRITE)  # Git stores loose objects read-only on Windows
            missing_blob.unlink()
            result = f.check()
            self.assertNotEqual(result.returncode, 0, result.stdout)
            self.assertNotIn("Selected Git object connectivity: PASS", result.stdout)

    def test_shallow_clone_cannot_pass_history_privacy_or_mapping(self):
        with self.fixture() as f:
            # The real deleted fixture credential is visible in complete history.
            full = f.call("tools/privacy_check.py", "history", "--ref", "refs/heads/dev/2.9")
            self.assertNotEqual(full.returncode, 0, full.stdout)
            self.assertIn("credential", full.stdout)
            self.assertNotIn(f.secret, full.stdout)

            shallow = f.root.parent / "shallow"
            # file:// makes Git honor depth even for this entirely local synthetic repository.
            f.git("clone", "--depth", "1", "--no-single-branch", "--no-tags", "--branch", "dev/2.9",
                  f.root.as_uri(), str(shallow))
            def read(*args):
                return f.git("-C", str(shallow), *args)
            self.assertEqual(read("rev-parse", "--is-shallow-repository").strip(), b"true")
            self.assertEqual(read("rev-list", "--count", "HEAD").strip(), b"1")
            self.assertEqual(read("rev-parse", "HEAD").decode().strip(), f.raw)
            self.assertEqual(read("rev-parse", "refs/remotes/origin/2.9").decode().strip(), f.curated)
            original = (read("rev-parse", "HEAD"), read("for-each-ref", "--format=%(refname) %(objectname)"),
                        read("status", "--porcelain"))
            self.assertEqual(original[2], b"")
            for script, args in (
                ("tools/privacy_check.py", ("history",)),
                ("tools/privacy_check.py", ("history", "--ref", f.raw)),
                ("release.py", ("--check-history", f.raw, f.curated, "--base", f.base)),
            ):
                with self.subTest(script=script, args=args):
                    result = f.call(script, *args, cwd=shallow)
                    self.assertNotEqual(result.returncode, 0, result.stdout)
                    self.assertIn("shallow or unknown history", result.stdout)
                    self.assertNotIn("Privacy check passed", result.stdout)
                    self.assertNotIn("Selected Git object connectivity: PASS", result.stdout)
                    self.assertNotIn(f.secret, result.stdout)
                    f.assert_only_read_commands(self)
            # Index/worktree checks have no history-completeness requirement.
            for mode in ("index", "worktree"):
                result = f.call("tools/privacy_check.py", mode, cwd=shallow)
                self.assertEqual(result.returncode, 0, result.stdout)
                f.assert_only_read_commands(self)
            self.assertEqual((read("rev-parse", "HEAD"), read("for-each-ref", "--format=%(refname) %(objectname)"),
                              read("status", "--porcelain")), original)

    def test_privacy_ref_scans_deleted_history_not_current_head(self):
        with self.fixture() as f:
            refs = f.refs()
            head = f.call("tools/privacy_check.py", "history")
            self.assertEqual(head.returncode, 0, head.stdout)
            result = f.call("tools/privacy_check.py", "history", "--ref", "refs/heads/dev/2.9")
            self.assertNotEqual(result.returncode, 0, result.stdout)
            self.assertIn("credential", result.stdout)
            self.assertIn(f.raw, result.stdout)
            self.assertNotIn(f.secret, result.stdout)
            self.assertIn("not a full author/committer", result.stdout)
            f.assert_only_read_commands(self)
            self.assertNotEqual(f.call("tools/privacy_check.py", "index", "--ref", f.raw).returncode, 0)
            self.assertNotEqual(f.call("tools/privacy_check.py", "history", "--ref", "HEAD~1").returncode, 0)
            self.assertEqual(f.refs(), refs)
            self.assertEqual(f.git("status", "--porcelain"), b"")


if __name__ == "__main__":
    unittest.main()

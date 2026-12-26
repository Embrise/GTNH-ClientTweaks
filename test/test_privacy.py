"""Regression tests for staged content, history and safe diagnostics."""
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest

from tools import privacy_check as guard


class PrivacyTests(unittest.TestCase):
    def test_rules(self):
        for sample in ("ghp_" + "x"*36, "password=" + "x"*12,
                       "C:" + "/" + "Users/example/code", "10." + "0.0.8:25565",
                       "test" + "@mail.invalid", "play." + "private.invalid" + ":25565",
                       "abcd"*8, "https://" + "private.invalid/path"):
            self.assertTrue(list(guard.issues(sample)), sample)
        for sample in ("192.0.2.1:25565", "5.09.54.265", "play.example.com:25565",
                       "11111111-1111-4111-8111-111111111111"):
            self.assertFalse(list(guard.issues(sample)))
        self.assertTrue(guard.BLOCKED.search("example/servers.dat"))

    def test_history_completeness_must_be_explicit(self):
        def known(*args):
            self.assertEqual(args, ("rev-parse", "--is-shallow-repository"))
            return b"false\n"
        guard.require_complete_history(known)
        for state in (b"true\n", b"", b"unknown"):
            with self.subTest(state=state), self.assertRaisesRegex(ValueError, "shallow or unknown history"):
                guard.require_complete_history(lambda *_: state)
        def unavailable(*args):
            raise subprocess.CalledProcessError(1, args)
        with self.assertRaisesRegex(ValueError, "shallow or unknown history"):
            guard.require_complete_history(unavailable)

    def test_snapshots(self):
        with tempfile.TemporaryDirectory() as tmp:
            env = {k: v for k, v in os.environ.items() if not k.startswith("GIT_")}
            def run(*args):
                return subprocess.run(args, cwd=tmp, env=env, capture_output=True)
            def git(*args):
                run("git", *args).check_returncode()
            def check(mode, blocked):
                result = run(sys.executable, "tools/privacy_check.py", mode)
                self.assertEqual(result.returncode, int(blocked), result.stderr)
                if blocked:
                    self.assertIn(b"credential", result.stderr)
                self.assertNotIn(secret.encode(), result.stderr + result.stdout)
            git("init", "-q")
            git("config", "user.name", "Fixture")
            git("config", "user.email", "fixture@example.invalid")
            git("config", "commit.gpgsign", "false")
            git("config", "core.hooksPath", "unused")
            Path(tmp, "tools").mkdir()
            shutil.copy(guard.__file__, Path(tmp, "tools"))
            path = Path(tmp, "sample.txt")
            secret = "ghp_" + "x"*36
            path.write_text(secret)
            git("add", "sample.txt")
            path.write_text("clean")
            check("index", True)
            check("worktree", False)
            git("commit", "-qm", "fake fixture")
            git("add", "sample.txt")
            check("index", False)
            git("commit", "-qm", "clean fixture")
            check("history", True)
            path.write_text(secret)
            check("worktree", True)


if __name__ == "__main__":
    unittest.main()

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


    def test_wrapper_scope(self):
        for name, lines in guard._PUBLIC_LINES.items():
            for line in lines:
                with self.subTest(name=name, line=line):
                    self.assertFalse(guard.text_issues(name, line))
                    self.assertIn("server", guard.text_issues("other/" + name, line))
                    self.assertIn("server", guard.text_issues(name, line + " # extra"))
                    self.assertIn("credential", guard.text_issues(name, line + " password=" + "x"*12))
        properties = (guard.ROOT / guard.WRAPPER_PROPERTIES).read_bytes()
        self.assertTrue(guard.wrapper_properties_ok(properties))
        self.assertFalse(guard.wrapper_properties_ok(properties + b"distributionUrl=another\n"))
        self.assertFalse(guard.wrapper_properties_ok(properties.replace(b"acd53", b"00000", 1)))
        self.assertFalse(guard.wrapper_properties_ok(properties.replace(b"distributionUrl=", b"distribution\\u0055rl=", 1)))

    def test_wrapper_snapshot_guards(self):
        approved = (guard.ROOT / guard.WRAPPER_JAR).read_bytes()
        self.assertEqual(guard.hashlib.sha256(approved).hexdigest(), guard.WRAPPER_SHA)
        properties = (guard.ROOT / guard.WRAPPER_PROPERTIES).read_bytes()
        changed = approved[:-1] + bytes([approved[-1] ^ 1])
        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp)
            env = {k: v for k, v in os.environ.items() if not k.startswith("GIT_")}
            def run(*args):
                return subprocess.run(args, cwd=repo, env=env, capture_output=True)
            def git(*args):
                result = run("git", *args)
                result.check_returncode()
                return result.stdout.decode().strip()
            def check(mode, blocked, message=b"restricted wrapper"):
                result = run(sys.executable, "-B", "tools/privacy_check.py", mode)
                self.assertEqual(result.returncode, int(blocked), result.stderr.decode(errors="replace"))
                if blocked:
                    self.assertIn(message, result.stderr)
            git("init", "-q")
            git("config", "user.name", "Fixture")
            git("config", "user.email", "fixture@example.invalid")
            git("config", "commit.gpgsign", "false")
            git("config", "core.hooksPath", "unused")
            (repo / "tools").mkdir()
            shutil.copy(guard.__file__, repo / "tools/privacy_check.py")
            jar = repo / guard.WRAPPER_JAR
            jar.parent.mkdir(parents=True)
            prop = repo / guard.WRAPPER_PROPERTIES
            prop.write_bytes(properties)
            jar.write_bytes(approved)
            # Check all types with the real guard. Worktree/Index must not trust
            # each other's bytes; a bad ancestor is still rejected after repair.
            git("add", guard.WRAPPER_JAR, guard.WRAPPER_PROPERTIES)
            git("commit", "-qm", "normal wrapper")
            for mode in ("worktree", "index", "history"):
                check(mode, False)
            jar.write_bytes(changed)
            check("worktree", True)
            check("index", False)
            git("add", guard.WRAPPER_JAR)
            jar.write_bytes(approved)
            check("worktree", False)
            check("index", True)
            git("commit", "-qm", "synthetic tampered snapshot")
            git("add", guard.WRAPPER_JAR)
            git("commit", "-qm", "synthetic replacement")
            check("history", True)
            check("index", False)
            # Identical certified content does not follow its way to other paths.
            other = repo / "other.jar"
            other.write_bytes(approved)
            git("add", "other.jar")
            check("worktree", True, b"restricted filename")
            check("index", True, b"restricted filename")
            git("rm", "-qf", "other.jar")
            # A handcrafted Git link using the exact good blob is not a regular
            # file. Include the mode in history deduplication.
            oid = git("hash-object", guard.WRAPPER_JAR)
            git("update-index", "--cacheinfo", "120000", oid, guard.WRAPPER_JAR)
            check("index", True)
            git("commit", "-qm", "synthetic mode change")
            git("update-index", "--cacheinfo", "100644", oid, guard.WRAPPER_JAR)
            git("commit", "-qm", "synthetic regular mode")
            check("history", True)
            # Wrapper properties cannot inject extra/overriding download URLs.
            prop.write_bytes(properties + b"distributionUrl=extra\n")
            check("worktree", True, b"restricted wrapper configuration")
            git("add", guard.WRAPPER_PROPERTIES)
            prop.write_bytes(properties)
            check("index", True, b"restricted wrapper configuration")
            git("add", guard.WRAPPER_PROPERTIES)

    def test_wrapper_public_address_snapshots(self):
        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp)
            env = {k: v for k, v in os.environ.items() if not k.startswith("GIT_")}
            def run(*args):
                return subprocess.run(args, cwd=repo, env=env, capture_output=True)
            def git(*args):
                run("git", *args).check_returncode()
            def check(mode, blocked, reason=b"server"):
                result = run(sys.executable, "-B", "tools/privacy_check.py", mode)
                self.assertEqual(result.returncode, int(blocked), result.stderr)
                if blocked:
                    self.assertIn(reason, result.stderr)
            git("init", "-q")
            git("config", "user.name", "Fixture")
            git("config", "user.email", "fixture@example.invalid")
            git("config", "commit.gpgsign", "false")
            git("config", "core.hooksPath", "unused")
            (repo / "tools").mkdir()
            shutil.copy(guard.__file__, repo / "tools/privacy_check.py")
            line = next(iter(guard._PUBLIC_LINES["build.gradle"]))
            f = repo / "build.gradle"
            f.write_text(line, encoding="utf8")
            git("add", "build.gradle")
            git("commit", "-qm", "normal approved line")
            for mode in ("worktree", "index", "history"):
                check(mode, False)
            f.write_text(line + "\n" + "https://" + "private.invalid/path", encoding="utf8")
            check("worktree", True)
            git("add", "build.gradle")
            f.write_text(line, encoding="utf8")
            check("worktree", False)
            check("index", True)
            git("commit", "-qm", "synthetic forbidden URL")
            git("add", "build.gradle")
            git("commit", "-qm", "synthetic correction")
            check("history", True)
            check("index", False)
            f.write_text(line + " password=" + "x"*12, encoding="utf8")
            check("worktree", True, b"credential")


if __name__ == "__main__":
    unittest.main()

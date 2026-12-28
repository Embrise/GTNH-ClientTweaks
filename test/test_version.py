"""Regression cases for the shared current-version grammar and release gates."""
import os
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import release
from tools.version import full_display_version, internal_version, parse_version, release_tag
from tools import preview


class VersionTests(unittest.TestCase):
    def test_valid_current_syntax_and_order(self):
        ordered = []
        for row in Path(__file__).with_name("version-cases.tsv").read_text("utf8").splitlines():
            if not row or row.startswith("#"):
                continue
            kind, channel, value = row.split("\t")
            with self.subTest(value=value):
                parsed = parse_version(value)
                if kind == "invalid":
                    self.assertIsNone(parsed)
                    self.assertIsNone(parse_version(value, allow_dev=False))
                    continue
                track, base, actual, order = parsed
                self.assertEqual(track, value.split("-")[0])
                self.assertEqual(base, value.partition("+")[0].split("-")[1])
                self.assertEqual(actual, channel)
                self.assertEqual(parse_version(value, allow_dev=False), None if channel == "dev" else parsed)
                if channel != "dev":
                    self.assertEqual(release.preparation_version(value),
                                     (track, None if channel == "stable" else channel, order))
                if kind == "order":
                    ordered.append(order)
        self.assertTrue(all(first < second for first, second in zip(ordered, ordered[1:])))
        self.assertEqual(parse_version("2.9.3-01.02.003"),
                         ("2.9.3", "01.02.003", "stable", (1, 2, 3, 4, 0, 0)))
        self.assertIsNone(parse_version("2.9-0.4.2-pre2"))
        self.assertLess(parse_version("2.9-0.4.2-preview10")[3], parse_version("2.9-0.4.2-beta1")[3])
        self.assertGreater(parse_version("2.9-0.4.3-preview1")[3], parse_version("2.9-0.4.2")[3])
        self.assertNotEqual(parse_version("2.9-0.4.1")[0], parse_version("2.10-0.4.1")[0])
        self.assertEqual(parse_version("2.9-00.04.002-preview2")[3], parse_version("2.9-0.4.2-preview2")[3])


    def test_full_display_in_generated_page(self):
        root = Path(__file__).resolve().parents[1]
        with tempfile.TemporaryDirectory() as folder:
            work = Path(folder)
            (work / "layouts.csv").write_text("320x240/2/0,1024,1,2\n320x240/2/10,1024,1,2\n", encoding="utf8")
            (work / "metrics.csv").write_text("320x240/2,1,2\n", encoding="utf8")
            output = work / "output"
            output.mkdir()
            for raw, display in (
                ("2.9-0.4.1-rc1", "2.9-v0.4.1-rc1"),
                ("2.9-0.4.1-beta2+stage1+dev2.abcdef0", "2.9-v0.4.1-beta2+stage1+dev2.abcdef0"),
            ):
                with self.subTest(raw=raw):
                    self.assertEqual(full_display_version(raw), display)
                    jar = output / ("GTNH-ClientTweaks-" + raw + ".jar")
                    preview.generate(root, work, jar, output / "pages", raw)
                    html = (output / "pages/index.html").read_text("utf8")
                    self.assertEqual(html.count(display), 3)
                    self.assertNotIn(raw, html)
                    self.assertEqual((output / (jar.stem + "-preview.html")).read_text("utf8"), html)
            self.assertEqual(full_display_version("unknown"), "unknown")

    def test_invalid_syntax_and_nondev_release_gate(self):
        invalid = ("", "0.0.1", "2-0.4.1", "2.9-0.4", "2.9-192.0.2.1", "2.9-0.4.1-beta",
                   "2.9-0.4.1-beta0", "2.9-0.4.1-rc01", "2.9-0.4.1-dev0",
                   "2.9-0.4.1-dev1-beta2", "2.9-0.4.1-pre0", "2.9-0.4.1-pre01",
                   "2.9-0.4.1-pre2147483648", "2.9-0.4.1-pre2-dev2147483648",
                   "2.9-0.4.1-RC1", "2.9-0.4.1 ", "v2.9-0.4.1")
        for value in invalid:
            with self.subTest(value=value):
                self.assertIsNone(parse_version(value))
        for value in (*invalid, "2.9-0.4.1+stage1", "2.9-0.4.1+dev3.abcdef0", "2.9-0.4.1-beta2-dev1", "2.9-0.4.1-rc2-dev1", "2.9-0.4.1-pre1-dev1"):
            with self.subTest(value=value), patch.object(release, "local_git") as local_git, \
                    patch.object(release, "git") as git, patch.object(release, "version_of_source") as source:
                with self.assertRaisesRegex(ValueError, "Expected a non-dev stable/Preview/Beta/RC release version"):
                    release.prepare(value)
                with self.assertRaisesRegex(ValueError, "Expected exact non-dev mcmod.info version"):
                    release.publish(value)
                local_git.assert_not_called()
                git.assert_not_called()
                source.assert_not_called()
        with patch.object(release, "version_of_source", return_value="2.9-0.4.1") as source, \
                patch.object(release, "git") as git:
            with self.assertRaisesRegex(ValueError, "Expected exact non-dev mcmod.info version"):
                release.publish("2.9-0.4.1-rc1")
            source.assert_called_once()
            git.assert_not_called()

    def test_git_baselines_tasks_and_stage_reset(self):
        env = {k: v for k, v in os.environ.items() if not k.upper().startswith("GIT_")}
        env.update(GIT_CONFIG_GLOBAL=os.devnull, GIT_CONFIG_NOSYSTEM="1")
        with tempfile.TemporaryDirectory() as tmp, patch.dict(os.environ, env, clear=True):
            root = Path(tmp)

            def git(*args):
                return subprocess.check_output(["git", *args], cwd=root, text=True).strip()

            def commit():
                git("-c", "user.name=Fixture", "-c", "user.email=fixture@example.invalid",
                    "commit", "--no-gpg-sign", "--allow-empty", "-qm", "test")
                return git("rev-parse", "--short=7", "HEAD")

            base = "2.9-0.4.1-beta2"
            source = "2.9-0.4.1"  # A pending release must not preselect the base.
            git("init", "-q", "-b", "dev/2.9")
            first = commit()
            with self.assertRaisesRegex(ValueError, "No reachable"):
                internal_version(source, root)
            git("tag", "v" + base)
            self.assertEqual(internal_version(source, root), base + "+dev0." + first)
            second = commit()
            for unrelated in ("archive/old", "v2.10-1.0.0", "v2.9-0.4.1-dev5", "stage/2.9-0.4.0/1", "2.10-v1.0.0", "2.9/v0.4.1/stable"):
                git("tag", unrelated)
            self.assertEqual(internal_version(source, root), base + "+dev1." + second)
            git("switch", "-qc", "dev/2.9-ui2")
            self.assertEqual(internal_version(source, root), base + "+dev.ui2.1." + second)
            git("switch", "-q", "dev/2.9")
            git("tag", release_tag(base) + "+stage1")
            self.assertEqual(internal_version(source, root), base + "+stage1")
            git("switch", "-q", "dev/2.9-ui2")
            self.assertEqual(internal_version(source, root), base + "+stage1+dev.ui2.0." + second)
            git("switch", "-q", "dev/2.9")
            draft = root / "draft"
            draft.write_bytes(b"unfinished")
            self.assertEqual(internal_version(source, root), base + "+stage1+dev0." + second + ".dirty")
            draft.unlink()
            third = commit()
            self.assertEqual(internal_version(source, root), base + "+stage1+dev1." + third)
            git("switch", "-qc", "dev/2.9-config-editor")
            self.assertEqual(internal_version(source, root), base + "+stage1+dev.config-editor.1." + third)
            git("checkout", "-q", "--detach")
            git("tag", release_tag(base) + "+stage2")
            self.assertEqual(internal_version(source, root), base + "+stage2")
            last = commit()
            git("tag", release_tag(source))
            self.assertEqual(internal_version(source, root), source + "+dev0." + last)
            git("checkout", "-q", first)
            self.assertEqual(internal_version(source, root), base + "+dev0." + first)

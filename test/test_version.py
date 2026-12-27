"""Regression cases for the shared current-version grammar and release gates."""
import unittest
from pathlib import Path
from unittest.mock import patch

import release
from tools.version import parse_version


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
                self.assertEqual(base, value.split("-")[1])
                self.assertEqual(actual, channel)
                self.assertEqual(parse_version(value, allow_dev=False), None if channel == "dev" else parsed)
                if channel != "dev":
                    self.assertEqual(release.preparation_version(value),
                                     (track, None if channel == "stable" else channel, order))
                if kind == "order":
                    ordered.append(order)
        self.assertTrue(all(first < second for first, second in zip(ordered, ordered[1:])))
        self.assertEqual(parse_version("2.9.3-01.02.003"),
                         ("2.9.3", "01.02.003", "stable", (1, 2, 3, 4, 0, 1, 0)))
        self.assertEqual(parse_version("2.9-0.4.2-preview2")[3], parse_version("2.9-0.4.2-pre2")[3])
        self.assertLess(parse_version("2.9-0.4.2-preview10")[3], parse_version("2.9-0.4.2-beta1")[3])
        self.assertGreater(parse_version("2.9-0.4.3-preview1")[3], parse_version("2.9-0.4.2")[3])
        self.assertNotEqual(parse_version("2.9-0.4.1")[0], parse_version("2.10-0.4.1")[0])
        self.assertEqual(parse_version("2.9-00.04.002-pre2")[3], parse_version("2.9-0.4.2-pre2")[3])


    def test_invalid_syntax_and_nondev_release_gate(self):
        invalid = ("", "0.0.1", "2-0.4.1", "2.9-0.4", "2.9-192.0.2.1", "2.9-0.4.1-beta",
                   "2.9-0.4.1-beta0", "2.9-0.4.1-rc01", "2.9-0.4.1-dev0",
                   "2.9-0.4.1-dev1-beta2", "2.9-0.4.1-pre0", "2.9-0.4.1-pre01",
                   "2.9-0.4.1-pre2147483648", "2.9-0.4.1-pre2-dev2147483648",
                   "2.9-0.4.1-RC1", "2.9-0.4.1 ", "v2.9-0.4.1")
        for value in invalid:
            with self.subTest(value=value):
                self.assertIsNone(parse_version(value))
        for value in (*invalid, "2.9-0.4.1-dev1", "2.9-0.4.1-beta2-dev1", "2.9-0.4.1-rc2-dev1", "2.9-0.4.1-pre1-dev1"):
            with self.subTest(value=value), patch.object(release, "local_git") as local_git, \
                    patch.object(release, "git") as git, patch.object(release, "version_of_source") as source:
                with self.assertRaisesRegex(ValueError, "Expected a non-dev stable/Pre/Beta/RC release version"):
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

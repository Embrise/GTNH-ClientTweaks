"""Regression cases for the shared current-version grammar and release gates."""
import unittest
from unittest.mock import patch

import release
from tools.version import parse_version


class VersionTests(unittest.TestCase):
    def test_valid_current_syntax_and_order(self):
        for value, channel, order in (
            ("2.9-0.4.1", "stable", (0, 4, 1, 3, 0)),
            ("2.9-0.4.1-beta2", "beta", (0, 4, 1, 1, 2)),
            ("2.9-0.4.1-beta10", "beta", (0, 4, 1, 1, 10)),
            ("2.9-0.4.1-rc1", "rc", (0, 4, 1, 2, 1)),
            ("2.9-0.4.1-dev1", "dev", (0, 4, 1, 3, 0)),
            ("2.9-0.4.1-beta2-dev10", "dev", (0, 4, 1, 1, 2)),
            ("2.9-0.4.1-rc1-dev2", "dev", (0, 4, 1, 2, 1)),
        ):
            with self.subTest(value=value):
                parsed = ("2.9", "0.4.1", channel, order)
                self.assertEqual(parse_version(value), parsed)
                self.assertEqual(parse_version(value, allow_dev=False), None if channel == "dev" else parsed)
                if channel != "dev":
                    self.assertEqual(release.preparation_version(value),
                                     ("2.9", None if channel == "stable" else channel, order))
        self.assertEqual(parse_version("2.9.3-01.02.003"), ("2.9.3", "01.02.003", "stable", (1, 2, 3, 3, 0)))
        sequence = ("2.9-0.4.1-beta2", "2.9-0.4.1-beta10", "2.9-0.4.1-beta99",
                    "2.9-0.4.1-rc1", "2.9-0.4.1-rc10", "2.9-0.4.1", "2.9-0.4.2-beta1")
        keys = [parse_version(value)[3] for value in sequence]
        self.assertTrue(all(first < second for first, second in zip(keys, keys[1:])))
        # An order key is only meaningful within a compatibility track.
        self.assertNotEqual(parse_version("2.9-0.4.1")[0], parse_version("2.10-0.4.1")[0])

    def test_invalid_syntax_and_nondev_release_gate(self):
        invalid = ("", "0.0.1", "2-0.4.1", "2.9-0.4", "2.9-192.0.2.1", "2.9-0.4.1-beta",
                   "2.9-0.4.1-beta0", "2.9-0.4.1-rc01", "2.9-0.4.1-dev0",
                   "2.9-0.4.1-dev1-beta2", "2.9-0.4.1-pre1", "2.9-0.4.1-pre1-dev1",
                   "2.9-0.4.1-RC1", "2.9-0.4.1 ", "v2.9-0.4.1")
        for value in invalid:
            with self.subTest(value=value):
                self.assertIsNone(parse_version(value))
        for value in (*invalid, "2.9-0.4.1-dev1", "2.9-0.4.1-beta2-dev1", "2.9-0.4.1-rc2-dev1"):
            with self.subTest(value=value), patch.object(release, "local_git") as local_git, \
                    patch.object(release, "git") as git, patch.object(release, "version_of_source") as source:
                with self.assertRaisesRegex(ValueError, "Expected a non-dev stable/Beta/RC release version"):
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

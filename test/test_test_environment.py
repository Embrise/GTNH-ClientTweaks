import tempfile
import unittest
from pathlib import Path

from tools import test_environment


class TestEnvironmentTests(unittest.TestCase):
    def test_only_own_temporary_directory_is_cleaned_on_failure(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp).resolve()
            other = root / "build" / "sandbox" / "previous"
            other.mkdir(parents=True)
            sentinel = other / "keep"
            sentinel.write_text("keep")
            with self.assertRaisesRegex(RuntimeError, "failure"):
                with test_environment.sandbox(root, "verify") as owned:
                    self.assertEqual(owned.parent, other.parent)
                    (owned / "result").write_text("temporary")
                    raise RuntimeError("failure")
            self.assertFalse(owned.exists())
            self.assertEqual(sentinel.read_text(), "keep")

    def test_child_env_strips_test_configuration_without_mutating_parent(self):
        original = {"GTNH_INSTANCES": "other", "GTNH_ASM": "other-asm",
                    "GTNH_SERVER": "other-server", "JAVA_TOOL_OPTIONS": "-Duser.home=bad",
                    "APPDATA": "real", "PRISMLAUNCHER_DATA_DIR": "real-prism",
                    "MULTIMC_DATA_DIR": "real-mmc", "XDG_DATA_HOME": "real-xdg",
                    "PATH": "path"}
        env = test_environment.isolated_env(Path("temporary"), original)
        self.assertEqual(env, {"PATH": "path", "TEMP": "temporary",
                               "TMP": "temporary", "TMPDIR": "temporary"})
        self.assertEqual(original["GTNH_INSTANCES"], "other")

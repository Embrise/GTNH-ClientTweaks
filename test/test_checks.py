"""The old backup format can outlive both historical directories."""
from contextlib import redirect_stderr
import io
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

from tools import checks


class ReviewTests(unittest.TestCase):
    def test_backup_format_review_without_old_roots(self):
        with tempfile.TemporaryDirectory() as tmp, patch.object(checks, "check_lang_files"):
            root = Path(tmp)
            src = root / "src/gtnhclienttweaks"
            for name in ("config/ConfigStore.java", "migration/ClientTweaksPaths.java"):
                path = src / name
                path.parent.mkdir(parents=True, exist_ok=True)
                path.touch()
            backup = src / "migration/transfer/BackupTransaction.java"
            backup.parent.mkdir()
            method = "public static boolean isLegacy(Path backup) { return true; }\n"
            backup.write_text(method, encoding="utf-8")
            with self.assertRaisesRegex(SystemExit, "isLegacy needs .*STORAGE_REVIEW"):
                checks.check_sources(root, "0.4.0", "dev")
            backup.write_text("// STORAGE_REVIEW 0.5.0\n" + method, encoding="utf-8")
            checks.check_sources(root, "0.4.0", "stable")
            for channel in ("dev", "beta", "rc"):
                with redirect_stderr(io.StringIO()) as log:
                    checks.check_sources(root, "0.5.0", channel)
                self.assertIn("isLegacy", log.getvalue())
                self.assertIn("docs/development.md 3.2", log.getvalue())
            with self.assertRaisesRegex(SystemExit, "isLegacy"):
                checks.check_sources(root, "0.5.0", "stable")

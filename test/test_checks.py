"""The old backup format can outlive both historical directories."""
from contextlib import redirect_stderr
import io
import os
from pathlib import Path
import subprocess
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

class JavaTestPathTests(unittest.TestCase):
    def test_test_source_root_matches_package(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            test = root / "test"
            package = test / "example" / "nested"
            package.mkdir(parents=True)
            (test / "Default.java").write_text("// package bogus;\nclass Default {}\n", encoding="utf8")
            source = package / "Packaged.java"
            source.write_text("package example.nested;\nclass Packaged {}\n", encoding="utf8")
            checks.check_test_packages(root)
            source.rename(test / source.name)
            with self.assertRaisesRegex(SystemExit, "package path mismatch"):
                checks.check_test_packages(root)


class DocLinkTests(unittest.TestCase):
    def test_local_links_from_tracked_markdown_only(self):
        with tempfile.TemporaryDirectory() as tmp, \
                patch.dict(os.environ, {"GIT_CONFIG_NOSYSTEM": "1", "GIT_CONFIG_GLOBAL": os.devnull,
                                        "GIT_CONFIG_COUNT": "0", "GIT_CONFIG_PARAMETERS": ""}):
            root = Path(tmp)
            docs = root / "docs"
            docs.mkdir()
            def write(name, text):
                (root / name).write_text(text, encoding="utf-8")
            subprocess.run(["git", "init", "-q"], cwd=root, check=True)
            write("docs/中文 guide.md", "# 中文 标题！\n## 说明\n## 说明\n")
            write("docs/image.png", "fixture")
            write("README.md", "# Start\n")
            subprocess.run(["git", "add", "README.md", "docs"], cwd=root, check=True)
            write("scratch.md", "[ignore](missing.md)")
            good = (
                "# Start\n"
                "[本页](#start) [路径](docs/) ![图](docs/image.png)\n"
                "[中文](docs/中文%20guide.md#中文-标题) [重复](docs/中文%20guide.md#说明-1)\n"
                "[外部](https://github.com/Embrise/GTNH-ClientTweaks#不存在)\n"
                "[远端](//example.com/path)\n"
                "`[代码](missing.md)`\n"
                "```markdown\n[示例](missing.md)\n```\n"
                "~~~\n# not a heading\n[示例](missing.md)\n~~~\n"
            )
            write("README.md", good)
            write("docs/中文 guide.md", "# 中文 标题！\n## 说明\n## 说明\n[返回](../README.md#start)\n")
            checks.check_docs(root)
            for invalid, diagnosis in (
                ("[missing](docs/no.md)", "path"),
                ("[outside](../README.md)", "path"),
                ("[not tracked](scratch.md)", "path"),
                ("[bad anchor](docs/中文%20guide.md#不存在)", "heading anchor"),
                ("[fenced heading](#not-a-heading)", "heading anchor"),
            ):
                with self.subTest(invalid=invalid):
                    write("README.md", good + invalid)
                    with self.assertRaisesRegex(SystemExit, f"Invalid local Markdown {diagnosis}"):
                        checks.check_docs(root)
            write("README.md", good)
            (docs / "image.png").unlink()
            with self.assertRaisesRegex(SystemExit, "Invalid local Markdown path"):
                checks.check_docs(root)

    def test_source_export_has_no_tracked_path_audit(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "README.md").write_text("[example](missing.md)", encoding="utf-8")
            checks.check_docs(root)

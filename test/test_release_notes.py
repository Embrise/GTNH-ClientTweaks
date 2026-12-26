import unittest

from pathlib import Path
import tempfile
from tools.release_notes import release_history, release_notes


class ReleaseNotesTest(unittest.TestCase):
    def test_history(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            (root / "CHANGELOG.md").write_text("".join(
                f"## {v} — 日期\n### 修复\n- {v}\n" for v in
                ("2.9-0.3.1", "2.9-0.3.0", "2.9-0.2.1", "2.10-0.2.0", "0.1.0")), encoding="utf8")
            (root / "releases").mkdir()
            for name in ("0.3.0-beta1", "0.3.1-beta2", "0.3.1-beta10", "0.3.1-rc1", "0.3.1-beta3-dev1"):
                (root / "releases" / ("2.9-" + name + ".md")).write_text(name)
            stable = release_history(root, "2.9-0.3.1")
            self.assertEqual(set(stable), {"2.9-0.3.0", "2.9-0.2.1"})
            self.assertEqual(stable["2.9-0.3.0"], "- 【修复】2.9-0.3.0")
            self.assertEqual(release_history(root, "2.9-0.3.1-beta10"),
                             {"2.9-0.3.1-beta2": "0.3.1-beta2"})
            self.assertEqual(set(release_history(root, "2.9-0.3.1-rc1")),
                             {"2.9-0.3.1-beta2", "2.9-0.3.1-beta10"})

    def test_stable_window_includes_current_summary(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            (root / "CHANGELOG.md").write_text("".join(
                f"## 2.9-0.3.{n} — 日期\n### 修复\n- {n}\n" for n in (12, 8, 10, 7, 9, 11, 6)),
                encoding="utf8")
            for current in (11, 12):
                self.assertEqual(list(release_history(root, f"2.9-0.3.{current}")),
                                 [f"2.9-0.3.{current - i}" for i in range(1, 5)])

    def test_beta_history_has_no_stable_window_limit(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            (root / "releases").mkdir()
            for n in range(1, 13):
                (root / "releases" / f"2.9-0.3.2-beta{n}.md").write_text(str(n))
            self.assertEqual(release_history(root, "2.9-0.3.2-beta1"), {})
            self.assertEqual(list(release_history(root, "2.9-0.3.2-beta11")),
                             [f"2.9-0.3.2-beta{n}" for n in range(10, 0, -1)])

    def test_stable_keeps_all_changes_from_latest_release(self):
        items = "\n".join(f"- 条目 {i}" for i in range(7))
        expected_items = "\n".join(f"- 【新增】条目 {i}" for i in range(7))
        entry = f"### 新增\n{items}\n### 优化\n- 更快\n### 修复\n- 崩溃问题\n### 安装说明\n退出游戏\n"
        summary, body = release_notes(f"## 2.9-1.0.0 — 日期\n{entry}\n## 旧版\n### 新增\n旧内容", "2.9-1.0.0")
        self.assertEqual(summary, expected_items + "\n- 【优化】更快\n- 【修复】崩溃问题")
        self.assertEqual(body, entry)

    def test_category_prefix_and_bold_stripping(self):
        entry = (
            "本版重点提供 **Beta 体验**。\n\n"
            "### 新增\n- 支持 **Beta** 切换\n- 【重要】已有前缀不重复\n"
            "### 修复\n* 兼容 `+` 路径\n"
        )
        summary, body = release_notes(f"## 2.9-1.0.0 — 日期\n{entry}", "2.9-1.0.0")
        self.assertEqual(
            summary,
            "- 【新增】支持 Beta 切换\n- 【重要】已有前缀不重复\n- 【修复】兼容 + 路径",
        )
        self.assertIn("**Beta 体验**", body)
        self.assertIn("**Beta**", body)

    def test_preview_keeps_extra_details_on_github(self):
        entry = "公开测试版\n\n## 更新内容\n- 下载前**确认**\n- 打开[发布页](./release)\n\n## 补充说明\n可取消\n"
        summary, body = release_notes(entry)
        self.assertEqual(summary, "- 下载前确认\n- 打开发布页")
        self.assertEqual(body, entry)

    def test_plain_preview(self):
        self.assertEqual(release_notes("第一条\n第二条\n"), ("第一条\n第二条", "第一条\n第二条\n"))

    def test_classified_preview_omits_empty_category_without_changing_previous_summary(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            (root / "releases").mkdir()
            legacy = "### 更新内容\n- 旧版说明\n"
            (root / "releases/2.9-0.4.1-beta1.md").write_text(legacy, encoding="utf8")
            draft = "### 新增\n- 查看详情\n### 修复\n- 保留原文件\n### 补充说明\n- 升级注意事项\n"
            summary, body = release_notes(draft)
            self.assertEqual(summary, "- 【新增】查看详情\n- 【修复】保留原文件")
            self.assertEqual(body, draft)
            self.assertNotIn("【优化】", summary)
            (root / "releases/2.9-0.4.1-beta2.md").write_text(draft, encoding="utf8")
            self.assertEqual(release_history(root, "2.9-0.4.1-beta2"),
                             {"2.9-0.4.1-beta1": "- 旧版说明"})

    def test_reject_missing_or_wrong_notes(self):
        for text, version in [("", None), ("## 更新内容\n## 安装说明\n说明", None),
                              ("## 旧版 — 日期\n### 新增\n内容", "2.9-1.0.0")]:
            with self.assertRaises(ValueError):
                release_notes(text, version)

import unittest

from release_notes import release_notes


class ReleaseNotesTest(unittest.TestCase):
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

    def test_reject_missing_or_wrong_notes(self):
        for text, version in [("", None), ("## 更新内容\n## 安装说明\n说明", None),
                              ("## 旧版 — 日期\n### 新增\n内容", "2.9-1.0.0")]:
            with self.assertRaises(ValueError):
                release_notes(text, version)

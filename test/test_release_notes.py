import unittest

from tools.release_notes import announcement_path, published_notes, release_notes


class ReleaseNotesTest(unittest.TestCase):
    def test_announcement_paths(self):
        for version, path in (
            ("2.9-0.4.1", "releases/2.9/v0.4.1/stable.md"),
            ("2.9-0.4.1-beta2", "releases/2.9/v0.4.1/beta2.md"),
            ("2.9-0.4.1-rc1", "releases/2.9/v0.4.1/rc1.md"),
            ("2.10-0.5.0-preview10", "releases/2.10/v0.5.0/preview10.md"),
        ):
            self.assertEqual(announcement_path(version), path)
        with self.assertRaises(ValueError):
            announcement_path("2.9-0.4.1-beta2+stage1+dev3.1234567")

    def test_historical_date_is_source_only(self):
        entry = "### Update\n- previous feature\n"
        self.assertEqual(release_notes("<!-- release-date: 2026-12-25 -->\n\n" + entry),
                         release_notes(entry))
        with self.assertRaises(ValueError):
            release_notes("<!-- release-date: 2026-12-25 -->\n")

    def test_published_history_filters_and_windows(self):
        def node(version, summary, **extra):
            return dict(version=version, summary=summary, **extra)

        baseline = node("2.9-0.4.0", "latest stable",
                        history={"2.9-0.4.1-beta11": "not evidence"},
                        prerelease=node("2.9-0.4.1-beta10", "latest beta10"))
        manifests = [baseline,
                     node("2.9-0.4.0", "superseded stable",
                          prerelease=node("2.9-0.4.1-beta10", "superseded beta10")),
                     node("2.9-0.4.0", "stable", prerelease=node("2.9-0.4.1-beta2", "beta2")),
                     node("2.9-0.4.0", "stable", prerelease=node("2.9-0.4.1-beta1-dev1", "internal")),
                     node("2.9-0.4.0", "stable", prerelease=node("2.9-00.04.001-preview2", "preview2")),
                     node("2.9-0.3.3", "0.3.3", prerelease=node("2.9-0.4.0-beta1", "old cycle")),
                     node("2.10-0.3.2", "other track", prerelease=node("2.10-0.4.1-beta3", "other")),
                     node("2.9-0.4.0", "stable", prerelease=node("2.9-0.4.1-beta4", "wrong declared track", track="2.10")),
                     *[node(f"2.9-0.3.{n}", str(n)) for n in range(2, -1, -1)],
                     node("2.9-0.2.1", "beyond window")]
        self.assertEqual(list(published_notes("2.9-0.4.1-beta12", manifests).items()), [
            ("2.9-0.4.1-beta10", "latest beta10"), ("2.9-0.4.1-beta2", "beta2"),
            ("2.9-00.04.001-preview2", "preview2"),
            ("2.9-0.4.0", "latest stable"), ("2.9-0.3.3", "0.3.3"),
            ("2.9-0.3.2", "2"), ("2.9-0.3.1", "1"), ("2.9-0.3.0", "0")])
        self.assertEqual(list(published_notes("2.9-0.4.1", manifests)), [
            "2.9-0.4.0", "2.9-0.3.3", "2.9-0.3.2", "2.9-0.3.1"])
        later = node("2.9-0.4.0", "stable", prerelease=node("2.9-0.4.1-rc2", "rc2"))
        self.assertEqual(list(published_notes("2.9-0.4.1-rc3", [later, *manifests]))[:3], [
            "2.9-0.4.1-rc2", "2.9-0.4.1-beta10", "2.9-0.4.1-beta2"])
        with self.assertRaisesRegex(ValueError, "advance beyond previously published"):
            published_notes("2.9-0.4.1-beta12", [later, *manifests])
        with self.assertRaisesRegex(ValueError, "advance beyond previously published"):
            published_notes("2.9-0.4.1-preview10", manifests)


    def test_preview_history_and_stage_order(self):
        def snapshot(v):
            return dict(version="2.9-0.4.0", summary="stable", prerelease=dict(version=v, summary=v))
        prior = "2.9-0.4.1-preview2"
        self.assertEqual(list(published_notes("2.9-0.4.1-preview3", [snapshot(prior)])),
                         [prior, "2.9-0.4.0"])
        for target, existing in ((prior, prior), ("2.9-0.4.1-preview3", "2.9-0.4.1-beta2")):
            with self.assertRaisesRegex(ValueError, "advance beyond previously published"):
                published_notes(target, [snapshot(existing)])
        self.assertEqual(list(published_notes("2.9-0.4.2-preview1", [snapshot("2.9-0.4.1-beta2")])),
                         ["2.9-0.4.0"])

    def test_beta_history_has_no_stable_window_limit(self):
        snapshots=[dict(version="2.9-0.3.1",summary="stable",
                        prerelease=dict(version=f"2.9-0.3.2-beta{n}",summary=str(n)))
                   for n in range(10,0,-1)]
        self.assertEqual(list(published_notes("2.9-0.3.2-beta11",snapshots)),
                         [f"2.9-0.3.2-beta{n}" for n in range(10,0,-1)]+["2.9-0.3.1"])

    def test_complete_single_version_body(self):
        items = "\n".join(f"- 条目 {i}" for i in range(7))
        entry = f"### 新增\n{items}\n### 优化\n- 更快\n### 修复\n- 崩溃问题\n### 安装说明\n退出游戏\n"
        summary, body = release_notes(entry)
        self.assertEqual(summary, f"【新增】\n{items}\n【优化】\n- 更快\n【修复】\n- 崩溃问题\n【安装说明】\n退出游戏")
        self.assertEqual(body, entry)

    def test_free_topics_intro_labels_and_inline_text(self):
        entry = (
            "本版重点提供 **Beta 体验**。\n\n"
            "### 界面与合成站\n- 【新增】支持 **Beta** 切换\n- 【重要】已有前缀不重复\n"
            "### 数据迁移与备份\n* 兼容 `+` 路径\n  + 保留原件\n  1. 核对数据\n"
        )
        summary, body = release_notes(entry)
        self.assertEqual(summary, "本版重点提供 Beta 体验。\n\n【界面与合成站】\n- 【新增】支持 Beta 切换\n"
                         "- 【重要】已有前缀不重复\n【数据迁移与备份】\n- 兼容 + 路径\n  - 保留原件\n  1. 核对数据")
        self.assertEqual(body, entry)

    def test_preview_and_notice_keep_full_readable_text(self):
        entry = "公开测试版\n\n## 更新内容\n- 下载前**确认**\n- 打开[发布页](./release)\n\n## 补充说明\n可取消\n"
        summary, body = release_notes(entry)
        self.assertEqual(summary, "公开测试版\n\n【更新内容】\n- 下载前确认\n- 打开发布页\n\n【补充说明】\n可取消")
        self.assertEqual(body, entry)

    def test_plain_preview_and_crlf(self):
        self.assertEqual(release_notes("第一条\n第二条\n"), ("第一条\n第二条", "第一条\n第二条\n"))
        entry = "### UI layout ###\r\nParagraph\r\n\r\n- [Project](./info)\r\n> Important notice\r\n"
        self.assertEqual(release_notes(entry)[0], "【UI layout】\nParagraph\n\n- Project\nImportant notice")

    def test_published_legacy_text_not_reprojected(self):
        draft = "### 新增\n- 查看详情\n### 修复\n- 保留原文件\n### 补充说明\n- 升级注意事项\n"
        summary, body = release_notes(draft)
        self.assertEqual(summary, "【新增】\n- 查看详情\n【修复】\n- 保留原文件\n【补充说明】\n- 升级注意事项")
        self.assertEqual(body, draft)
        self.assertNotIn("【优化】", summary)
        # Real-format published strings come from Pages, not the current renderer.
        legacy = "- 【新增】旧版说明\n- 旧版更新"
        snapshot = dict(version="2.9-0.4.0", prerelease=dict(version="2.9-0.4.1-beta1", summary=legacy))
        self.assertEqual(published_notes("2.9-0.4.1-beta2", [snapshot]), {"2.9-0.4.1-beta1": legacy})

    def test_reject_missing_notes(self):
        for text in ("", "## 更新内容\n## 安装说明\n"):
            with self.assertRaises(ValueError):
                release_notes(text)
        self.assertEqual(release_notes("## 安装说明\n退出游戏")[0], "【安装说明】\n退出游戏")

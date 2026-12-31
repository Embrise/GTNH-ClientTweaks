# 开发与验收

## 本地开发与验收

按 [AGENTS.md](AGENTS.md) 选工作目录。用完整 Git 历史构建。Gradle 由 JDK 25 启动，同时备好 JDK 8 和 17。

### 环境和任务

在仓库根目录运行。Linux 和 macOS 用 `bash ./gradlew` 替换 `.\gradlew.bat`。依赖已缓存时可加 `--offline`。

| 目的 | 命令 |
| --- | --- |
| 检查 JDK、准备 IDE 源码 | `.\gradlew.bat javaToolchains setupDecompWorkspace` |
| 只测一个类 | `.\gradlew.bat test --tests '*ClientTest'` |
| Java 8 行为测试 | `.\gradlew.bat test` |
| Java 17 生产包与补丁测试 | `.\gradlew.bat productionJarTest` |
| 构建并检查项目及构建逻辑 | `.\gradlew.bat :buildSrc:test build` |

生产包在 `build/libs/`，跳过 `-dev`、`-sources` 和 `-predowngrade`。测试报告在 `build/reports/tests/` 和 `buildSrc/build/reports/tests/`。版本、清单与发布见[发行指南](releases/README.md)。

[Build and test](.github/workflows/build-and-test.yml) 在主线推送和 PR 上自动运行。只改 `docs/` 或根目录的 `README.md`、`CONTRIBUTING.md`、`AGENTS.md` 时，只用 `git diff --check` 检查差异。需要测试包时，在 GitHub Actions 手动运行该工作流并选择分支，成功后下载 `production`。测试报告仅在失败时上传。

实机验证用独立实例，先[检查重复安装](docs/user-guide.md#安装或手动升级)。主目录的 `test-client/` 供本地测试使用，Git 忽略整个目录。`git clean -fdx` 会删除它。

## 按任务找代码

[主代码](src/main/java/gtnhclienttweaks/)与[测试](src/test/java/gtnhclienttweaks/)按功能组织。改界面文案时同步[中英文资源](src/main/resources/assets/gtnhclienttweaks/lang/)。

| 功能 | 入口 | 验证重点 |
| --- | --- | --- |
| 设置与缩放 | `Plugin`、`ConfigStore`、[scale](src/main/java/gtnhclienttweaks/scale/) | `ClientTest`、`ScaleTest`。加载不写盘，编辑失败保留原件。重启核对开关，切换半档检查点击和裁剪。 |
| 合成站 | [station](src/main/java/gtnhclienttweaks/station/)、[界面模板](src/station/java/tconstruct/tools/gui/CraftingStationGui.java) | `StationTest`、`ProductionJarTest`。实机检查四种布局、滚动和 NEI 遮挡。 |
| 迁移界面 | [ui/migration](src/main/java/gtnhclienttweaks/ui/migration/)、`MigrationFlow` | `SelectionViewTest`、`RowLookupTest`。绘制和点击使用同一边界，返回后丢弃旧预览。 |
| 来源与比对 | `DataSource`、`MigrationPreview`、`PreviewFiles` | `DataSourceTest`、`DeferredModCheckTest`。校验整包，按需比对模组。清单变化时重新确认。 |
| 导入与恢复 | [transfer](src/main/java/gtnhclienttweaks/migration/transfer/)、`BackupTransaction`、`BackupRestore` | `MigrationPreviewTest`、`BackupTransactionTest`。先记录再写入，存档独立复制，保留未选内容与后续修改。核对[恢复点及撤销](docs/user-guide.md#恢复备份)。 |
| 更新与换包 | [update](src/main/java/gtnhclienttweaks/update/)、`UpdateManager.View`、`UpdateApplier` | `UpdateTest`、`NameSyncTest`。界面和后台共用更新条件，无法确认文件归属时[保留现场](docs/user-guide.md#更新失败与回退)。 |

主代码用 Java 17 编译，JVM Downgrader 生成 Java 8 基础类。合成站模板和独立换包助手单独用 Java 8 编译。补丁匹配生产类时用 SRG 名。模板只打包外部类为 `station.bin`，依赖重混淆的 Minecraft 字段访问放在主代码中。

## 数据从哪里来

- `ConfigStore` 负责解析和保存偏好。`Plugin` 记录启动时载入的补丁，设置页面显示下次启动的选择。
- `MigrationPreview` 负责一次扫描。`MigrationSelection` 管理勾选，`MigrationPlan` 固定本次选择、模组比对结果和确认状态。导入与导出都只消费已确认的选择。
- `TransferManifest` 负责 ZIP 清单。列表和导出完成页读取同一份摘要。导入按实际文件重新扫描，写入前校验整包。`BackupCatalog.Journal` 负责本地恢复点，普通文件和独立存档的恢复规则见[玩家指南](docs/user-guide.md#恢复备份)。
- `ReleaseFeed` 供构建和客户端共同检查更新清单。`PendingRecord` 在客户端和换包助手之间传递安装信息。[发行指南](releases/README.md#更新清单)说明如何生成候选。

## 文档维护

按读者要做的事写，先给操作或结论，再补必要的限制。玩家操作写进[使用指南](docs/user-guide.md)，开发细节留在本页，发布步骤写进[发行指南](releases/README.md)。同一件事只写一处，其他地方给链接。改完核对示例和界面用语。

## 查阅与恢复

用 `git log --first-parent --oneline 2.9` 查主线。旧提交中 `Archive:` 指向的标签可能已改名或清理，现存归档以 `git tag -l 'archive/*'` 为准。

用 `git log --oneline archive/2.9/2026-12/rebuild/main-834486d` 查 Rebuild 原主线，`git tag -l 'archive/*/rebuild/*'` 列出它的归档。

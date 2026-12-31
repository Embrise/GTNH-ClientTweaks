# 开发与验收

## 本地开发与验收

按 [AGENTS.md](AGENTS.md) 选工作目录。用 Git 2.41 或更高版本获取完整历史和标签。Gradle 由 JDK 25 启动，同时备好 JDK 8 和 17。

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

公开候选在独立实例中核对改动涉及的实际操作。

- **界面**　在中英文、窄宽屏、整数和 2.5× 缩放下检查设置、复核、滚动、取消与双确认。核对[快照双行显示](docs/user-guide.md#如何看版本号)中的哈希和 `Dirty`。合成站四种布局各测 54、72、81 格及滚动容器，检查按钮、裁剪与 NEI 遮挡。
- **迁移与恢复**　用脱敏副本测试目录和 ZIP 导入、存档及附属数据、中断恢复与撤销。在不同文件系统核对后续修改、文件归属和不支持硬链接时的行为。

改动合成站按钮或半档缩放时，可将同一版 GTNH 官方包中的 `bogosorter-*.jar` 和 `angelica-*.jar` 各一份放在单独目录，运行 `.\gradlew.bat --offline productionJarTest "-PpatchTargets=D:\Review\mods"`。测试按 [packs.json](src/main/resources/assets/gtnhclienttweaks/packs.json) 核对原包摘要，再检查整理按钮、滑块和标签的字节码。省略参数时只跳过这一项。

## 按任务找代码

[主代码](src/main/java/gtnhclienttweaks/)与[测试](src/test/java/gtnhclienttweaks/)按功能组织。改界面文案时同步[中英文资源](src/main/resources/assets/gtnhclienttweaks/lang/)。

| 功能 | 入口 | 验证重点 |
| --- | --- | --- |
| 设置与缩放 | `Plugin`、`ConfigStore`、[scale](src/main/java/gtnhclienttweaks/scale/) | `ClientTest`。未知格式只读，半档值和原版设置分别保存。重启核对开关，切换半档检查点击和裁剪。 |
| 合成站 | [station](src/main/java/gtnhclienttweaks/station/)、[界面模板](src/station/java/tconstruct/tools/gui/CraftingStationGui.java) | `ProductionJarTest`。实机检查四种布局、滚动和 NEI 遮挡。 |
| 迁移界面 | [ui/migration](src/main/java/gtnhclienttweaks/ui/migration/)、`MigrationFlow` | `SelectionViewTest`、`RowLookupTest`。绘制和点击使用同一边界，返回后丢弃旧预览。 |
| 来源与比对 | `DataSource`、`ArchiveManifest`、`MigrationPreview` | `DataSourceTest`、`DeferredModCheckTest`。校验整包，按需比对模组。清单变化时重新确认。 |
| 导入与恢复 | [transfer](src/main/java/gtnhclienttweaks/migration/transfer/)、`BackupManifest`、`BackupTransaction`、`BackupRestore` | `MigrationPreviewTest`、`BackupTransactionTest`。先记录再写入，存档独立复制，保留未选内容与后续修改。核对[恢复行为](docs/user-guide.md#恢复备份)。 |
| 更新与换包 | [update](src/main/java/gtnhclienttweaks/update/)、`UpdateFeed`、`UpdateManager.View`、`UpdateApplier` | `UpdateTest`、`NameSyncTest`。界面和后台共用更新条件，无法确认文件归属时[保留现场](docs/user-guide.md#更新失败与回退)。 |

主代码用 Java 17 编译，JVM Downgrader 生成 Java 8 基础类。合成站模板和独立换包助手单独用 Java 8 编译。补丁匹配生产类时用 SRG 名。模板只打包外部类为 `station.bin`，依赖重混淆的 Minecraft 字段访问放在主代码中。

## 存储格式

配置使用 [ConfigStore](src/main/java/gtnhclienttweaks/config/ConfigStore.java) 的 `configVersion=3`。缩放值为 `vanilla` 或具体半档。迁移时只移交选中的偏好。

[迁移包](src/main/java/gtnhclienttweaks/migration/source/ArchiveManifest.java)使用 `formatVersion=2`。清单逐文件记录路径、大小和 SHA-256。可选的模组比对信息不参与文件完整性判定。

[备份](src/main/java/gtnhclienttweaks/migration/transfer/BackupManifest.java)使用 `formatVersion=3`。每次变更记录相对路径、操作前和操作后的 SHA-256，`-` 表示文件不存在。目录名只用于定位。新增文件还须通过硬链接确认归属。单人存档单独记录复制进度，不参与删除。

每种数据只读写当前格式。格式字段决定能否解读，模组版本用于标识来源和比较版本。更新站的格式见[发行指南](releases/README.md#更新清单)。

## 文档维护

按读者要做的事写，先给操作或结论，再补必要的限制。玩家操作写进[使用指南](docs/user-guide.md)，开发细节留在本页，发布步骤写进[发行指南](releases/README.md)。同一件事只写一处，其他地方给链接。改完核对示例和界面用语。

## 查阅与恢复

用 `git log --first-parent --oneline 2.9` 查主线。旧提交中 `Archive:` 指向的标签可能已改名或清理，现存归档以 `git tag -l 'archive/*'` 为准。

用 `git log --oneline archive/2.9/2026-12/rebuild/main-834486d` 查 Rebuild 原主线，`git tag -l 'archive/*/rebuild/*'` 列出它的归档。

扩展整合包支持范围时，参考 `2.9-v0.4.2-beta1` 的 `tools/packs.py`，用官方原包核对默认值和模组摘要。合成站在线预览保留在 `gh-pages`，布局变化时可从同一标签查阅 `template/preview.html` 和 `tools/preview.py`。两者均独立于日常构建。

公开前用 `git ls-files -ci --exclude-standard` 查已跟踪的忽略文件，用 `git log -p origin/2.9..HEAD` 逐笔复查待发内容，另查截图和 `git tag -n99 -l '待发标签'` 的附注。按实际公开基线替换分支名。发现玩家数据、私有路径或凭据时先停止公开。

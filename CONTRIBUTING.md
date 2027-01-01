# 开发与验收

## 本地开发与验收

按 [AGENTS.md](AGENTS.md) 选工作目录。用 Git 2.41 或更高版本获取完整历史和标签。Gradle 由 JDK 25 启动，同时备好 JDK 8 和 17。推送前检查直接使用 PATH 中的 JDK 17 或更高版本。

### 环境和任务

在仓库根目录运行。首次克隆后[启用推送前检查](#推送前检查)。Linux 和 macOS 用 `bash ./gradlew` 替换 `.\gradlew.bat`。依赖已缓存时可加 `--offline`。本地按改动选相关测试，复用已有结果。主线 CI 负责完整检查，发快照前无需在本地再跑 `check`。

| 目的 | 命令 |
| --- | --- |
| 纯文档 | `git diff --check`（暂存后加 `--cached`） |
| 检查 JDK、准备 IDE 源码 | `.\gradlew.bat javaToolchains setupDecompWorkspace` |
| 只测一个类 | `.\gradlew.bat test --tests '*ClientTest'` |
| Java 8 行为测试 | `.\gradlew.bat test` |
| 生成实机验收包并用 Java 17 测试生产包和补丁 | `.\gradlew.bat productionJarTest` |
| 只测构建与发行逻辑 | `.\gradlew.bat :buildSrc:test` |
| 完整检查并生成生产包 | `.\gradlew.bat check` |

日常保留增量构建结果。需要实机验收时，`productionJarTest` 已生成 `build/libs/` 下的生产包。需要源码包时用 `build`，它已包含 `check`。测试报告在 `build/reports/tests/` 和 `buildSrc/build/reports/tests/`。版本、[快照发布](releases/README.md#snapshot)与更新清单见[发行指南](releases/README.md)。

[Build and test](.github/workflows/build-and-test.yml) 在主线用一次 `check prepareRelease` 完成构建和完整检查，保存受测 JAR。每次只生成一种发行包，按[发行说明的定稿状态](releases/README.md#常规发行与阶段标签)选择常规版或快照。公开发行标签直接取用这个包。

PR 只运行隐私检查和 `git diff --check`，新提交取消旧检查。主线变更仅限 `docs/`、根目录 Markdown、`releases/*.md` 或 `releases/<兼容线>/*.md` 时，首次也只做这两项检查。版本目录中的 `notes.md` 参与构建。

发行标签按[发行指南](releases/README.md)处理。需要测试包时，手动运行该工作流并选择分支，成功后下载 `production`。测试报告仅在失败时上传。

### 实机验收

兼容性测试用仓库根目录的 `temp/`，在 `temp/client/` 用脱敏副本验证升级、迁移和恢复。`temp/` 可随时清理，不放唯一副本，保留 `test-client/` 供维护者验收。

各工作树共用主工作树下的 `test-client/`。运行 `git worktree list`，第一项就是主工作树。这里的 Prism 测试实例是 `GTNH293-CT`，游戏目录为 `test-client/instances/GTNH293-CT/.minecraft/`。整个 `test-client/` 由 Git 忽略，`git clean -fdx` 会删除它。

1. **换包前**确认测试实例已退出，没有待安装更新。取待验收工作树 `build/libs/` 下对应提交的生产 JAR，核对版本和短哈希。
2. **安装**时把旧 JAR 移到 `test-client/` 根目录保留，新包放进游戏目录的 `mods/`。按[手动升级](docs/user-guide.md#安装或手动升级)排除重复安装。回退时退出游戏，移出新包，放回旧包。保留配置和存档。
3. **启动**用 `test-client/打开测试启动器.lnk`，选择「GTNH 2.9.3 - ClientTweaks」。也可沿用快捷方式的程序和 `--dir` 参数，追加 `--launch GTNH293-CT`。
4. **交付验收**时停在主菜单。从游戏目录的 `logs/fml-client-latest.log` 核对 `gtnhclienttweaks` 实际加载的版本，把版本号和本次验收入口告诉维护者。

公开候选按改动范围核对以下操作。

- **界面**　在中英文、窄宽屏、整数和 2.5× 缩放下检查设置、复核、滚动、取消与双确认。核对[开发包双行显示](docs/user-guide.md#如何看版本号)中的哈希和 `Dirty`。合成站四种布局各测 54、72、81 格及滚动容器，检查按钮、裁剪与 NEI 遮挡。
- **迁移与恢复**　用脱敏副本测试目录和 ZIP 导入、存档及附属数据、中断恢复与撤销。在不同文件系统核对后续修改、文件归属和不支持硬链接时的行为。

改动合成站按钮或半档缩放时，可将同一版 GTNH 官方包中的 `bogosorter-*.jar` 和 `angelica-*.jar` 各一份放在单独目录，运行 `.\gradlew.bat --offline productionJarTest "-PpatchTargets=D:\Review\mods"`。测试按 [packs.json](src/main/resources/assets/gtnhclienttweaks/packs.json) 核对原包摘要，再检查整理按钮、滑块和标签的字节码。省略参数时只跳过这一项。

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
- `TransferManifest` 负责 ZIP 内的 `clienttweaks.json`。清单逐文件记录路径、实际导出字节数和 SHA-256。列表和导出完成页读取同一份摘要。导入按实际文件重新扫描，写入前校验整包。`BackupCatalog.Journal` 负责本地恢复点，普通文件和独立存档的恢复规则见[玩家指南](docs/user-guide.md#恢复备份)。
- `ReleaseFeed` 供构建和客户端共同检查更新清单。`PendingRecord` 在客户端和换包助手之间传递安装信息。[发行指南](releases/README.md#更新清单)说明如何生成候选。

## 提交与合入

### 文档维护

按读者要做的事写，先给操作或结论，再补必要的限制。玩家操作写进[使用指南](docs/user-guide.md)，开发细节留在本页，发布步骤写进[发行指南](releases/README.md)。同一件事只写一处，其他地方给链接。改完核对示例和界面用语。

### 选择交付方式

验证通过后，先提交到本地开发分支。按[维护者授权范围](AGENTS.md)交付。PR 可附带相关文档，纯文档改动不提 PR。

- **本地合入**　文档修订、小修复和局部重构等日常维护默认在本地合入 `2.9`。
- **提交 PR**　新功能、大规模重构、外部贡献，以及涉及数据迁移或更新安装的高风险改动，按 [PR 规范](#pr-规范)提交。

### 推送前检查

每个克隆运行一次 `git config --local core.hooksPath .githooks` 启用推送前检查。已有自定义钩子时，保留原入口并将相同参数和标准输入传给 [.githooks/pre-push](.githooks/pre-push)。

本地推送和 CI [共用规则](buildSrc/src/main/java/gtnhclienttweaks/gradle/Privacy.java)，检查待发提交的文件、提交说明和标签附注。可用 `java buildSrc/src/main/java/gtnhclienttweaks/gradle/Privacy.java origin/2.9 HEAD` 预查分支。若中间提交含敏感内容，须处理原提交，仅在末尾删除文件仍会被拦截。

公开前仍需人工复查截图、二进制文件和玩家数据。用 `git ls-files -ci --exclude-standard` 查已跟踪的忽略文件，用 `git log -p origin/2.9..HEAD` 逐笔复查，另查 `git tag -n99 -l '待发标签'` 的附注。按实际公开基线替换分支名。

### PR 规范

标题用简明中文概括改动，省略 Git 提交的类型和范围前缀。正文说明改动原因、验证结果和已知风险，涉及兼容时写清对玩家的影响。

分类标签按需使用。合入前核对目标分支和最后一笔提交，等 PR 的隐私和差异检查通过。默认使用仓库的合并方式，需要保留原始提交和合并关系时选 **Create a merge commit**。合入后核对主线并快进同步本地分支。主线检查失败时先修复，暂停发行。

### 兼容变更

兼容范围变化时，在对应提交正文说明原因、对玩家的影响和必要的数据取回方式，不再单独打标签。正文后空一行，添加 `Compat: 迁移包` 这样的尾注。对象名称沿用已有写法，多个对象用空格分隔，例如 `Compat: 实例设置 迁移包 备份`。压缩合并时保留说明和尾注。

历史记录只说明当时的判断。后续开发根据当前需求、实际依赖和玩家数据安全重新评估兼容范围、实现方式及退场条件。

## 查阅与恢复

用 `git log --first-parent --oneline 2.9` 查主线。旧提交中 `Archive:` 指向的标签可能已改名或清理，现存归档以 `git tag -l 'archive/*'` 为准。

用 `git log --grep='^Compat:'` 查当前分支的兼容变更。只查迁移包时用 `git log -E --grep='^Compat: (.* )?迁移包( |$)'`。

归档按主题分组。用 `git tag -n99 -l 'archive/2.9/Rebuild/*'` 对照原始历史和主线接入点，用 `git log --oneline archive/2.9/Rebuild/原始历史` 查 Rebuild 原主线。若当前主线没有对应提交，只保留原始历史，并在附注中说明原因。

扩展整合包支持范围时，用官方原包核对默认值和模组摘要。合成站在线预览保留在 `gh-pages`。历史采样方法和预览模板可参考提交 `c7fa705`，两者均独立于日常构建。

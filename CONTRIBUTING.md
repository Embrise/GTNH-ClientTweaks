# 开发与发行

## 本地开发与验收

当前 2.9 的主线是本地 `main`。一个任务包含可以一起验收和回退的实现、测试和必要文档。任务分支可多次提交，验收后压缩为一条主线提交。日常开发无需联网同步或开 PR。合入、推送和发行分别授权，详见 [AGENTS.md](AGENTS.md)。

### 开始一个任务

先运行 `git status -sb`、`git branch -vv` 和 `git worktree list`，确认当前改动、分支和各工作树的位置。主工作树通常检出 `main`，供查阅、验收和已授权的合入。仓库旁固定保留 `GTNH-ClientTweaks-Rebuild-worktrees`，每个任务使用一个子目录。

```text
D:\Review\
├── GTNH-ClientTweaks-Rebuild\                    main
└── GTNH-ClientTweaks-Rebuild-worktrees\
    ├── 2.9-config-editor\                        dev/2.9-config-editor
    └── 2.9-menu-scale\                           dev/2.9-menu-scale
```

新任务从本地 `main` 创建 `dev/2.9-<任务名>`。任务名以小写字母开头，使用小写字母、数字和单个连字符分词。以下示例使用 PowerShell 7。按实际路径和任务名调整变量，后续步骤沿用这些变量。

```powershell
$repo = 'D:\Review\GTNH-ClientTweaks-Rebuild'
$name = 'config-editor'
$task = "${repo}-worktrees\2.9-$name"
$branch = "dev/2.9-$name"
git -C $repo worktree add -b $branch $task main &&
git -C $task status -sb
```

返工时直接进入原工作树。分支仍在但没有检出时，用 `git -C $repo worktree add $task $branch` 重新关联。遇到目录冲突、已有改动或其他任务占用时，先核对归属，不强制检出、不覆盖、不替用户暂存或丢弃改动。

### 提交验收

在任务工作树内开发、测试和提交。只清理本次产生且不再需要的临时文件，保留交付物和用户文件。提交后用 `git diff main...HEAD` 审阅完整改动，用 `git diff --check main...HEAD` 检查空白错误。文档改动核对示例和链接，代码改动运行相关测试，涉及构建或版本规则时运行 `.\gradlew.bat :buildSrc:test build`。

用中文给出简短的验收说明。

- **验收对象**　任务工作树路径、分支名、`git rev-parse HEAD` 的提交号，涉及客户端时附生产 JAR 路径。
- **变更摘要**　解决了什么问题、用户可见的效果、关键实现及影响范围。
- **验证结果**　执行过的检查、未验证项、已知风险，以及可复现的人工验收步骤和预期结果。客户端行为在独立实例验收。

检查通过后主动询问，例如“是否将 `dev/2.9-config-editor` 的提交 `<提交号>` 合入本地 `main`？”未获明确同意时保留任务工作树和分支。已有明确授权且覆盖本次合入时无需重复询问。返工或整合主线后重新验证，更新报告和提交号。仅针对旧提交的同意不适用于新提交。

### 归档与合入

获准合入后，用 `git worktree list` 找到检出 `main` 的工作树，将 `$repo` 指向它。若主工作树仍被旧任务占用且 `main` 尚未检出，可用 `git worktree add <空目录> main` 在固定父目录下单独检出主线，保留旧任务原状。

1. **核对基线。** 确认 `$task` 检出 `$branch`，`$repo` 检出 `main`，两处 `git status -sb` 都干净。核对任务末端等于验收提交。若 `git -C $task merge-base --is-ancestor main HEAD` 返回 1，先在任务分支整合主线，再走验收流程。
2. **归档原始历史。** 在任务工作树给验收提交打本地附注标签 `archive/<兼容线>/YYYY-MM/<任务名>-<短哈希>`，例如 `archive/2.9/2026-12/config-editor-1a2b3c4`。年月取首次归档时的本地年月，月份补足两位。短哈希取自 `git rev-parse --short=7 HEAD`。附注记录分支、基线和变更摘要。禁止覆盖已有标签。归档不参与版本推导，也不触发发行。
3. **压缩合并。** 在检出 `main` 的工作树合入归档，审阅暂存差异，确认暂存内容与归档完全一致。标题用 `类型(范围): 中文摘要`，正文写清行为变化、必要的限制和 `Archive: <标签>`，省略中间提交列表。

任何一步失败即停止，保留任务分支和已有归档。重试前查明主线和归档状态。若验收提交已有归档，核对后沿用原标签，从未完成的步骤继续。跨月重试也不新建标签。旧格式标签保留原名，确保主线提交中的 `Archive:` 回链有效。

把 `<验收提交号>` 换成报告中的完整提交号，按任务修改摘要。以下命令在提交前停下，供审阅差异。

```powershell
$accepted = '<验收提交号>'
if ((git -C $repo branch --show-current) -ne 'main') { throw '主线工作树不正确' }
if ((git -C $task branch --show-current) -ne $branch) { throw '任务工作树不正确' }
if ((git -C $task rev-parse HEAD) -ne $accepted) { throw '任务末端与验收提交不符' }
foreach ($dir in $repo, $task) {
    $changes = git -C $dir status --porcelain
    if ($LASTEXITCODE -ne 0 -or $changes) { throw "请检查工作树 $dir" }
}
$existing = git -C $task tag --list --points-at $accepted 'archive/2.9/*'
if ($LASTEXITCODE -ne 0) { throw '无法查询归档' }
if ($existing) { throw "已有归档 $existing，请核对后从未完成的步骤继续" }
$month = Get-Date -Format 'yyyy-MM'
$tag = "archive/2.9/$month/$name-$(git -C $task rev-parse --short=7 HEAD)"
git -C $task merge-base --is-ancestor main HEAD &&
git -C $task tag -a $tag $accepted -m "$branch，基线 main@$(git -C $task rev-parse --short main)，支持编辑客户端配置" &&
git -C $repo merge --squash $tag &&
git -C $repo diff --cached --check &&
git -C $repo diff --cached
```

确认差异符合预期后，核对暂存内容再提交。

```powershell
git -C $repo diff --cached --exit-code $tag &&
git -C $repo commit -m "feat(config): 支持在游戏内编辑客户端配置" -m "保存后提示哪些设置需要重启生效。" -m "Archive: $tag"
```

### 核验与清理

确认归档的 `^{commit}`、任务分支末端和验收提交三者相同，`main` 与归档的 `^{tree}` 相同，两处工作树干净且相关检查通过。用 `git -C $task status --short --ignored` 检查未跟踪和被忽略的文件。工作树移除时这些文件也可能被删除。有需保留的文件或归属不明时，保留工作树和分支并说明原因。

只移除本任务的关联工作树。若旧任务仍在主工作树中，保留该工作树和分支，报告原因。

1. 确认安全后，在任务目录外执行 `git -C $repo worktree remove $task`，不加 `--force`。
2. 移除成功后，再次确认 `$branch` 仍指向验收提交，才可执行 `git -C $repo branch -D $branch`。压缩合并不保留原分支的父子关系，因此需要 `-D`。
3. 保留固定父目录、本地归档和远程分支。报告主线提交、归档标签和工作区状态。

### 查阅与恢复

| 目的 | 本地命令 |
| --- | --- |
| 只看主线摘要 | `git log --first-parent --oneline main` |
| 查主线提交关联的归档 | `git show -s <主线提交>`，查看正文中的 `Archive:` |
| 按月列出本线归档 | `git tag --list 'archive/2.9/2026-12/*'` |
| 列出本线全部归档（含旧格式） | `git tag --list 'archive/2.9/*'` |
| 查看原始提交 | `git log --oneline <基线>..<归档标签>` |
| 恢复原任务分支供排查 | `git branch dev/2.9-revisit <归档标签>` |
| 撤销已合入的任务 | 从最新主线开新任务分支，执行 `git revert <主线提交>`，照常验收 |

归档仅保存在本地仓库。备份时须包含 Git 历史和标签，单独复制源码无法恢复中间提交。

## 环境和任务

Windows 使用 `.\gradlew.bat`，Linux 和 macOS 使用 `bash ./gradlew`。JDK 25 运行 Gradle，CI 同时准备 JDK 8 和 25。若工具链下载受限，可在本机安装相应 JDK 并用 `javaToolchains` 确认发现结果。

主代码按 Java 17 编译。GTNHGradle 使用 JVM Downgrader 生成一个多版本 JAR，包含 Java 8 基础类和 Java 17 覆盖类。降级调用所需的兼容实现由 GTNHLib 提供。新增 JDK API 时需验证目标整合包中的 GTNHLib 支持该调用。仅发布重混淆后的正式产物，`-predowngrade.jar` 是中间文件。

合成站的 `station.bin` 作为资源打包，独立更新助手在游戏外运行。二者均单独按 Java 8 编译。调整助手依赖时同步检查 `addon.gradle` 的 `standalone` 和 `UpdateApplier.CLASS_RESOURCES`，确保助手只需要 JRE。

| Wrapper 任务 | 用途 |
| --- | --- |
| `setupDecompWorkspace` | 首次配置 IDE 时准备 Minecraft 和 Forge 源码 |
| `test` | 执行 JUnit 5 测试，包含生产 JAR 验证 |
| `:buildSrc:test` | 在独立临时仓库验证标签、修订继承、发行条目及版本冲突规则 |
| `check` | 执行项目检查 |
| `clean build` | 清理后构建和检查，生产包由 `reobfJar` 生成 |
| `installMod -PmodsDir=...` | 检查后安装到已有的客户端 mods 目录 |
| `verifyReleaseAvailable -PcandidateTag=...` | 只读核对候选版本与已占用版本，无需先打标签。公开版本需要联网 |
| `prepareRelease -PreleaseTag=...` | 从干净的带标签提交生成本地发行文件 |

测试报告在 `build/reports/tests/test/index.html`。依赖已缓存后可以加 `--offline`。Windows 上若 `clean` 报告 Minecraft JAR 被锁定，先关闭正在使用该文件的程序，再运行 `.\gradlew.bat --stop` 并重试。

使用官方 ExampleMod1.7.10 starter 的 Wrapper 和 GTNHGradle 约定插件。修改依赖用 `dependencies.gradle`，兼容线和 Forge 配置在 `gradle.properties`。构建从 Git 派生版本，由 GTNHGradle 写入 `BuildVersion.VALUE` 和 `mcmod.info`，并用于生产 JAR 的文件名。客户端、换包助手和 Gradle 共用 `VersionRules`。更新器只比较同轨道版本，归档迁移提示按模组自身版本比较，仍支持无轨道的旧归档。第三方依赖上下限仍按数字前缀比较。已有源码保留原格式，未启用自动风格检查。

## 修改补丁

普通 Java 代码使用 Forge 开发环境的映射名，ASM 匹配生产类的字符串保留 SRG 名称。`src/station/java` 中的同名模板独立编译，只有外部类以 `station.bin` 进入 JAR。不要把模板的占位类放入主源码。需要重混淆的 Minecraft 字段访问应留在主源码中。

更换 TinkersConstruct 版本时，检查 `dependencies.gradle` 的坐标并运行 `test`。测试会在生产版目标类上执行注入。合并前还应在独立 GTNH 测试实例验证以下行为。

- 打开主菜单和暂停菜单中的设置，切换整数与半级缩放，检查按钮点击和滚动裁剪。
- 给合成站连接大容量储物容器，检查四种布局、滚动条、槽位点击和 NEI 遮挡。
- 在临时实例导出个人设置和服务器列表，预览、导入、重复导入并恢复备份。
- 核对模组列表中的显示版本、更新检查以及中英文界面。

## 迁移代码的职责

- MigrationData 只保存对应功能的原生观察。设置字段比较与精确选择由 SettingsReview 负责；MigrationPlan 冻结选择后才允许写入。
- 矿脉、地图、节点、书签和服务器各在自己的 NativeFeature 实现中负责扫描、风险和迁入。共用的文件检查、事务、归档协议仍由公共入口负责。增加新功能时不要把规则复制到多个入口。
- BackupTransaction 在工作区先备妥恢复数据；普通文件可回滚，首个存档目录开始公开写入后不可取消。真实部分失败保留恢复记录和已写入数据，不能假装整组回滚。
- MigrationFlow 的封闭状态持有相应页面唯一的数据，页面动作不得依赖不属于自己的历史预览。

## 版本与发行

- 当前从 `main` 开出 `dev/2.9-<任务名>`。将来分线维护时，使用对应的兼容线分支（如 `2.9`）替代上述流程中的 `main`。分支中声明的兼容线须与 `bootstrapVersion` 一致。构建仍识别 `dev/<兼容线>`，无需额外创建集成分支。CI 支持两段和三段兼容线，也检查 `main`。分离 HEAD 不加任务名。
- 新兼容线在 `gradle.properties` 设置起始机器版本，在 `releases/<兼容线>/compatibility.json` 声明 `gtnhRange` 和 `requiredMods`。参见 [2.9 配置](releases/2.9/compatibility.json)。范围使用同线的单个完整版本或以 `–` 连接的起止版本。依赖按模组 ID 设置可选的数字上下限 `min`、`max`，均含端点。构建把范围写入 `mcmod.info`，公开发行条目同时带上范围和依赖。迁移用的精确整合包基准另见 `packs.json`。
- 开发构建需要完整 Git 历史。同线可达标签按 `git rev-list --count <base>..HEAD` 选最近基准。距离相同时先选公开版本较高的基准，再选同一公开基准下序号较高的阶段标签。这项规则只用于选 Git 基准。没有可达的同线标签时，用 `bootstrapVersion` 和唯一的根提交。日常开发无需确定下一次发行版本。新仓库的首次正式版也应按发布计划选择版本，启动基准不视为已发布的 Git 标签。
- 同一个版本派生标签 `2.9/v0.4.2`、机器版本 `2.9-0.4.2` 和游戏内显示 `v0.4.2`。同一基础版本的公开顺序是 `-preN < -betaN < -rcN < 普通正式版 < +revN`。阶段版在公开基准后附加 `+stageN`。普通构建即使在标签提交也会附加 `+dev`、可选任务名、提交距离、提交者时间（UTC+08:00）和短哈希。未提交改动会追加 `.dirty`。内部版只能在游戏里手动查看正式更新信息。

以下联网核查和发布操作仅在维护者另行授权发行时执行。发行标签打在已验证的主线提交上，保证后续修订可以追溯基准版本。

1. 运行 `.\gradlew.bat verifyReleaseAvailable "-PcandidateTag=2.9/v0.4.2"`。核对本地标签、原项目公开标签及线上清单（包括历史记录）。同一基础版本的公开顺序只能前进。已有发布记录的兼容线若无法读取清单，核查会失败。该任务只检查版本占用，不代替标签构建的提交和继承校验。
2. 添加 `releases/<兼容线>/v<模组版本>/notes.md`。修订版可包含问题修复、功能优化和小规模功能追加。序号从 1 开始连续递增，普通正式标签及每个前序修订标签必须对当前提交可达。维护者还需确认内容累计。保留历史标签、资产和链接。
3. 运行 `.\gradlew.bat :buildSrc:test clean build`，检查报告并完成独立 GTNH 实例验证。维护者授权后，在已通过检查的提交上建立并推送规范标签。要在本地复核标签构建，在干净且位于该标签的工作树运行 `.\gradlew.bat build prepareRelease "-PreleaseTag=2.9/v0.4.2"`。本地准备文件可离线完成。
4. 标签 CI 复查版本占用，测试生产包，核对 `build/release` 下的 JAR、SHA-256、发行说明及更新条目。阶段标签跳过联网查重，只保留内部 CI 产物。公开标签生成 GitHub 草稿，核对 GitHub 返回的资产名、字节数、摘要和实际下载链接后，保留 `verified-update-entry.json` 工作流产物。若核对失败，草稿保持未公开，不能用猜测的 URL 更新清单。
5. 人工检查并公开草稿后，用实际公开链接重新下载，核对文件名、大小和 SHA-256。再由更新站点维护者审核 `update/<兼容线>/v1.json` 的变更。保留适用的 `history`、`prerelease` 和依赖限制。CI 无权写入更新站点。

详见[过渡发布计划](releases/transition.md)。

## 工程参考

Tempora、TinkersConstruct、NotEnoughItems、Hodgepodge、GTNHLib、GT5-Unofficial 和 Angelica 的分支验证与标签发行分开。这里沿用这项约定和 GTNHLib、GT5 的 JUnit 5 配置，用仓库内可复用工作流处理本项目特有的安装检查、更新清单和草稿。

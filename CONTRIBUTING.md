# 开发与发行

## 本地开发与验收

当前 2.9 的主线是本地 `main`。按能否独立验收和回退划分任务，连同测试和必要文档一起交付。任务分支可多次提交，主线每个任务只保留一条提交。授权边界见 [AGENTS.md](AGENTS.md)。

### 开始一个任务

**每个开发任务使用独立的 Git 工作树。** 主目录只用于主线管理和合入。先用 `git worktree list` 找到主目录和任务目录，结合 `git branch -vv` 和各目录的 `git status -sb` 核对归属。返工直接回到原任务的独立工作树。

新任务从本地 `main` 创建分支和工作树。任务名以小写字母开头，只用小写字母、数字和单个连字符分词。以下示例从 `git worktree list` 首行所示的主目录执行，按任务替换 `config-editor`。

```powershell
$name = 'config-editor'
$path = "../GTNH-ClientTweaks-Rebuild-worktrees/2.9-$name"
git worktree add -b "dev/2.9-$name" $path main
if ($LASTEXITCODE) { throw '请核对任务分支和目录是否已存在' }
Set-Location -LiteralPath $path -ErrorAction Stop
git status -sb
```

确认路径和分支后，所有开发命令都在该任务目录执行。禁止接管其他任务的目录或强制覆盖已有分支。

**遗留任务和改动**　主目录仍在旧任务分支、占位异常或发现来源不明的改动时，先核对近期提交、`git diff`、`git diff --cached` 和未跟踪文件，报告归属及处理建议。未经授权不得切换、暂存、提交、搁置、覆盖或丢弃。另开工作树也不能跳过排查。

仍在主目录的旧任务由原负责人迁出。确认主目录干净、无人使用且已保留验收产物后，才能切回空闲的 `main`，再用 `git worktree add <任务目录> <原分支>` 继续原任务。

### 提交验收

在任务工作树内开发、测试、提交和验收，无需占位。只清理本次产生且不再需要的临时文件，确认 `git status --porcelain -uall` 无输出后做最终验证。

- 用 `git diff main...HEAD` 审阅全部改动，运行 `git diff --check main...HEAD`。文档核对示例和链接，代码运行相关测试，构建或版本规则变更运行 `.\gradlew.bat :buildSrc:test build`。
- 用中文报告工作树路径、分支、`git rev-parse HEAD` 的完整提交号、效果、验证结果、风险、未验证项及人工验收步骤和预期。涉及客户端时附生产 JAR 路径，在独立实例验收。
- 检查通过后主动询问是否将该分支的本次提交合入 `main`。未获同意前保留分支和工作树。授权已覆盖本次合入时不重复询问。返工或整合主线后重新验证并更新报告，旧提交的验收和授权不自动沿用。

### 归档与合入

明确获准后一次只合入一个任务。以下 PowerShell 7 示例沿用同一会话，按任务替换名称、提交号、路径、对话 ID、摘要和验证结果。任一步失败即停，保留分支、已有归档、合并占位和现场，报告路径、分支及原因。

**第一步　在任务目录归档**　确认工作区干净、分支末端等于验收提交、`main` 是其祖先。主线前进时先在任务分支整合并复验。

```powershell
$name = 'config-editor'
$branch = "dev/2.9-$name"
$accepted = '<验收提交号>'
$base = git rev-parse --verify refs/heads/main
if ($LASTEXITCODE) { throw '无法确定主线基线' }
if ((git branch --show-current) -ne $branch -or (git rev-parse HEAD) -ne $accepted) { throw '任务分支或提交不符' }
if ((git status --porcelain -uall) -or $LASTEXITCODE) { throw '请检查任务工作树' }
$existing = git tag --list --points-at $accepted 'archive/2.9/*'
if ($LASTEXITCODE -or $existing) { throw "请核对已有归档 $existing" }
$tag = "archive/2.9/$(Get-Date -Format 'yyyy-MM')/$name-$(git rev-parse --short=7 HEAD)"
git merge-base --is-ancestor $base $accepted &&
git tag -a $tag $accepted -m "$branch，基线 main@$base，验收 $accepted" -m "支持编辑客户端配置，相关测试通过。"
if ($LASTEXITCODE) { throw '基线核对或归档失败' }
```

本地附注标签采用 `archive/<兼容线>/YYYY-MM/<任务名>-<短哈希>`，按首次归档的本地年月分组。旧标签保留原名。重试时核对归档和主线，沿用指向验收提交的原标签及其记录的基线。原任务核实占位归属和现场后，从未完成的步骤继续。禁止覆盖或跨月重复归档。归档不参与版本推导，不触发发行。

**第二步　占位后合入**　用 `git worktree list` 找到检出 `main` 的干净工作树。若有人在用或已有合并占位，等待释放后重新核对主线基线。若主目录仍有旧任务且 `main` 未检出，在 `GTNH-ClientTweaks-Rebuild-worktrees/` 下用 `git worktree add <临时目录> main` 创建临时合入工作树，保留旧任务现场。

仅在合入目标的根目录独占新建 `.task-owner`，不加 `-Force`，不忽略、不暂存、不提交。创建失败先停下核实归属，禁止凭时间删除或覆盖。占位期间其他任务不得切换或操作该工作树。复查时只允许本次合并的 `?? .task-owner`，提交前暂存结果须与验收提交一致。

```powershell
$target = '<git worktree list 中的目标绝对路径>'
$owner = "$name $branch <对话 ID> $(Get-Date -Format o) 合并"
Set-Location -LiteralPath $target -ErrorAction Stop
if ((git rev-parse --show-toplevel) -cne $target -or (git branch --show-current) -cne 'main' -or
    (git status --porcelain -uall) -or $LASTEXITCODE) { throw '请检查主线工作树' }
New-Item -ItemType File -Path .task-owner -Value $owner -ErrorAction Stop

function Assert-MergeTarget($indexTree = 'HEAD', $baseRef = 'main') {
    if ((git rev-parse --show-toplevel) -cne $target -or (git branch --show-current) -cne 'main' -or
        (Get-Content -LiteralPath .task-owner -Raw -ErrorAction Stop) -cne $owner) { throw '工作树、分支或占位不符' }
    if ((git rev-parse $baseRef) -ne $base -or (git rev-parse $branch) -ne $accepted -or
        (git rev-parse "$tag^{commit}") -ne $accepted) { throw '主线基线、任务分支或归档已变动' }
    $other = git ls-files --others --exclude-standard
    if ($LASTEXITCODE -or ($other -join "`n") -cne '.task-owner') { throw '未跟踪文件不符' }
    git diff --quiet && git diff --cached --exit-code $indexTree
    if ($LASTEXITCODE) { throw '工作区或暂存区不符' }
}

Assert-MergeTarget
git merge-base --is-ancestor $base $accepted &&
git merge --squash $accepted &&
git diff --cached --check &&
git diff --cached
if ($LASTEXITCODE) { throw '合入或差异检查失败' }
```

审阅暂存差异，确认与归档一致后提交。标题用 `类型(范围): 中文摘要`，正文说明行为变化、限制及归档标签。

```powershell
Assert-MergeTarget -indexTree $accepted
git commit -m "feat(config): 支持在游戏内编辑客户端配置" -m "保存后提示哪些设置需要重启生效。" -m "Archive: $tag"
if ($LASTEXITCODE) { throw '合入提交失败' }
```

### 核验与清理

1. **核验合入并释放占位。** 相关检查通过后，复核占位、工作区、主线父提交和归档指向，确认 `main` 与验收提交的文件树一致后才删除自己的占位。

   ```powershell
   Assert-MergeTarget -baseRef 'main^'
   if ((git rev-parse 'main^{tree}') -ne (git rev-parse "$accepted^{tree}")) { throw '合入文件树不符' }
   Remove-Item -LiteralPath .task-owner -ErrorAction Stop
   ```

2. **保护文件。** 核对待移除工作树的路径、分支和使用情况，运行 `git status --short --ignored`。仍有人使用、有未提交改动、有需保留的存档、配置、交付产物或来源不明的文件时，停止并报告。
3. **释放空间。** 从待删除目录外，对本任务的独立工作树和临时合入工作树逐个执行 `git worktree remove <路径>`，连同其中可丢弃的构建产物和缓存一起移除。禁止强删。用 `git worktree list` 和 `Test-Path -LiteralPath <路径>` 确认记录和磁盘目录均已消失。
4. **删除任务分支。** 再次核对分支仍指向验收提交且无人检出。压缩合并不保留原分支的父子关系，核验通过后才可用 `git branch -D $branch` 删除本地任务分支。用 `git branch --list $branch` 确认已删除。

保留主目录、固定父目录、归档标签和远程分支。报告主线提交、归档标签、工作区和清理结果。清理失败时保留分支与归档，列出剩余路径及原因，清理完成后才结束任务。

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

Windows 使用 `.\gradlew.bat`，Linux 和 macOS 使用 `bash ./gradlew`。JDK 25 运行 Gradle，CI 准备 JDK 8、17 和 25。若工具链下载受限，可在本机安装相应 JDK 并用 `javaToolchains` 确认发现结果。

主代码按 Java 17 编译。GTNHGradle 使用 JVM Downgrader 生成一个多版本 JAR，包含 Java 8 基础类和 Java 17 覆盖类。降级调用所需的兼容实现由 GTNHLib 提供。新增 JDK API 时需验证目标整合包中的 GTNHLib 支持该调用。仅发布重混淆后的正式产物，`-predowngrade.jar` 是中间文件。

合成站的 `station.bin` 作为资源打包，独立更新助手在游戏外运行。二者均单独按 Java 8 编译。调整助手依赖时同步检查 `addon.gradle` 的 `standalone` 和 `UpdateApplier.CLASS_RESOURCES`，确保助手只需要 JRE。

| Wrapper 任务 | 用途 |
| --- | --- |
| `setupDecompWorkspace` | 首次配置 IDE 时准备 Minecraft 和 Forge 源码 |
| `test` | 用 Java 8 跑行为测试，无需生成生产包。可用 `test --tests "*BackupTransactionTest"` 定向验证 |
| `productionJarTest` | 用 Java 17 加载生产包的覆盖类，检查 Java 8 基础层及生产映射的补丁目标 |
| `:buildSrc:test` | 在独立临时仓库验证标签、修订继承、发行条目及版本冲突规则 |
| `check` | 运行行为测试和生产包验证。完整验收用 `:buildSrc:test build`，另含构建逻辑测试 |
| `clean build` | 清理后构建和检查，生产包由 `reobfJar` 生成 |
| `installMod -PmodsDir=...` | 检查后安装到已有的客户端 mods 目录 |
| `verifyReleaseAvailable -PcandidateTag=...` | 只读核对候选版本与已占用版本，无需先打标签。公开版本需要联网 |
| `prepareRelease -PreleaseTag=...` | 从干净的带标签提交生成本地发行文件 |
| `prepareUpdateManifest` | 从现有清单和已核对的发行条目离线生成[候选清单](#离线生成候选清单) |

各套件报告在 `build/reports/tests/<任务名>/index.html`，构建逻辑报告在 `buildSrc/build/reports/tests/test/index.html`。没有执行任何用例或全部跳过时，结果检查会失败。依赖已缓存后可以加 `--offline`。Windows 上若 `clean` 报告 Minecraft JAR 被锁定，先关闭正在使用该文件的程序，再运行 `.\gradlew.bat --stop` 并重试。

使用官方 ExampleMod1.7.10 starter 的 Wrapper 和 GTNHGradle 约定插件。修改依赖用 `dependencies.gradle`，兼容线和 Forge 配置在 `gradle.properties`。构建从 Git 派生版本，由 GTNHGradle 写入 `BuildVersion.VALUE` 和 `mcmod.info`，并用于生产 JAR 的文件名。客户端、换包助手和 Gradle 共用 `VersionRules`。更新器只比较同轨道版本，归档迁移提示按模组自身版本比较，仍支持无轨道的旧归档。第三方依赖上下限仍按数字前缀比较。已有源码保留原格式，未启用自动风格检查。

## 修改补丁

普通 Java 代码使用 Forge 开发环境的映射名，ASM 匹配生产类的字符串保留 SRG 名称。`src/station/java` 中的同名模板独立编译，只有外部类以 `station.bin` 进入 JAR。不要把模板的占位类放入主源码。需要重混淆的 Minecraft 字段访问应留在主源码中。

更换 TinkersConstruct 版本时，检查 `dependencies.gradle` 的坐标并运行 `productionJarTest`。编译使用开发包，补丁测试从 RetroFuturaGradle 的 SRG 输出和 TinkersConstruct 的 SRG 发行包直接读取目标类。更换兼容线时还要核对 GTNHLib 提供的 JVM Downgrader API 版本与测试运行时一致。合并前还应在独立 GTNH 测试实例验证以下行为。

- 打开主菜单和暂停菜单中的设置，切换整数与半级缩放，检查按钮点击和滚动裁剪。
- 给合成站连接大容量储物容器，检查四种布局、滚动条、槽位点击和 NEI 遮挡。
- 在临时实例导出个人设置和服务器列表，预览、导入、重复导入并恢复备份。
- 核对模组列表中的显示版本、更新检查以及中英文界面。

## 迁移代码的职责

- `MigrationPreview.read` 只扫描迁移数据。`PreviewFiles` 根据导入或导出模式记录文件，执行前与发布前复核所选文件。查看差异或准备导入单机存档时，在后台调用 `compareMods`，完成后以返回的预览冻结计划。新旧预览共享选择项，但旧计划中的确认仅适用于当时的比对结果。取消后保留原预览。
- 存档导入必须先比对，缺少清单也要显示结果并确认风险。执行前重新计算清单，若已变化则拒绝写入。导出只在明确勾选时附带模组清单。
- `MigrationData` 只保存对应功能的原生观察。设置字段比较与精确选择由 `SettingsReview` 负责。同一份预览的编辑命令统一经过一个 `MigrationSelection`，包括预设和风险确认。
- `SelectionSummary` 记录各分类的可选数、已选数和旧默认值决定。`MigrationSection` 定义选择页和复核页共用的分类顺序。新增分类时同步检查两页的计数单位，以及资源包顺序等嵌套项是否只统计一次。
- `MigrationPlan` 冻结本次选择和统计后才允许写入。复核行和页脚只读取计划里的数据。更改存档确认时复用同一份快照，返回选择页后丢弃旧计划。
- 矿脉、地图、节点、书签和服务器各在自己的 NativeFeature 实现中负责扫描、风险和迁入。共用的文件检查、事务、归档协议仍由公共入口负责。增加新功能时不要把规则复制到多个入口。
- BackupTransaction 在工作区先备妥恢复数据；普通文件可回滚，首个存档目录开始公开写入后不可取消。真实部分失败保留恢复记录和已写入数据，不能假装整组回滚。
- MigrationFlow 的封闭状态持有相应页面唯一的数据，页面动作不得依赖不属于自己的历史预览。

## 版本与发行

日常开发使用自动派生的开发版。需要公开试用时按需选择 Beta 或 RC，普通修复优先提升补丁号。仅在需要固定内部快照时使用阶段标签，需要维持同一基础版本并提供累计更新时使用修订标签。已有版本、历史标签与旧版读取规则保持兼容。

客户端、换包助手及构建共享 `VersionRules`。客户端和构建使用同一套清单与下载大小上限。`UpdateManager.View` 提供按钮和后台共用的操作条件，应用更新时传入用户看到的视图。适用范围来自清单声明，兼容判断仍按轨道与 `requiredMods` 执行。仅当能够校验运行 JAR 和进程时才提供自动换包，独立改名还要求受支持的 Windows NTFS 路径和未占用的标准名称。

- 当前从 `main` 开出 `dev/2.9-<任务名>`。将来分线维护时，使用对应的兼容线分支（如 `2.9`）替代上述流程中的 `main`。分支中声明的兼容线须与 `bootstrapVersion` 一致。构建仍识别 `dev/<兼容线>`，无需额外创建集成分支。CI 支持两段和三段兼容线，也检查 `main`。分离 HEAD 不加任务名。
- 新兼容线在 `gradle.properties` 设置起始机器版本，在 `releases/<兼容线>/compatibility.json` 声明 `gtnhRange` 和 `requiredMods`。参见 [2.9 配置](releases/2.9/compatibility.json)。范围使用同线的单个完整版本或以 `–` 连接的起止版本。依赖按模组 ID 设置可选的数字上下限 `min`、`max`，均含端点。构建把范围写入 `mcmod.info`，公开发行条目同时带上范围和依赖。迁移用的精确整合包基准另见 `packs.json`。
- 开发构建需要完整 Git 历史。同线可达标签按 `git rev-list --count <base>..HEAD` 选最近基准。距离相同时先选公开版本较高的基准，再选同一公开基准下序号较高的阶段标签。这项规则只用于选 Git 基准。没有可达的同线标签时，用 `bootstrapVersion` 和唯一的根提交。日常开发无需确定下一次发行版本。新仓库的首次正式版也应按发布计划选择版本，启动基准不视为已发布的 Git 标签。
- 同一个版本派生标签 `2.9/v0.4.2`、机器版本 `2.9-0.4.2` 和游戏内显示 `v0.4.2`。同一基础版本的公开顺序是 `-preN < -betaN < -rcN < 普通正式版 < +revN`。阶段版在公开基准后附加 `+stageN`。普通构建即使在标签提交也会附加 `+dev`、可选任务名、提交距离、提交者时间（UTC+08:00）和短哈希。未提交改动会追加 `.dirty`。内部版只能在游戏里手动查看正式更新信息。

以下联网核查和发布操作仅在维护者另行授权发行时执行。发行标签打在已验证的主线提交上，保证后续修订可以追溯基准版本。

1. 运行 `.\gradlew.bat verifyReleaseAvailable "-PcandidateTag=2.9/v0.4.2"`。核对本地标签、原项目公开标签及线上清单（包括历史记录）。同一基础版本的公开顺序只能前进。已有发布记录的兼容线若无法读取清单，核查会失败。该任务只检查版本占用，不代替标签构建的提交和继承校验。
2. 添加 `releases/<兼容线>/v<模组版本>/notes.md`。修订版可包含问题修复、功能优化和小规模功能追加。序号从 1 开始连续递增，普通正式标签及每个前序修订标签必须对当前提交可达。维护者还需确认内容累计。保留历史标签、资产和链接。
3. 运行 `.\gradlew.bat :buildSrc:test clean build`，检查报告并完成独立 GTNH 实例验证。维护者授权后，在已通过检查的提交上建立并推送规范标签。要在本地复核标签构建，在干净且位于该标签的工作树运行 `.\gradlew.bat build prepareRelease "-PreleaseTag=2.9/v0.4.2"`。本地准备文件可离线完成。
4. 标签 CI 复查版本占用，测试生产包，核对 `build/release` 下的 JAR、SHA-256、发行说明及更新条目。阶段标签跳过联网查重，只保留内部 CI 产物。公开标签生成 GitHub 草稿，核对 GitHub 返回的资产名、字节数、摘要和实际下载链接后，保留 `verified-update-entry.json` 工作流产物。若核对失败，草稿保持未公开，不能用猜测的 URL 更新清单。
5. 人工检查并公开草稿后，用实际公开链接重新下载，核对文件名、大小和 SHA-256。按下文生成本地候选，再由更新站点维护者审核 `update/<兼容线>/v1.json` 的变更。保留适用的 `history`、`prerelease` 和依赖限制。CI 无权写入更新站点。

详见[过渡发布计划](releases/transition.md)。

### 离线生成候选清单

取更新站点当前版本的 `v1.json` 和标签 CI 核对过实际链接的 `verified-update-entry.json`，将示例中的路径改为本地文件。任务只在 `build/update-candidate/v1.json` 输出候选，不改输入，不访问或写入站点。

```powershell
.\gradlew.bat --offline prepareUpdateManifest "-PcurrentManifest=D:\Review\v1.json" "-PverifiedEntry=D:\Review\verified-update-entry.json"
if ($LASTEXITCODE -ne 0) { throw '清单生成失败，请勿沿用上次候选' }
git diff --no-index -- D:\Review\v1.json build/update-candidate/v1.json
```

`git diff --no-index` 返回 1 表示文件有差异。先核对目标版本、依赖、文件名、实际链接、大小及 SHA-256，再核对下列选版结果。

- 普通正式版替换根条目，清除旧基准修订。只读根的旧端应能获取普通正式版。
- 同基准累计修订写入 `stableRev`。新版应选中修订，根条目保持普通正式版。
- 预发行写入 `prerelease`，保留该通道的旧说明。正式版追上预发行时，已过期的预发行和被替换的正式说明转入根历史。

历史键使用机器版本，如 `2.9-0.4.1`。检查失败时按提示核对历史键、重复或冲突的说明、版本顺序及整份文件的 2 MiB UTF-8 上限。不得静默丢弃旧记录。任务只处理已有兼容线的新增发行，首次建站、撤回与正式发布仍由维护者处理。离线生成无法确认资产已公开或站点未变动，审核时若输入已变化，重新生成并复查差异。

## 工程参考

Tempora、TinkersConstruct、NotEnoughItems、Hodgepodge、GTNHLib、GT5-Unofficial 和 Angelica 的分支验证与标签发行分开。这里沿用这项约定和 GTNHLib、GT5 的 JUnit 5 配置，用仓库内可复用工作流处理本项目特有的安装检查、更新清单和草稿。

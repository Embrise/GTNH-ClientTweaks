# 开发与验收

[开始任务](#本地开发与验收) · [源码、测试和人工验收](#按任务找代码) · [构建与安装](#环境和任务) · [版本与发行](releases/README.md) · [归档与合入](#归档与合入)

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

- 用 `git diff main...HEAD` 审阅全部改动，运行 `git diff --check main...HEAD`。改文档时[核对示例和链接](#文档维护)，改代码时运行[相关测试](#按任务找代码)，改构建或版本规则时运行[完整检查](#环境和任务)。
- 按[交付约定](AGENTS.md#交付与收尾)用中文报告，提交号取 `git rev-parse HEAD` 的完整输出。人工步骤写清预期。涉及客户端时附生产 JAR 路径，在独立实例验收。
- 未获合入授权前保留分支和工作树。获准后按[归档与合入](#归档与合入)执行。返工或整合主线后重新验证并更新报告，旧提交的验收和授权不自动沿用。

## 按任务找代码

Rebuild 关注 GTNH 客户端的界面、跨实例迁移和本模组更新。新增行为优先扩展已有入口。各功能维护自己的数据规则，公共代码统一校验文件、备份和判断版本。遇到无法确认的输入，保留原件并说明原因。保持周边代码格式，项目未启用自动风格检查。

源码在 [src/main/java/gtnhclienttweaks](src/main/java/gtnhclienttweaks/)，测试在 [src/test/java/gtnhclienttweaks](src/test/java/gtnhclienttweaks/)。`Plugin` 在启动时选择补丁，`ClientTweaks.init` 注册菜单、快捷键和更新服务。改动界面文案时同步[中英文资源](src/main/resources/assets/gtnhclienttweaks/lang/)，用独立 GTNH 实例的副本验证。

| 要改的行为 | 源码入口 | 相关测试 | 人工验收 |
| --- | --- | --- | --- |
| 配置与菜单 | [ConfigStore](src/main/java/gtnhclienttweaks/config/ConfigStore.java)、`ClientSettings`、`ui/MenuHook` | `ClientTest` | 主菜单和暂停菜单都能进设置。重启后补丁状态与偏好一致。 |
| 半级缩放、合成站 | [scale](src/main/java/gtnhclienttweaks/scale/)、[station](src/main/java/gtnhclienttweaks/station/) | `ClientTest`、`ProductionJarTest` | 切换整数和半档，检查点击与裁剪。接大容量容器，逐个验证四种布局、滚动、槽位和 NEI 遮挡。 |
| 页面、列表与弹窗 | [ui/migration](src/main/java/gtnhclienttweaks/ui/migration/)、`ui/shared` | `SelectionViewTest`、`RowLookupTest`、`DesktopActionsTest` | 点击半露的行与行间空白，滚动长列表，确认没有误选或重复触发。 |
| 实例发现与 ZIP 读取 | [discovery](src/main/java/gtnhclienttweaks/migration/discovery/)、[source](src/main/java/gtnhclienttweaks/migration/source/) | `KnownClientsTest`、`DataSourceTest` | 核对目录与 ZIP 的来源和内容。扫描不完整应提示，损坏包应拒绝导入。 |
| 选择、合并与导出 | [MigrationPreview](src/main/java/gtnhclienttweaks/migration/transfer/MigrationPreview.java)、`migration/model`、`settings`、`merge` | `MigrationPreviewTest`、`SelectionSummaryTest`、`ClientTest` | 导出设置与服务器列表，按字段导入并重复导入。未选项不变，服务器不重复。 |
| 模组差异与存档确认 | [PreviewFiles](src/main/java/gtnhclienttweaks/migration/transfer/PreviewFiles.java)、`ModCheck`、`MigrationReview` | `DeferredModCheckTest`、`ModComparisonTest` | 只选按键时无需比对。选中存档后可取消比对并重试，复核页只读，返回后须重新确认。 |
| 存档、写入与恢复 | [BackupTransaction](src/main/java/gtnhclienttweaks/migration/transfer/BackupTransaction.java)、`WorldTargets`、`BackupRestore` | `BackupTransactionTest`、`RecoveryStartupNoticeTest` | 导入同名测试存档后恢复，检查原世界、独立副本和导入后修改过的文件都保留。 |
| 版本、下载与换包 | [update](src/main/java/gtnhclienttweaks/update/)、`ui/UpdateScreen` | `UpdateTest`、`NameSyncTest`、`ProductionJarTest` | 核对模组列表和更新页版本、中英文提示。检查更新，确认开发版只能手动查看正式版信息。 |

### 修改补丁

- `Plugin` 保留启动快照，设置页编辑磁盘偏好。二者都通过 `ConfigStore` 读配置。写入前重读，升级旧格式先备份，更高版本只读。`Scale` 的半档与原版整数值配对，保存失败时保留原倍率。
- 普通 Java 代码用 Forge 开发映射名，ASM 匹配生产类的字符串保留 SRG 名。合成站[同名模板](src/station/java/tconstruct/tools/gui/CraftingStationGui.java)只有外部类作为 `station.bin` 打包。占位类留在模板中，依赖重混淆的 Minecraft 字段访问留在主源码。
- 更换 TinkersConstruct 时核对 [dependencies.gradle](dependencies.gradle) 并运行 `productionJarTest`。编译使用开发包，测试从 RetroFuturaGradle 的 SRG 输出和 TinkersConstruct 的 SRG 发行包读取生产目标类。槽位、裁剪和其他模组的交互仍需进游戏确认。

### 页面与输入

`MigrationFlow` 只持有当前页面的数据，避免返回后沿用旧预览。`MigrationJobs` 将读写交给后台任务，客户端线程接收结果。通过 `SingleClickScreen` 统一分发点击和滚轮，避免重建按钮后重复触发。列表的绘制与命中使用同一行边界。

### 迁移代码的职责

1. **读取。** `migration/discovery` 复查本实例记住的路径，磁盘扫描只查选定范围，不借用其他实例的缓存。目录和 ZIP 经 `DataSource` 校验路径，使用 `codec` 的有界读取。`MigrationPreview.read` 只扫描迁移数据。`PreviewFiles` 按导入或导出模式记录文件，在执行和发布前复核所选内容。
2. **选择。** `MigrationData` 保存各功能的扫描结果，`SettingsReview` 比较字段，预设、编辑与风险确认统一经过 `MigrationSelection`。`SelectionSummary` 记录可选数、已选数和旧默认值选择。两页共用 `MigrationSection` 的分类顺序，新增类别时检查计数单位和资源包加载顺序等嵌套项，避免重复计数。
3. **比对与复核。** 查看差异或导入单机存档时在后台执行 `compareMods`。取消后保留原选择，成功后用返回的预览创建 `MigrationPlan`。复核页和执行过程共用冻结的选择与统计。确认只对当次比对有效，返回选择页后丢弃计划。缺少有效清单时仍须确认存档风险，执行前重新比对，清单变化时拒绝写入。导出只在勾选时附带清单。
4. **执行。** 导入 ZIP 前校验整个包，包括未选内容。矿脉、地图、节点、书签和服务器各自实现 [NativeFeature](src/main/java/gtnhclienttweaks/migration/transfer/NativeFeature.java) 的扫描、冲突判断与暂存。`ImportSession` 汇集到同一个事务，`ArchiveWriter` 负责导出协议。`pack` 对比额外模组，不安装模组。
5. **提交与恢复。** `BackupTransaction` 先发布恢复记录，再改普通文件，最后移入存档目录。移入前失败可尝试回滚。首个目录开始移入后结果可能已对外可见，禁止取消。部分失败要保留已写数据和中断记录。`BackupCatalog` 列出备份，`BackupRestore` 核验所选记录。修改备份格式时验证[新旧备份的恢复行为](README.md#恢复备份)及旧目录识别。

### 更新与换包

`UpdateManager.View` 统一界面与后台的操作条件。应用更新时传入用户看到的快照，过期请求不能改变新会话。自动换包须能校验运行 JAR 和进程。独立改名还要求受支持的 Windows NTFS 路径且标准名称未占用。`UpdateManifest` 解析清单，`UpdateInstallation` 暂存并复核运行包。客户端和独立助手 `UpdateApplier` 共用 `PendingRecord`。点击应用与退出钩子共用一次启动任务，避免并发换包。后台校验后由客户端线程退出。文件归属或内容无法确认时保留现场，见[更新失败与回退](README.md#更新失败与回退)。

## 环境和任务

在有完整 Git 历史的仓库根目录，用 JDK 25 启动 Gradle Wrapper，同时准备 JDK 8 和 17。Windows 使用 `.\gradlew.bat`，Linux 和 macOS 使用 `bash ./gradlew`。首次构建可能需要下载依赖和工具链。缓存齐全可加 `--offline`，用 `javaToolchains` 检查本机 JDK。

| 目的 | Windows 命令 |
| --- | --- |
| 为 IDE 准备 Minecraft 和 Forge 源码 | `.\gradlew.bat setupDecompWorkspace` |
| 运行单个行为测试类，按上表替换类名 | `.\gradlew.bat test --tests '*MigrationPreviewTest'` |
| 用 Java 8 运行行为测试，无需生成生产包 | `.\gradlew.bat test` |
| 用 Java 17 运行 `ProductionJarTest`，检查基础类、覆盖类和生产补丁 | `.\gradlew.bat productionJarTest` |
| 运行[构建逻辑测试](buildSrc/src/test/java/gtnhclienttweaks/gradle/)，验证版本、发行条目、占用规则与候选清单 | `.\gradlew.bat :buildSrc:test` |
| 执行行为测试和生产包检查 | `.\gradlew.bat check` |
| 构建生产包并执行项目检查 | `.\gradlew.bat build` |
| 完整检查，[分支 CI](.github/workflows/build-and-test.yml) 还会验证安装 | `.\gradlew.bat :buildSrc:test build` |
| 通过 `check` 后安装到已有的测试实例 | `.\gradlew.bat installMod "-PmodsDir=D:\Games\GTNH\.minecraft\mods"` |

- 生产 JAR 由 `reobfJar` 生成，位于 `build/libs/`。[installMod](gradle/distribution.gradle) 跳过内容相同的目标文件，遇到标准命名的其他本模组 JAR 或待更新包就停止。安装前仍需[手动检查改名副本](README.md#安装与升级)。
- 行为测试和生产包报告分别在 `build/reports/tests/test/index.html`、`build/reports/tests/productionJarTest/index.html`，构建逻辑报告在 `buildSrc/build/reports/tests/test/index.html`。套件没有执行用例或全部跳过时，结果检查会失败。需从头构建用 `clean build`。Windows 若提示 Minecraft JAR 被占用，关闭占用程序，执行 `.\gradlew.bat --stop` 后重试。
- 主代码按 Java 17 编译。GTNHGradle 通过 JVM Downgrader 生成 Java 8 基础类和 Java 17 覆盖类。新增 JDK API 或更换兼容线时，核对目标 GTNHLib 提供的降级实现与测试运行库是否一致。
- 合成站模板作为资源跳过降级，换包助手在游戏外仅依赖 JRE，两者均独立按 Java 8 编译。修改助手依赖时同步检查 [addon.gradle](addon.gradle) 的 `standalone` 和 `UpdateApplier.CLASS_RESOURCES`。

## 版本与发行

日常构建从 Git 推导版本。修改兼容线、版本规则、更新清单或准备发布时参阅[发行指南](releases/README.md)。候选清单可用 [`prepareUpdateManifest` 离线生成](releases/README.md#离线生成候选清单)。任务归档与发行分开。

## 文档维护

[AGENTS.md](AGENTS.md) 管协作与授权，[玩家指南](README.md) 管使用与恢复，本页管开发与验收，发行指南管版本与发布。行为变化时就地更新对应段落，其他位置只链接。兼容范围、默认值和命令以对应配置、源码和构建任务为准。保留能解释约束或防止复发的原因与验证办法，任务过程留在 Git，临时计划达成后移除。提交前核对路径、标题锚点、示例和界面用语。

## 归档与合入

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

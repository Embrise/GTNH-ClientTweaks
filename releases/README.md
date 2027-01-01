# 版本与发行

日常开发直接[构建 dev 包](../CONTRIBUTING.md#环境和任务)。版本号由维护者指定，确定前将发行说明写在[未发布草稿](2.9/unreleased.md)中。

## 版本从哪里来

以 `2.9/v0.4.2-beta1` 为例，`2.9` 是 GTNH 兼容线，`v0.4.2-beta1` 是模组版本。常规发行的 Git 标签使用两级结构，正式版省略 `stable`。

GitHub 常规发行草稿以完整规范版号为标题，省略项目名。正式版公开前，手动在版号后加一个半角空格和短主题，尽量在侧栏显示为一行，例如 `2.9/v0.4.1 迁移预览与备份保护`。预发行版只用版号。[快照](#snapshot)用兼容线和构建时间命名。JAR 文件名和游戏内署名保留项目名。

数字版本以 `v` 开头。从左向右读，`-` 表示正式版之前，`+` 表示基于左侧的版本继续演进。机器版号省略 `v`，各字段用横杠连接，方向由字段类型确定。模组信息、更新清单和 JAR 文件名使用相同的机器版号。

| 版本 | 规范版号与 Git 标签 | 机器版号 |
| --- | --- | --- |
| 预览版 | `2.9/v0.4.2-pre1` | `2.9-0.4.2-pre1` |
| 测试版 | `2.9/v0.4.2-beta1` | `2.9-0.4.2-beta1` |
| 内部阶段版 | `2.9/v0.4.2-beta1+stage1` | `2.9-0.4.2-beta1-stage1` |
| 发布候选版 | `2.9/v0.4.2-rc1` | `2.9-0.4.2-rc1` |
| 正式版 | `2.9/v0.4.2` | `2.9-0.4.2` |
| 累计修订版 | `2.9/v0.4.2+rev1` | `2.9-0.4.2-rev1` |

### 日常开发

[普通构建](../buildSrc/src/main/java/gtnhclienttweaks/gradle/GitVersion.java)从同线最近可追溯的常规发行（含预发行和修订）开始计数。若该版本下已有可追溯的阶段标签，改从最近的阶段计数。基准提交为 `+dev0`，新增几笔提交就递增几次，包含文档和合并历史。即使已定下一版，开发包仍按实际来源编号。

阶段收束时由维护者在已有常规发行版号后追加 `+stageN`，固定成果供验收和后续开发。阶段序号从 1 递增，同一发行基准下只保留最新阶段号。新常规版本另起一轮。

```text
v0.4.2-beta1+dev34
v0.4.2-beta1+stage1
v0.4.2-beta1+stage1+dev1
v0.4.2-beta1+stage2
v0.4.2-beta1+stage2+dev1
v0.4.2-beta2
v0.4.2-beta2+dev0
```

dev 不打标签，stage 有标签。两者均不公开发行、不进入更新清单，也不检查或安装更新。

开发包示例为 `2.9-0.4.2-beta1-stage1-dev3-config-editor-5e92748-UTC+8-202701011303-dirty`。仅任务分支附加任务名，如 `dev/2.9-config-editor` 对应 `config-editor`。随后是 Git 短哈希（至少 7 位）、明确偏移方向的 `UTC+8` 和提交者时间（`yyyyMMddHHmm`）。工作区有未提交改动时追加 `-dirty`，哈希仅能定位基础提交。

找不到标签时先检查 Git 历史和标签是否完整。只有新兼容线还没有发布记录、维护者已指定起点时，才用 `-PbootstrapVersion=<兼容线>-<起点版本>` 从根提交计数。

### snapshot

维护者要求发快照后，按[项目约定](../AGENTS.md)交付本轮改动。推送前复查待发历史。主线 CI 运行期间，在已同步的干净 `2.9` 主线工作树写好并复查 `temp/snapshot.md`（UTF-8，不提交）。正文简述本次变更和已知问题。

正文就绪即可直接运行一次发行命令。命令会等待该提交的主线 CI 通过，无需单独等结果、预演或在本地重新构建。

```powershell
.\gradlew.bat publishSnapshot
```

没有待发的[常规版定稿](#常规发行与阶段标签)时，主线 CI 在构建时确定快照版本号、UTC+8 时间和更新基准。一次 Gradle 调用完成编译、打包、完整检查和发行文件准备。通过后，GitHub Actions 以机器版号保存受测的 JAR、摘要和[公告模板](snapshot.md)。此时不打标签，也不公开发行。

命令确认本地与远端主线一致，从该提交成功的主线推送记录中取出快照版号，只推送带正文的标签。标签 CI 从同一主线构建取回原包，核对提交、版本、大小和 SHA-256，将正文填入公告后公开为 GitHub Pre-release。全程不再编译或修改 JAR。[附件核验](#发行附件)通过后，命令输出发行链接。快照不改变 Latest、更新清单或开发计数。

- **预演**　`.\gradlew.bat previewSnapshot` 只读核对。加 `--offline` 可在开发分支用当前时间预览格式和正文，正式快照以主线产物的版号为准。两种预演都不创建标签。
- **没有可用产物**　纯文档推送默认跳过构建。如确需发布该提交，或未打标签的产物已过期，在 Actions 重新运行该提交的主线推送检查，再运行发行命令。发行命令不会自行补构建或改用其他提交的包。
- **重试**　保留说明正文，重新运行原命令。推送失败可复用本地标签，已推送则查看同一提交最近的快照运行。CI 失败时先查原运行，修复原因后重跑失败的作业。已有草稿只补缺失附件，已公开则只复核。标签或附件不符时先排查原因，勿强推或覆盖。

| 项目 | 示例 |
| --- | --- |
| Git 标签和 GitHub 发行标题 | `2.9/snapshot-202701011330` |
| 快照说明和游戏内的完整版本号 | `2.9/snapshot-202701011330-UTC+8-5e92748` |
| 机器版号 | `snapshot-202701011330-UTC+8-5e92748` |
| 发行附件 | `GTNH-ClientTweaks-snapshot-202701011330-UTC+8-5e92748.jar` |

时间取主线构建时的 UTC+8 时间，精确到分钟（`yyyyMMddHHmm`）。机器版号省略兼容线，末尾保留受测提交的短哈希。公告模板自动在「快照说明」下写入完整版本号，正文无需重复。自动入口复用该提交已有的快照。

JAR 清单中的 `GTNH-Snapshot-Tag` 记录标签，`GTNH-Update-Base` 记录同线最近可追溯的**常规发行版**，跳过 stage。[游戏内显示](../docs/user-guide.md#如何看版本号)和更新器共用这个基准。更新器核对标签时间和兼容线，只接受同线高于基准的常规版本，快照时间和哈希不参与版本排序。

### 发行版本

同一版本按 `preN` → `betaN` → `rcN` → 正式版发布。可以跳过预发行阶段，序号从 1 递增。正式版的累计修订用 `+rev1`、`+rev2`，每次必须包含原正式版和所有前序修订。常规发行说明面向玩家，介绍功能、体验变化和升级事项。预发行说明同时写清需要反馈的场景。

[版本规则](../src/main/java/gtnhclienttweaks/common/VersionRules.java)由构建、客户端和换包助手共用。旧格式标签和未合并分支上的公开版本标签仍参与查重。

## 兼容线

[gradle.properties](../gradle.properties) 只指定兼容线 `versionTrack = 2.9`。对应的主线、开发分支和发行目录分别为 `2.9`、`dev/2.9` 和 `releases/2.9/`。

- [compatibility.json](2.9/compatibility.json) 声明支持的整合包版本 `gtnhRange` 和模组依赖 `requiredMods`。整合包范围用单个版本或 `–` 连接的区间，依赖按版本数字前缀比较，`min`、`max` 均含端点。
- 客户端只检查本线更新，核对依赖，不自动识别整合包小版本。迁移时用 [packs.json](../src/main/resources/assets/gtnhclienttweaks/packs.json) 比对整合包，迁移包的新旧提示只比较同线模组版本。

## 发行附件

每次发行只上传测试通过的 JAR。Gradle 将文件名、大小和 SHA-256 写进 CI 内部的 `release.json`。发布时核对 GitHub 返回的附件信息和摘要，公开后按原附件 ID 匿名下载，复核大小和 SHA-256。常规版本的更新清单沿用同一份摘要。

## 常规发行与阶段标签

由维护者决定是否发行和常规版号。以下命令用完整的[版本标签](#发行版本)替换 `<标签>`。[快照](#snapshot)直接使用上面的专用入口。

1. 维护者确认版号后，在开发分支将草稿定稿为 `releases/<标签>/notes.md` 并合入主线。主线按本线唯一待发定稿构建，正式版、预发行版和累计修订版都适用。已有标签落在更早提交上的说明视为历史，多份待发定稿会中止构建。只改定稿也会触发完整检查。
2. 从通过检查的主线运行下载以机器版号命名的产物，用其中的 JAR 完成[实机验收](../CONTRIBUTING.md#实机验收)。运行 `.\gradlew.bat verifyReleaseAvailable "-PcandidateTag=<标签>"`，核对本地和远端标签、[更新清单](#更新清单)及历史。只在该主线提交上打对应标签并推送。
3. [发行工作流](../.github/workflows/release-tags.yml) 从同一提交的主线检查取回原包，核对标签、版本、说明和 JAR 摘要，重新核对公开标签与更新清单后创建 GitHub 草稿。缺少匹配产物会停止。若产物过期，重跑原主线推送检查，再重试标签工作流。
4. 按[标题规则](#版本从哪里来)核对标题，检查标签、发行类型和附件后手动公开，记下运行 ID。
5. 手动运行同一工作流，将上一步的运行 ID 填入 `draft_run_id`。[附件核验](#发行附件)成功后用 `verified-update-entry` 产物[生成候选清单](#离线生成候选清单)。失败时保留原清单，修正后可单独重跑。

内部阶段版无需发行说明。推送 `+stageN` 标签后，[标签 CI](../.github/workflows/build-and-test.yml) 单独构建阶段验收包并运行 `productionJarTest`，不联网查重或创建草稿。

如需在本地复现标签构建，在标签指向当前提交的干净工作树运行 `.\gradlew.bat --offline prepareRelease "-PreleaseTag=<标签>"`，查看 `build/release/`。离线模式跳过联网查重。

## 更新清单

每条兼容线使用独立的 `update/<兼容线>/manifest.json`。[清单校验](../src/main/java/gtnhclienttweaks/update/ReleaseFeed.java)要求所有版本属于同一兼容线。

历史标签改名、推送都不影响首次建清单。线上清单返回 404 时，发行检查会查 `gh-pages` 中该文件的提交历史。只有确认从未提交过才允许继续。曾有清单或无法核实时，先排查站点和发布记录。

- `stable` 指向最新正式版或累计修订。`prerelease` 指向更新的预发行版，也可单独存在。被替换版本的说明按机器版本存入 `history`。
- 每个目标记录版本、文件名、大小、SHA-256、Minecraft 版本、整合包范围、依赖、说明、发行页和下载地址。单个 JAR 上限 20 MiB，UTF-8 清单上限 2 MiB。

### 旧版更新兼容

普通正式版通过旧版直升验收后，用 `-PcurrentV1` 传入线上 `update/2.9/v1.json` 的最新副本。核对并一起发布两份候选清单，确保它们指向同一个 JAR。未传入旧清单、发布预发行版或 `+rev` 时，只更新 `manifest.json`，保留线上 `v1.json`。

旧客户端先升级到最近可用的普通正式版，之后通过新版清单获取最新累计修订。停止兼容时可独立移除旧清单生成逻辑和对应测试。

### 离线生成候选清单

首次建立 `manifest.json` 用 `-PfirstManifest`。以下示例适用于通过直升验收的普通正式版，同时更新旧清单。若只生成新版清单，去掉 `-PcurrentV1` 参数。

```powershell
.\gradlew.bat --offline prepareUpdateManifest -PfirstManifest "-PcurrentV1=D:\Review\v1.json" "-PverifiedEntry=D:\Review\verified-update-entry.json"
```

后续发行用 `-PcurrentManifest` 指定线上清单的最新副本，以保留已有记录。需要同步旧清单时同样加上 `-PcurrentV1`。

```powershell
.\gradlew.bat --offline prepareUpdateManifest "-PcurrentManifest=D:\Review\manifest.json" "-PverifiedEntry=D:\Review\verified-update-entry.json"
if ($LASTEXITCODE -ne 0) { throw '清单生成失败，请勿沿用上次候选' }
git diff --no-index -- D:\Review\manifest.json build/update-candidate/manifest.json
```

[生成器](../buildSrc/src/main/java/gtnhclienttweaks/gradle/ManifestCandidate.java)只写入本地候选。核对版本、依赖、链接、大小、摘要和历史说明后，由站点维护者发布。`git diff --no-index` 返回 1 表示有差异。

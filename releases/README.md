# 版本与发行

日常开发直接[构建 dev 包](../CONTRIBUTING.md#环境和任务)。版本号由维护者指定，确定前将发行说明写在[未发布草稿](2.9/unreleased.md)中。

## 版本从哪里来

以 `2.9-0.4.2-beta1` 为例，`2.9` 是 GTNH 兼容线，`0.4.2-beta1` 是模组版本。JAR 文件名和模组信息使用完整版本，游戏内显示 `v0.4.2-beta1`。

### 日常开发

[普通构建](../buildSrc/src/main/java/gtnhclienttweaks/gradle/GitVersion.java)从本线最近可追溯的常规发布标签（含预发行和修订）开始计数。标签所在提交为 `+dev0`，之后多出 3 笔提交就是 `+dev3`。快照和内部阶段标签不重置计数。dev 不打标签、不发布、不参与更新。

例如 `2.9-0.4.2-beta1+dev3_rebuild3_UTC8_20261231_2056_ac10f3c`。下划线后依次是任务名（仅任务分支）、提交时间和短哈希。有未提交改动时追加 `_dirty`。

找不到标签时先检查 Git 历史和标签是否完整。只有新兼容线还没有发布记录、维护者已指定起点时，才用 `-PbootstrapVersion=<兼容线>-<起点版本>` 从根提交计数，仍用 `+devN`。

### snapshot

快照标签格式为 `兼容线/snapshot/UTC8-yyyyMMddHHmm`。按 UTC+8 记录创建时间，每条兼容线每分钟最多发布一个快照。重新构建时沿用标签中的时间。

| 项目 | 示例 |
| --- | --- |
| Git 标签 | `2.9/snapshot/UTC8-202701011113` |
| 发行标题 | `GTNH-ClientTweaks 2.9/snapshot/UTC8-202701011113` |
| 完整版本 | `2.9-snapshot-UTC8-202701011113` |
| 发行附件 | `GTNH-ClientTweaks-2.9-snapshot-UTC8-202701011113.jar` 和对应的 `.jar.sha256` |

快照不进入更新清单。构建时将本线最近可追溯的常规发行版本写入 JAR 清单的 `GTNH-Update-Base`。[游戏内显示](../docs/user-guide.md#如何看版本号)和更新器共用这个基准。更新器只接受同线高于基准的常规版本，快照时间不参与比较。

### 发行版本

常规标签按 `兼容线/v版本号/阶段` 命名。例如 `2.9/v0.4.1/beta2` 对应 `2.9-0.4.1-beta2`，`2.9/v0.4.1/stable` 对应 `2.9-0.4.1`。

- 同一版本按 `preN` → `betaN` → `rcN` → `stable` 发布。可以跳过预发行阶段，序号从 1 递增。
- 正式版的累计修订用 `stable+rev1`、`stable+rev2`，每次必须包含原正式版和所有前序修订。
- 内部测试节点在已有公开标签上追加 `+stageN`，例如 `2.9/v0.4.2/beta1+stage1`。同一基准下序号递增。阶段版只能手动查看正式版信息。

[版本规则](../src/main/java/gtnhclienttweaks/common/VersionRules.java)由构建、客户端和换包助手共用。旧格式标签和未合并分支上的公开版本标签仍参与查重。

## 兼容线

[gradle.properties](../gradle.properties) 只指定兼容线 `versionTrack = 2.9`。对应的主线、开发分支和发行目录分别为 `2.9`、`dev/2.9` 和 `releases/2.9/`。

- [compatibility.json](2.9/compatibility.json) 声明支持的整合包版本 `gtnhRange` 和模组依赖 `requiredMods`。整合包范围用单个版本或 `–` 连接的区间，依赖按版本数字前缀比较，`min`、`max` 均含端点。
- 客户端只检查本线更新，核对依赖，不自动识别整合包小版本。迁移时用 [packs.json](../src/main/resources/assets/gtnhclienttweaks/packs.json) 比对整合包，迁移包的新旧提示只比较同线模组版本。

## 发行步骤

按[项目约定](../AGENTS.md)分别取得合入、推送和发行授权。以下命令用完整的[版本标签](#发行版本)或[快照标签](#snapshot)替换 `<标签>`。

1. 打标签前运行 `.\gradlew.bat verifyReleaseAvailable "-PcandidateTag=<标签>"`。[发行检查](../buildSrc/src/main/java/gtnhclienttweaks/gradle/ReleaseCheck.java)对本地和远端标签按同一规则查重。常规版本另查[更新清单](#更新清单)及历史。内部阶段版跳过联网查重。
2. 常规版本先在任务分支将草稿定稿为 `releases/<标签>/notes.md`。运行 `.\gradlew.bat :buildSrc:test clean build`，完成[实机验收](../CONTRIBUTING.md#实机验收)。只在已验证的主线提交上打标签并按授权推送。
3. [标签 CI](../.github/workflows/build-and-test.yml) 检查标签、提交、JAR 和 SHA-256，常规版本另查发行说明和更新条目。内部阶段版到此结束。
4. [发行工作流](../.github/workflows/release-tags.yml) 创建 GitHub 草稿。核对标签、发行类型和附件后公开。**快照标记为 Pre-release，补充体验说明后公开即可。** 常规版本记下运行 ID，继续下一步。
5. 手动运行同一工作流，将上一步的运行 ID 填入 `draft_run_id`。工作流按原 ID 核对公开发行，匿名下载并检查大小和 SHA-256。成功后用 `verified-update-entry` 产物[生成候选清单](#离线生成候选清单)。失败时保留原清单，修正后可单独重跑。

如需本地复核，在标签指向当前提交的干净工作树运行 `.\gradlew.bat --offline build prepareRelease "-PreleaseTag=<标签>"`，查看 `build/release/`。此命令不做联网查重。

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

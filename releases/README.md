# 版本与发行

日常开发直接[构建快照](../CONTRIBUTING.md#环境和任务)，不用改版本号。准备公开发布时再[选版本、打标签](#发行步骤)。

## 版本从哪里来

以 `2.9/v0.5.0` 为例，`2.9` 是 GTNH 兼容线，`0.5.0` 是模组版本。Git 标签用 `2.9/v0.5.0`，JAR 文件名和模组信息用 `2.9-0.5.0`，游戏内显示 `v0.5.0`。

读模组版本时，**减号表示早于左侧版本，加号表示晚于左侧版本**。例如 `0.5.0-beta1+snapshot3` 在 Beta 1 之后、正式版之前。

### 开发快照

[普通构建](../buildSrc/src/main/java/gtnhclienttweaks/gradle/GitVersion.java)从当前提交往回找同一兼容线最近的 `<兼容线>/v<版本>` 标签。

| 最近的标签 | 快照示例 | 计数起点 |
| --- | --- | --- |
| 暂无，目标是 `0.5.0` | `0.5.0-snapshot3` | 仓库根提交 |
| `2.9/v0.5.0-beta1` | `0.5.0-beta1+snapshot3` | Beta 1 标签 |
| `2.9/v0.5.0` | `0.5.0+snapshot3` | 正式版标签 |

`snapshotN` 中的 `N` 是从起点到当前提交新增的提交数，起点为 `0`。快照不打标签、不进入更新清单，编号不参与版本比较。

完整版本示例为 `2.9-0.5.0-snapshot3_rebuild3_UTC8_20261231_2056_ac10f3c`。下划线后依次是任务名（仅任务分支）、提交时间和短哈希。工作树有未提交改动时追加 `_dirty`。

### 选发行版本

- 常规修复递增补丁号。同一版本按 `-preN` → `-betaN` → `-rcN` → 正式版发布。可以跳过预发行阶段，序号从 1 递增。
- 需要保留正式版号时，用 `+rev1`、`+rev2` 依次发布累计修订。每次必须包含原正式版和所有前序修订。
- 需要固定内部测试节点时，在已有公开版本标签上追加 `+stageN`。同一基准下序号递增。阶段版可作为快照起点，不进入公开更新清单。

[版本规则](../src/main/java/gtnhclienttweaks/common/VersionRules.java)由构建、客户端和换包助手共用。旧格式标签和未合并分支上的公开版本标签仍参与查重。

## 兼容线

新建兼容线时，在 [gradle.properties](../gradle.properties) 中设置首个目标版本，如 `bootstrapVersion = 2.9-0.5.0`。主线、开发分支和发行目录使用同一兼容线，如 `2.9`、`dev/2.9` 和 `releases/2.9/`。

- [compatibility.json](2.9/compatibility.json) 声明支持的整合包版本 `gtnhRange` 和模组依赖 `requiredMods`。整合包范围用单个版本或 `–` 连接的区间，依赖按版本数字前缀比较，`min`、`max` 均含端点。
- 客户端只检查本线更新，核对依赖，不自动识别整合包小版本。迁移时用 [packs.json](../src/main/resources/assets/gtnhclienttweaks/packs.json) 比对整合包，迁移包的新旧提示只比较同线模组版本。

## 发行步骤

在仓库根目录执行。以下用 `2.9/v0.5.0` 举例。按[项目约定](../AGENTS.md)分别取得合入、推送和发行授权。

1. 打标签前运行 `.\gradlew.bat verifyReleaseAvailable "-PcandidateTag=2.9/v0.5.0"`。[发行检查](../buildSrc/src/main/java/gtnhclienttweaks/gradle/ReleaseCheck.java)核对本地和远端标签、线上清单及历史。只有本线还没有规范公开版本标签时，清单地址才允许返回 HTTP 404。
2. 在任务分支写好 `releases/2.9/v0.5.0/notes.md`，运行 `.\gradlew.bat :buildSrc:test clean build`，完成[实机验收](../CONTRIBUTING.md#本地开发与验收)。只在已验证的主线提交上打标签并按授权推送。
3. [标签 CI](../.github/workflows/build-and-test.yml) 复查同名标签和提交，检查 JAR、SHA-256、发行说明和更新条目。内部阶段版跳过联网查重，无需发行说明，到此结束。
4. [发行工作流](../.github/workflows/release-tags.yml) 创建草稿并记录发行和附件 ID。记下运行 ID，人工核对标签、发行类型和附件后公开。
5. 手动运行同一工作流，将上一步的运行 ID 填入 `draft_run_id`。工作流按原 ID 核对公开发行，匿名下载并检查大小和 SHA-256。成功后用 `verified-update-entry` 产物[生成候选清单](#离线生成候选清单)。失败时保留原清单，修正后可单独重跑。

如需本地复核，在标签指向当前提交的干净工作树运行 `.\gradlew.bat --offline build prepareRelease "-PreleaseTag=2.9/v0.5.0"`，查看 `build/release/`。此命令不做联网查重。

## 更新清单

每条兼容线使用独立的 `update/<兼容线>/manifest.json`。[清单校验](../src/main/java/gtnhclienttweaks/update/ReleaseFeed.java)要求所有版本属于同一兼容线。

- `stable` 指向最新正式版或累计修订。`prerelease` 指向更新的预发行版，也可单独存在。被替换版本的说明按机器版本存入 `history`。
- 每个目标记录版本、文件名、大小、SHA-256、Minecraft 版本、整合包范围、依赖、说明、发行页和下载地址。单个 JAR 上限 20 MiB，UTF-8 清单上限 2 MiB。

### 离线生成候选清单

首次建清单时，将核验通过的 `verified-update-entry.json` 传给 `-PverifiedEntry`，并指定 `-PfirstManifest`。

```powershell
.\gradlew.bat --offline prepareUpdateManifest -PfirstManifest "-PverifiedEntry=D:\Review\verified-update-entry.json"
```

后续发行用 `-PcurrentManifest` 指定线上清单的最新副本，以保留已有记录。

```powershell
.\gradlew.bat --offline prepareUpdateManifest "-PcurrentManifest=D:\Review\manifest.json" "-PverifiedEntry=D:\Review\verified-update-entry.json"
if ($LASTEXITCODE -ne 0) { throw '清单生成失败，请勿沿用上次候选' }
git diff --no-index -- D:\Review\manifest.json build/update-candidate/manifest.json
```

[生成器](../buildSrc/src/main/java/gtnhclienttweaks/gradle/ManifestCandidate.java)只写入本地候选。核对版本、依赖、链接、大小、摘要和历史说明后，由站点维护者发布。`git diff --no-index` 返回 1 表示有差异。

# 版本与发行

日常开发用[普通构建](../CONTRIBUTING.md#环境和任务)，无需指定下一版。常规修复直接提升补丁号。

## 版本从哪里来

例如 Git 标签 `2.9/v0.5.0` 对应机器版本 `2.9-0.5.0`，游戏内显示 `v0.5.0`。快照基准和新发行只认这种写法。查重时也识别仓库中已用过的旧标签，避免重复发行。构建、客户端和换包助手共用 [VersionRules](../src/main/java/gtnhclienttweaks/common/VersionRules.java)。`BuildVersion.VALUE`、`mcmod.info` 和生产 JAR 文件名使用机器版本。

去掉兼容线前缀 `2.9-` 后，从左往右读。点号分隔主版本号、次版本号和补丁号。`-` 表示早于左侧版本，`+` 表示晚于左侧版本，`_` 分隔构建信息。例如 `0.5.0-beta1+stage1` 是 Beta 1 之后、正式版之前的第一个内部阶段版。

- **公开版本**先比较主版本号、次版本号、补丁号。同一基础版本按 `-preN`（预览）→ `-betaN`（测试）→ `-rcN`（候选）→ 普通正式版 → `+revN`（累计修订）前进。预发行阶段可跳过，同一阶段的序号递增，不回退、不复用。未合并分支上的标签也会占用版本，只有当前提交可达的标签能用来继承。
- **累计修订**仅在需要维持同一基础版本时使用。从 `+rev1` 连续递增，必须可达普通正式标签和所有前序修订，内容包含此前的修订。
- **内部阶段版**用 `+stageN` 固定开发节点，同一公开基准下序号递增。基准须有可达公开标签或等于启动基准。

### 开发快照

普通构建在基准后加 `+snapshotN`，正好位于标签提交时为 `+snapshot0`。游戏内显示见[如何看版本号](../docs/user-guide.md#如何看版本号)。

```text
2.9-0.5.0-beta1+snapshot3_UTC8_20261231_2056_ac10f3c_dirty
2.9-0.5.0-beta1+stage1+snapshot3_config-editor_UTC8_20270105_2030_a13fc82
```

- `N` 是基准到 HEAD 的提交数。任务分支在序号后附加任务名，如 `_config-editor`。主线、`dev/2.9` 和分离 HEAD 省略任务名。
- `UTC8_20261231_2056_ac10f3c` 记录 HEAD 的提交时间（UTC+8，精确到分钟）和短哈希。有未提交或未跟踪的改动时追加 `_dirty`。
- [GitVersion](../buildSrc/src/main/java/gtnhclienttweaks/gradle/GitVersion.java) 在同线可达标签中按 `git rev-list --count <base>..HEAD` 选最近者。距离相同先选公开基准版本较高者，同一基准再选阶段序号较高者。没有可用规范标签时，用 `bootstrapVersion` 和唯一根提交计算。启动基准不代表已有正式标签。

## 兼容线

新线在 [gradle.properties](../gradle.properties) 将 `bootstrapVersion` 设为带兼容线的普通正式机器版本，同时创建 `releases/<兼容线>/compatibility.json`。每条兼容线使用同名主线分支，例如 `2.9`。分支名中声明的兼容线须与启动基准一致，支持两段或三段，仍识别 `dev/<兼容线>`。

| 判断什么 | 依据 |
| --- | --- |
| 支持的整合包和更新依赖 | [2.9 的 compatibility.json](2.9/compatibility.json) 中的 `gtnhRange` 用同线完整版本或用 `–` 连接起止版本。`requiredMods` 按模组 ID 声明可选的 `min`、`max`，按数字前缀比较，含端点。范围写入模组说明并在更新页展示。客户端按兼容线和依赖判断，不自动识别具体整合包小版本。 |
| 能否提供更新 | 只比较同兼容线的版本。Git 提交距离不参与客户端升级判断。 |
| 迁移时如何比较 | [packs.json](../src/main/resources/assets/gtnhclienttweaks/packs.json) 提供整合包基准。迁移包的新旧提示按模组自身版本比较，只接受同线机器版本。 |

## 发行步骤

以下命令在仓库根目录执行，示例版本仅用于说明。按[授权约定](../AGENTS.md)，取得发行授权后才执行联网查重和发布，推送需单独授权。发行标签只打在已验证的主线提交上。

1. **先查占用。** 打标签前运行 `.\gradlew.bat verifyReleaseAvailable "-PcandidateTag=2.9/v0.5.0"`。[ReleaseCheck](../buildSrc/src/main/java/gtnhclienttweaks/gradle/ReleaseCheck.java) 核对本地标签、本仓库公开标签及线上清单（含历史）。本线已有规范公开版本标签时，读不到清单会停止。仅有旧标签时，首次建立新清单允许该地址返回 HTTP 404。打标前不排除任何同名标签。
2. **准备说明并验收。** 公开版本在任务分支维护 `releases/<兼容线>/v<模组版本>/notes.md`，与代码一起[验收](../CONTRIBUTING.md#本地开发与验收)。运行 `.\gradlew.bat :buildSrc:test clean build`，核对测试报告和独立实例的结果。确认主线提交后，按授权建立并推送规范标签。
3. **核对标签构建。** [标签 CI](../.github/workflows/build-and-test.yml) 复查占用。仅当本地标签指向当前提交、远端同名标签与本地标签对象一致时，才从查重范围排除该标签。其余标签和清单历史仍需检查。随后验证生产包和 `build/release/` 中的 JAR、SHA-256、说明及更新条目。内部阶段版跳过联网查重，没有说明或更新条目。要在本地复核，在干净且标签指向 HEAD 的工作树执行 `.\gradlew.bat build prepareRelease "-PreleaseTag=2.9/v0.5.0"`。依赖齐全时可离线准备，该命令不会联网查重。
4. **核对草稿。** [Draft and verify release](../.github/workflows/release-tags.yml) 在标签构建通过后创建草稿，核对 JAR 并将发行 ID、附件 ID 和更新元数据保存到 `draft` 产物。记下工作流摘要中的运行 ID。草稿链接可能会变，不写入清单。
5. **公开后核验。** 人工核对并公开草稿后，在 Actions 手动运行同一工作流，将上一步的运行 ID 填入 `draft_run_id`。此步骤只读，按原 ID 回读公开发行及附件，核对标签和发行类型，匿名下载 JAR 并核对大小与 SHA-256。成功后取本次的 `verified-update-entry` 产物。失败时保留原清单，排查后可单独重跑核验。
6. **更新站点。** [离线生成候选清单](#离线生成候选清单)，由更新站点维护者审核差异。CI 不写入站点。

## 更新清单

每条兼容线独立使用 `update/<兼容线>/manifest.json`。构建、发布检查和客户端共用 [ReleaseFeed](../src/main/java/gtnhclienttweaks/update/ReleaseFeed.java) 校验。清单未部署时客户端不会从其他地址查找更新。

- 地址指定兼容线。顶层包含 `history` 和更新目标，所有版本都必须属于该线。只有预发行版时可先发布 `prerelease`。
- `stable` 指向最新正式版或累计修订。修订版能直接安装。较新的 `prerelease` 可与它并存。
- 每个目标包含机器版本、文件名、大小、SHA-256、Minecraft 版本、整合包范围、依赖、说明和两个公开链接。单个 JAR 上限 20 MiB，整份清单按 UTF-8 计算不超过 2 MiB。
- 目标被替换时，只在 `history` 保留一份说明，键为机器版本。客户端只展示适用的正式版和同轮预发行版说明。

### 离线生成候选清单

将核验通过的 `verified-update-entry.json` 放在本地。首次建立该清单时显式指定 `-PfirstManifest`。已有清单时必须使用当前线上副本，避免丢失之前的记录。

```powershell
.\gradlew.bat --offline prepareUpdateManifest -PfirstManifest "-PverifiedEntry=D:\Review\verified-update-entry.json"
```

后续发行运行下列命令。

```powershell
.\gradlew.bat --offline prepareUpdateManifest "-PcurrentManifest=D:\Review\manifest.json" "-PverifiedEntry=D:\Review\verified-update-entry.json"
if ($LASTEXITCODE -ne 0) { throw '清单生成失败，请勿沿用上次候选' }
git diff --no-index -- D:\Review\manifest.json build/update-candidate/manifest.json
```

[生成器](../buildSrc/src/main/java/gtnhclienttweaks/gradle/ManifestCandidate.java)只写入本地候选。核对版本、依赖、文件名、实际链接、大小、摘要与历史说明。`git diff --no-index` 返回 1 表示存在差异。输入已变化时重新生成并复查。站点发布需另行安排。

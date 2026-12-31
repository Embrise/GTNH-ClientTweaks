# 版本与发行

日常开发用[普通构建](../CONTRIBUTING.md#环境和任务)，无需指定下一版。

## 版本从哪里来

日常开发使用开发版，公开试用按需选择 Beta 或 RC，普通修复优先提升补丁号。需要固定内部快照时使用阶段标签，需维持同一基础版本并提供累计更新时使用修订标签。

[VersionRules](../src/main/java/gtnhclienttweaks/common/VersionRules.java) 由构建、客户端和换包助手共用。例如 Git 标签 `2.9/v0.4.2` 对应机器版本 `2.9-0.4.2` 和游戏内显示 `v0.4.2`。构建把机器版本写入 `BuildVersion.VALUE`、`mcmod.info` 和生产 JAR 文件名。

- **普通构建**即使位于标签提交也带 `+dev`、可选任务名、提交距离、提交者时间（UTC+08:00）和短哈希。分离 HEAD 时省略任务名。有未提交或未跟踪的改动会追加 `.dirty`。
- **基准选择**由 [GitVersion](../buildSrc/src/main/java/gtnhclienttweaks/gradle/GitVersion.java) 在同线可达标签中按 `git rev-list --count <base>..HEAD` 选最近者。距离相同先选公开基准版本较高者，同一基准再选阶段序号较高者。没有可用标签时，用 `bootstrapVersion` 和唯一根提交计算。启动基准不代表已有正式标签。
- **公开版本**在同一基础版本内只能按 `-preN < -betaN < -rcN < 普通正式版 < +revN` 前进。未合并分支上的标签也会占用版本，只有当前提交可达的标签能用来继承。修订从 `+rev1` 连续递增，必须可达普通正式标签和所有前序修订。可包含修复、优化和小规模功能追加，维护者核实内容累计。
- **内部阶段版**在公开基准后加 `+stageN`，同一基准下递增。基准须有可达公开标签或等于启动基准。阶段版只生成内部产物。

## 兼容线

新线在 [gradle.properties](../gradle.properties) 将 `bootstrapVersion` 设为带兼容线的普通正式机器版本，同时创建 `releases/<兼容线>/compatibility.json`。每条兼容线使用同名主线分支，例如 `2.9`。分支名中声明的兼容线须与启动基准一致，支持两段或三段，仍识别 `dev/<兼容线>`。

| 判断什么 | 依据 |
| --- | --- |
| 支持的整合包和更新依赖 | [2.9 的 compatibility.json](2.9/compatibility.json) 中的 `gtnhRange` 用同线完整版本或用 `–` 连接起止版本。`requiredMods` 按模组 ID 声明可选的 `min`、`max`，按数字前缀比较，含端点。范围写入模组说明并在更新页展示。客户端按兼容线和依赖判断，不自动识别具体整合包小版本。 |
| 能否提供更新 | 只比较同兼容线的版本。Git 提交距离不参与客户端升级判断。 |
| 迁移时如何比较 | [packs.json](../src/main/resources/assets/gtnhclienttweaks/packs.json) 提供整合包基准。迁移包的新旧提示按模组自身版本比较。 |

## 发行步骤

以下命令在仓库根目录执行，示例版本仅用于说明。按[授权约定](../AGENTS.md)，取得发行授权后才执行联网查重和发布，推送需单独授权。发行标签只打在已验证的主线提交上。

1. **先查占用。** 打标签前运行 `.\gradlew.bat verifyReleaseAvailable "-PcandidateTag=2.9/v0.4.2"`。[ReleaseCheck](../buildSrc/src/main/java/gtnhclienttweaks/gradle/ReleaseCheck.java) 核对本地标签、本仓库公开标签及线上清单（含历史）。已有发行记录的兼容线读不到清单时停止。首次启用新清单的准备工作见[更新清单](#更新清单)。打标前不排除任何同名标签。
2. **准备说明并验收。** 公开版本在任务分支维护 `releases/<兼容线>/v<模组版本>/notes.md`，与代码一起[验收](../CONTRIBUTING.md#本地开发与验收)。运行 `.\gradlew.bat :buildSrc:test clean build`，核对测试报告和独立实例的结果。确认主线提交后，按授权建立并推送规范标签。
3. **核对标签构建。** [标签 CI](../.github/workflows/build-and-test.yml) 复查占用。仅当本地标签指向当前提交、远端同名标签与本地标签对象一致时，才从查重范围排除该标签。其余标签和清单历史仍需检查。随后验证生产包和 `build/release/` 中的 JAR、SHA-256、说明及更新条目。内部阶段版跳过联网查重，没有说明或更新条目。要在本地复核，在干净且标签指向 HEAD 的工作树执行 `.\gradlew.bat build prepareRelease "-PreleaseTag=2.9/v0.4.2"`。依赖齐全时可离线准备，该命令不会联网查重。
4. **核对草稿。** 公开标签由[发行工作流](../.github/workflows/release-tags.yml)创建 GitHub 草稿。工作流核实 JAR 名称、字节数、摘要和实际链接后才生成 `verified-update-entry.json`。核对失败就保留草稿。不要从标签拼接下载地址，也不要直接发布本地 `release-entry.json`。
5. **发布后再更新站点。** 人工核验并公开草稿，用实际公开链接重新下载，复核文件名、大小和 SHA-256。检查 verified-update-entry.json 中的发布页及下载地址，若草稿链接已变更，先替换为已核验的公开地址。[离线生成候选清单](#离线生成候选清单)后，由更新站点维护者审核差异。CI 无权写入站点。

## 更新清单

每条兼容线使用 `update/<兼容线>/manifest.json`。构建和客户端通过 [ReleaseFeed](../src/main/java/gtnhclienttweaks/update/ReleaseFeed.java) 校验同一份清单。首次启用时，由站点维护者核实路径下还没有清单，再按发行授权放置初始内容 `{"history":{}}`。已有清单时从站点取最新文件，不能用初始内容覆盖已有记录。

- `stable` 只存最新正式版。累计修订也直接替换这里的目标，玩家可以一步升级。
- `prerelease` 只存比正式版更新的一个预发行版。可以先发预发行版。正式版赶上后，自动把对应的预发行说明转入历史。
- `history` 统一收录被替换的版本说明。键为机器版本，值为说明文本。内部构建不进入清单。

[ReleaseMetadata](../buildSrc/src/main/java/gtnhclienttweaks/gradle/ReleaseMetadata.java) 生成版本、文件名、摘要、大小、游戏版本、整合包范围、依赖和说明。发行工作流核验资产后补入实际发布页和下载链接。JAR 最大 20 MiB，含历史的清单按 UTF-8 计算最大 2 MiB。需要撤回时保留发行记录和资产，使用新版本号修复。已安装的版本不会自动降级。换包中断见[玩家恢复步骤](../docs/user-guide.md#更新失败与回退)。

### 离线生成候选清单

准备站点当前的 `manifest.json` 和标签 CI 核验的 `verified-update-entry.json`。以下命令在本地生成候选，不改动输入文件或更新站点。

```powershell
.\gradlew.bat --offline prepareUpdateManifest "-PcurrentManifest=D:\Review\manifest.json" "-PverifiedEntry=D:\Review\verified-update-entry.json"
if ($LASTEXITCODE -ne 0) { throw '清单生成失败，请勿沿用上次候选' }
git diff --no-index -- D:\Review\manifest.json build/update-candidate/manifest.json
```

`git diff --no-index` 返回 1 表示文件有差异。核对目标版本、依赖、文件名、实际链接、大小、SHA-256 和历史说明。离线检查无法确认资产是否已公开或站点是否已变化。输入变化后须重新生成并复查。

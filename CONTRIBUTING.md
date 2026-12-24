# 开发与贡献规范

本文档记录 `GTNH-ClientTweaks` 项目的 Git 提交规范、版本号与发布流程、配置与迁移维护约定，以及本地构建与验证标准。

## 提交身份与隐私

- 使用贡献者本人确认的 Git 身份。AI 助手沿用维护者指定的仓库级身份，缺失或不一致时先询问，禁止自行改用匿名占位身份或修改全局配置。
- 测试使用虚构玩家、世界编号、示例域名和文档专用地址。真实样本须先脱敏，禁止提交原始账号标识、服务器地址、私人路径、密钥及游戏数据。
- 提交前检查暂存区差异和新增文件，截图需检查聊天、玩家名、坐标、地址及元数据。

## 1. Git 提交与协作规范

### 1.1 及时提交原则

**验证通过就及时本地提交，无需逐次确认。**

- 每轮功能、修复或重构形成有明确目的、可独立验证的改动后，及时提交配套代码、测试、资源和说明。独立改动分开提交，便于审查和回退。无需等一个大功能完成，也不要积压多轮迭代。
- 探索中或验证失败的尝试暂留工作区，同轮修正至验证通过后再提交。已通过自动化验证的开发迭代可及时本地提交，即使仍待实机验收；明确区分自动化结果和待验事项，不把本地提交视为发布验收。
- AI 助手在当前已授权任务范围内自行完成本地提交，不另行请求维护者确认。提交后简报改动、提交号、验证结果与待实机验收事项。维护者明确要求暂不提交时遵守。
- 此规则仅授权本地 Git 提交，不自动授权推送、打 Tag、发布或安装到玩家实例。仍按各自规范和维护者明确要求执行。

- 每次开始任务前，先检查仓库状态和最近提交，避免遗漏或覆盖已有改动：

```bash
git status --short
git log -n 5 --oneline
```

- 发现已有改动时，核对已暂存、未暂存的差异和未跟踪文件。同一功能可接续开发和验证，其他改动保持原样，避免混入本次提交。不得绕过已有源码改动直接从旧提交构建交付包。
- 每次提交后运行 `git status --short`，检查是否遗漏文件，确认剩余改动符合预期。若有人正在编辑、改动意图不明或验证失败，先协调或排查。无法解决时保留改动并说明阻塞原因，不得为清空工作区丢弃改动或提交未经验证的代码。

### 1.2 提交信息格式（Conventional Commits）

所有新提交统一遵循 Conventional Commits 格式：

```text
<type>(<scope>): <简明中文或英文描述>
```

`<scope>` 可选，涉及单个明确模块时建议填写。

| type | 适用场景 |
|---|---|
| `feat` | 新增功能或扩展面向玩家的能力 |
| `fix` | 修复 Bug、崩溃、兼容性或界面显示问题 |
| `refactor` | 不改变外部行为的代码整理与重构 |
| `docs` | 文档、规范、`README.md`、`CHANGELOG.md` 等改动 |
| `test` | 新增或修正 `test/` 验证用例 |
| `build` | `build.py`、编译脚本或依赖范围配置调整 |
| `chore` | 版本号递增、杂项维护等工程事务 |
| `style` | 格式、行尾符、排版调整（无语义变更） |

常用 `scope`：`scale`、`station`、`migration`、`update`、`ui`、`config`、`codec`、`build`、`docs`。

**格式规定**：
- **禁止在提交标题前加版本号**（版本号由 `mcmod.info` 管理，正式版本由 `vX.Y.Z` Tag 标记）。
- 标题应简洁明确（建议不超过 50 个汉字或 72 个字符），说明改动目的与核心内容；需要补充原因或影响范围时可在空一行后写正文。
- 功能开发、重要修复与独立的文档规范整理尽量分拆为独立提交，便于审查与回溯。

**示例**：

```text
# 推荐
feat(migration,ui): 适配 GTNH 2.9.3 并按风险分级重构迁移策略
fix(station): 修复 3.5x 下 81 格容器末行单格排版问题
docs: 新增开发与提交规范并整理 README

# 不规范（禁止）
0.2.0-dev7：改了迁移界面和 README
update code
```

### 1.3 仓库卫生

- 统一使用 **UTF-8（无 BOM）** 编码与 **LF（`\n`）** 行尾符（遵循 [`.gitattributes`](.gitattributes)）。
- 严禁提交 [`.gitignore`](.gitignore) 中的本地配置、构建产物、依赖缓存、玩家存档/服务器列表或密钥文件（如 `build/`、`deps/`、`build.local.json`、`servers.dat` 等）。
- 提交任何代码、资源、配置或 `build.py` 改动前，必须先跑通 `python build.py` 全部测试。

### 1.4 分支结构

- **源码分支按兼容线命名**：不再保留通用 `main` 分支。当前默认源码分支为 `2.9`（对应 `2.9-X.Y.Z` 系列）；未来适配 GTNH 2.10 时新建平行的 `2.10` 分支并适时设为默认分支；若同一大版本内出现必须分裂的断代（如 `2.9.4`），按需拉取对应兼容线分支（如 `2.9.4`）。
- **`gh-pages` 独立发布分支**：与源码历史完全隔离的孤儿分支，绑定 GitHub Pages 根目录（`/`），仅存放 `.nojekyll`、在线预览页 `index.html` 与各兼容线的 `update/<兼容线>/v<N>.json`。日常 `-devN` 开发只提交并推送当前兼容线源码分支，不触碰 `gh-pages`。

---

## 2. 版本号与发布规范

自 `2.9-0.2.0` 起，版本号统一采用 **`<兼容线>-<X.Y.Z>`**（开发版为 **`<兼容线>-<X.Y.Z>-devN`**，如 `2.9-0.2.0-dev24` → `2.9-0.2.0`；历史版本 `0.0.1`、`0.0.2`、`0.1.0` 保持原样）。版本号由 [`mcmod.info`](mcmod.info) 的 `version` 字段维护，[`build.py`](build.py) 会自动将其注入 `BuildVersion`、JAR `MANIFEST.MF`、产出文件名与分线更新清单路径。

- **日常大版本分轨**：`<兼容线>` 默认填写 GTNH 大版本系列（如 `2.9`、`2.10`），更新器按轨道和协议版本自动请求 GitHub Pages（`gh-pages` 分支根目录）下的 `update/<兼容线>/v<N>.json`（当前统一使用小写 `v`，如 `update/2.9/v1.json`，注意 GitHub Pages 路径区分大小写），跨大代更新物理隔离、互不干扰；`<X.Y.Z>` 代表模组自身功能演进与补丁号。不同兼容线的 `v<N>` 各自独立从 `v1` 起步并可采用完全不同的协议格式（例如 `2.9/v1.json` 与 `2.10/v1.json` 彼此无关）。
- **同大版内分裂退路**：仅当同一大版本内出现无法共用同一个 JAR 的小版本断代（例如未来 `2.9.4` 不兼容 `2.9.0–2.9.3`）时，原有路线保持 `<旧大版>-<X.Y.Z>` + `gh-pages` 中的 `update/2.9/v1.json`（并在 `update/2.9/v1.json` 事后补全 `max` 上限锁死在旧范围），新适配路线以断代起点命名（如 `2.9.4-0.2.0` 与对应 `2.9.4` 源码分支），对应 `gh-pages` 中的 `update/2.9.4/v1.json`。后续小版本（如 `2.9.5`）按同一规则递归处理：若兼容 `2.9.4` 则沿用 `2.9.4-<X.Y.Z>` 并将 `gtnhRange` 扩写为 `2.9.4–2.9.5`；若再次不兼容则给 `update/2.9.4/v1.json` 补全 `max` 锁死在 `2.9.4`，再新开 `2.9.5-<X.Y.Z>` 与 `update/2.9.5/v1.json`。

### 2.1 开发阶段（`<兼容线>-<X.Y.Z>-devN`）

- 每次有实际功能、修复、资源或构建行为变更的迭代递增一次 `N`（例如 `2.9-0.2.0-dev24` → `2.9-0.2.0-dev25`）。
- `devN` 用于区分测试包，递增版本号本身不单独触发提交。每轮实际改动通过验证后及时本地提交；同轮未交付的验证修正沿用当前编号，验证通过后再提交，不积压多个已验证迭代。
- 同一轮未交付的修复重编沿用当前 `devN`；纯文档或注释/规范修改**无需**递增 `devN`。
- 开发阶段构建：
  - `README.md` 顶部保持显示最新**正式版**号；
  - 不向 [`CHANGELOG.md`](CHANGELOG.md) 添加条目；
  - 不创建 Git Tag，不发布 GitHub Release；
  - 不生成 `build/pages/update/<兼容线>/v<N>.json`，也不向 `gh-pages` 推送更新清单。

#### 发布入口

日常检查运行 `python release.py`。准备发布时只维护一份文案，格式、参数、验证与续跑见 [发布手册](RELEASE.md)。维护者明确指定发布版本后，准备文件并审阅差异，运行 `python release.py --publish <完整版本号>`。脚本包含构建、测试、提交、推送和线上验证。避免重复运行各个子步骤。

#### 可选的 Beta 与 RC

发布类型、目标版本及编号由维护者明确指定。Beta 用于公开测试，RC 用于候选发布验证，两个阶段均可跳过。预发布使用 `<兼容线>-<X.Y.Z>-betaN` 或 `-rcN`，N 从 1 起按数字比较。同一目标版本按 `dev < beta < rc < 正式版` 排序。可从 `2.9-0.2.1-beta2` 直接升到 `2.9-0.3.0-beta3`。准备下一次预发布时可使用 `-beta3-dev1` 或 `-rc1-dev1`，此类构建仍遵守开发版规则。

更新清单沿用 v1，根节点始终为最新正式版，`prerelease` 最多存一份可选预发布信息。正式版玩家只收到正式版更新提醒，已安装预发布或开发版的玩家还会收到更新的兼容预发布版提醒。每次下载预发布版都需手动选择并确认，已安装 Beta 或 RC 也一样。预发布版必须高于当前版本和清单中的正式版，并独立检查依赖。旧版 2.9-0.2.0 忽略扩展字段，首次体验需手动安装支持此功能的版本。

保留 README 正式版号与正式 CHANGELOG，修改 `mcmod.info` 并编写 `releases/<完整版本号>.md`。撤回时只移除清单中的 `prerelease`。

### 2.2 正式发布

1. 移除 `mcmod.info` 中的开发及预发布后缀，更新 README 的当前正式版号及相关功能说明。
2. 对照上一正式版，在 [CHANGELOG.md](CHANGELOG.md) 顶部以 `## <兼容线>-<X.Y.Z> — YYYY-MM-DD` 汇总本轮最终生效的新增、优化、修复。按第 3.2 节复查配置与目录兼容期限。
3. 执行 [发布手册](RELEASE.md) 的发布命令。正式清单只保留正式版。所有发布必须遵守 **先推源码分支与标签 → 发布 GitHub Release 并验证公开 JAR → 推送 gh-pages 并验证在线清单** 的顺序，避免客户端先看到更新却下载失败。

### 2.3 下一轮开发

- 新一轮开发从 `dev1` 起步；仅做问题修复或兼容小更新时提升 `<X.Y.Z>` 的补丁号，包含较大功能或不兼容改动时提升次版本号。
- 若开发途中调整目标模组版本号，可延续当前 `devN` 序列（例如 `2.9-0.2.0-dev1 → 2.9-0.2.0-dev2 → 2.9-0.2.0`，随后 `2.9-0.2.1-dev1 → 2.9-0.3.0-dev2 → 2.9-0.3.0`）。

---

## 3. 整合包适配、配置与迁移维护规范

### 3.1 兼容线与兼容边界声明

- **双轴分离**：`<兼容线>` 隔离不同大版本或断代的 GTNH 整合包（如 `2.9` 与未来 `2.10`），`<X.Y.Z>` 跟踪模组自身功能演进与配置结构兼容窗口（`ConfigStore` 复查只看 `<X.Y.Z>`）。
- **保证实测范围、开放未测小版本**：`gtnhRange` 与 [`README.md`](README.md) 仅承诺**已真机实测**的范围（例如 `2.9.0–2.9.3`）；[`build.py`](build.py) 的 `requiredMods` 默认只写最低兼容下限 `min`（挡住 `2.8.x` 等旧版），不预先猜填 `max` 强行拦截同系列后续未测试的小版本（如未来的 `2.9.4`、`2.9.5`）。若后续实测兼容则直接扩展 `gtnhRange` 说明；若事后确认某旧版本线存在不可兼容的上限，再在 `gh-pages` 分支中为对应 `update/<兼容线>/v<N>.json` 补填 `max`。
- 若不跨整合包大代且需扩展新功能或调整兼容范围，按第 2.3 节递增 `<X.Y.Z>` 并同步更新 [`README.md`](README.md)、[`mcmod.info`](mcmod.info)、[`build.py`](build.py) 与 [`CHANGELOG.md`](CHANGELOG.md)。

#### 更新协议演进与跳板过渡

- **按轨道独立编号**：`gh-pages` 分支下的清单路径 `update/<兼容线>/v<N>.json` 中的 `v<N>`（小写 `v`）对应 `UpdateManager.SCHEMA_VERSION` 与清单 `schemaVersion`（当前为 `v1.json`）。不同兼容线的协议与清单统一汇总在 `gh-pages` 同一分支内、按目录隔离并互不干扰，各自从 `v1` 起步且可采用完全不同的结构（例如 `2.9/v1.json` 与 `2.10/v1.json` 互不绑定）。不破坏旧版契约的调整（改界面、改替换器实现、往清单新增可选字段）继续留在当前 `v<N>.json`，无需升级协议路径。
- **V1 客户端的 4 条硬安检契约**：只有旧客户端仍能校验通过的包才能作为 V1→V2 的自动过渡版（跳板）。对外产物与旧 `v1.json` 必须满足：
  1. 旧 `v1.json` 根节点为 JSON 对象，且包含 `version`、`downloadUrl`、`fileName`、`sha256` 四个必填字段；
  2. `fileName` 匹配 `^GTNH-ClientTweaks-[A-Za-z0-9._-]+\.jar$`；
  3. JAR 体积不超过 `20 MB`；
  4. JAR 内 `mcmod.info` 的 `modid` 为 `"gtnhclienttweaks"` 且 `version` 与清单一致。
- **按需启用过渡版（跳板）**：不预先指定固定跳板版本号。只有当未来某一版确实需要打破旧版更新器契约时，才在那一版切到 `v2.json`：
  1. **过渡版设计**：对外构建产物满足上述旧版安检，对内将更新器改为请求 `update/<兼容线>/v2.json`。
  2. **发过渡版当天**：在 [`build.py`](build.py) 将 `update_schema_version` 切至 `2` 后，构建脚本只会写出新的 `build/pages/update/<兼容线>/v2.json`（确保装上过渡版的玩家立即检查更新显示「已是最新」而非 `404`）；因此发布该过渡版时需在 `gh-pages` 分支中**手动最后更新一次旧 `update/<兼容线>/v1.json`**，使其指向该过渡版的 `downloadUrl` 与 `sha256` 并自此冻结。
  3. **后续版本与防断链**：过渡版刚发当天本身就是最新版，无需在 `v1.json` 写额外提示；待后续发出更高版本的 `v2` 正式版时，只更新 `gh-pages` 中的 `v2.json`，并在已冻结的 `v1.json` 的 `summary` 顶部补一句提示「`本版本为过渡更新，安装并重启后请再次检查更新`」，同时**长期保留过渡版 GitHub Release 中的 JAR 附件不删**。
  4. **多级跳板**：若未来再次升级协议（`v2 → v3`），按完全相同的单向接力方式递增，各代只认自身固定路径，不会循环。
- **不承诺永久自动兼容与退场**：若未来某次大改连旧安检本身都要打破（例如修改 `modid` 或包体超过 `20 MB`），可先单独发一个只更换更新器的最小过渡版，或直接放弃自动跳板；旧客户端会在更新页平稳退化至引导手动打开发布页下载，不破坏游戏启动与游玩。日后彻底停止支持某古早协议时，直接从 `gh-pages` 删除对应的旧 `update/<兼容线>/v<N>.json` 即可。

### 3.2 配置集中迁移（`ConfigStore`）

`config/GTNH-ClientTweaks.properties` 的版本判定、结构迁移、容错和原子写盘统一由 [`ConfigStore`](src/gtnhclienttweaks/config/ConfigStore.java) 负责：

- 配置层用 [StorageLayout](src/gtnhclienttweaks/config/StorageLayout.java) 读写布局枚举，合成站补丁从 [Layout.current](src/gtnhclienttweaks/station/Layout.java) 获取运行时布局。业务类只处理当前版本的配置，旧键兼容逻辑统一放在 `ConfigStore`。
- 新增配置键时提供合理默认值，并在启动加载时自动补齐写盘。
- 配置键改名或语义拆分时递增 `ConfigStore.CURRENT_VERSION`，在 `ConfigStore` 中新增对应迁移分支并清理废弃旧键。
- 单个键解析失败仅回退该键默认值，不能破坏其余配置；遇到高于当前版本的 `configVersion` 时只读使用、禁止覆盖或降级磁盘文件。
- 仅在本机加载时补全默认值。旧实例直导、ZIP 导出及导入统一复用 `ConfigStore.preferences`，仅传递来源明确保存且有效的偏好，禁止用来源缺失项的默认值覆盖目标。
- 升级前在配置目录备份原文件，成功写入后保留最近 3 份由当前机制生成的 `.upgrade-<UUID>.bak`。手动备份、旧命名备份、模组 JAR 及数据迁移备份独立管理。

#### 升级决策与交接

**如无必要，勿增实体。** 配置和目录共用下文的两代直升规则。遇到新需求，先用已知路径、已有字段和文件内容判断能否安全读取。只有出现可复现的歧义，才增加必须持久化的状态。普通发版不应导致配置重写、目录创建或历史数据归档。

本节是升级决策的维护入口。变更规则时，在同一轮更新此处的**现行行为、依据、下次触发条件、验证用例**和对应代码标记。旧决定由 Git 保留，其他手册只链接此处。接手时先核对本节、实际读写入口和测试。构建提醒只覆盖带约定声明的代码，不能代替对玩家文件的判断。

| 当前决定 | 依据及重新评估条件 |
| --- | --- |
| `mcmod.info` 的发行号决定兼容窗口和复查时间，运行时取 `BuildVersion.VALUE` | 同一兼容线内比较模组版本。发行号无法证明磁盘布局，玩家可能单独复制配置、恢复旧目录或回退 JAR。禁止从 JAR 文件名猜测历史来源。 |
| 保留整数 `configVersion=2`。配置中不另写 `modVersion`、`lastWrittenBy`，不引入 `dataVersion` | `0.2.0`、`0.3.3` 和 `0.4.0` 共用结构 2。`0.3.3` 会将缺失或非整数版本当成 0，重写配置并丢弃未知键，只有大于 2 的整数会触发只读。现在升到 3 会使回退用户无法编辑设置。 |
| 目录按实际内容识别，继续沿用 `ClientTweaksPaths` | 删除配置不等于全新安装。旧备份和新备份可能同时存在。导出 ZIP、恢复备份和更新清单分别按自己的格式读取，不能靠发行号推断。 |

**下一次出现不兼容的配置或目录变更时再决策**。先列出哪些公开版本仍会读写同一路径，验证直升、降级和恢复后混用。若发行号已足以统一判断，可复用 `ModVersion`，先核对兼容线，保留旧客户端需要的整数保护。只有全部必要步骤成功后才记录升级完成，重复执行须安全。移除旧保护前须用真实旧版读取样例验证，写明退回更早版本的影响。当前没有预定的切换或删除版本。

#### 兼容代码的复查与淘汰

1. 默认覆盖前两个已发布的正式次版本系列直升。例如 `0.4.x` 覆盖 `0.2.x`、`0.3.x`，`0.5.x` 覆盖 `0.3.x`、`0.4.x`。补丁、Dev、Beta、RC 均不额外占用窗口。下载量仅供参考。超出窗口后仍保留通用的同名有效值读取、默认值补全和高版本只读保护。禁止仅因版本久远重置配置。
2. 增删普通字段通过当前配置定义和白名单完成。字段改名、拆分、语义变化才引入专用转换。不要为每个 Dev 版本增加分支。新字段优先，旧键转换须在白名单过滤前完成，重复执行结果应一致。
3. 专用转换在 `ConfigStore` 中使用单行声明的 `private static void migrate名称(Properties p)`。注释注明来源版本、转换理由，声明紧上一行标记 `// CONFIG_REVIEW X.Y.Z`，使用计划复查的正式版号。为每个支持的旧结构保留脱敏样例，验证启动升级、直导、ZIP、混合新旧字段及回滚。
4. `build.py` 检查上述方法的标记。缺少或格式错误时构建失败。达到复查版本时开发构建提示，正式构建暂停。维护者须检查窗口内的版本是否仍可能原样留下旧配置，尤其是升级后未保存设置的情况。
5. 确认可淘汰后，同一提交删除转换、调用、标记及专用测试，保留通用测试，在正式版 [更新日志](CHANGELOG.md) 说明影响和升级路径。若仍需兼容，在方法注释写明延期依据并设定下一次复查版本。不得只修改日期绕过检查。

#### 历史升级路径表

**兼容代码可以删除，历史方案必须永久保留。** 本表按玩家手里的文件查找恢复办法。下列版本均属 GTNH `2.9` 线，模组版本省略 `2.9-` 前缀。`0.0.x`、`0.1.0` 当时尚无兼容线前缀。超出直升窗口不会按版本号强制重置配置或归档目录。只在需要找回旧数据时使用中间版本。

| 来源与识别方式 | 可用版本与支持状态 | 操作与限制 | 验证依据 |
| --- | --- | --- | --- |
| `0.0.1`、`0.0.2` 及未重存布局的 `0.1.0` 配置仍含 `balancedStorage` | 最后支持转换的正式版为 [0.3.3][history-033]。`0.4.0` 起移除 | 直升后在「客户端增强」核对合成站布局开关。若要自动转换，在副本中用 `0.3.3` 加载原配置。仅版本解析为 0 且无 `storageLayoutEnabled`、`storageLayout` 时转换 | `v2.9-0.3.3` 的 `ConfigStore.migrateLegacyStorage`，移除见 `c0830c5` |
| `0.2.0–0.2.1` 的 `gtnh-migration-exports/` | [0.3.3][history-033] 可读，`0.4.x` 保留，计划 `0.5.0` 停扫 | 停扫后手选仍受支持的 ZIP。若包内没有逐文件摘要，按下方 ZIP 行转存 | `v2.9-0.3.3` 的 `ClientTweaksPaths`，`3630936` 的 `testLegacyStorage` |
| `0.2.0–0.2.1` 的 `gtnh-migration-backups/` | [0.3.3][history-033] 可读，`0.4.x` 保留，计划 `0.5.0` 停扫 | 复制原实例并保留目录相对位置，在副本中打开「恢复备份」。此目录只在本实例扫描 | `3630936` 的 `testLegacyStorage` |
| `0.2.0–0.2.1` 无 `-v1` 后缀的备份，可能含 `added.tsv` | [0.3.3][history-033] 可读，`0.4.x` 保留，计划 `0.5.0` 停止恢复 | 即使在新目录中也按旧格式处理。仅在副本恢复，核对被覆盖或移除的文件，按需取回。不要直接改后缀 | `v2.9-0.3.3` 的 `MigrationBackup.restoreLegacy`，`3630936` 的 `testLegacyJournal` |
| `0.2.0–0.2.1` 导出的 `formatVersion=1` ZIP，清单无 `sha256` | [0.3.3][history-033] 可转存，`0.4.x` 保留，计划 `0.5.0` 停止导入无摘要包 | 在独立实例导入可信旧包，核对跳过项，再选中所需内容重新导出。用目标版试导入新包并核对结果。仅启动中间版本不会转换已有 ZIP | `v2.9-0.3.3` 的 `DataSource` 和 `MigrationEngine`，`0631a28` 的 `testLegacyZipReexport` 仅验证单个截图样例 |

[history-033]: https://github.com/Embrise/GTNH-ClientTweaks/releases/tag/v2.9-0.3.3

**维护规则**

1. 本表是长期记录。引入或发现影响公开版本的转换、路径或格式变化时补行。实施退场、延期或修正结论时在同一提交更新对应行，保留旧路径、原处理办法和变更依据。清空待办、删除代码和测试、切换兼容线时均不得删行或令历史步骤失去入口。
2. 区分可用版本、计划和实际退场。退场前在副本验证恢复或转存，补齐最后支持的完整正式版号、固定 Release 链接、首个停用版本、验证范围和结果。只有源码核对或样例测试时明确标注，不写成实机通过。引用历史代码和测试时注明标签或提交，避免只链接会被删除的文件。
3. 保持本节标题和 README 入口稳定。正式发布前从本表复核受影响的行，更新日志写明影响和可操作的处理步骤。历史版下载使用固定版本链接，定期核对可用性。链接失效时保留原版本号及依据，补充已验证的替代路径或注明不可用。不得依赖聊天记录或游戏内最近几版摘要。

#### 旧版兼容代码退场计划

**满足条件就当轮完成。** 复查版本是最迟检查时间。确认没有受支持的读写入口依赖某项专用逻辑后，立即验证并删除。能先完成的验证、文档和独立清理都在当前迭代完成，不等整批到期，不为转存另加一代。只有会破坏两代直升、造成数据损失或尚有可复现的技术阻碍时，才单独保留必要部分。

| 目标版本 | 保障直升 | 工作与通过条件 |
| --- | --- | --- |
| `0.4.x` | `0.2.x`、`0.3.x` | 本轮即提供旧备份恢复和无摘要 ZIP 转存。正式版预告下方四项退场计划，记录可用版本、下载位置以及在副本中操作的步骤。 |
| `0.5.0` | `0.3.x`、`0.4.x` | 开发开始即逐项清理，目标清零现有 `0.2.x` 专用分支。核对 `0.3.x`、`0.4.x` 样例和转存包可读，原件不变。确认新目录仅列出 `-v1` 备份，发现和手选 ZIP 均执行摘要要求。 |

`0.4.0` 已移除无兼容线的根目录 `update.json` 回退。[构建入口](build.py)要求发行号带兼容线，[VerifyUpdater](test/VerifyUpdater.java) 验证无法确定兼容线时不联网、不清理待恢复文件。有效版本继续请求本线 `v1.json`。

**每轮交接**

1. 新增专用分支时写明最后产生旧数据的正式系列、必需的缓冲期、预计删除版本和验证方法。若 `0.4.x` 最后写入旧格式，`0.5.x`、`0.6.x` 负责过渡，`0.7.0` 首次可删。无需为没有格式变化的版本追加转换。
2. 验收时分别测试干净安装、两代直升、从未打开过迁移页的连续升级、新旧混放和拒绝写入。恢复和转存只在副本中验证，保留原件。旧备份可能覆盖文件或依照 `added.tsv` 移除文件，不能要求玩家直接在正在使用的实例降级。转存受导入筛选与冲突保护影响，不承诺原样还原。
3. 删除后从实际入口复核，确认没有旧路径扫描、旧格式解析、专用提示或无调用的辅助方法。保留拒绝不受支持输入且原件不变的测试。通用的高版本只读、实例扫描排除、隐私检查、改名失败后重试和回滚继续保留。
4. 先更新[历史升级路径表](#历史升级路径表)，再从退场计划和过渡期清单移除已完成的待办。正式版更新日志保留适用范围和最后可用路径。未通过的项目只延期受阻部分，写明失败样例、缺少的验证和下次复查版本。仍有专用分支时不得标为清理完成。

#### 配置与目录过渡期

`0.4.0` 已移除 `0.0.1` 至 `0.1.0` 遗留的 `balancedStorage` 转换。`0.2.x` 和 `0.3.x` 均已在加载时转换该键。仅开发版使用的旧实例缓存路径也已退场。[更新日志](CHANGELOG.md) 已提醒从 `0.1.0` 或更早版本直升的玩家核对合成站布局开关。

**下一次复查为 `0.5.0`。** `0.2.0`、`0.2.1` 仍会生成下列旧数据，`0.4.x` 保障两代直升时仍需读取。旧目录和备份可能跨多次升级原样留存。旧格式仅维护必要修复，不扩展专用字段或界面。移除前确认有可用的恢复或转存路径。

| 对象 | 当前静默兼容 | 后续确认清理时 |
| --- | --- | --- |
| `gtnh-migration-exports/` | 在当前及同级实例发现旧 ZIP | 移除旧路径扫描，保留手动选取受支持的 ZIP |
| `gtnh-migration-backups/` | 仅在本实例列出并允许恢复 | 移除旧路径读取，保留新目录恢复功能 |
| 无 `-v1` 后缀的旧备份及可选 `added.tsv` | 两个根目录均可识别，恢复前提示覆盖风险 | 清单式备份继续要求校验。同步核对下列读写、界面和测试 |
| 缺少逐文件 `sha256` 的 v1 ZIP | 可在副本中导入可信包，核对所选文件后重新导出 | `0.3.0` 起已写摘要。移除无摘要读取，保留带摘要的 v1 ZIP 手选导入 |

- `ClientTweaksPaths` 旧路径用单行 `private static Path legacy名称(Path game)` 声明。`BackupTransaction` 的旧格式判定用单行 `static boolean isLegacy…(` 声明。紧上一行写 `// STORAGE_REVIEW X.Y.Z`。构建规则与 `CONFIG_REVIEW` 一致。见 [检查代码](tools/checks.py) 和 [独立复查测试](test/test_checks.py)。
- 退场时核对 `packageRoots`、`backupRoots` 和 `ArchiveDiscovery`。保留 `InstanceDiscovery`、`.gitignore` 与 `tools/privacy_check.py` 的历史目录排除规则，防止误扫描和误提交。
- 停止旧格式恢复时收紧 `BackupTransaction.list` 的后缀匹配，核对 `interrupted`、`isLegacy`、`restoreLegacy`、`JOURNAL`、`BackupInfo.legacy`、`BackupInspection.readLegacy`。同步检查 `DetailContent`、`PageCards` 和中英文 `opLegacy`、`cardLegacy`、`restore.legacy`。最后一个旧备份判定移除后，一并移除仅匹配该判定的构建检查和专用测试，保留通用复查能力。
- ZIP 摘要要求须单独核对，构建标记只覆盖前面三项。同步修改 [ArchiveDiscovery](src/gtnhclienttweaks/migration/source/ArchiveDiscovery.java) 的无摘要计数和 [DataSource](src/gtnhclienttweaks/migration/source/DataSource.java) 的可选校验。保留 CRC、大小和路径检查。缺摘要、摘要不全或不符时写入前拒绝。当前导出仍可能省略 `extraMods` 或 `modpackVersion`，继续按信息不足处理。
- [VerifyMigration](test/VerifyMigration.java) 中分别检查 `testLegacyStorage`、`testLegacyJournal`、`testLegacyZipReexport`，保留 `testStorageDiscovery`、新版恢复、带摘要 ZIP 的 CRC 检查和高版本只读测试。旧 ZIP 转存使用单个截图文件样例，不能推断整包无损。[VerifyMigrationScreen](test/ui/migration/VerifyMigrationScreen.java) 仅移除旧备份样例和对应分支，保留中断标记、恢复确认、滚动位置与双语布局测试。
- 保持轻量静默兼容，不额外添加过渡期界面提示。禁止自动搬运、删除或改写历史文件，不开发旧备份转换工具。
- 默认导出到 `clienttweaks/packages/`，允许自选路径。自动备份写入 `clienttweaks/backups/`。发现及预览不创建目录，不将工作目录打入迁移包。目录不引入版本号，文件格式按各自兼容性独立演进。

#### 跨代归档预案（未启用）

仅当窗口外数据确实无法安全沿用且需要重建时考虑启用。当前不创建归档目录，不自动重置。实施前须满足以下条件。

1. 在实例游戏根目录使用独立的 `GTNH-ClientTweaks.backup/`，与 `clienttweaks/` 同级。按可信来源版本和时间命名，来源不明用 `unknown`，同名不覆盖。按明确清单保存本模组需替换的原始文件及相对路径。排除归档自身、缓存、临时文件和链接，禁止递归打包整套实例或其他模组配置。玩家导出包、迁移备份、存档和未知文件原地保护。
2. 先写临时归档，逐项回读校验后原子发布，再提交新版数据。备份失败不得覆盖原件。多文件替换须能中断恢复，重复启动不得重复归档同一批数据。归档独立保留，不参与常规轮换。仅有 ZIP 不代表可安全重建整个目录。
3. 上线前用脱敏样例验证两代直升、跨代、版本不明、缺配置但目录存在、新旧混放、降级、磁盘写入失败、替换中断和再次启动。验证能手动取回原件，并在此处更新为实际行为和恢复步骤。

#### 玩家实例文件管理

- 仅在需要写入时创建目录或文件。临时文件在成功、失败和取消后及时清理，异常中断时保留恢复所需的数据，下次有机会时复查残留。
- 持久文件应有明确用途和保留策略。只清理能验证归属、已无用途的本模组文件，不按宽泛的扩展名清扫，不跟随符号链接，不碰玩家手动备份、存档、迁移备份或其他模组的数据。
- 更新先校验备份并原子替换，再尝试同步标准文件名。整理文件失败不能撤销成功的更新或破坏可启动的 JAR。验证中断、占用、冲突和多次更新后的文件状态。
- 首次加载发现同线标准名与实际版本不符时，正常退出后由独立进程修正。当次更新优先。Windows 文件占用时每隔 250 ms 最多重试 12 次，每次核对内容和目标。遇到目标冲突、内容变化或无法原子改名时放弃，不复制再删除。手动改名和跨线名称保持原样。
- 三类自动备份分别保留最近 3 份，互不抵扣。配置升级见上文。游戏显示首个界面后按本实例同线、文件名、摘要和 JAR 身份核对 `.rollback`。本地安装仅在替换成功后整理 `mods/.clienttweaks-install-*/` 内唯一的带摘要 `.bak`，复核 JAR 和摘要。两类 JAR 备份保留截止时间并列或无法确认的文件。历史无摘要副本、失败现场和混有其他文件的目录不清扫。
- `0.4.0` 的 [VerifyUpdater](test/VerifyUpdater.java) 已覆盖独立 JVM 退出修名、Windows 文件占用、连续替换和冲突保护。[安装脚本测试](test/test_install.py) 使用临时实例。待实机核对旧更新器直升、首次正常退出修名、连续更新、回退和自定义文件名。单独记录实机结果。

#### 迁移基础（0.2.2 开发成果并入 0.3.0，不单独发布）

| 迭代 | 范围与验收 |
| --- | --- |
| dev1（已实现） | 统一目录、默认导出、限定自动扫描范围，验证跨实例发现、旧备份恢复及到期检查 |
| dev2（已实现） | 校验 ZIP 清单和格式版本，覆盖旧 v1、无清单、未知版本、损坏及重复路径，确保拒绝时不写入 |
| dev3（已实现） | 完善备份元数据与恢复冲突保护，验证导入后被玩家改动的原有文件不会被静默覆盖 |
| dev4（自动化通过） | 已测中断回滚、并发写入保护、重试、暂存清理、导出到恢复全流程及双语界面。游戏内文件选择与恢复提示待实机验收 |
| dev5（已实现） | 旧目录静默兼容，保留配置与路径构建审查 |

#### 0.3.0 单人存档

- dev1–2 负责严格目录枚举和世界识别。按 `saves/<目录>/level.dat` 的 `Data.LevelName` 和 `LastPlayed` 展示。排除 NEI、会话锁、无法完整读取的世界和链接路径。显示名不能作为路径。
- dev3–4 支持跨实例及 ZIP 流式复制。按目录关联 `journeymap/data/sp` 和可选的 `TCNodeTracker/<目录>/nodes.json`，跳过共享的 `sp_world`。从 `data/visualprospecting.dat` 读取 `data.wId`，精确定位 server 和各玩家 client 缓存，不改玩家 UUID。
- dev5 预估世界空间，检查会话锁及源文件列表、大小和时间。旧游戏可能没有持续持锁，直接导入仍需玩家确认已关闭源实例。目录、显示名和矿脉 ID 在目标及本次批次内避重，必要时仅修改副本的原生元数据。
- 在实例暂存区写完后按目录原子移动，关联目录先于世界。多个目录不保证同时提交。异常时保留已发布目录，避免误删后续进度。普通文件备份和恢复不拆分世界。
- dev6 提供双语选择、确认与进度显示。常规检查运行 `python release.py`。额外设置环境变量 `CLIENTTWEAKS_LARGE_WORLD_TEST=1` 可验证 1 GiB 合成文件经 ZIP 往返的长度、尾字节及进度，临时目录需有足够空间。
- 待实机验证：在测试副本上检查实际进入世界、任务与维度、重名副本隔离、地图与矿脉识别、节点、文件选择及混合恢复。开发计划不授权发布或安装。

#### 迁移包与恢复规则

- ZIP 根目录必须包含 UTF-8 的 `gtnh-migration-manifest.json`（上限 16 MiB），`formatVersion` 为数字 1，`items` 为条目数组。模组版本 `modVersion` 仅记录来源。新增的 `sha256` 以文件相对路径为键，记录实际导出内容的十六进制摘要，排除清单自身。历史 v1 没有此字段时仍校验 CRC 与长度。摘要不证明来源可信。
- 打包结束后重新打开临时 ZIP 验证，确认导入时在写入前校验全部载荷。自选路径的临时 ZIP 与目标同目录，默认路径使用实例内的暂存目录。禁止扫描外部目录清除自选导出残留。
- 新备份目录名以 `-v1` 结尾。`manifest.json` 记录操作、时间、版本和变更列表，每项依次为相对路径、变更前和变更后 SHA-256（Base64，缺失用 `-`）。`manifest.sha256` 校验清单，`files/` 保存原文件。恢复前验证全部原件。旧备份沿用原文件与 `added.tsv`，恢复确认页须说明限制。
- 导入与恢复先暂存，再发布备份，逐文件复核并原子替换。成功写入 `complete`。失败时倒序撤销已落盘且内容未变的文件，回滚成功的记录保留 `rolled-back` 并从列表隐藏。没有完成标记的记录可由玩家在恢复页处理。恢复操作本身也创建备份。
- 额外资源只补缺失文件；暂存期间出现同名目标必须拒绝覆盖。含此类新增路径的备份清单使用 `formatVersion=2`（目录仍沿用受管理的 `-v1` 后缀），`ownedAdds` 是必需的所有权信息，旧客户端会拒绝恢复而非忽略保护字段；其余备份仍为格式 1。当前读取器同时支持历史格式 1，包括开发版曾使用可选 `ownedAdds` 的清单。不要降级后用旧客户端恢复含所有权锚的备份。 `added/` 保存用于证明本次发布归属的硬链接锚，而不是再复制一份内容。文件系统不能安全创建硬链接时终止并撤销当次操作；恢复时锚、身份或摘要不符则保留目标。删除目标后锚对应的历史内容仍随备份保留。旧清单原样兼容，不追溯添加此字段。
- 同一实例的导入、恢复和默认导出共用 `clienttweaks/temp/writer.lock`。持锁后仅清理带专用标记的暂存目录，跳过非本工具目录。不得为清理临时文件删除历史迁移包或备份。

### 3.3 数据迁移设计底线

- **零运行时绑定**：所有迁移、合并、备份恢复输出的目录与文件必须 100% 符合原模组原生格式，玩家在完成迁移后即便卸载 `GTNH-ClientTweaks`，地图、矿脉、书签、设置等仍可正常加载使用。
- **不破坏现有数据**：默认只勾选安全项目；高风险或冲突项需明确提示并要求人工逐项确认；合并不得破坏未选定项，不得强制拼接不同世界的数据。

### 3.4 客户端实例与整合包版本显示规范

- **统一入口**：所有拼接或展示实例名与整合包版本的代码统一调用 [`SourceInfo.formatPackOrigin`](src/gtnhclienttweaks/migration/source/SourceInfo.java)，禁止在界面或备份逻辑中自行拼接不同顺序的格式。
- **标准格式**：同时存在有效的实例名与整合包版本时，固定显示为 **`实例名 (GTNH x.y.z)`**（实例名在前，整合包版本置括号内，例如 `GTNH290 (GTNH 2.9.0)`）。
- **去重与兜底规则**：
  - 实例名与整合包版本在忽略大小写及多余连续空白后完全相同时，只显示一次（如 `GTNH 2.9.0`）；
  - 实例名回退为通用目录名（`.minecraft` 或 `minecraft`，不区分大小写）且存在整合包版本时，隐藏目录名仅显示整合包版本；
  - 仅有一方非空时直接显示该字段；双方皆空时返回空串，由调用方回退至「未知来源」或文件名。
- **适用场景**：迁移首页当前客户端、旧客户端选择列表标题、迁移包来源行、第 2 步 `来源 → 目标` 提示、第 3 步确认页来源/目标、导出完成页、备份记录 `sourceLabel` 及恢复确认页统一使用该格式；若详情面板已明确拆分为「客户端路径」等独立栏位且卡片标题已采用该格式，正文不再重复拼接。

### 3.5 界面文案与分隔符规范

- **禁止滥用中点 `·`（`\u00b7`）**：Minecraft 像素字体会将中点渲染为大片空白中的单像素圆点，视觉割裂；除 Markdown 原文列表符号解析（如输入正则 `[-*\u2022\u00b7]`）外，界面文本与语言文件中不得使用中点作为分隔符。
- **按语义选用自然标点或竖线**：
  - **名称 + 数量/状态**：使用括号（中文全角括号、英文或数字短标签可用半角空格+括号），例如 `个人设置与书签 (4/4)`、`功能开关（修改后需重启）`、`导出完成（写入 12 个文件）`；
  - **标签 + 内容**：使用冒号（中文全角冒号 `：`、英文半角冒号加空格 `: `），例如 `来源：GTNH284 (GTNH 2.8.4)`、`目标：GTNH293 (GTNH 2.9.3)`、`注意：由更新版本导出`；
  - **短句 / 统计并列**：使用自然逗号或 `listSep`（中文逗号/顿号），例如 `已选 8 项，源文件约 12.2 MB`、`3 个维度，12 个路标，4 张地图`；
  - **独立元信息字段或页头提示并列**：使用 ` | `，例如 `2026-12-15 12:07 | GTNH290 (GTNH 2.9.0)`、`GTNH284 (GTNH 2.8.4) → GTNH293 (GTNH 2.9.3)  |  勾选方框，点击名称展开`。

### 3.6 客户端界面设计与验收

从玩家要完成的操作出发。进入页面不移动鼠标，应能判断当前对象、主要操作、会不会写入或需要重启。悬停补充例子或细节，不承担唯一的风险提示。

| 场景 | 布局与交互约定 |
|---|---|
| 选项入口、增强设置 | 让出其他模组已占用的位置。开关用文字表达状态，互斥选择有可见标记。重置需确认，区分立即生效与重启生效。 |
| 迁移首页 | 和设置页共用标题、署名和按钮列。显示当前客户端；从旧客户端迁移和恢复备份各占一行，导出和导入并列。按钮之间不加分组标题或常驻说明。扫描进度或错误显示在「完成」上方，取消时按钮原位切换。 |
| 来源、勾选、确认与恢复 | 列表和详情可自绘。区分展开与勾选；空列表给出浏览或手动输入等可行操作。确认前显示来源、目标和覆盖范围，返回修改保留选择和滚动位置。最终按钮写明「确认导入」「确认恢复」等后果。 |
| 版本与更新 | 当前版本与检查结果分行，区分正式版与预发布版。未检查、检查中、已是最新、无清单和检查失败共用相同的标题、状态行和按钮坐标。出现更新说明或确认步骤时才按需展开。复查时不先收起已展开的区域，旧结果不能触发下载。 |

- **原版控件优先**：背景走游戏默认绘制，普通按钮由 `GuiButton` 绘制，包括悬停、禁用和文字。不要截图仿制、重画按钮表面或覆盖材质。首页复用 [UiChrome](src/gtnhclienttweaks/ui/UiChrome.java) 的白色标题、浅灰说明。双列优先用 150 + 10 + 150，单个操作一般宽 200，高 20，均为 GUI 像素。自绘列表、勾选框和进度不自动换肤，需保证对比度；成功、注意、失败必须有文字，不能只靠颜色。
- **等待和退出**：同一操作只显示一处进度。未知总量显示当前阶段；已知总量才画进度并附百分比或数量。短检查不显示来回移动的条。原位禁用重复操作；可取消的扫描在原返回位置提供取消，Esc 同义，取消后忽略迟到的结果。不可中断的写入不提供假取消。点击切页只触发一次；失败说明下一步，保留重试所需输入。
- **排版和语言**：中文与英文同时维护，遵循 3.4、3.5。按当前字体实测宽度，先压缩留白、换行或使用短文案，再截断次要信息；不可截掉确认动作、错误原因或用于区分来源的唯一信息。文字与按钮热区不重叠，列表滚动不带走导航。
- **验收**：对改动涉及的状态做前后对照。自动化覆盖中英文、320×240、732×386、1280×720、长名称、连续点击与返回；异步页面比较切换前后的控件坐标。实机按 4.3 验证缩放，并分别用默认资源和替换 GUI 纹理或字体的资源包核对普通、悬停、禁用、选中和长文本。没有实测的组合明确标为待验收，不能以桩测试代替。

---

## 4. 构建、测试与本地实例安装规范

### 4.1 代码目录结构

[ClientTweaks](src/gtnhclienttweaks/ClientTweaks.java) 注册客户端事件并初始化更新检查。[Plugin](src/gtnhclienttweaks/Plugin.java) 在启动时分别决定是否加载缩放和合成站补丁。设置页判断是否需要重启时，比较保存的开关与本次启动实际加载的补丁。

| 修改内容 | 源码入口 | 主要测试 |
|---|---|---|
| 设置保存与重置 | [ClientSettings](src/gtnhclienttweaks/ClientSettings.java) 负责应用设置，[ConfigStore](src/gtnhclienttweaks/config/ConfigStore.java) 负责配置读写与升级 | [VerifyPlugin](test/VerifyPlugin.java) |
| 界面缩放 | [ScalePatch](src/gtnhclienttweaks/scale/ScalePatch.java) 分派补丁，渲染和裁剪共用 [ScaleInstructions](src/gtnhclienttweaks/scale/ScaleInstructions.java) 的指令匹配方法 | [VerifyScale](test/VerifyScale.java) |
| 合成站布局 | [StationPatch](src/gtnhclienttweaks/station/StationPatch.java) 注入[合成站模板](template/CraftingStationGui.java)，[Panel](src/gtnhclienttweaks/station/Panel.java) 计算布局 | [VerifyStation](test/VerifyStation.java) |
| 数据迁移 | [MigrationEngine](src/gtnhclienttweaks/migration/transfer/MigrationEngine.java) 提供统一入口。ArchiveDiscovery 读取迁移包摘要，SourceScanner 收集项目并预览冲突，ImportSession 和 ArchiveWriter 分别执行导入与导出 | [VerifyMigration](test/VerifyMigration.java) |
| 迁移界面 | [MigrationScreen](src/gtnhclienttweaks/ui/migration/MigrationScreen.java) 管理页面和交互，[BackgroundJob](src/gtnhclienttweaks/ui/migration/BackgroundJob.java) 运行后台任务并传递进度和完成回调 | [VerifyMigrationScreen](test/ui/migration/VerifyMigrationScreen.java) |
| 在线更新 | [UpdateManager](src/gtnhclienttweaks/update/UpdateManager.java) 管理更新状态和菜单提示，[UpdateHttp](src/gtnhclienttweaks/update/UpdateHttp.java) 处理请求、重定向和下载进度，[UpdateFiles](src/gtnhclienttweaks/update/UpdateFiles.java) 校验更新文件，ApplierLauncher 启动独立替换进程 | [VerifyUpdater](test/VerifyUpdater.java) |

维护时注意以下几处跨功能行为：

- **保存设置**：更改单个开关或布局时，先读最新配置再写入改动，避免覆盖视频设置刚保存的缩放档位。布局在写入成功后立即应用，恢复默认设置时保留缩放档位。
- **迁移导入**：新增数据类型时，沿用 [BackupTransaction](src/gtnhclienttweaks/migration/transfer/BackupTransaction.java) 的暂存与提交机制。各类数据共用一次导入事务，完成存档复核后再统一提交。
- **扫描与取消**：在读取大量文件的循环中调用 [MigrationProgress.checkCancelled](src/gtnhclienttweaks/migration/MigrationProgress.java)，让后台任务及时响应取消。界面在主线程处理当前任务的结果。
- **版本与校验**：迁移和更新共用 [ModVersion](src/gtnhclienttweaks/common/ModVersion.java) 和 [Sha256](src/gtnhclienttweaks/common/Sha256.java)。改动版本比较或摘要规则时，同时验证迁移包和更新文件。

编译桩位于 [`test/stubs/`](test/stubs/)，验证套件位于 [`test/`](test/)，交互式布局预览源码位于 [`template/`](template/) 与 [`template/preview.html`](template/preview.html)。

#### 迁移代码导航

| 目录 | 职责 |
|---|---|
| [source/](src/gtnhclienttweaks/migration/source/) | DataSource 统一读取目录和迁移包。LauncherMetadata 限制元数据读取范围，SourceInfo 处理版本和来源标签，ArchiveDiscovery 枚举迁移包 |
| [transfer/](src/gtnhclienttweaks/migration/transfer/) | MigrationPreview 生成预览并在执行前复核。MigrationEngine 编排扫描、导入与导出，ExportDestination 校验目标，BackupTransaction 和 StagingArea 管理备份与暂存，BackupInspection 只读汇总备份内容 |
| [discovery/](src/gtnhclienttweaks/migration/discovery/) | 实例识别、磁盘查找与已知客户端缓存 |
| [settings/](src/gtnhclienttweaks/migration/settings/) | VanillaOptions 校验原版设置和按键，SettingsSnapshot 保存设置原件。个人偏好与常用单人玩法规则在这里预览和合并 |
| [pack/](src/gtnhclienttweaks/migration/pack/) | 读取官方基准（`packs.json`）、只读扫描 JAR、对比实例及可选 ZIP 清单 |
| [merge/](src/gtnhclienttweaks/migration/merge/) | 独立处理矿脉、地图、灵气节点、NEI 和服务器列表 |
| [model/](src/gtnhclienttweaks/migration/model/) | MigrationSelection 统一单项、分组、预设、文件字段与附属数据的选择命令；ItemSelection 管理单项状态与稳定风险类型；MigrationPlan 冻结所选数据并携带独立确认许可，MigrationPreview 在执行入口核对来源、目标、模式与权限；ScanCoverage 分开记录分类状态与每分类、相对路径的扫描观测（失败、相同），成功项仍可选但不能隐藏同组失败 |
| [ui/migration/](src/gtnhclienttweaks/ui/migration/) | MigrationScreen 负责页面切换和输入，TaskActivity 管理任务生命周期和进度，PageLayout 管理页面布局和卡片滚动，PageCards 生成风险、备份和完成卡片，ItemList 统一选择页和确认页的树展开、可见节点、滚动列表与详情检视，ExportForm 处理导出路径校验与完成摘要，SelectionTree 组织选择树，ReviewRows 按 MigrationPlan 生成确认列表，DetailContent 生成摘要和详情，DetailRenderer 负责详情排版和绘制，ModCheckRows 显示检查及风险确认 |

[migration/](src/gtnhclienttweaks/migration/) 根目录仅保留路径约定和进度控制。业务包不能依赖界面包，包之间保持单向依赖。界面负责玩家交互，导入导出统一通过已复核的预览执行。构建时由 [test_migration_packages.py](test/test_migration_packages.py) 检查依赖方向和界面写入入口。

额外模组检查独立于可勾选的迁移项，不能进入文件写入或恢复流程。直接读取实例时只检查 `mods/` 与 `mods/1.7.10/` 中的 JAR 和 `.jar.disabled`。按 SHA-256 识别原版文件，按 Mod ID 集合对比其他文件；无 `mcmod.info` 但双方哈希一致的文件标记为相同。`Inventory` 每次扫描重新计算 JAR 的 SHA-256 摘要，并按文件内容哈希校验进程内存中的有上限 LRU 元数据缓存（不落盘），防止大小与修改时间未变的替换返回旧结果。ZIP v1 可选的 `extraMods` 仅供展示，最多 256 个文件、1024 个 ID。来源版本未知时清单可能包含官方模组。清单缺失、无效、扫描不完整或存在待确认模组时不能视为兼容证明；导入单人存档前若存在缺失、禁用、扫描不完整或待确认的来源额外模组，均须单独确认风险。

执行前按确认时的选择复核数据。设置文件与 `servers.dat` 逐字节比对来源原件，导入时也比对目标原件。导入资源包顺序时复核涉及的资源包是否仍可用。其他普通来源文件比对是否存在、大小和修改时间。单人存档另行检查文件树和会话锁，导入时还会复核模组清单。扫描中遇到无法读取或解析的数据时，保留可用条目，并在选择页显示具体的失败原因和相对路径。

#### 官方客户端基准

[tools/versions.txt](tools/versions.txt) 按升序列出已确认的兼容范围，构建脚本从首尾版本生成更新清单的 `gtnhRange`。日常构建直接读取已提交的 [packs.json](assets/gtnhclienttweaks/packs.json)。新增支持版本时先按 3.1 节验证，再将全部对应的 Java 17–26 原版 ZIP 放入同一目录，使用 Python 3.10+ 和 JDK 17+ 运行以下命令。

```bash
python tools/packs.py "<官方客户端 ZIP 目录>"
python release.py
```

生成器完整读取所有指定版本后才替换资源。相同模组文件共享一份摘要记录，相同配置共用一个值，变化的值按版本记录。`packs.json` 统一记录 Forge 个人偏好默认值、Angelica 画质字段（`javap` 提取并核对基础与 Java 17 构造器）、模组摘要，以及「单人玩法规则」（`Category.CUSTOM_CFG`，默认不勾选）的 8 个常用整合包 `.cfg` 白名单键（28 项，避免扫描全量配置或误抓模组运行时回写的版本戳）。遇到未识别的结构应核实来源。审查资源差异时检查各版本 JAR 数、核心模组身份、配置字段和各版本间的变化。原包与客户端实例都不提交。

迁移字段必须先通过原生格式、类型及允许范围检查。基准只过滤已允许的字段，不能扩大可写范围。对具备原包基准的模组设置，来源值等于默认值或版本无法核实时跳过。按键、原版选项、NEI、JourneyMap 和本模组的显式偏好独立处理。预览以实际合并函数在内存中的输出为准。新增设置时同时检查直导、ZIP、重复导入、目标缺失、字段类型变化及恢复行为。

### 4.2 构建依赖与命令

准备 Python 3.9+ 与 JDK 17+，确保命令行可执行 `python`、`java` 与 `javac`。将 [`build.example.json`](build.example.json) 复制为本地忽略文件 `build.local.json` 并配置路径（同名环境变量优先，Windows 路径可使用正斜杠）：

| 配置项 | 所需文件或目录 |
|---|---|
| `GTNH_SERVER` | GTNH 服务端根目录，包含 Forge universal JAR 与 `libraries` 下的 LaunchWrapper 1.12 |
| `GTNH_ASM` | 包含 ASM 9.9.1 各模块 JAR 的目录（如启动器的 `libraries/org/ow2/asm`，会递归搜索） |
| `GTNH_SRG_DIR` | RetroFuturaGradle 缓存目录，包含 `srg_merged_minecraft.jar` 与 `recompiled_minecraft-1.7.10.jar` |
| `GTNH_PACK` | 目标 GTNH Java 17–26 客户端 ZIP 文件，或包含 `mods/` 的实例目录 |

根目录保留构建、安装和发布三个命令入口。内部检查、预览生成、基准提取和发行说明解析集中在 [tools/](tools/)。

推送和 PR 会触发 [CI](.github/workflows/ci.yml) 的三项独立检查。无需配置本地游戏依赖即可在仓库根目录复现。

| 检查 | 本地命令 | 范围 |
|---|---|---|
| Privacy | `python tools/privacy_check.py history` | 扫描当前提交可达的历史文件，需完整克隆 |
| Source checks | `python build.py --check-sources` | 校验版本格式、中英文语言键与占位符、Java 硬编码中文、迁移复查标记和整合包基准数据 |
| Python tests | `python -m unittest discover -s test -p "test_*.py" -v` | 运行 Python 工具测试 |

CI 未编译 Java 或运行游戏兼容性测试。源码改动提交前仍须运行完整的 `python build.py`，其中包含工作区隐私检查、上述源码检查和 Python 测试。

运行本地构建、预览与发布模拟检查需要 Node.js 和 Git。此命令不会发布版本。

```bash
python release.py
```

其中 `python build.py` 构建脚本会编译核心模组与补丁，并依次执行 `VerifyScale`、`VerifyStation`、`VerifyMigration`、`VerifyUpdater` 与 `VerifyPlugin` 测试，全部通过后生成：
- `build/GTNH-ClientTweaks-<版本号>.jar`
- `build/GTNH-ClientTweaks-<版本号>-update.json`
- `build/GTNH-ClientTweaks-<版本号>-preview.html`
- `build/pages/index.html`（可用 `node test/preview.js` 验证，正式发布时同步至 `gh-pages` 分支根目录）
- `build/pages/update/<兼容线>/v<N>.json`（正式版或传入正式基线与文案的预发布构建生成，如 `build/pages/update/2.9/v1.json`，发布时同步至 `gh-pages` 分支 `update/` 下；源码分支中的 `docs/images/` 仅保留 README 配图）

### 4.3 实机验收与本地实例安装策略

- **缩放与渲染实机验收**：涉及缩放或布局渲染修改时，应在游戏中切换 `3×`、`3.5×`、`4×` 及窗口分辨率，实际核对世界加载画面、箱子标题栏、槽位格线、NEI/ModularUI 裁剪区与 Angelica HUD。
- **不自动同步本地游戏实例**：每次构建或提交完成后，**不要**自动把 `build/` 产物复制到用户的 PrismLauncher / MultiMC 实例目录，仅在用户明确指定安装目标实例时执行替换。
- **一键安装工具**：在 `build.local.json` 配置 `GTNH_INSTANCES`（见 `build.example.json`）后，可直接运行 `python install.py <实例标识...>`（如 `python install.py 293`、`python install.py --list`）一次完成目标实例进程检查、旧版替换与校验。
- **替换实例前检查**：确保目标游戏实例已完全关闭（避免 Windows 文件锁占用旧 JAR），移除旧版本后放入新版，确认 `mods/` 下仅保留一个 `GTNH-ClientTweaks-*.jar` 并核对 SHA-256 校验值。

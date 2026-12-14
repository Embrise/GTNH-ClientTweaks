# 开发与贡献规范

本文档记录 `GTNH-ClientTweaks` 项目的 Git 提交规范、版本号与发布流程、配置与迁移维护约定，以及本地构建与验证标准。

## 提交身份与隐私

- 使用贡献者本人确认的 Git 身份。AI 助手沿用维护者指定的仓库级身份，缺失或不一致时先询问，禁止自行改用匿名占位身份或修改全局配置。
- 测试使用虚构玩家、世界编号、示例域名和文档专用地址。真实样本须先脱敏，禁止提交原始账号标识、服务器地址、私人路径、密钥及游戏数据。
- 提交前检查暂存区差异和新增文件，截图需检查聊天、玩家名、坐标、地址及元数据。

## 1. Git 提交与协作规范

### 1.1 及时提交原则

- 每完成一个明确的功能迭代（`devN`）、问题修复、重构或文档整理，并在验证通过后**立即提交**（按需推送到远程），不要把已完成的改动长期遗留在工作区。
- 多人或多助手协作前，先检查仓库状态，避免在同一工作区互相覆盖改动：

```bash
git status --short
git log -n 5 --oneline
```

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
- 同一轮未交付的修复重编沿用当前 `devN`；纯文档或注释/规范修改**无需**递增 `devN`。
- 开发阶段构建：
  - `README.md` 顶部保持显示最新**正式版**号；
  - 不向 [`CHANGELOG.md`](CHANGELOG.md) 添加条目；
  - 不创建 Git Tag，不发布 GitHub Release；
  - 不生成 `build/pages/update/<兼容线>/v<N>.json`，也不向 `gh-pages` 推送更新清单。

#### 一份文案生成游戏摘要和 GitHub 正文

正式版读取 `CHANGELOG.md` 顶部当前版本章节，Beta 和 RC 通过 `--notes` 读取单个版本的 Markdown 文件。两者都用三级标题分段，例如

```markdown
### 更新内容

- 下载 Beta 或 RC 前统一显示确认页，防止双击误下载。
- 下载失败后，「打开发布页」会跳转到本次下载的版本。

### 补充说明

确认按钮约 0.6 秒后可用。按 Esc 可以取消。
```

- 游戏内的 `summary` 依次收录「更新内容」「新增」「优化」「修复」下的所有非空行，每条写一行。请用简明文字，链接只保留文字，行内代码去掉反引号。没有有效更新内容时构建失败。旧版无标题的纯文本预发布摘要仍可使用，全文同时用于两处。
- GitHub 正文保留整个版本的 Markdown，包括开头介绍、补充说明和安装说明。使用本次生成的 `*-release.md` 发布，发布前对照 `*-update.json` 检查。需要修改时编辑源文件并重新构建，GitHub 网页编辑不会回写清单。

#### 可选的 Beta 与 RC

发布类型、目标版本及编号由维护者明确指定。Beta 用于公开测试，RC 用于候选发布验证，两个阶段均可跳过。预发布使用 `<兼容线>-<X.Y.Z>-betaN` 或 `-rcN`，N 从 1 起按数字比较。同一目标版本按 `dev < beta < rc < 正式版` 排序。可从 `2.9-0.2.1-beta2` 直接升到 `2.9-0.3.0-beta3`。准备下一次预发布时可使用 `-beta3-dev1` 或 `-rc1-dev1`，此类构建仍遵守开发版规则。

更新清单沿用 v1，根节点始终为最新正式版，`prerelease` 最多存一份可选预发布信息。正式版玩家只收到正式版更新提醒，已安装预发布或开发版的玩家还会收到更新的兼容预发布版提醒。每次下载预发布版都需手动选择并确认，已安装 Beta 或 RC 也一样。预发布版必须高于当前版本和清单中的正式版，并独立检查依赖。旧版 2.9-0.2.0 忽略扩展字段，首次体验需手动安装支持此功能的版本。

1. 保留 README 最新正式版号及正式 CHANGELOG。在 `releases/<完整版本号>.md` 编写并随源码提交本次预发布正文，从当前线上同兼容线的 gh-pages 取得最新 `v1.json`，不要用旧构建重新生成正式包信息。
2. 修改 mcmod.info 后运行 `python build.py --stable-manifest build/published-v1.json --notes releases/<完整版本号>.md` 和 `node test/preview.js`。不传清单时仅构建本地预发布包，不更新 Pages 清单。核对 `build/pages/update/<兼容线>/v1.json` 除 `prerelease` 外的内容与线上一致。单包的 `*-update.json` 不可直接作为预发布 Pages 清单。
3. 获得发布指令后按完整版本号提交并推送源码和 Tag，用构建生成的 `build/GTNH-ClientTweaks-<完整版本号>-release.md` 作为 GitHub Pre-release 正文、上传本次构建的 JAR，核对下载与 SHA-256 后再推送合并后的 Pages 清单。撤回时只移除 `prerelease`。正式发布时构建会生成仅含正式版的清单。

### 2.2 正式发布

准备发布正式版时按以下清单执行：

1. 将 [`mcmod.info`](mcmod.info) 的 `version` 移除全部开发或预发布后缀（例如 `2.9-0.2.0-dev25` → `2.9-0.2.0`）。
2. 更新 [`README.md`](README.md) 顶部与对应说明中的最新正式版号及功能状态。
3. 对照上一个正式版，按 **新增 / 优化 / 修复** 汇总本轮最终生效的变化，写入 [`CHANGELOG.md`](CHANGELOG.md) 顶部 `## <兼容线>-<X.Y.Z> — YYYY-MM-DD`。
4. 按第 3.2 节复查配置兼容期限（以 `<X.Y.Z>` 判定），运行 `python build.py` 与 `node test/preview.js`，确认全部编译与测试通过，`build.py` 会在 `build/pages/` 下同步生成 `index.html` 与正式版 `update/<兼容线>/v<N>.json`。
5. 在当前兼容线源码分支（如 `2.9`）按 Conventional Commits 规范提交发布改动（例如 `chore(release): 发布 2.9-0.2.0`），并为同一提交创建 `v<兼容线>-<X.Y.Z>` 标签（此时先不要更新 `gh-pages`）：

```bash
git commit -m "chore(release): 发布 2.9-0.2.0"
git tag v2.9-0.2.0
```

6. **严格按以下顺序推送与发布（先推源码分支与 Tag 并上传 Release 附件，再更新 `gh-pages`）**：
   1. 先推送源码分支与发布标签到远程：`git push origin 2.9 v2.9-0.2.0`（仅发布源码与标签，不会修改 GitHub Pages 线上清单）。
   2. 在 GitHub 上基于刚推送的 `v2.9-0.2.0` 标签创建 Release，使用本次构建的 `build/GTNH-ClientTweaks-2.9-0.2.0-release.md` 作为正文，上传 `build/GTNH-ClientTweaks-2.9-0.2.0.jar` 并发布，确认下载链接可访问。
   3. 最后更新并推送 `gh-pages` 分支：通过临时 worktree（或切换分支）将 `build/pages/index.html` 与 `build/pages/update/<兼容线>/v<N>.json` 复制到 `gh-pages` 根目录对应路径，确认无隐私信息与多余文件后提交（若因孤儿分支不含 `.githooks/` 触发提交钩子报错，可在确认内容安全后使用 `git -c core.hooksPath= commit`）并执行 `git push origin gh-pages`，触发 GitHub Pages 部署新版 `update/<兼容线>/v<N>.json` 与 `index.html`。

> **为什么必须先发 Release 再推 `gh-pages`**：模组启动时请求 GitHub Pages 上的 `update/<兼容线>/v<N>.json`（随 `gh-pages` 分支部署），而其中的 `downloadUrl` 指向 GitHub Release 附件（`releases/download/v<兼容线>-<X.Y.Z>/GTNH-ClientTweaks-<兼容线>-<X.Y.Z>.jar`）。如果先推送 `gh-pages` 再建 Release，GitHub Pages 会立刻向所有在线客户端广播新版本，导致玩家在上传完成前的窗口期内点击「下载更新」拿到 `404`。先推源码与 `v<兼容线>-<X.Y.Z>` 标签并待 Release 附件就绪后再推 `gh-pages`，可确保新版本一上线就能正常下载。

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

- `Layout`、`Scale` 等业务类只读写当前版本键，禁止在业务代码中散落旧键兼容逻辑。
- 新增配置键时提供合理默认值，并在启动加载时自动补齐写盘。
- 配置键改名或语义拆分时递增 `ConfigStore.CURRENT_VERSION`，在 `ConfigStore` 中新增对应迁移分支并清理废弃旧键。
- 单个键解析失败仅回退该键默认值，不能破坏其余配置；遇到高于当前版本的 `configVersion` 时只读使用、禁止覆盖或降级磁盘文件。
- 仅在本机加载时补全默认值。旧实例直导、ZIP 导出及导入统一复用 `ConfigStore.preferences`，仅传递来源明确保存且有效的偏好，禁止用来源缺失项的默认值覆盖目标。
- 升级前在配置目录备份原文件，成功写入后保留最近 3 份由当前机制生成的 `.upgrade-<UUID>.bak`。手动备份、旧命名备份、模组 JAR 及数据迁移备份独立管理。

#### 兼容代码的复查与淘汰

1. 默认覆盖最近两个正式次版本系列的直升路径，按正式版计算，补丁版和 Dev 迭代不单独占用窗口。发布 0.2.x 时覆盖 0.0.x、0.1.x，发布 0.3.x 时复查 0.0.x。超出窗口后仍保留通用的同名有效值读取、默认值补全和高版本只读保护。
2. 增删普通字段通过当前配置定义和白名单完成。字段改名、拆分、语义变化才引入专用转换。不要为每个 Dev 版本增加分支。新字段优先，旧键转换须在白名单过滤前完成，重复执行结果应一致。
3. 专用转换在 `ConfigStore` 中使用单行声明的 `private static void migrate名称(Properties p)`。注释注明来源版本、转换理由，声明紧上一行标记 `// CONFIG_REVIEW X.Y.Z`，使用计划复查的正式版号。为每个支持的旧结构保留脱敏样例，验证启动升级、直导、ZIP、混合新旧字段及回滚。
4. `build.py` 检查上述方法的标记。缺少或格式错误时构建失败。达到复查版本时开发构建提示，正式构建暂停。维护者须检查窗口内的版本是否仍可能原样留下旧配置，尤其是升级后未保存设置的情况。
5. 确认可淘汰后，同一提交删除转换、调用、标记及专用测试，保留通用测试，在正式版 [更新日志](CHANGELOG.md) 说明影响和升级路径。若仍需兼容，在方法注释写明延期依据并设定下一次复查版本。不得只修改日期绕过检查。

当前 `migrateLegacyStorage` 兼容 0.0.1、0.0.2 及沿用旧文件的 0.1.0，首次复查定于 0.3.0。届时若仍支持未保存过布局的 0.1.0 直升，应延期至 0.4.0 复查。

### 3.3 数据迁移设计底线

- **零运行时绑定**：所有迁移、合并、备份恢复输出的目录与文件必须 100% 符合原模组原生格式，玩家在完成迁移后即便卸载 `GTNH-ClientTweaks`，地图、矿脉、书签、设置等仍可正常加载使用。
- **不破坏现有数据**：默认只勾选安全项目；高风险或冲突项需明确提示并要求人工逐项确认；合并不得破坏未选定项，不得强制拼接不同世界的数据。

---

## 4. 构建、测试与本地实例安装规范

### 4.1 代码目录结构

```text
src/gtnhclienttweaks/
├── ClientTweaks.java, Plugin.java   # Forge @Mod 入口与 FML CorePlugin
├── config/                          # ConfigStore：配置版本管理、迁移、容错与原子写盘
├── codec/                           # NbtIo、MiniJson：无第三方依赖 NBT 与 JSON 编解码
├── scale/                           # Scale、GuiPixels、ScalePatch、RenderPatch、ClipPatch
├── station/                         # Layout、Panel、StationPatch
├── migration/                       # MigrationItem、MigrationPolicy、DataSource、DataMergers、MigrationEngine、PersonalSettings、ExtraFiles、MigrationBackup
├── update/                          # UpdateApplier、UpdateVersion、UpdateManifest、UpdateManager
└── ui/                              # UiChrome、DesktopActions、MenuHook、SettingsFactory 及各配置/工具界面
```

编译桩位于 [`test/stubs/`](test/stubs/)，验证套件位于 [`test/`](test/)，交互式布局预览源码位于 [`template/`](template/) 与 [`preview.html`](preview.html)。

### 4.2 构建依赖与命令

准备 Python 3.9+ 与 JDK 17+，确保命令行可执行 `python`、`java` 与 `javac`。将 [`build.example.json`](build.example.json) 复制为本地忽略文件 `build.local.json` 并配置路径（同名环境变量优先，Windows 路径可使用正斜杠）：

| 配置项 | 所需文件或目录 |
|---|---|
| `GTNH_SERVER` | GTNH 服务端根目录，包含 Forge universal JAR 与 `libraries` 下的 LaunchWrapper 1.12 |
| `GTNH_ASM` | 包含 ASM 9.9.1 各模块 JAR 的目录（如启动器的 `libraries/org/ow2/asm`，会递归搜索） |
| `GTNH_SRG_DIR` | RetroFuturaGradle 缓存目录，包含 `srg_merged_minecraft.jar` 与 `recompiled_minecraft-1.7.10.jar` |
| `GTNH_PACK` | 目标 GTNH Java 17–26 客户端 ZIP 文件，或包含 `mods/` 的实例目录 |

运行构建与全部校验：

```bash
python build.py
```

构建脚本会编译核心模组与补丁，并依次执行 `VerifyScale`、`VerifyStation`、`VerifyMigration`、`VerifyUpdater` 与 `VerifyPlugin` 测试，全部通过后生成：
- `build/GTNH-ClientTweaks-<版本号>.jar`
- `build/GTNH-ClientTweaks-<版本号>-update.json`
- `build/GTNH-ClientTweaks-<版本号>-preview.html`
- `build/pages/index.html`（可用 `node test/preview.js` 验证，正式发布时同步至 `gh-pages` 分支根目录）
- `build/pages/update/<兼容线>/v<N>.json`（仅正式版生成，如 `build/pages/update/2.9/v1.json`，发布时同步至 `gh-pages` 分支 `update/` 下；源码分支中的 `docs/images/` 仅保留 README 配图）

### 4.3 实机验收与本地实例安装策略

- **缩放与渲染实机验收**：涉及缩放或布局渲染修改时，应在游戏中切换 `3×`、`3.5×`、`4×` 及窗口分辨率，实际核对世界加载画面、箱子标题栏、槽位格线、NEI/ModularUI 裁剪区与 Angelica HUD。
- **不自动同步本地游戏实例**：每次构建或提交完成后，**不要**自动把 `build/` 产物复制到用户的 PrismLauncher / MultiMC 实例目录，仅在用户明确指定安装目标实例时执行替换。
- **替换实例前检查**：确保目标游戏实例已完全关闭（避免 Windows 文件锁占用旧 JAR），移除旧版本后放入新版，确认 `mods/` 下仅保留一个 `GTNH-ClientTweaks-*.jar` 并核对 SHA-256 校验值。

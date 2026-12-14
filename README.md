# GTNH-ClientTweaks

[打开交互预览](https://embrise.github.io/GTNH-ClientTweaks/) · [正式版下载](https://github.com/Embrise/GTNH-ClientTweaks/releases/latest) · [更新日志](CHANGELOG.md) · [开发与提交规范](CONTRIBUTING.md)

当前正式版 **0.1.0**。面向 GT New Horizons 的非官方客户端辅助模组，提供 3.5× 界面缩放与渲染修正、合成站储物布局重构，以及（开发版中的）零绑定数据迁移、备份恢复与游戏内检查更新。

> 本项目与 GTNH 团队、Mojang 和 Microsoft 无隶属关系。在线预览由 `gh-pages` 分支托管，可能包含尚未正式发布的功能。

## 适用范围与安装

- **已实测客户端**：GTNH `2.9.0–2.9.3`（Java `17–26`；仅对已实测版本做兼容保证，同系列更高小版本不预先硬拦截）
- **目标模组基线**：Angelica `>= 2.2.43`（实测至 `2.2.53`）、TConstruct `>= 1.14.123`（实测至 `1.14.126`）、BetterQuesting `>= 3.8.92`（实测至 `3.8.96`）、BogoSorter `>= 1.3.55`（实测至 `1.3.57`）
- **安装方式**：退出游戏后，将新版 JAR 放入客户端 `mods/` 目录并移走旧版，确保只保留一个 `GTNH-ClientTweaks` JAR。无需修改服务端或存档。
- **升级与验证**：从 `0.0.x` 或 `0.1.0` 开发版升级至 `0.1.0` 可直接沿用原配置；启动后可在模组列表中搜索 `GTNH-ClientTweaks` 核对版本号。

---

## 功能与使用

### 快捷设置入口与快捷键

从 **0.2.0 开发版** 起，「选项」中并排提供「客户端增强设置...」和「数据迁移与备份...」。进入世界或服务器后，迁移按钮会置灰。客户端设置也可在模组列表搜索 `GTNH-ClientTweaks` 点击 `Config` 进入，或在控制设置中搜索「打开客户端增强设置」绑定游戏内快捷键（默认未绑定）。

设置页采用单页风格，**点击即保存**：

- 全新安装默认关闭 3.5× 缩放增强，开启合成站布局增强。开关需重启游戏生效，关闭后保留偏好。恢复默认设置只重置本页开关和布局。
- **合成站储物布局**：四选一即时生效（重新打开合成站即可看到变化）；`3.5×` 缩放请在游戏原生「视频设置」中调整。
- **检查更新** 可查看可用版本，应用更新前请先退出世界或服务器。

### 3.5× 界面缩放与渲染修正

- **缩放档位**：保留自动与整数档，在 `3×` 与 `4×` 之间新增 `3.5×`（窗口需至少 `1120×840` 才会显示该档位）。统一在游戏「视频设置」中调整，手动编辑配置文件后需重启生效。
- **贴图与投影修正**：`3.5×` 下加载画面按实际窗口宽高输出；任务书平铺贴图采样范围略向内收，减少边缘杂色；游戏界面与 Angelica HUD 投影平移 `1/8` 物理像素，降低格线错位与贴图串色；NEI 滚动区与 ModularUI 按裁剪矩形两端取整。整数档沿用原生投影与输出尺寸。

### 合成站储物布局与在线预览

[在浏览器中试用四种布局](https://embrise.github.io/GTNH-ClientTweaks/)，可自由切换窗口尺寸、缩放、容器预设并查看两侧 NEI 可用列数。具名预设使用默认库存名，标题高度按匠魂 `1.14.123` 的 `10` 个逻辑像素计算。

| 模式 | 配置值 | 适用场景 |
|---|---|---|
| 倒 U 形 · 自适应（默认） | `ADAPTIVE` | 小箱保持紧凑，按两侧 NEI 可用空间自动决定是否展开 |
| 倒 U 形 · 对称 | `SYMMETRIC` | 沿用 `0.0.2` 策略，超过 60 格且放得下时直接展开，左右等宽 |
| 原版镜像 | `MIRROR` | 将原版储物区移至右侧，保留格子顺序和文字方向 |
| 原版 | `ORIGINAL` | 使用匠魂原布局，保留关联库存的整理按钮 |

![合成站连接 200 格箱子，顶部 4 排储物格，左右各 6 列，中间是合成区和玩家背包](docs/images/crafting-station.png)

<details>
<summary>展开查看自适应判定与倒 U 形排布细节</summary>

1. **自适应策略（`ADAPTIVE`）**：按原版面板边界估算两侧可容纳的 NEI 整列数（左侧扣除书签分组栏）。若较窄一侧仍能保留至少 `5` 列且达到空闲列数的一半（向下取整），则维持原版布局；空间不足时，仅当倒 U 形能增加至少一列、满足匠魂书签最小列数且不新增滚动条时才切换。例如默认书签设置、逻辑尺寸 `732×386` 下，带标题 `81` 格金箱用优化 L 形，`200` 格箱子用倒 U 形；逻辑尺寸放大到 `1280×720` 时，`200` 格箱子也会保留原版。
2. **优化 L 形**：空间允许且不增加原版面板宽度时，`72` 格钢箱/银箱排成顶部 `14×2` + 左下 `4×11`，`81` 格金箱排成顶部 `13×2` + 左下 `5×11`，避免末行单独一格（经典模式不变）。
3. **倒 U 形排布**：保持合成站与玩家背包位置不变，所有缩放档位共用同一套计算。按顶部、左下、右下依次排列，宽屏每侧最多 `8` 列、顶部最多 `8` 行；`1` 区和 `2` 区始终保持完整矩形，仅 `3` 区允许末行不满，超出最大容量时启用右区滚动（分隔线与滚动条共占一列）。例如 `3×` 逻辑尺寸 `854×500` 下 `400` 格排成顶部 `27×6` + 左下 `8×15` + 右下 `8×14` 加末行 `6` 格；`3.5×` 逻辑尺寸 `732×386` 下 `200`/`260` 格顶部 `23×4`、两侧分别 `6×9` 和 `6×14`，`300` 格顶部 `27×4`、两侧各 `8×12`，超过 `332` 格时右区滚动。
4. **跳过与按钮**：`ADAPTIVE` 与 `SYMMETRIC` 均跳过 `60` 格以内小容器、空间不足窗口、经典模式及带工具说明的工作台。使用非原版布局时，合成站不显示关联库存整理与设置按钮，玩家背包按钮与快捷键沿用 BogoSorter 行为。

</details>

### 数据迁移与备份（开发版）

> 以下功能处于 `0.2.0` 开发版，正式版 `0.1.0` 尚未包含。**迁移产物全部为模组原生文件，迁移完成后即使卸载本模组也可正常使用。**

退出世界或服务器后，从「游戏设置 → 数据迁移与备份...」进入：

| 想做什么 | 操作路径 |
|---|---|
| 从旧版升级 | 点「从旧客户端迁移...」，选择同级 PrismLauncher / MultiMC 实例（或粘贴旧实例 / `.minecraft` 路径，旧版无需安装本模组），核对推荐选择后点「下一步」→「确认导入」 |
| 导出当前设置 | 点「导出迁移包...」→「仅设置和书签」→「下一步」，确认 ZIP 路径（默认保存至 `gtnh-migration-exports/`） |
| 只迁移按键 | 在选择页点「清空」→展开「个人设置与书签」，只勾选「按键绑定」后点「下一步」 |
| 从其他电脑导入 | 点「导入迁移包...」，点击自动发现的包或粘贴完整路径（仅导入可信来源） |
| 撤销导入 | 在「恢复备份...」中按时间选择备份，核对后确认恢复 |
| 迁移单人存档 | 首页已标明「单人世界存档迁移（暂未开放）」，暂请手动复制旧实例的 `saves` 文件夹 |

<details>
<summary>展开查看迁移分类、风险分级与备份机制说明</summary>

- **个人设置与书签（默认勾选）**：包含从 `options.txt` 筛选的游戏设置与按键（支持修饰键）、ClientTweaks 偏好、NEI 界面/搜索偏好、JourneyMap `5.2` 地图与路标外观，以及无冲突 NEI 全局书签与收藏（省略上次连接服务器等无关项）。目标已有配置按同名键更新并保留其余键；若 NEI / JourneyMap 尚未生成对应文件，可先在目标游戏保存一次设置后再导入。
- **多人联机数据（默认勾选）**：整合服务器地址簿（`servers.dat`）、JourneyMap 多人地图/路标与同账号 VisualProspecting 矿脉/地下流体。点击分类标题原地展开，左侧方框批量勾选，滚轮或拖动滚动条浏览。服务器、地图、矿脉独立选择。地图和矿脉按原目录列出，悬停查看相对路径和修改时间。导出 ZIP 可能包含服务器地址、坐标与玩家 UUID，分享前请核对。
- **附加资源文件（默认跳过）**：投影、蓝图、截图可按文件选择，资源包与光影按整包选择。仅补充缺失文件且不自动启用；「恢复推荐选择」会重置手动选择与风险确认。
- **需手动确认的项目（默认跳过）**：目标已有冲突的地图/矿脉/NEI 记录、账号不匹配的矿脉、无世界编号且目标非空的地图，以及灵气节点需逐项查看并确认风险后方可选择。同目录合并仅填充未绘制区域，异账号矿脉不会改写归属。
- **范围说明**：`0.2.0` 开发版不导入导出单人存档、单人地图及已识别的单人勘探缓存（旧版备份仍可恢复）。
- **重启与自动备份**：导入前原文件自动备份至 `gtnh-migration-backups/`；导入或恢复后请**直接退出并重启游戏**，避免旧内存设置回写磁盘。恢复会撤销仍与导入一致的新增文件，保留后来修改过的文件及单人存档副本。

</details>

### 游戏内检查更新（开发版）

> 以下功能处于 `0.2.0` 开发版，可在「客户端增强设置...」页面内切换 `启动时检查更新`。

启动时模组会在后台异步检查 GitHub Pages 发布的分线清单 `update/<兼容线>/v<N>.json`（如 `update/2.9/v1.json`，将不同 GTNH 大版本与更新协议版本物理隔离）。发现兼容新版本或已待应用的更新时，仅在「选项 → 客户端增强设置...」及设置页按钮上显示轻量提示，不打扰主菜单；进入「版本与更新...」即可滚动查看更新摘要、流式下载并校验 SHA-256 与 `mcmod.info`。

校验通过的安装包暂存为 `mods/<文件名>.pending`，点击「退出并应用更新」或正常退出游戏时，由临时目录独立替换进程在释放文件锁后完成替换（失败自动通过 `.old` 回滚）；异常退出后下次启动仍可安全继续或清理过期暂存。

### 配置文件

设置保存在 `config/GTNH-ClientTweaks.properties`，由 [`ConfigStore`](src/gtnhclienttweaks/config/ConfigStore.java) 集中负责版本迁移、容错与原子写盘：

| 键 | 作用 |
|---|---|
| `configVersion` | 配置结构版本（当前为 `2`）。旧配置升级前在原目录备份，保留最近 3 份 `.upgrade-<UUID>.bak`。高版本配置只读 |
| `fractionalGuiScale` | 是否启用 `3.5×` 缩放补丁，默认 `false`，已有开关值保留 |
| `storageLayoutEnabled` | 是否启用合成站布局增强，默认 `true`。兼容 0.0.1、0.0.2 及 0.1.0 遗留的 `balancedStorage` 开关，已有布局或新开关优先 |
| `storageLayout` | 合成站布局模式（见上表），默认 `ADAPTIVE` |
| `scale` | 视频设置缩放值（`3.0` 或 `3.5`），配合 `options.txt` 整数 `3` 使用 |
| `checkUpdates` | 启动时是否后台检查新版本，默认 `true` |

---

## 开发与构建

### 源码模块概览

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

### 快速构建与测试

需要 Python `3.9+` 与 JDK `17+`。将 [`build.example.json`](build.example.json) 复制为 `build.local.json` 并配置路径（同名环境变量优先，相对路径基于项目根目录，Windows 可用正斜杠）：

| 配置项 | 所需文件或目录 |
|---|---|
| `GTNH_SERVER` | GTNH 服务端根目录，包含 Forge universal JAR 与 `libraries` 下的 LaunchWrapper `1.12` |
| `GTNH_ASM` | 包含 ASM `9.9.1` 各模块 JAR 的目录（如启动器的 `libraries/org/ow2/asm`） |
| `GTNH_SRG_DIR` | RetroFuturaGradle 构建缓存目录，包含 `srg_merged_minecraft.jar` 与 `recompiled_minecraft-1.7.10.jar` |
| `GTNH_PACK` | GTNH `2.9.0–2.9.3` Java `17–26` 客户端 ZIP 文件或包含 `mods/` 的实例目录 |

运行构建与全量验证（包含 `VerifyScale`、`VerifyStation`、`VerifyMigration`、`VerifyUpdater` 与 `VerifyPlugin`）：

```bash
python build.py
```

构建产物输出在 `build/` 目录（已被 Git 忽略），GitHub Pages 所需的 `index.html` 与正式版 `update/<兼容线>/v<N>.json` 暂存于 `build/pages/`，正式发布时统一推送到独立的 `gh-pages` 分支托管。

> 完整的 Git 及时提交与 Conventional Commits 规范、`-devN` 与正式版发布清单、`ConfigStore` 与迁移设计规范、实机验收及本地实例安装策略，请参阅 **[CONTRIBUTING.md](CONTRIBUTING.md)** 与 **[AGENTS.md](AGENTS.md)**。

---

## 许可证

本项目的原创代码与文档采用 [MIT 许可证](LICENSE)。分发副本或实质性部分时请保留版权与许可声明，构建生成的 JAR 内含 `META-INF/LICENSE`。Minecraft、GTNH 整合包及第三方模组适用其各自许可协议。

## 贡献前的隐私检查

首次克隆后，检查已有 Git 钩子与仓库中的脚本。没有自定义钩子时运行 `git config --local core.hooksPath .githooks` 启用提交前检查。已有钩子请将 `python privacy_check.py index` 合入原流程，失败时终止提交。

- 提交钩子读取 Git 暂存区，构建前自动检查工作区。可运行 `python test_privacy.py` 验证规则。
- GitHub Actions 在推送及 PR 时运行 `python privacy_check.py history`，扫描当前提交可达的全部历史文件。推送后的告警无法撤回已公开的数据。
- 测试请使用虚构编号、example.com 和文档专用地址。检查涵盖常见凭据、私有文件、IPv4、UUID、个人路径、邮箱及部分服务器网址。公开链接误报时请审查并精确调整规则。
- 提交前仍须人工检查截图、二进制文件、提交说明和暂存区差异。禁止用真实凭据测试。

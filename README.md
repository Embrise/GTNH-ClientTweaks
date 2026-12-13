# GTNH-ClientTweaks

[打开交互预览](https://embrise.github.io/GTNH-ClientTweaks/) · [正式版下载](https://github.com/Embrise/GTNH-ClientTweaks/releases/latest) · [更新日志](CHANGELOG.md)

当前正式版 **0.1.0**。为 GTNH 增加 3.5× 界面缩放，改善任务书纹理和加载画面，并让合成站储物区给 NEI 书签与物品列表留出空间。在线预览跟随 main 分支，可能包含尚未正式发布的功能。

这是面向 GT New Horizons 的非官方客户端模组，与 GTNH 团队、Mojang 和 Microsoft 无隶属关系。

适用于 GTNH 2.9.0–2.9.2 Java 17–26 客户端，目标为 Angelica 2.2.43–2.2.46、TConstruct 1.14.123–1.14.124、BetterQuesting 3.8.92–3.8.94 和 BogoSorter 1.3.55。只安装一个 GTNH-ClientTweaks JAR 到客户端 mods 目录。

## 安装与升级

退出游戏，将新版 JAR 放入客户端 `mods` 目录，移走旧版，确保只保留一个版本。从 0.0.x 或 0.1.0 开发版升级至 0.1.0 可沿用原配置，无需修改服务端或存档。重启后在模组列表中搜索 GTNH-ClientTweaks，核对版本号。

## 合成站界面预览

[在浏览器中试用四种布局](https://embrise.github.io/GTNH-ClientTweaks/)。选择窗口尺寸、缩放和容器，查看槽位、滚动范围与两侧 NEI 可用列数。具名预设使用默认库存名，纯容量示例无标题。标题高度按匠魂 1.14.123 的 10 个逻辑像素计算。实际名称取决于语言、容器实现和自定义命名。

| 模式 | 配置值 | 适用场景 |
|---|---|---|
| 倒 U 形 · 自适应（默认） | `ADAPTIVE` | 小箱保持紧凑，按两侧空间决定是否展开 |
| 倒 U 形 · 对称 | `SYMMETRIC` | 沿用 0.0.2 的策略，超过 60 格且放得下时直接展开，左右等宽 |
| 原版镜像 | `MIRROR` | 将原版储物区移到右侧，保留格子顺序和文字方向 |
| 原版 | `ORIGINAL` | 使用匠魂原布局，保留关联库存的整理按钮 |

![合成站连接 200 格箱子，顶部 4 排储物格，左右各 6 列，中间是合成区和玩家背包](docs/images/crafting-station.png)

## 使用

在模组列表搜索 GTNH-ClientTweaks，点击 Config。选择布局并保存，重新打开合成站即可生效。恢复默认布局和保存布局均不改变界面尺寸。缩放统一在游戏的视频设置中调整，任务书修正随 3.5× 自动生效。手动编辑配置文件后也需重启。视频设置保留自动与整数档，在 3× 和 4× 之间提供 3.5×。窗口至少需 1120×840 才能显示 3.5×。该档位会将任务书平铺贴图的采样范围略向内收，减少边缘杂色。

3.5× 下，加载画面按实际窗口宽高输出。游戏界面和 Angelica HUD 的投影平移 1/8 个物理像素，降低格线错位和贴图边缘串色的概率。NEI 滚动区和 ModularUI 按裁剪矩形两端取整。整数档沿用原来的投影和输出尺寸。自行建立投影或单独排列文字的模组仍可能需要独立适配。

自适应模式下，合成站优先沿用匠魂原版布局。模组按原版面板边界估算两侧能放下的 NEI 整列数，左侧扣除书签分组栏。若较窄一侧仍能保留至少 5 列且达到空闲时列数的一半（向下取整），则保留原版。空间不足时，只有倒 U 形能增加至少一列、满足匠魂书签最小列数设置且不会新增滚动条，才切换布局。这是按界面尺寸估算的结果，未读取实际书签内容。

例如在默认书签设置、逻辑尺寸 732×386 下，带标题的 81 格金箱子使用优化的 L 形布局，200 格箱子采用倒 U 形。窗口放大到逻辑尺寸 1280×720 时，同一个 200 格箱子也会保留原版。

钢箱和银箱等 72 格库存采用 L 形时，空间允许则排成顶部 14×2、左下 4×11。81 格库存若沿用 L 形且空间足够，顶部排 13×2，左下排 5×11，避免末行单独一格。仅在不增加原版面板宽度且上下留白足够时应用，经典模式不变。

采用倒 U 形时，合成站和玩家背包位置不变，无滚动条时优先选择能排满的矩形，按整个顶部、左下、右下依次排列。按缩放后的可用宽高和容量选择列数与行数，宽屏最多每侧 8 列，顶部最多 8 行。1 区和 2 区始终为完整矩形，只有 3 区允许末行不足，未分配的位置不绘制槽位。

所有缩放档位（含自动和 3.5×）共用同一套布局算法。根据实际界面尺寸比较顶部行数和两侧列数，优先让左右等高，减少末行空位，并尽量避免单独一格。不同容量的箱子可能采用不同宽度。只有最大布局也放不下时才启用右区滚动，分隔线和滚动条共占一列。

以切换后的无标题容器为例，3× 下逻辑尺寸为 854×500 时，400 格排成顶部 27×6，左下 8×15，右下 8×14 加末行 6 格。3.5× 下逻辑尺寸为 732×386 时，200 格和 260 格的顶部均为 23×4，两侧分别为 6×9 和 6×14。300 格的顶部为 27×4，两侧各 8×12。超过 332 格时右区滚动。

两种倒 U 形模式均跳过小库存（60 格以内）和空间不足的窗口。经典模式和带工具说明的工作台保留原布局。选择原版以外的布局时，合成站不显示关联库存的整理与设置按钮，玩家背包按钮和快捷键沿用 BogoSorter 行为。

### 数据迁移

在主菜单右上角点击「数据迁移」，或从模组配置页进入（仅限未进入世界或服务器时操作）。支持自动发现同级 PrismLauncher/MultiMC 实例与已导出的 `.zip` 迁移包，也支持手动输入实例、`.minecraft` 或压缩包路径：

- **覆盖数据类型**：VisualProspecting 矿脉与地下流体（支持 v2/v3 `DIM*.dat` 无损合并）、JourneyMap 地图瓦片与路标（按 WorldID UUID 自动匹配改名后的服务器目录并透明叠合瓦片）、TCNodeTracker 灵气节点、NEI 全局书签与收藏（自动重编号冲突 `groupId`）、以及 `servers.dat` 服务器列表。
- **自由勾选与零依赖**：导出与导入均可自由勾选具体条目；所有产物均为各模组原生路径与原生格式，迁移完成后卸载 `GTNH-ClientTweaks` 仍可正常使用。
- **自动备份**：导入覆盖或合并目标已有文件前，会自动将原文件备份至 `<游戏目录>/gtnh-migration-backups/<时间戳>/`，并采用临时文件原子写入。

### 检查更新

启动进入主菜单时，模组会在后台异步检查 GitHub Pages 发布的 `update.json` 清单（可在配置中关闭 `checkUpdates`）。检测到兼容的新版本时，主菜单右上角与配置页会显示更新入口，点击即可查看更新摘要、流式下载并校验 SHA-256 与 `mcmod.info`。

下载校验通过的包先暂存为 `mods/<文件名>.pending`，点击「退出并应用更新」或正常退出游戏时，会由临时目录提取的独立进程等待 Minecraft 退出释放文件锁后再替换旧 JAR（失败自动从 `.old` 回滚）。若中途异常退出，下次启动仍以旧版正常进入并可继续应用或自动清理过期暂存文件。

设置保存在 config/GTNH-ClientTweaks.properties。

| 键 | 作用 |
|---|---|
| configVersion | 配置文件结构版本号，当前为 1。低版本会在启动时自动迁移并回写，高于当前版本时只读不覆盖 |
| fractionalGuiScale | 启动时加载缩放补丁，默认 true。保留旧配置中的 false，此时视频设置没有 3.5× 档位 |
| storageLayout | 上表四个配置值之一。缺省或旧版本时自动从旧键 balancedStorage 迁移（true → ADAPTIVE，false → ORIGINAL）并清理旧键 |
| scale | 3.0 或 3.5，由滑块维护，配合 options.txt 中的整数 3 使用 |
| checkUpdates | 启动时异步检查新版本，默认 true，可在模组配置界面关闭 |

## 版本规则

- **开发阶段**使用 `X.Y.Z-devN`。每次迭代递增一次编号，重复构建沿用原编号。用 Git 提交记录改动，README 保留最新正式版号，不向[更新日志](CHANGELOG.md)添加条目，不打标签，不发布 GitHub Release。
- **正式发布**时移除开发后缀，更新 README 的正式版号。对照上一个正式版，按新增、优化、修复汇总本轮最终生效的变化，在更新日志顶部写入 `## X.Y.Z — YYYY-MM-DD`。构建和测试通过后，为同一提交创建 `vX.Y.Z` 标签并发布 GitHub Release。
- **下一轮开发**从 `dev1` 开始。修补问题提升补丁号，较大功能提升次版本号。若中途调整目标版本，延续本轮编号。

例如 `0.1.0-dev1 → 0.1.0-dev2 → 0.1.0`，随后 `0.1.1-dev1 → 0.2.0-dev2 → 0.2.0`。

### 整合包适配与配置维护

- **模组版本与整合包版本解耦**：`X.Y.Z` 仅表示本模组版本，不将 GTNH 整合包号拼入版本号，而是在文档与更新日志中标明适用的 GTNH 版本。仅做向后兼容的小版本整合包适配时提升补丁号；不再兼容旧整合包或新增较大功能时提升次版本号。
- **配置集中迁移（`ConfigStore`）**：`config/GTNH-ClientTweaks.properties` 的版本判定、迁移、容错和原子写盘统一由 `ConfigStore` 负责，`Layout`、`Scale` 等业务类只读写当前版本键，不保留旧键耦合。
- **变更与容错规则**：新增配置键提供默认值并在启动加载时自动补齐；键改名或拆分时递增 `ConfigStore.CURRENT_VERSION`，在 `ConfigStore` 中增加对应迁移步骤并移除已废弃的旧键，启动加载后自动原子回写；单个键解析失败只回退该键默认值，不影响其余配置；遇到更高的 `configVersion` 时保持原文件不覆盖、不降级。
- **旧兼容淘汰窗口**：配置结构迁移分支通常保留 1–2 个次版本以覆盖跨版本直接升级；超过窗口期后从 `ConfigStore` 中整段移除对应旧版分支及测试，并在更新日志中注明。

## 构建与检查

### 代码结构

```text
src/gtnhclienttweaks/
├── ClientTweaks.java, Plugin.java   # Forge @Mod 入口与 FML CorePlugin
├── config/                          # ConfigStore：配置版本管理、迁移、容错与原子写盘
├── codec/                           # NbtIo、MiniJson：无第三方依赖 NBT 与 JSON 编解码
├── scale/                           # Scale、GuiPixels、ScalePatch、RenderPatch、ClipPatch
├── station/                         # Layout、Panel、StationPatch
├── migration/                       # MigrationItem、DataSource、DataMergers、MigrationEngine
├── update/                          # UpdateApplier、UpdateVersion、UpdateManifest、UpdateManager
└── ui/                              # DesktopActions、MenuHook、SettingsFactory 及各配置/工具界面
```

编译桩位于 `test/stubs/`，验证套件位于 `test/`，交互模板与预览位于 `template/` 和 `preview.html`。

### 缩放实现

`Scale` 负责设置和倍率选择，`ScalePatch` 把实际倍率记录在每个 `ScaledResolution` 实例上，保留原有整数接口。`GuiPixels` 统一计算物理像素、投影边界和裁剪跨度。`RenderPatch` 处理世界加载、游戏界面和 Angelica HUD，`ClipPatch` 处理各模组的裁剪调用。

构建测试会提取游戏和模组中的投影指令，执行到模拟的 OpenGL 接口，核对四条边界和远近裁剪面。另有一项测试刻意移除加载方法，检查补丁是否跳过不完整的实现。实机验收仍需在 3×、3.5× 和 4× 下切换窗口大小，检查世界加载、箱子标题栏、格线、滚动区和 HUD。

### 构建依赖

准备 Python 3.9+ 和 JDK 17+，确保命令行能运行 `python`、`java` 和 `javac`。将 `build.example.json` 复制为 `build.local.json`，按下表填写依赖路径。相对路径以项目根目录为准，同名环境变量优先。Windows 路径可用正斜杠。

| 配置项 | 所需文件或目录 |
|---|---|
| `GTNH_SERVER` | GTNH 2.9.0 服务端根目录，包含 Forge universal JAR 和 `libraries` 下的 LaunchWrapper 1.12 |
| `GTNH_ASM` | 包含 ASM 9.9.1 各模块 JAR 的目录，例如启动器的 `libraries/org/ow2/asm`，会递归搜索 |
| `GTNH_SRG_DIR` | RetroFuturaGradle 构建缓存中包含 `srg_merged_minecraft.jar` 和 `recompiled_minecraft-1.7.10.jar` 的目录 |
| `GTNH_PACK` | GTNH 2.9.0–2.9.2 Java 17–26 客户端 ZIP 文件，或包含 `mods/` 的实例目录 |

运行 `python build.py` 编译并执行检查。全部通过后生成 `build/GTNH-ClientTweaks-<版本号>.jar`、更新清单 `build/GTNH-ClientTweaks-<版本号>-update.json` 与离线交互预览 `build/GTNH-ClientTweaks-<版本号>-preview.html`。同一份预览 HTML 会写入 [docs/index.html](docs/index.html)，随源代码一起提交，由 GitHub Pages 从 main 的 /docs 发布；仅正式版构建会同步写出 `docs/update.json`。修改 [模板](preview.html) 或 Java 算法后重新构建。预览可切换容器、窗口、缩放和布局，显示加载画面输出尺寸。浏览器只模拟槽位和边线，不能验证 OpenGL 纹理采样。本地配置、`deps/` 和 `build/` 均由 Git 忽略。

版本号由 `mcmod.info` 的 `version` 字段统一管理。开发版构建跳过日志版本匹配。正式版构建要求更新日志首条版本与构建版本一致。两种构建均生成 Forge 注解使用的版本常量、JAR 清单和文件名。

template 中的声明只供编译。station.bin 提供布局方法，加载时注入匠魂的原界面，沿用原容器及物品交互。测试包含 `VerifyPlugin`、`VerifyScale`、`VerifyStation`、`VerifyMigration` 与 `VerifyUpdater`，覆盖配置迁移、缩放及持久化、裁剪、贴图坐标、按钮注册、面板与滚动、各模组无损合并、本地更新与回滚替换等流程。日志可搜索 [GTNH-ClientTweaks]，整合包升级前应重新核对目标版本。

## 许可证

本项目的原创代码和文档采用 [MIT 许可证](LICENSE)。分发本软件的副本或实质性部分时，请保留版权声明和许可声明。构建生成的 JAR 在 `META-INF/LICENSE` 中包含完整许可文本。

Minecraft、GTNH 整合包及第三方模组仍适用各自的许可条款。请自行准备构建依赖，发布时仅分发本项目的源码或独立模组 JAR。

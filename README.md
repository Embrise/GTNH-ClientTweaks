# GTNH-ClientTweaks

[查看更新日志](CHANGELOG.md)

这是面向 GT New Horizons 的非官方客户端模组，与 GTNH 团队、Mojang 和 Microsoft 无隶属关系。

适用于 GTNH 2.9.0 正式版 Java 17–26 客户端，目标为 Angelica 2.2.43、TConstruct 1.14.123、BetterQuesting 3.8.92 和 BogoSorter 1.3.55。只安装一个 GTNH-ClientTweaks JAR 到客户端 mods 目录。

## 安装与升级

退出游戏，将新版 JAR 放入客户端 `mods` 目录，移走旧版，确保只保留一个版本。从 0.0.1 升级至 0.0.2 可沿用原配置，无需修改服务端或存档。重启后在模组列表中搜索 GTNH-ClientTweaks，核对版本号。

## 合成站界面预览

连接大箱子后，箱子的储物格沿合成站上方和左右两侧排成倒 U 形。合成区和玩家背包仍在中央，取放材料时不用切换界面。

![合成站连接 200 格箱子，顶部 4 排储物格，左右各 6 列，中间是合成区和玩家背包](docs/images/crafting-station.png)

## 使用

在模组列表搜索 GTNH-ClientTweaks，点击 Config。保存后，功能开关和布局变更需要重启客户端。视频设置保留自动与整数档，在 3× 和 4× 之间提供 3.5×。窗口至少需 1120×840 才能显示 3.5×。该档位会将任务书平铺贴图的采样范围略向内收，减少边缘杂色。

合成站的普通大库存采用倒 U 形布局。合成站和玩家背包位置不变，无滚动条时优先选择能排满的矩形，按整个顶部、左下、右下依次排列。按缩放后的可用宽高和容量选择列数与行数，宽屏最多每侧 8 列，顶部最多 8 行。1 区和 2 区始终为完整矩形，只有 3 区允许末行不足，未分配的位置不绘制槽位。

所有缩放档位（含自动和 3.5×）共用同一套布局算法。根据实际界面尺寸比较顶部行数和两侧列数，优先让左右等高，减少末行空位，并尽量避免单独一格。不同容量的箱子可能采用不同宽度。只有最大布局也放不下时才启用右区滚动，分隔线和滚动条共占一列。

以无标题容器为例，3× 下逻辑尺寸为 854×500 时，400 格排成顶部 27×6，左下 8×15，右下 8×14 加末行 6 格。3.5× 下逻辑尺寸为 732×386 时，200 格和 260 格的顶部均为 23×4，两侧分别为 6×9 和 6×14。300 格的顶部为 27×4，两侧各 8×12。超过 332 格时右区滚动。

小库存（60 格以内）、狭窄窗口、经典模式和带工具说明的工作台使用原布局。倒 U 布局功能开启时，合成站不显示关联库存的整理与设置按钮，玩家背包按钮和快捷键沿用 BogoSorter 行为。

设置保存在 config/GTNH-ClientTweaks.properties。

| 键 | 作用 |
|---|---|
| fractionalGuiScale | 启用半档缩放和任务书纹理修正 |
| balancedStorage | 启用倒 U 形布局并隐藏合成站关联库存按钮 |
| scale | 3.0 或 3.5，由滑块维护，配合 options.txt 中的整数 3 使用 |

## 构建与检查

准备 Python 3.9+ 和 JDK 17+，确保命令行能运行 `python`、`java` 和 `javac`。将 `build.example.json` 复制为 `build.local.json`，按下表填写依赖路径。相对路径以项目根目录为准，同名环境变量优先。Windows 路径可用正斜杠。

| 配置项 | 所需文件或目录 |
|---|---|
| `GTNH_SERVER` | GTNH 2.9.0 服务端根目录，包含 Forge universal JAR 和 `libraries` 下的 LaunchWrapper 1.12 |
| `GTNH_ASM` | 包含 ASM 9.9.1 各模块 JAR 的目录，例如启动器的 `libraries/org/ow2/asm`，会递归搜索 |
| `GTNH_SRG_DIR` | RetroFuturaGradle 构建缓存中包含 `srg_merged_minecraft.jar` 和 `recompiled_minecraft-1.7.10.jar` 的目录 |
| `GTNH_PACK` | GTNH 2.9.0 Java 17–26 客户端 ZIP 文件，需包含模组 JAR |

运行 `python build.py` 编译并执行检查。全部通过后生成 `build/GTNH-ClientTweaks-<版本号>.jar`。本地配置、`deps/` 和 `build/` 均由 Git 忽略。

版本号由 `mcmod.info` 的 `version` 字段统一管理。升级版本时同步在 [更新日志](CHANGELOG.md) 顶部添加 `## X.Y.Z — YYYY-MM-DD` 条目。构建脚本会检查日志版本，并生成 Forge 注解使用的版本常量、JAR 清单和文件名。

template 中的声明只供编译。station.bin 提供布局方法，加载时注入匠魂的原界面，沿用原容器及物品交互。测试覆盖配置开关、缩放及持久化、裁剪、贴图坐标、按钮注册、面板创建、槽位和滚动。日志可搜索 [GTNH-ClientTweaks]，整合包升级前应重新核对目标版本。

## 许可证

本项目的原创代码和文档采用 [MIT 许可证](LICENSE)。分发本软件的副本或实质性部分时，请保留版权声明和许可声明。构建生成的 JAR 在 `META-INF/LICENSE` 中包含完整许可文本。

Minecraft、GTNH 整合包及第三方模组仍适用各自的许可条款。请自行准备构建依赖，发布时仅分发本项目的源码或独立模组 JAR。

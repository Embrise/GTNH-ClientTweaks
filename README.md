<div align="center">

# GTNH-ClientTweaks

**升级整合包更轻松，日常游戏更舒适。**

为 GT New Horizons 打造的非官方客户端辅助模组

[![Release](https://img.shields.io/github/v/release/Embrise/GTNH-ClientTweaks?label=Release&color=2ea44f)](https://github.com/Embrise/GTNH-ClientTweaks/releases/latest)
[![CI](https://github.com/Embrise/GTNH-ClientTweaks/actions/workflows/ci.yml/badge.svg?branch=2.9)](https://github.com/Embrise/GTNH-ClientTweaks/actions/workflows/ci.yml)
[![Downloads](https://img.shields.io/github/downloads/Embrise/GTNH-ClientTweaks/total?label=Downloads&color=007ec6)](https://github.com/Embrise/GTNH-ClientTweaks/releases)
[![GTNH 2.9.0–2.9.3](https://img.shields.io/badge/GTNH-2.9.0--2.9.3-8a6e38)](docs/user-guide.md)

Java **17–26**

### [⬇ 下载最新版](https://github.com/Embrise/GTNH-ClientTweaks/releases/latest)

[使用指南](docs/user-guide.md)　·　[更新日志](releases/)　·　[问题反馈](https://github.com/Embrise/GTNH-ClientTweaks/issues)

</div>

---

## 01 · 数据迁移与备份

升级整合包时，按需迁移游戏设置、按键、NEI 书签、服务器列表、地图、矿脉记录及单人存档。

| 迁移与备份入口 | 选择迁移内容 |
| :--- | :--- |
| ![数据迁移与备份主菜单](docs/images/数据迁移与备份.png) | ![选择迁移内容并逐项预览导入后的设置](docs/images/第2步选择迁移内容.png) |
| 从旧客户端迁移、导出/导入迁移包、恢复备份。 | 左侧选择需要迁移的项目，右侧查看具体设置及导入后的结果。 |

**三步完成迁移：** 选择旧客户端 → 选择迁移内容 → 确认导入。导入前核对差异，自动备份受影响的原文件。迁移结果为原生数据，不依赖本模组。

从主菜单进入「选项 → 数据迁移与备份」。

[查看完整三步流程及恢复方法 →](docs/user-guide.md#数据迁移与备份)

> 迁移单人世界前请备份重要存档，并核实所需的额外模组；本工具不会代为安装模组或保证兼容。

## 02 · 合成站布局

**调整储物区排布，为 NEI 书签和物品列表留出更多空间。**

![GTNH 2.9.0 合成站倒 U 形储物布局：合成区与背包居中，储物格位于顶部及两侧](docs/images/crafting-station.png)

图中是合成站连接 200 格容器时的倒 U 形布局。支持自适应、对称、原版镜像和原版四种模式，不改变实际储物容量。

[在浏览器中体验四种合成站布局 →](https://embrise.github.io/GTNH-ClientTweaks/)

## 03 · 客户端增强设置

在「选项 → 客户端增强」集中管理功能开关、合成站布局与更新设置。

![客户端增强设置页：界面缩放和合成站开关、四种储物布局及更新入口](docs/images/客户端增强设置.png)

- **更精细的界面缩放**：开启后重启游戏，再在「视频设置」选择倍率，从 2× 起每档相差 0.5×；改善非整数缩放的裁剪及渲染问题。
- **合成站布局**：可选择四种布局，补丁已加载时重新打开合成站即可应用。
- **更新设置**：可开启启动时自动检查，或进入「版本与更新」。

[详细设置说明 →](docs/user-guide.md#快捷设置入口与快捷键)

## 04 · 版本与更新

游戏内查看目标版本与更新说明，确认后下载，并在正常退出时应用更新。PrismLauncher 支持一键重启。

![版本与更新页面：0.4.1 RC1 检查到正式版 0.4.1，展示分类更新说明及下载按钮](docs/images/版本与更新.png)

正式版默认只提醒正式版更新，也可主动参加预发布测试。[查看更新与恢复说明 →](docs/user-guide.md#游戏内检查更新)

---

## 安装

1. [下载 JAR](https://github.com/Embrise/GTNH-ClientTweaks/releases/latest)，退出游戏。
2. 将 JAR 放入客户端的 `mods/` 目录，移走旧版 ClientTweaks，只保留一份。
3. 启动游戏，在「选项」中找到「客户端增强」和「数据迁移与备份」。

**仅需客户端安装**，无需更改服务端或手动修改存档。[适用范围、旧版升级与恢复说明](docs/user-guide.md#适用范围与安装)。

## 反馈与贡献

[提交问题](https://github.com/Embrise/GTNH-ClientTweaks/issues)时，请附上 GTNH 版本、模组版本和复现步骤，不附带私人存档、账户或凭据。

[贡献指南](CONTRIBUTING.md)　·　[许可证](LICENSE)　·　[历史更新说明](releases/)

本项目与 GTNH 团队、Mojang 和 Microsoft 无隶属关系。在线布局预览可能包含尚未发行的功能。

原创代码与文档采用 [MIT + NO CLAUDE（MITNC-1.0）](LICENSE)，再分发与衍生作品须遵守许可条款（含第 2 条限制）；历史 MIT 版本及第三方内容适用各自的许可协议。

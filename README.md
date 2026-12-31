<div align="center">

# GTNH-ClientTweaks

[![Release](https://img.shields.io/github/v/release/Embrise/GTNH-ClientTweaks?label=Release&color=2ea44f)](https://github.com/Embrise/GTNH-ClientTweaks/releases/latest)
[![CI](https://github.com/Embrise/GTNH-ClientTweaks/actions/workflows/build-and-test.yml/badge.svg?branch=2.9)](https://github.com/Embrise/GTNH-ClientTweaks/actions/workflows/build-and-test.yml)
[![Downloads](https://img.shields.io/github/downloads/Embrise/GTNH-ClientTweaks/total?label=Downloads&color=007ec6)](https://github.com/Embrise/GTNH-ClientTweaks/releases)
[![GTNH 2.9.0–2.9.3](https://img.shields.io/badge/GTNH-2.9.0--2.9.3-8a6e38)](docs/user-guide.md)

**升级整合包更轻松，日常游戏更舒适。**

为 GT New Horizons 打造的非官方客户端辅助模组 · Java 17–26

### [下载最新版 ↓](https://github.com/Embrise/GTNH-ClientTweaks/releases/latest)

[使用指南](docs/user-guide.md)　·　[合成站布局预览](https://embrise.github.io/GTNH-ClientTweaks/)　·　[更新日志](https://github.com/Embrise/GTNH-ClientTweaks/releases)　·　[问题反馈](https://github.com/Embrise/GTNH-ClientTweaks/issues)

</div>

---

## 功能

- **[数据迁移与备份](docs/user-guide.md#数据迁移与备份)**：升级整合包时，按需迁移设置、按键、NEI 书签、地图、矿脉与存档。导入前核对差异，自动备份受影响的原文件。
- **[合成站布局](docs/user-guide.md#合成站储物布局与在线预览)**：四种布局模式，按窗口空间调整储物格排布，为 NEI 留出空间，不改变储物容量。
- **[界面缩放](docs/user-guide.md#更精细的界面缩放与渲染修正)**：从 2× 起支持 0.5× 步进的界面缩放，并修正非整数倍率下的裁剪与渲染问题。
- **[版本与更新](docs/user-guide.md#游戏内检查更新)**：游戏内查看更新说明，确认下载后在正常退出时应用更新。

### 实机展示

**数据迁移与备份**

![逐项选择迁移内容并查看导入后的设置](docs/images/第2步选择迁移内容.png)

**合成站布局**

![合成站连接 200 格容器时的倒 U 形布局](docs/images/crafting-station.png)

## 安装

**当前源码是破坏性变更的开发版。** 本版使用新的配置、迁移包、备份和更新清单，不能直接读取旧模组的数据。公开下载与当前源码可能不同。试用前请备份实例。

下载 JAR，退出游戏并将其放入客户端的 `mods/` 目录（只保留一个版本），再启动游戏。在「选项」中找到「客户端增强」和「数据迁移与备份」。

仅需安装到客户端，无需安装到服务端。[适用范围、安装说明与实机截图 →](docs/user-guide.md)

---

[贡献指南](CONTRIBUTING.md)　·　[许可证](LICENSE)

本项目与 GTNH 团队、Mojang 和 Microsoft 无隶属关系。在线布局预览可能包含尚未发行的功能。

原创代码与文档采用 [MIT + NO CLAUDE（MITNC-1.0）](LICENSE)，再分发与衍生作品须遵守许可条款（含第 2 条限制）；历史 MIT 版本及第三方内容适用各自的许可协议。

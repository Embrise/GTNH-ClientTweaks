<div align="center">

# GTNH-ClientTweaks

**升级整合包更轻松，日常游戏更舒适。**

为 GT New Horizons 打造的非官方客户端辅助模组

当前正式版 **2.9-v0.4.1** ｜ GTNH **2.9.0–2.9.3** ｜ Java **17–26**

### [⬇ 下载最新版](https://github.com/Embrise/GTNH-ClientTweaks/releases/latest)

[使用指南](docs/user-guide.md)　·　[更新日志](releases/)　·　[问题反馈](https://github.com/Embrise/GTNH-ClientTweaks/issues)

</div>

---

## 01 · 数据迁移与备份

**从旧客户端搬到新客户端，保留你的游戏习惯与进度。**

![迁移内容选择：左侧按类别选择，右侧预览具体设置](docs/images/第2步选择迁移内容.png)

- **自由选择**：按键、模组设置、书签、服务器列表、地图、矿脉记录及单人存档。
- **灵活导入**：直接从旧客户端迁移，也可以导出迁移包，在另一台电脑导入。
- **备份恢复**：导入前核对变化，自动备份受影响的原文件；迁移后的原生数据不依赖本模组。

从主菜单进入「选项 → 数据迁移与备份」，按三步完成操作。

[查看完整迁移流程与使用指南 →](docs/user-guide.md#数据迁移与备份)

> 迁移单人世界前请备份重要存档，并核实所需的额外模组；本工具不会代为安装模组或保证兼容。

## 02 · 合成站布局

**储物格更紧凑，为 NEI 书签和物品列表留出空间。**

![合成站连接 200 格容器的倒 U 形布局](docs/images/crafting-station.png)

提供自适应、对称、原版镜像和原版四种布局，不改变实际储物容量。

[在浏览器中体验四种合成站布局 →](https://embrise.github.io/GTNH-ClientTweaks/)

## 03 · 更多客户端增强

| 界面缩放 | 游戏内更新 |
| :--- | :--- |
| ![客户端增强设置](docs/images/客户端增强设置.png) | ![从 RC1 检查到 0.4.1 正式版更新](docs/images/版本与更新.png) |
| **2× 之后每档相差 0.5×**。更灵活的界面大小，同时修正非整数缩放的裁剪与渲染问题。 | **在游戏内阅读更新说明并下载新版本**。正常退出后应用更新，PrismLauncher 支持一键重启。 |
| 在「选项 → 客户端增强」开启后重启，再到「视频设置」选择倍率。[详细说明](docs/user-guide.md#更精细的界面缩放与渲染修正) | 正式版默认只提醒正式版，也可主动参加预发布测试。[详细说明](docs/user-guide.md#游戏内检查更新) |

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

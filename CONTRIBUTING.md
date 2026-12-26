# 贡献指南

欢迎为 GTNH-ClientTweaks 提交问题、测试反馈和修复。先确认对应的 GTNH 与模组版本，提供可复现的步骤；报告错误或提交变更时，不附带真实玩家账户、世界、服务器地址、私有路径或凭据。

## 开始贡献

- 确认对应 GTNH 与模组版本，先核[提交身份与隐私](docs/development.md#提交身份与隐私)及 [AGENTS.md](AGENTS.md) 的执行入口，再按任务查阅[开发与维护规范](docs/development.md)相关章节；无须逐次通读整份规范。
- 安装 Python 3.9+、JDK 17+，将 [`build.example.json`](build.example.json) 复制为本地忽略文件 `build.local.json`，按[构建依赖与命令](docs/development.md#42-构建依赖与命令)配置路径，运行 `python build.py`，构建和测试产物在 `build/`。以[源码入口与对应测试](docs/development.md#41-代码目录结构)查找具体模块。首次贡献启用隐私检查钩子（配置已有钩子时按规范合入，勿覆盖），验证过的独立改动及时本地提交。
- 仅本地检查与发布模拟用 `python release.py`（额外需要 Node.js）；按[本地实例安装策略](docs/development.md#43-实机验收与本地实例安装策略)在明确指定实例时才用 `python install.py <实例标识>` 安装，绝不因构建自动复制到玩家实例。
- 玩家使用方式见 [README.md](README.md)，正式版历史见 [CHANGELOG.md](CHANGELOG.md)，公开预发布说明见 [releases/](releases/)。

## 维护入口

- [完整开发至发布流程](docs/development.md#15-开发完成确认与未公开提交整理)：按任务分工、日常开发、独立审查、保护原始历史、整理及发布前审核；[Git 协作及分支结构](docs/development.md#1-git-提交与协作规范)、[版本号与发布规范](docs/development.md#2-版本号与发布规范)
- [整合包适配、配置、迁移及界面维护](docs/development.md#3-整合包适配配置与迁移维护规范)、[代码审查与文档维护](docs/development.md#44-代码审查与文档维护)
- [发布手册](docs/release.md)：候选准备、玩家说明格式、验收、明确授权后的正式发布与中断恢复。
- [历史遗留与技术债务](docs/historical-debt.md)：已确认负担、现行契约、退出验证、历史恢复与待核方案。

## 历史升级路径表

完整的[历史升级路径表与固定版本下载入口](docs/historical-debt.md#历史升级路径表)在历史遗留与技术债务台账中。此处保留入口，让已发布更新日志中的旧链接仍然有效；记录只在原表维护。

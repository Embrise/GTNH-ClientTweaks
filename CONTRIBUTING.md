# 贡献指南

欢迎为 GTNH-ClientTweaks 提交问题、测试反馈和修复。先确认对应的 GTNH 与模组版本，提供可复现的步骤；报告错误或提交变更时，不附带真实玩家账户、世界、服务器地址、私有路径或凭据。

## 开始贡献

- 阅读[开发与维护规范](docs/development.md)，配置构建依赖，启用[提交前的隐私检查](docs/development.md#提交身份与隐私)。
- [源码结构与构建测试](docs/development.md#4-构建测试与本地实例安装规范)介绍模块、验证入口及测试边界；独立改动验证通过后及时本地提交。
- AI 编程助手从 [AGENTS.md](AGENTS.md) 开始，遵循同一套项目规范。
- 玩家使用方式见 [README.md](README.md)，正式版本的历史变化见 [CHANGELOG.md](CHANGELOG.md)。

## 维护入口

- [完整开发至发布流程](docs/development.md#15-开发完成确认与未公开提交整理)：日常开发、独立审查、整理、精选历史归档、发布前审核；[Git 协作及分支结构](docs/development.md#1-git-提交与协作规范)、[版本号与发布规范](docs/development.md#2-版本号与发布规范)
- [整合包适配、配置、迁移及界面维护](docs/development.md#3-整合包适配配置与迁移维护规范)、[代码审查与文档维护](docs/development.md#44-代码审查与文档维护)
- [发布手册](docs/release.md)：候选准备、玩家说明格式、验收、明确授权后的正式发布与中断恢复。
- [历史遗留与技术债务](docs/historical-debt.md)：已确认负担、现行契约、退出验证、历史恢复与待核方案。

## 历史升级路径表

完整的[历史升级路径表与固定版本下载入口](docs/historical-debt.md#历史升级路径表)在历史遗留与技术债务台账中。此处保留入口，让已发布更新日志中的旧链接仍然有效；记录只在原表维护。

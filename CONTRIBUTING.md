# 贡献指南

欢迎提交 GTNH-ClientTweaks 的修复、建议与测试反馈。报告问题时写明 GTNH、模组版本和复现步骤，不附带真实玩家账户、存档、私人路径或凭据。

## 开始贡献

1. 从适用主线做独立修改。[源码入口与测试](docs/development.md#41-代码目录结构) 可帮助定位功能。
2. 按实际改动验证即可：文案、文档只需 JDK17+，无需游戏或 Gradle 环境，运行 `java tools/Launcher.java checks`；Java 修改按下节编译或选择相关测试。
3. 验证后及时提交真实、清晰的改动及测试结果。外发前检查[身份与隐私](docs/development.md#提交身份与隐私)，首次贡献启用现有隐私钩子，不覆盖自己的钩子。普通 PR 不需要维护者专用安装配置、发行材料或历史整理。PR [模板](.github/pull_request_template.md) 只需交代改动、验证和实际风险。

## 本地构建与验证

**轻量维护只需 Git 与 JDK17+。** 在仓库根运行 `java tools/Launcher.java --help`；无需准备 Gradle、游戏或整合包。生产构建另需 Git 完整历史及发行标签、JDK25、JDK8 和已准备好的 Gradle 缓存。当前生产构建使用 Gradle Wrapper 9.7.1 / RFG 2.0.5，产物兼容 Java 8。

首次准备设置 `JAVA_HOME`（JDK25）及 `JDK8_HOME`，仅在批准联网后运行 `java tools/Launcher.java prepare`。它准备 RFG 的固定原料及 Gradle 缓存；不得直接运行未准备的 Wrapper（首次启动可能下载）。中断后保留旧缓存，以空的项目缓存重新准备。日常入口先核缓存和 Wrapper 配置，再启动 Gradle 的离线任务；不依赖玩家实例、整合包或 Node.js。

日常命令按需要选择，不必全部跑：

| 目的 | 命令 |
| --- | --- |
| 编译 JAR | `java tools/Launcher.java gradle assemble` |
| 整体日常检查 | `java tools/Launcher.java gradle build` |
| 定向验证 | `java tools/Launcher.java gradle verifyCore`、`verifyUpdater` 或 `verifyMigration`（完整前缀相同） |
| 无完整模组依赖的 Java 快检 | `java tools/Launcher.java java-checks --quick` |
| 完整便携 Java 独立检查 | `java tools/Launcher.java java-checks` |
| 检查维护工具与合成故障 | `java tools/Launcher.java test` |
| 清理项目生成目录 | `java tools/Launcher.java gradle clean` |

JAR 在 `build/gradle/project/product/`，普通构建自动派生[内部版本](docs/development.md#21-开发与阶段收束)，不能当作发行原件。可用 `java tools/Launcher.java version internal` 查看当前版本。浅克隆或缺少可达的同线发行标签时需先补齐历史和标签。

### 完整候选与本地安装

正式候选必须完整验证，内部试用按实际风险选择范围（Node.js、四版静态官包目录；不等同四版真实游戏）：`java tools/Launcher.java verify-full "<官包目录>"`。仅需检查当前正式候选的编译与布局比对时可用 `java tools/Launcher.java compare-candidate`，它不替代完整验证。实际产物保留在 `build/gradle/results/`，按路径及 SHA-256 核对。对生成的页面执行 `node test/preview.js "<结果目录>/pages/index.html"`；正式发行由维护者批准并按[发布手册](docs/release.md)执行。

只有明确授权的实例才执行 `java tools/Launcher.java install <确切实例名> --build`（本次成功构建），或以 `--jar <明确原件路径>` 代替 `--build`。可通过 `--instances-dir` 或忽略的 `build.local.json`（[示例](build.example.json)）配置实例；普通编译不需要它，不自动安装。安装前须能确认目标游戏已退出；Windows 使用系统进程查询，状态不可确认即停止，不强制覆盖。

## 维护入口

- [执行原则](AGENTS.md)、[分支与标签授权](docs/collaboration.md#分支与标签授权)、[交付授权](docs/collaboration.md#交付授权)。
- [开发与维护规范](docs/development.md)：仅按本次涉及的配置、迁移、界面及验证章节查阅。
- [发布手册](docs/release.md)：正式发行、审核、历史和中断恢复。
- [历史遗留与技术债务](docs/historical-debt.md)：真实兼容对象、延期理由和复查节点。
- [README](README.md)、[各版更新说明](releases/) 面向玩家。

[CI 检查范围与验收要求](docs/development.md#42-构建依赖与命令)区分日常检查、完整产品验证和实机验收。

## 历史升级路径表

完整的[历史升级路径表与固定版本下载入口](docs/historical-debt.md#历史升级路径表)在维护记录中。此处保留入口，让已发布更新日志中的旧链接仍然有效；记录只在原表维护。

日常成果看 [2.9 主线历史](https://github.com/Embrise/GTNH-ClientTweaks/commits/2.9)。维护者直推的改动可从提交查看检查结果，经 PR 合入的改动还可查阅对应讨论和审查记录。交付方式见[本地协作](docs/collaboration.md#交付授权)。

旧开发体系的一次性归档（均非发行）：

- [Beta2 原始 70 笔提交与变更](https://github.com/Embrise/GTNH-ClientTweaks/compare/6742e6d...archive%2Fv2.9-0.4.1-beta2-history)，本地 `git log 6742e6d..archive/v2.9-0.4.1-beta2-history`；原始末点 `35dc5b6`。
- [PR #2 原始 64 笔提交与变更](https://github.com/Embrise/GTNH-ClientTweaks/compare/6fc1eed...archive%2Fpr-2-history)，本地 `git log 6fc1eed..archive/pr-2-history`；原始末点 `39e054e`（[PR #2](https://github.com/Embrise/GTNH-ClientTweaks/pull/2)）。

`git show archive/v2.9-0.4.1-beta2-history` 或 `git show archive/pr-2-history` 查附注对应关系。文件树等价不代表具有相同提交祖先。

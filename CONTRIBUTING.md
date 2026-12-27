# 贡献指南

欢迎为 GTNH-ClientTweaks 提交问题、测试反馈和修复。先确认对应的 GTNH 与模组版本，提供可复现的步骤；报告错误或提交变更时，不附带真实玩家账户、世界、服务器地址、私有路径或凭据。

## 开始贡献

- 确认对应 GTNH 与模组版本，先核[提交身份与隐私](docs/development.md#提交身份与隐私)及 [AGENTS.md](AGENTS.md) 的执行入口，再按任务查阅[开发与维护规范](docs/development.md)相关章节；无须逐次通读整份规范。
- 准备 Python 与 JDK25、JDK8，按[本地构建与验证](#本地构建与验证)首次准备、编译和定向检查。以[源码入口与对应测试](docs/development.md#41-代码目录结构)定位模块。首次贡献启用隐私检查钩子（已有钩子按规范合入，勿覆盖）；验证过的独立变更及时提交。
- 完整验证使用下方 Gradle 命令（需要 Node.js 和已明确的四版静态官包目录）。只有明确授权的测试实例才能使用 `python install.py <实例标识> --build` 或 `--jar <明确路径>`；构建不自动安装。
- 玩家使用方式见 [README.md](README.md)，正式版历史见 [CHANGELOG.md](CHANGELOG.md)，公开预发布说明见 [releases/](releases/)。

## 维护入口

- [功能交付与发行](docs/development.md#15-功能交付与发行)：普通功能分支、独立验证、PR 合入和单独发行审批；[Git 协作及分支结构](docs/development.md#1-git-提交与协作规范)、[版本号与发布规范](docs/development.md#2-版本号与发布规范)
- [整合包适配、配置、迁移及界面维护](docs/development.md#3-整合包适配配置与迁移维护规范)、[代码审查与文档维护](docs/development.md#44-代码审查与文档维护)
- [发布手册](docs/release.md)：候选准备、玩家说明格式、验收、明确授权后的正式发布与中断恢复。
- [历史遗留与技术债务](docs/historical-debt.md)：已确认负担、现行契约、退出验证、历史恢复与待核方案。

## 历史升级路径表

完整的[历史升级路径表与固定版本下载入口](docs/historical-debt.md#历史升级路径表)在维护记录中。此处保留入口，让已发布更新日志中的旧链接仍然有效；记录只在原表维护。

日常成果看 [2.9 主线历史](https://github.com/Embrise/GTNH-ClientTweaks/commits/2.9)，开发过程、讨论、审查和检查结果看对应 PR。日常默认在本地 `dev/2.9` 开发，明确独立功能用 `feature/2.9/<名称>`；交付分支保留真实提交，外发审查后创建 PR，默认 Squash and merge；小修及其他合入方式按[实际交付目的和风险](docs/collaboration.md#从想法到独立交付)选择，不再默认另建历史标签。

旧开发体系的一次性归档（均非发行）：

- [Beta2 原始 70 笔提交与变更](https://github.com/Embrise/GTNH-ClientTweaks/compare/6742e6d...archive%2Fv2.9-0.4.1-beta2-history)，本地 `git log 6742e6d..archive/v2.9-0.4.1-beta2-history`。原始末点 `35dc5b6`，与整理末点 `8014f6f` 文件树相同；旧同义标签 `2.9/v0.4.1/beta2-history` 已删除，原始提交由现归档完整保留。
- [PR #2 原始 64 笔提交与变更](https://github.com/Embrise/GTNH-ClientTweaks/compare/6fc1eed...archive%2Fpr-2-history)，本地 `git log 6fc1eed..archive/pr-2-history`。原始末点 `39e054e`，与 [PR #2](https://github.com/Embrise/GTNH-ClientTweaks/pull/2) 的整理结果和合入文件树相同。

`git show archive/v2.9-0.4.1-beta2-history` 或 `git show archive/pr-2-history` 查附注对应关系。文件树等价不代表具有相同提交祖先。

## 本地构建与验证

Gradle Wrapper 9.7.1 / RFG 2.0.5 是唯一生产构建（目标 Java 8）。设置 `JAVA_HOME`（JDK25）、`JDK8_HOME` 和本项目的 `GRADLE_USER_HOME`（项目下 `build/gradle/user-home`）；普通编译不需要 Python、私有整合包或玩家实例。检查与首次准备需要 Python 3.9+，完整验证另需 Node.js 与四版静态官包。

首次准备（仅在批准联网后执行）用 `python -m tools.gradle_bootstrap --prepare`，用于初始化 RFG 绕过 Gradle 依赖校验的固定原料及 Gradle 缓存。中断时退出本项目相关进程，将 `build/gradle/user-home` 改为未占用的同级名称，再获准重试。不要删除旧成品。日常使用标准 Gradle 命令；首次 Wrapper 启动可能联网，未准备缓存时勿直接执行。

Windows PowerShell 示例（POSIX 将 `gradlew.bat` 改为 `./gradlew`，设置相同的绝对缓存路径）：

```powershell
$env:GRADLE_USER_HOME = Join-Path $PWD 'build/gradle/user-home'
.\gradlew.bat assemble
.\gradlew.bat build
.\gradlew.bat verifyUpdater
.\gradlew.bat fullVerification "-PpackDir=<四版静态官包目录>"
.\gradlew.bat clean
```

日常 JAR 位于 `build/gradle/project/product/`，是 Gradle 管理的增量输出；公开源版号自动派生内部 -dev1，源码不变。显式安装或完整验证才在 `build/gradle/results/` 保留本次独立成品；交付以具体路径及 SHA-256 为准。完整验证同时保留实际编译输入和网页。clean 只清本项目生成目录，不删除旧验收包或发行材料。独立轻检查 `python -m tools.java_checks --quick` 可使用 JDK17+，不需要完整 Gradle 依赖。

明确授权后，`python install.py <实例标识> --build` 只安装本次成功的 Gradle 成品；`--jar <明确实际路径>` 可安装单独核准的原件。实例配置可用 `--instances-dir` 或复制可选 [build.example.json](build.example.json) 至忽略的 build.local.json；普通构建无需配置它。正式发行见[发布手册](docs/release.md)，内部成品不产生公开更新材料。

本地贡献、保存与 PR 前检查依照[本地协作与交付](docs/collaboration.md)，模板见 [.github/pull_request_template.md](.github/pull_request_template.md)。外部贡献者使用真实署名；本地审查不冒充远端审批。

现有 CI 运行轻量检查；完整产品 CI 需另行验证。

# 贡献指南

欢迎为 GTNH-ClientTweaks 提交问题、测试反馈和修复。先确认对应的 GTNH 与模组版本，提供可复现的步骤；报告错误或提交变更时，不附带真实玩家账户、世界、服务器地址、私有路径或凭据。

## 开始贡献

- 确认对应 GTNH 与模组版本，先核[提交身份与隐私](docs/development.md#提交身份与隐私)及 [AGENTS.md](AGENTS.md) 的执行入口，再按任务查阅[开发与维护规范](docs/development.md)相关章节；无须逐次通读整份规范。
- 准备 Python 与三个编译所需 JDK，按[本地构建与验证](#本地构建与验证)首次准备、编译和定向检查。以[源码入口与对应测试](docs/development.md#41-代码目录结构)定位模块。首次贡献启用隐私检查钩子（已有钩子按规范合入，勿覆盖）；验证过的独立变更及时提交。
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

Gradle 是唯一生产构建，使用仓库 Wrapper 9.7.1 与 RFG 2.0.5，目标 Java 8。准备 Python 3.9+，显式设置 `JAVA_HOME`（JDK25）和 `JDK8_HOME`。JDK17 只用于独立的便携兼容性检查，不是生产构建的前置条件。普通编译也不需要维护者个人编译目录、玩家实例或整合包。首次通过固定官方来源准备依赖，验证摘要；以后普通构建离线且拒绝错误或缺失材料。已实际验证两份本机独立空缓存取得同一 JAR、离线重建成功。其他电脑、IDE、跨系统、真实 CI 与实机结果仍按实际需要确认，不阻塞正常本地开发。

```text
python tools/gradle_build.py --prepare
python -m tools.checks
python -m tools.java_checks --quick
python tools/gradle_build.py assemble
python tools/gradle_build.py check
python tools/gradle_build.py fullVerification --pack-dir <四版静态官包目录>
python tools/gradle_build.py clean
```

首次准备中断时，不要运行 clean、删除整个 `build` 或在半成品缓存上重试。确认这是本项目创建的缓存，并退出使用它的构建、Gradle 和 IDE 进程。只将 `build/gradle/user-home` 改为同级未占用的新名称（例如 `user-home.failed-1`），再单独获准运行 `--prepare`。原缓存字节及邻近的成品、收据、发行材料都保留；新尝试从空缓存开始，不信任或复用失败材料。已有正常缓存直接离线构建，不需要重做准备。

首构只需执行一次 `--prepare`（需要网络授权）；日常用源码/便携快检、assemble 及按实际变化选择 check 或定向回归。完整验证需四版静态官包和 Node.js。普通内部构建可从公开源版号自动派生合法 -dev1，不修改源码版号或自动执行更新。

成功制品以 `build/gradle/last-run.json` 本次 `artifact`、完整 SHA 和收据确定；独立原件在 `build/gradle/artifacts/`，完整验证的持久 JAR、页面及输入在 `build/gradle/results/`。相同完整输入/身份可复用原收据，实际源 commit/tree、dirty/unknown 可查。失败不选旧包，clean 不删除已有历史材料或陌生邻居。

明确授权后，`python install.py <实例标识> --build` 只安装本次成功的 Gradle 成品；`--jar <明确实际路径>` 可安装单独核准的原件。实例配置可用 `--instances-dir` 或复制可选 [build.example.json](build.example.json) 至忽略的 build.local.json；普通构建无需配置它。正式发行见[发布手册](docs/release.md)，内部成品不产生公开更新材料。

本地贡献、保存与 PR 前检查依照[本地协作与交付](docs/collaboration.md)，模板见 [.github/pull_request_template.md](.github/pull_request_template.md)。外部贡献者使用真实署名；本地审查不冒充远端审批。

真实候选 CI 等实际 runner、供应链与外发权限核定后接入，现 CI 保留不变。

# 贡献指南

欢迎为 GTNH-ClientTweaks 提交问题、测试反馈和修复。先确认对应的 GTNH 与模组版本，提供可复现的步骤；报告错误或提交变更时，不附带真实玩家账户、世界、服务器地址、私有路径或凭据。

## 开始贡献

- 确认对应 GTNH 与模组版本，先核[提交身份与隐私](docs/development.md#提交身份与隐私)及 [AGENTS.md](AGENTS.md) 的执行入口，再按任务查阅[开发与维护规范](docs/development.md)相关章节；无须逐次通读整份规范。
- 安装 Python 3.9+、JDK 17+，将 [`build.example.json`](build.example.json) 复制为本地忽略文件 `build.local.json`，按[构建依赖与命令](docs/development.md#42-构建依赖与命令)配置路径，运行 `python build.py`，构建和测试产物在 `build/`。以[源码入口与对应测试](docs/development.md#41-代码目录结构)查找具体模块。首次贡献启用隐私检查钩子（配置已有钩子时按规范合入，勿覆盖），验证过的独立改动及时本地提交。
- 仅本地检查与发布模拟用 `python release.py`（额外需要 Node.js）；按[本地实例安装策略](docs/development.md#43-实机验收与本地实例安装策略)在明确指定实例时才用 `python install.py <实例标识> --build` 或明确指定 `--jar` 安装，绝不因构建自动复制到玩家实例。
- 玩家使用方式见 [README.md](README.md)，正式版历史见 [CHANGELOG.md](CHANGELOG.md)，公开预发布说明见 [releases/](releases/)。

## 维护入口

- [完整开发至发布流程](docs/development.md#15-开发完成确认与未公开提交整理)：按任务分工、日常开发、独立审查、保护原始历史、整理及发布前审核；[Git 协作及分支结构](docs/development.md#1-git-提交与协作规范)、[版本号与发布规范](docs/development.md#2-版本号与发布规范)
- [整合包适配、配置、迁移及界面维护](docs/development.md#3-整合包适配配置与迁移维护规范)、[代码审查与文档维护](docs/development.md#44-代码审查与文档维护)
- [发布手册](docs/release.md)：候选准备、玩家说明格式、验收、明确授权后的正式发布与中断恢复。
- [历史遗留与技术债务](docs/historical-debt.md)：已确认负担、现行契约、退出验证、历史恢复与待核方案。

## 历史升级路径表

完整的[历史升级路径表与固定版本下载入口](docs/historical-debt.md#历史升级路径表)在维护记录中。此处保留入口，让已发布更新日志中的旧链接仍然有效；记录只在原表维护。

日常改动可从 [2.9 主线历史](https://github.com/Embrise/GTNH-ClientTweaks/commits/2.9) 和实际关联 PR 查阅；本地用 `git log --first-parent 2.9` 查看主线记录。

Beta2 的固定原始开发历史无需另建索引：[原始末点历史](https://github.com/Embrise/GTNH-ClientTweaks/commits/35dc5b6aa693f2403dcad65f9d7f143bae506532)、[整理末点历史](https://github.com/Embrise/GTNH-ClientTweaks/commits/8014f6ff820aff77b6bc6c4324c6e793f9aa1b1d)。本地查询：

- `git show 2.9/v0.4.1/beta2-history`：固定附注记录的映射。
- `git log 6742e6d..2.9/v0.4.1/beta2-history`：70 笔原始开发提交。
- `git log 6742e6d..8014f6f`：19 笔整理开发提交。

原始末点 `35dc5b6` 和整理末点 `8014f6f` 的文件树相同，发行点是 `6fc1eed`；文件树等价不代表保留相同的提交祖先关系。

## Gradle 本地构建（Python 完整构建仍为默认）

普通 Gradle 编译不读取维护者私有路径、真实实例或完整官包。使用仓库 Wrapper 9.7.1、RFG 2.0.5，Java 8 目标，显式设置 `JAVA_HOME`（JDK25）、`JDK8_HOME`、`JDK17_HOME`，需要 Python 3.9+；完整网页核验还需要 Node.js。

首次依赖准备使用固定来源及摘要，只在已获网络授权时运行 `--prepare`。普通命令离线，缺少材料或校验失败会拒绝；不自动接受新摘要。仍有既有已核缓存输入的隔离验证能力，已在同一 Windows 电脑的两个全新独立目录完成无作者缓存的首次准备，得到相同实际 JAR；从新缓存离线重建也已验证。不同机器、IDE、跨系统和真实 CI 仍须独立确认。

```text
python -m tools.checks
python -m tools.java_checks --quick
python tools/gradle_build.py --prepare
python tools/gradle_build.py assemble
python tools/gradle_build.py check
python tools/gradle_build.py fullVerification --pack-dir <四版已获准的静态官包目录>
python tools/gradle_build.py clean
```

- 普通编译生成内部身份。源为公开版时，构建自动派生合法 `-dev1`，不需修改源码版号；明确发行准备才使用源公开号。内部包不自动更新、下载或接管旧待处理文件。
- `build/gradle/last-run.json` 成功时记录本次实际完整 SHA、明确 artifact 路径及内部收据。保留的原件在 `build/gradle/artifacts/`，收据在 `build/gradle/receipts/`；相同输入复用原收据，真实源 commit/tree、dirty/unknown 及实际编译输入可追查，不从名称猜包。完整验证输出持久保留在 `build/gradle/results/`。
- `clean` 只清本次 Gradle 专用的已知生成目录，不认领原有 build 历史、旧实验目录、旧候选或陌生邻居。失败不回退到旧包。
- Python 完整构建 `python build.py` 暂时仍为默认；每次使用独立本地输出。获准安装时 `python install.py <实例标识> --jar <实际本次成功路径>`；在切换前 `--build` 仍使用现行默认。尚未通过默认切换全部条件，不据此自动退役 Python、安装游戏或发布。
- 正式候选与批准原件见[发布手册](docs/release.md)。内部收据不是发行审批。

本地贡献、保存与 PR 前检查依照[本地协作与交付](docs/collaboration.md)，模板见 [.github/pull_request_template.md](.github/pull_request_template.md)。外部贡献者使用真实署名；本地审查不冒充远端审批。

真实候选 CI 等实际 runner、供应链与外发权限核定后接入，现 CI 保留不变。

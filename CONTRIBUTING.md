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

## Gradle 4A 本地候选（可选，现行 Python 构建仍为默认）

普通候选编译不读取四项作者私有路径、玩家实例或完整整合包。使用仓库自带 Gradle Wrapper 9.7.1、RFG 2.0.5，产品仍以 Java 8 为目标，已验编译宿主 JDK25；RFG 补丁编译 Java8、反编译 Java17，CTR 已在未设置 JDK21_HOME 的冷缓存中完成构建，当前固定路线只需这三套。显式设置 `JAVA_HOME`、`JDK8_HOME`、`JDK17_HOME`，本地 Python 3.9+；完整 UI 检查还需 Node.js。

本候选只支持经过核对的离线缓存；首次下载或新机器材料准备还需另行确认来源、摘要和许可。用已经核对的 Gradle 缓存目录与 Wrapper 分发缓存目录准备独立工作区（不使用全局 Gradle/User Home）：

```
python tools/gradle4a.py --seed-cache <已核的缓存根目录> --seed-wrapper <已核的分发缓存根目录>
python tools/gradle4a.py assemble
python tools/gradle4a.py check
python tools/gradle4a.py build
python tools/gradle4a.py fullVerification --pack-dir <四版已获准的静态官包目录>
python tools/gradle4a.py clean
```

- 只在本地受控入口调用仓库 Wrapper；当前入口强制离线、隔离用户目录和缓存、禁扫描和外部上传；离线预检封住已知 RFG 直接获取入口，不代表操作系统级网络/文件沙箱。不要直接用未获核准的全局 Gradle、自动写验证摘要或任意镜像。正常普通构建无需四官包，完整验证缺任一静态官包会明确停止，不把部分检查当全量通过。
- B 使用 `build/gradle-4a/project/product/` 暂存编译结果；成功后按完整 SHA 保留独立原件。只在 `build/gradle-4a/last-run.json` 为 `completed` 时，以其中实际 `artifact` 路径、SHA-256、收据定位本次包；失败不回退到旧文件，不按时间猜包。需经明确授权安装时用 `python install.py <实例标识> --jar <本次artifact路径>`；发行仍走现有独立准备流程。
- `clean` 仅清理候选自身的已知生成目录；不删除原 `build/` 历史包、已有审核材料、缓存及相邻证据。目录归属标记或路径异常立即拒绝，不强制清理。缓存缺失/损坏应保留失败证据、核对来源后用独立已核缓存恢复，不覆盖其他项目或旧产物。
- 轻量日常检查用 `python -m tools.checks`、`python -m tools.java_checks --quick`。A 完整 `python build.py` 每次写入独立 `build/local-build-*/`；成功终端打印本次 JAR 路径，同目录有预览及 `pages/index.html`（可用 `node test/preview.js <本次页面路径>`）。安装须明确选包或使用 `--build` 仅装本次成功的新 A 包，旧原件不覆盖。A/B 普通开发均要求真实 dev 机器版；显式发行准备沿用固定发行路径。
- 实际陌生电脑、IDE、跨系统、外部 CI 和真实游戏环境尚未验收；未取得这些证据不切默认入口、不退役 A。不得据此自动安装、推送、发布或生成获审候选。普通编译和锁定校验支持本次已核明确依赖；新依赖需单独核来源，不能自动接受新摘要。

### 内部包身份与查验

候选构建结果附独立溯源收据，记录实际源码提交/tree/dirty（无完整Git证据则标未知）、缓存发行基线、生产输入和实际编译依赖/工具链摘要、完整JAR SHA。内部显示身份例为 `2.9-dev-g63401ff (base 0.4.1-beta2)`；本批仍保留经兼容验证的旧机器版号语法，不提前消耗公开版本。实际成品按完整SHA保持独立副本于 `build/gradle-4a/artifacts/`，构建及必要复查的收据在 `build/gradle-4a/receipts/`。同一来源无操作复用原收据，不重复造文件；新复查点保留原始来源，不冒称当前提交重新生成；仅在完整生产/编译输入及真实包摘要等价时允许复用。新内部包仅可手动浏览更新信息，不自动更新、下载、接管旧待处理文件或换包。旧dev4原件不覆盖、不改历史。 收据与完整 SHA 用于内部溯源和证据复用，不是发行快照或维护者批准；正式发行按[发布手册](docs/release.md)锁定并批准完整候选原件。

本地贡献、保存与 PR 前检查依照[本地协作与交付](docs/collaboration.md)，模板见 [.github/pull_request_template.md](.github/pull_request_template.md)。外部贡献者使用真实署名；本地审查不冒充远端审批。

真实候选 CI 等实际 runner、供应链与外发权限核定后接入，现 CI 保留不变。

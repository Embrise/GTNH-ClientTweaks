# 贡献指南

欢迎提交 GTNH-ClientTweaks 的修复、建议与测试反馈。报告问题时写明 GTNH、模组版本和复现步骤，不附带真实玩家账户、存档、私人路径或凭据。

## 开始贡献

1. 从适用主线做独立修改。[源码入口与测试](docs/development.md#41-代码目录结构) 可帮助定位功能。
2. 按实际改动验证即可：文案、文档只需 JDK17+ 与已准备的轻量 Gradle 分发，无需游戏或生产环境，运行 `java tools/Launcher.java checks`；Java 修改按下节编译或选择相关测试。
3. 验证后及时提交真实、清晰的改动及测试结果。外发前检查[身份与隐私](docs/development.md#提交身份与隐私)，首次贡献启用现有隐私钩子，不覆盖自己的钩子。普通 PR 不需要维护者专用安装配置、发行材料或历史整理。PR [模板](.github/pull_request_template.md) 只需交代改动、验证和实际风险。

## 本地构建与验证

**轻量维护只需 Git、JDK17+ 与独立的 Gradle 分发。** 在仓库根运行 `java tools/Launcher.java --help`（无需准备任何依赖）；首次获准联网执行 `java tools/Launcher.java prepare-tools`，此后命令离线复用项目专属 `build/gradle/user-home/` 中同一固定 Wrapper 分发，不解析宿主插件，不需游戏或整合包；轻量与生产共享依赖缓存但各有独立工程输出。旧 `tools-home` 不自动删除。生产构建另需 Git 完整历史及发行标签、JDK25（Gradle/RFG插件及产品编译）与 JDK17（RFG反编译和宿主补丁编译），以及已准备好的 Gradle 缓存。当前生产构建使用 Gradle Wrapper 9.7.1 / RFG 2.0.5，产物目标为 Java 8 字节码及 API（`--release 8`）；不把静态或隔离 JVM 检查当成两类官包的实际游戏兼容声明。

首次准备设置 `JAVA_HOME`（JDK25）；常规安装的 JDK17 由 Gradle 自动发现，非标准安装目录可设 `JDK17_HOME` 或 Java 的标准 Gradle 属性 `-Dorg.gradle.java.installations.paths=<路径列表>`；如果通过 JDK17 启动 `java tools/Launcher.java`，可直接使用当前 JVM。不会自动下载未知工具链，CI 固定工具链版本。，仅在批准联网后运行 `java tools/Launcher.java prepare`。它准备轻量工具、生产 RFG 的固定原料及实际编译依赖，不生成玩家 JAR；首次生产编译在随后离线任务完成。不得直接运行未准备的 Wrapper（首次启动可能下载）。中断后重试会复用已校验的完整固定原料；缺失项可重新准备，冲突或未验证的局部树停止并提示具体路径，保留旧材料。日常入口先核缓存和 Wrapper 配置，再启动 Gradle 的离线任务；不依赖玩家实例、整合包或 Node.js。

日常命令按需要选择，不必全部跑：

| 目的 | 命令 |
| --- | --- |
| 编译 JAR | `java tools/Launcher.java gradle assemble` |
| 整体日常检查 | `java tools/Launcher.java gradle build` |
| 定向验证 | `java tools/Launcher.java gradle verifyCore`、`verifyUpdater` 或 `verifyMigration`（完整前缀相同） |
| 无完整模组依赖的 Java 快检 | `java tools/Launcher.java java-checks --quick` |
| 完整便携 Java 独立检查 | `java tools/Launcher.java java-checks` |
| 检查维护工具与合成故障 | `java tools/Launcher.java test`，或定向 `java tools/Launcher.java test CommonTest` |
| 标准 CI 生产验证（实际 JAR、身份、Java 8、产品快检） | `java tools/Launcher.java gradle verifyProductCI` |
| 同一产品 JAR 的 Java 8 / 17 实际隔离 JVM 验证（另设 JDK8_HOME） | `java tools/Launcher.java gradle verifyRuntimeCompatibility` |
| 清理项目生成目录 | `java tools/Launcher.java gradle clean` |

JAR 在 `build/gradle/project/product/`，普通构建自动派生[内部版本](docs/development.md#21-开发与阶段收束)，不能当作发行原件。可用 `java tools/Launcher.java version internal` 查看当前版本。浅克隆或缺少可达的同线发行标签时需先补齐历史和标签。

### 工程模型与验证分级

维护工程在 [tools](tools/build.gradle)，可独立导入支持 Gradle 的 IDE（Gradle user home 设为已准备的 `build/gradle/user-home/`）；同一独立输出域的并发命令由 OS 文件锁等待，避免两个 JDK/daemon 重写正在使用的维护类，生产复合工程仍有独立输出；Foundation、身份、隐私、源码检查及事务源码集分别编译，维护测试使用 Gradle JavaExec 的独立任务（例如 runCommonTest，可在 IDE 运行或调试）。生产工程单向消费维护工程，不需从 Gradle 回调动态编译程序。修改独立规则时只运行实际相关验证；共享规则仍核对所有实际消费者。

| 阶段 | 最低要求 | 何时扩大 |
| --- | --- | --- |
| 日常开发 | 按改动运行定向检查/测试 | 影响产品编译、共享规则或安全保护时补相应生产与异常测试 |
| 本地提交 | 隐私钩子核实际暂存区；按风险完成相关测试 | 测试后相关输入变更时重验；不能用工作树隐私代替暂存隐私 |
| 已授权直推 / PR | 同一质量门槛；外发前核实际提交链与身份、权限 | 复杂、高风险变更先独审，走 PR；主线与 PR 均由 CI 标准验收 |
| CI | 完整历史隐私、源码检查、维护回归、独立便携 Java、干净环境真实生产 JAR 与产品快检 | 受影响的重型场景另行安排并留证，不以 CI 快检冒充完整候选 |
| 正式发行 | 完整候选、四版官包、规模、产品验证、获审原件与实际外部状态核验 | 按发布手册复用同对象、同输入范围的有效证据；失败/变化必须重验 |

对同对象、真实输入及验证规则均未变且覆盖当前风险的已有可信结果不机械重复计算；安全、权限、真实外部状态和候选原件身份必须实时确认。Gradle 自身按任务输入增量复用，不另建凭空的证据系统。CI 的快检不替代完整候选和实机验收。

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

# 开发与发行

## 环境和任务

Windows 使用 `.\gradlew.bat`，Linux 和 macOS 使用 `bash ./gradlew`。JDK 25 运行 Gradle，CI 同时准备 JDK 8 和 25。若工具链下载受限，可在本机安装相应 JDK 并用 `javaToolchains` 确认发现结果。

主代码按 Java 17 编译。GTNHGradle 使用 JVM Downgrader 生成一个多版本 JAR，包含 Java 8 基础类和 Java 17 覆盖类。降级调用所需的兼容实现由 GTNHLib 提供。新增 JDK API 时需验证目标整合包中的 GTNHLib 支持该调用。仅发布重混淆后的正式产物，`-predowngrade.jar` 是中间文件。

合成站的 `station.bin` 作为资源打包，独立更新助手在游戏外运行。二者均单独按 Java 8 编译。调整助手依赖时同步检查 `addon.gradle` 的 `standalone` 和 `UpdateApplier.CLASS_RESOURCES`，确保助手只需要 JRE。

| Wrapper 任务 | 用途 |
| --- | --- |
| `setupDecompWorkspace` | 首次配置 IDE 时准备 Minecraft 和 Forge 源码 |
| `test` | 执行 JUnit 5 测试，包含生产 JAR 验证 |
| `:buildSrc:test` | 在独立临时仓库验证标签、修订继承、发行条目及版本冲突规则 |
| `check` | 执行项目检查 |
| `clean build` | 清理后构建和检查，生产包由 `reobfJar` 生成 |
| `installMod -PmodsDir=...` | 检查后安装到已有的客户端 mods 目录 |
| `verifyReleaseAvailable -PcandidateTag=...` | 只读核对候选版本与已占用版本，无需先打标签。公开版本需要联网 |
| `prepareRelease -PreleaseTag=...` | 从干净的带标签提交生成本地发行文件 |

测试报告在 `build/reports/tests/test/index.html`。依赖已缓存后可以加 `--offline`。Windows 上若 `clean` 报告 Minecraft JAR 被锁定，先关闭正在使用该文件的程序，再运行 `.\gradlew.bat --stop` 并重试。

使用官方 ExampleMod1.7.10 starter 的 Wrapper 和 GTNHGradle 约定插件。修改依赖用 `dependencies.gradle`，兼容线和 Forge 配置在 `gradle.properties`。构建从 Git 派生版本，由 GTNHGradle 写入 `BuildVersion.VALUE` 和 `mcmod.info`，并用于生产 JAR 的文件名。客户端、换包助手和 Gradle 共用 `VersionRules`。更新器只比较同轨道版本，归档迁移提示按模组自身版本比较，仍支持无轨道的旧归档。第三方依赖上下限仍按数字前缀比较。已有源码保留原格式，未启用自动风格检查。

## 修改补丁

普通 Java 代码使用 Forge 开发环境的映射名，ASM 匹配生产类的字符串保留 SRG 名称。`src/station/java` 中的同名模板独立编译，只有外部类以 `station.bin` 进入 JAR。不要把模板的占位类放入主源码。需要重混淆的 Minecraft 字段访问应留在主源码中。

更换 TinkersConstruct 版本时，检查 `dependencies.gradle` 的坐标并运行 `test`。测试会在生产版目标类上执行注入。合并前还应在独立 GTNH 测试实例验证以下行为。

- 打开主菜单和暂停菜单中的设置，切换整数与半级缩放，检查按钮点击和滚动裁剪。
- 给合成站连接大容量储物容器，检查四种布局、滚动条、槽位点击和 NEI 遮挡。
- 在临时实例导出个人设置和服务器列表，预览、导入、重复导入并恢复备份。
- 核对模组列表中的显示版本、更新检查以及中英文界面。

## 迁移代码的职责

- MigrationData 只保存对应功能的原生观察。设置字段比较与精确选择由 SettingsReview 负责；MigrationPlan 冻结选择后才允许写入。
- 矿脉、地图、节点、书签和服务器各在自己的 NativeFeature 实现中负责扫描、风险和迁入。共用的文件检查、事务、归档协议仍由公共入口负责。增加新功能时不要把规则复制到多个入口。
- BackupTransaction 在工作区先备妥恢复数据；普通文件可回滚，首个存档目录开始公开写入后不可取消。真实部分失败保留恢复记录和已写入数据，不能假装整组回滚。
- MigrationFlow 的封闭状态持有相应页面唯一的数据，页面动作不得依赖不属于自己的历史预览。

## 版本与发行

- 每条兼容线使用 `<兼容线>`、`dev/<兼容线>` 和 `dev/<兼容线>-<任务名>`，例如 `2.9`、`dev/2.9`、`dev/2.9-config-editor`。分支中声明的兼容线须与 `bootstrapVersion` 一致。CI 支持两段和三段兼容线，并继续检查 `main`。分离 HEAD（包括 CI 检出的 PR 合并提交）不加任务名。
- 新兼容线在 `gradle.properties` 设置起始机器版本，在 `releases/<兼容线>/compatibility.json` 声明 `gtnhRange` 和 `requiredMods`。参见 [2.9 配置](releases/2.9/compatibility.json)。范围使用同线的单个完整版本或以 `–` 连接的起止版本。依赖按模组 ID 设置可选的数字上下限 `min`、`max`，均含端点。构建把范围写入 `mcmod.info`，公开发行条目同时带上范围和依赖。迁移用的精确整合包基准另见 `packs.json`。
- 开发构建需要完整 Git 历史。同线可达标签按 `git rev-list --count <base>..HEAD` 选最近基准。距离相同时先选公开版本较高的基准，再选同一公开基准下序号较高的阶段标签。这项规则只用于选 Git 基准。没有可达的同线标签时，用 `bootstrapVersion` 和唯一的根提交。日常开发无需确定下一次发行版本。新仓库的首次正式版也应按发布计划选择版本，启动基准不视为已发布的 Git 标签。
- 同一个版本派生标签 `2.9/v0.4.2`、机器版本 `2.9-0.4.2` 和游戏内显示 `v0.4.2`。同一基础版本的公开顺序是 `-preN < -betaN < -rcN < 普通正式版 < +revN`。阶段版在公开基准后附加 `+stageN`。普通构建即使在标签提交也会附加 `+dev`、可选任务名、提交距离、提交者时间（UTC+08:00）和短哈希。未提交改动会追加 `.dirty`。内部版只能在游戏里手动查看正式更新信息。

1. 运行 `.\gradlew.bat verifyReleaseAvailable "-PcandidateTag=2.9/v0.4.2"`。核对本地标签、原项目公开标签及线上清单（包括历史记录）。同一基础版本的公开顺序只能前进。已有发布记录的兼容线若无法读取清单，核查会失败。该任务只检查版本占用，不代替标签构建的提交和继承校验。
2. 添加 `releases/<兼容线>/v<模组版本>/notes.md`。修订版可包含问题修复、功能优化和小规模功能追加。序号从 1 开始连续递增，普通正式标签及每个前序修订标签必须对当前提交可达。维护者还需确认内容累计。保留历史标签、资产和链接。
3. 运行 `.\gradlew.bat :buildSrc:test clean build`，检查报告并完成独立 GTNH 实例验证。维护者授权后，在已通过检查的提交上建立并推送规范标签。要在本地复核标签构建，在干净且位于该标签的工作树运行 `.\gradlew.bat build prepareRelease "-PreleaseTag=2.9/v0.4.2"`。本地准备文件可离线完成。
4. 标签 CI 复查版本占用，测试生产包，核对 `build/release` 下的 JAR、SHA-256、发行说明及更新条目。阶段标签跳过联网查重，只保留内部 CI 产物。公开标签生成 GitHub 草稿，核对 GitHub 返回的资产名、字节数、摘要和实际下载链接后，保留 `verified-update-entry.json` 工作流产物。若核对失败，草稿保持未公开，不能用猜测的 URL 更新清单。
5. 人工检查并公开草稿后，用实际公开链接重新下载，核对文件名、大小和 SHA-256。再由更新站点维护者审核 `update/<兼容线>/v1.json` 的变更。保留适用的 `history`、`prerelease` 和依赖限制。CI 无权写入更新站点。

详见[过渡发布计划](releases/transition.md)。

## 工程参考

Tempora、TinkersConstruct、NotEnoughItems、Hodgepodge、GTNHLib、GT5-Unofficial 和 Angelica 的分支验证与标签发行分开。这里沿用这项约定和 GTNHLib、GT5 的 JUnit 5 配置，用仓库内可复用工作流处理本项目特有的安装检查、更新清单和草稿。

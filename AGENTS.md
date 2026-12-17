# AGENTS.md

在本仓库工作的所有 AI 编程助手必须遵守以下协作约定（完整规则见 [CONTRIBUTING.md](CONTRIBUTING.md)）：

1. **开始前先检查工作区**：修改文件前运行 `git status --short` 与 `git log -n 5 --oneline`，确认是否有并发/未提交改动，避免互相覆盖。
   - 发现已有源码改动（含已暂存、未暂存和未跟踪文件），先按 [及时提交原则](CONTRIBUTING.md#11-及时提交原则) 核对相关文件、验证并单独提交。不得跳过这些改动直接用旧提交构建交付包。
   - 开始新任务前和每次提交后复查 `git status --short`，确认输出为空。遇到并发编辑或验证失败，先协调或排查，保留现场，不为清空工作区丢弃改动或强行提交。
2. **改完必须验证**：凡涉及 `src/`、`assets/`、`test/`、`template/`、`preview.html`、`mcmod.info` 或 `build.py` 的改动，提交前必须运行 `python build.py` 并确认全部测试通过。
3. **及时、规范地提交**：
   - 每完成一个明确迭代（`devN`）、功能修复或文档整理且验证通过后，**立即提交**（按需推送到当前兼容线远程分支，如 `origin/2.9`），不要留存已完成改动在工作区。源码分支按兼容线命名（如 `2.9`、未来 `2.10`），GitHub Pages 静态站点由独立的 `gh-pages` 分支托管。
   - 使用 **Conventional Commits** 格式：`<type>(<scope>): <简明描述>`（如 `feat(migration): ...`、`fix(ui): ...`、`docs: ...`）。
   - **禁止**在提交标题前写版本号（如禁止 `0.2.0-dev7：...`）。
   - 代码改动与独立文档整理尽量分拆提交。
4. **版本号管理**：
   - 版本号采用 `<兼容线>-<X.Y.Z>`（开发版 `<兼容线>-<X.Y.Z>-devN`，如 `2.9-0.2.0-dev25`）；开发迭代递增 `-devN`，纯文档/规范修改不递增 `devN`。
   - 开发版不写 [`CHANGELOG.md`](CHANGELOG.md)、不打 Tag、不发 GitHub Release，也不向 `gh-pages` 推送 `update/<兼容线>/v<N>.json`。
   - 正式发布必须严格遵循 [开发规范第 2.2 节](CONTRIBUTING.md#22-正式发布)的**推源码分支与 Tag → 发布 GitHub Release 并上传 JAR → 推送 `gh-pages`** 顺序：因为 `update/<兼容线>/v<N>.json` 随 `gh-pages` 分支在 GitHub Pages 上线，先推 `gh-pages` 会导致客户端检查到新版本但 `downloadUrl` 返回 `404`。
5. **编码与设计底线**：
   - 所有文本文件保持 **UTF-8（无 BOM）+ LF（`\n`）**。
   - 配置版本与兼容迁移集中维护在 [`ConfigStore`](src/gtnhclienttweaks/config/ConfigStore.java)，业务类不留旧键逻辑。专用转换须按 [开发规范第 3.2 节](CONTRIBUTING.md#32-配置集中迁移configstore) 标记 `CONFIG_REVIEW`。旧路径集中在 `ClientTweaksPaths`，标记 `STORAGE_REVIEW`。保持轻量静默兼容、不额外添加过渡提示，到达复查版本（当前标记 `0.4.0`）时由构建提醒再决定清理或延期，不删除历史文件。
   - 数据迁移产物必须保持 100% 模组原生文件，卸载本模组后游戏与所有迁移数据仍可正常使用。
   - **不要**自动同步构建产物到用户的 PrismLauncher 实例目录，仅在用户明确要求安装到指定实例时操作，并注意检查游戏是否关闭与唯一 JAR 校验。
6. **界面迭代**：先读 [开发规范](CONTRIBUTING.md) 第 3.4–3.6 节；普通控件沿用原版绘制，检查异步状态切换、双语小窗口与资源包兼容性，区分自动化和实机结果。

## 发布快捷入口

- 只有维护者明确指定发布才执行。先看 [发布手册](RELEASE.md) 的文件表，核对提交与差异。Beta/RC 只改版本和对应 Markdown，正式版另按开发规范第 2.2 节准备。
- 一次执行 `python release.py --publish <完整版本号>`。已包含构建、测试、提交、标签、上传、Pages 与在线验证。不要重复构建、手写 API 调用或切分支。仅本地检查用 `python release.py`。
- 成功只汇报版本、发布链接、线上验证和未完成事项。失败看末尾及 `build/release-check.log` 的相关片段。保留原始构建并按手册续跑，不整段输出日志、清单或凭据。

## 本地实例安装快捷入口

- 仅在用户明确要求装入指定实例时执行，禁止在构建或提交后自动同步。
- 一条命令完成安装：`python install.py <实例标识...>`（如 `python install.py 293`、`python install.py 290 293`、`python install.py --list`；若源码有未构建改动加 `--build`）。
- 脚本会读取 `build.local.json` 中的 `GTNH_INSTANCES`（缺省时回退自 `GTNH_ASM` 推导），按 `instance.cfg` 名称（如 `GTNH290`–`GTNH293`）匹配实例，自动检查目标进程是否关闭、移除旧 JAR、复制新版并校验唯一 JAR 与 SHA-256。不要手写 PowerShell 管道、调用 `tasklist` 或逐层探测目录。

## 提交身份与隐私

- 使用贡献者本人确认的 Git 身份。AI 助手沿用维护者指定的仓库级身份，缺失或不一致时先询问，禁止自行改用匿名占位身份或修改全局配置。
- 测试使用虚构玩家、世界编号、示例域名和文档专用地址。真实样本须先脱敏，禁止提交原始账号标识、服务器地址、私人路径、密钥及游戏数据。
- 提交前检查暂存区差异和新增文件，截图需检查聊天、玩家名、坐标、地址及元数据。

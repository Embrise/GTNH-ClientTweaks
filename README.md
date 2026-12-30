# GTNH-ClientTweaks

面向 GTNH 2.9.0 至 2.9.3 的 Minecraft 1.7.10 客户端模组。功能包括半级界面缩放、合成站储物布局、设置和按键迁移、多人数据迁移、备份恢复及游戏内更新检查。

## 安装与升级

1. 退出游戏，确认启动器中当前实例的游戏目录。升级前备份原 JAR 和 `config/GTNH-ClientTweaks.properties`，将旧 JAR 移到实例外。
2. 选择发行页面上的 `GTNH-ClientTweaks-<机器版本>.jar`。带 `-dev` 或 `-sources` 结尾的文件仅供开发。内部 `+stageN` 和 `+dev…` 构建只用于试用。下载后可用 PowerShell 的 `Get-FileHash -Algorithm SHA256 文件名` 与同名 `.sha256` 文件核对。
3. 把生产 JAR 放入该实例的 `mods` 目录。检查 `mods` 和 `mods/1.7.10` 下只有这一份，包含曾经手动改名的副本。无需安装到服务端。
4. 启动客户端，在「选项」中进入「客户端增强」或「数据迁移与备份」。在控制设置中可绑定快捷键。

合成站布局和更新检查默认开启，半级缩放默认关闭。修改启动时加载的补丁后重启游戏。首次迁移前请备份目标实例，在预览中确认要合并的数据。

如需回退，退出游戏并将当前 JAR 移到实例外，恢复原 JAR 和对应的配置备份。若游戏提示有待应用的更新，先在更新界面处理，避免手动替换与更新器同时操作。

## 从源码构建

完整克隆 Git 仓库，在根目录使用 JDK 25 启动 Gradle Wrapper。首次执行需要联网下载依赖和工具链。主代码使用 Java 17，构建时将 Java 8 基础类和 Java 17 覆盖类打进同一个模组 JAR。请勿安装带 `-predowngrade` 后缀的中间文件。

```powershell
.\gradlew.bat build
```

生产包在 `build/libs`。从源码安装时，下面的命令会先执行检查，再将生产包放进指定的已有目录。请将路径改为自己的实例目录。

```powershell
.\gradlew.bat installMod "-PmodsDir=D:\Games\GTNH\.minecraft\mods"
```

相同文件会跳过。发现其他标准命名的本模组 JAR 或待更新包时，任务会停止，保留原文件。其他模组不受影响。

[开发、测试与发行](CONTRIBUTING.md) · [版本说明](releases/) · [许可证](LICENSE)

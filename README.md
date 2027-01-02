# Shepherd

Shepherd 是 Folia 1.21.11 的矿物管理插件，依赖 Foundry。服主可在 YAML 中定义物品、矿石、矿脉、开采掉落和原版矿伴生奖励，并生成和推送资源包。

从 0.2.0 起，使用 [CraftEngine 迁移模式](docs/shepherd-v2/craftengine-p4.md) 时，由 LL-Content 的 shepherd 模块定义物品，CraftEngine 注册物品和工作台配方。Shepherd 管理矿物玩法、开关、世界方块与旧库存兼容。未安装该模块时保留独立运行模式。

默认配置包含 72 个物品 ID 和 8 种可自然生成的矿石。默认在 `world` 生成 7 种矿石，在 `world_nether` 生成硫磺。旧区块补矿开关默认关闭。已有地图可由管理员[预览并一键全图补矿](docs/shepherd-v2/configuration.md#旧区块补矿)，不会自动重刷。

## 指令补全

输入 `/shepherd ` 并按 Tab 查看当前权限可用的子命令。普通玩家默认可以补全 `pack reload`。管理员输入 `/shepherd give @s mal` 可补全带 `ll:` 的物品 ID，输入 `/shepherd menu 孔` 可按中文名前缀补全。物品和数量提示随配置重载更新。

`retrogen` 提示已加载的世界。`--ore` 按所选世界列出已启用物品且该世界矿脉配置有效的矿石，实际补矿仍需开启对应的 `retrogen-enabled`。在当前世界做局部补矿时，可用 Tab 填入所在区块的 X、Z 和半径（0–8）。

## 管理员矿物背包

游戏内输入 `/shepherd menu` 即可领取已启用的物品，不需要切换创造模式。可放置的矿石排在前面，每页 45 项。左键取一个，右键取一组，物品直接进入自己的背包。底栏可以翻页、清除搜索或关闭。

输入 `/shepherd menu 孔雀石` 或 `/shepherd menu ll:malachite` 按名称或 ID 搜索。默认仅 OP 可用，`shepherd.menu` 允许自行领取物品，请勿授予普通玩家。

## 配置与运维

旧地图先备份，再用 `/shepherd retrogen preview all` 预览。`/shepherd retrogen apply all` 会分批加载所有已挂载且启用矿脉规则的世界中的旧区块并补矿。可将 `all` 换为世界名，也可追加 `--ore ll:hematite_ore` 只处理指定矿石。使用 `/shepherd retrogen status` 查看进度或 `/shepherd retrogen cancel` 停止。不会自动识别领地，取消不会撤销已写入的矿。

从 v0.1 升级时，停服替换 Shepherd JAR 并重启。根指令由 `/ll` 改为 `/shepherd`，不保留旧别名。请同步修改命令方块、菜单和脚本中的指令，例如 `/shepherd give @s ll:lignite 1`。物品命名空间 `ll:` 和权限节点 `shepherd.*` 保持不变。

- [服主与 AI 配置指南](docs/shepherd-v2/configuration.md) · [带注释的 YAML 模板](docs/shepherd-v2/examples/config-template.yml)
- [默认矿物配置](src/main/resources/config.yml) · [资源包配置](src/main/resources/pack.yml)
- [资源包部署](docs/shepherd-v2/packs.md) · [权限、备份和恢复](docs/shepherd-v2/operations.md)

已有服务器请合并配置子项。执行 `/shepherd check` 查看差异，确认后执行 `/shepherd reload`。首次发布资源包前，请将下载地址改成客户端可访问的地址。

## 构建

使用 JDK 21 和 Gradle Wrapper。Java 编译基线为 21，目标运行环境为 Java 21 和 25。当前验证过的 [Foundry 提交](https://github.com/ian171/Foundry/commit/cfdce61a6a5b82f70e63d8c480c5f3fb734b7975) 包含方块身份查询接口。

在 Shepherd 仓库根目录执行以下 PowerShell 命令。Linux 和 macOS 下将 `./gradlew.bat` 换成 `./gradlew`。

```powershell
git clone https://github.com/ian171/Foundry.git .p01/identity
git -C .p01/identity checkout --detach cfdce61a6a5b82f70e63d8c480c5f3fb734b7975
./gradlew.bat -p .p01/identity :foundry-api:jar
./gradlew.bat build
```

构建前先在相邻 LL-ItemAPI 仓库构建 0.1.0 普通库。可用 `./gradlew.bat build "-PfoundryApiJar=完整路径" "-PitemApiJar=完整路径"` 覆盖两项依赖路径。Shepherd 构建产物位于 `build/libs/`，已内嵌 LL-ItemAPI。不要安装测试探针。运行时需要完整 Foundry 插件和 Shepherd 插件。集成测试脚本依赖本地隔离服和测试客户端，常规 Gradle 构建不含实服验收。

## 协作

`main` 为默认分支，`dev` 用于集成。请从最新的 `dev` 创建功能分支，PR 目标选择 `dev`。发布时通过 `dev` 到 `main` 的 PR 合并。涉及实体、区块和世界时遵循 Folia 区域线程规则，使用公开 API，避免 NMS。

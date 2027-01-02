# P0 · CraftEngine 26.12.3 兼容性核查

2027-01-02，结论为**平台声明和字节码初筛通过，原样接入暂缓**。本轮仅检查发布文件、源码和本机已有环境，未向服务器安装插件。不能据此认定双 JVM 实服通过，也未观察到实际矿石损坏。

## 候选与证据

从 [Modrinth 版本清单](https://api.modrinth.com/v2/project/craftengine/version) 筛选同时含 folia 和 1.21.11 的服务端产物。选取 [26.12.3](https://modrinth.com/plugin/craftengine/version/66Teusdi)，2026-12-29 发布，Beta，变更记录含 Folia 偶发区块包丢失修复。筛选结果中没有标为 release 的版本。[官方 README](https://github.com/Xiao-MoMi/craft-engine/blob/26.12.3/README.md) 声明 Folia 和 JDK 21+。[Paper 对应版本建议](https://docs.papermc.io/paper/getting-started/#requirements) 为 Java 21，不能据此推断 Folia 上 Java 25 的插件行为。

| 项目 | 结果与限制 |
| --- | --- |
| 发布物 | craft-engine-plugin-26.12.3.jar，12,879,022 字节。SHA-512 与 Modrinth 元数据一致，ZIP CRC 校验通过。SHA-256 为 `11A6B2586607F2927920CEFEA420A44A9DECDBF7D26A086510F39DD3C55E637E` |
| Folia 1.21.11 | plugin.yml 与 paper-plugin.yml 都声明 folia-supported 为 true，STARTUP 加载。现有两套历史日志均为 Folia 1.21.11 build 14，529aabc，未加载本次 CE |
| Java 21.0.11 与 25.0.4.1 | 分别用 Microsoft JDK 的 jdeps 和 javap 检查同一 JAR，均返回 0。5,581 个 class 中 major 65 有 5,018 个，61 有 235 个，55 有 223 个，52 有 105 个，无预览字节码 |
| 未覆盖 | jdeps 使用 --ignore-missing-deps，不验证全部运行时下载依赖、方法链接、反射、动态生成类、Folia 线程归属或启停。Java 25 满足版本下限，尚无本组合实服结论 |

本机证据保存在忽略目录 `.p01/ce-p0/` 下，使用 verified.jar、versions.json、defaults.yml、deps21.txt、deps25.txt、bytecode21.txt 和 bytecode25.txt。核查时可用两套 JDK 重复以下命令，将 21 换成 25。

```powershell
jdeps --multi-release 21 --ignore-missing-deps -verbose:class verified.jar
javap -c -p -classpath verified.jar net.momirealms.craftengine.bukkit.plugin.BukkitCraftEngine net.momirealms.craftengine.bukkit.plugin.injector.RecipeInjector
```

## 接入边界

1. **NMS 是当前阻塞。** [BukkitCraftEngine.onPluginLoad](https://github.com/Xiao-MoMi/craft-engine/blob/611f0bf1c4484a432619bfa2d4d85dc26a41a450/bukkit/src/main/java/net/momirealms/craftengine/bukkit/plugin/BukkitCraftEngine.java#L179-L191) 在方块管理器未创建时初始化注册表，然后无条件调用 [RecipeInjector.init](https://github.com/Xiao-MoMi/craft-engine/blob/611f0bf1c4484a432619bfa2d4d85dc26a41a450/bukkit/src/main/java/net/momirealms/craftengine/bukkit/plugin/injector/RecipeInjector.java#L45-L57)。实际 JAR 的 javap 结果也显示调用和 LevelProxy、RepairItemRecipeProxy 引用。它使用 Byte Buddy 派生内部配方类。Bukkit 的公开配方注册接口不提供替换这些内部类的能力。关闭 recipe.enable、清空内容、业务插件不引用代理均不能消除该加载路径。按仓库规范，须明确允许外部 CE 自身在隔离服使用内部实现才进入 P1。该许可不延伸至自研代码或生产部署。若不允许，维持现状，可另评估 Bukkit 配方与物品公开 API，放弃 CE 的内部注入能力。
2. **八矿共用载体。** [OreIndex](../../src/main/java/ll/shepherd/OreIndex.java) 写入并检查 BROWN_MUSHROOM_BLOCK，[OreDisplays](../../src/main/java/ll/shepherd/OreDisplays.java) 也用它展示模型。CE 发布包内 resources/internal/configuration/mappings.yml 的 block_state_mappings 有 63 条棕色蘑菇方块源状态，六面全 true 不在源集合内。不同命名空间不能隔离方块状态。隔离试验应先移除该组映射及依赖它的示例，检查实际生效映射，再对比相邻更新、放置、自然生成、补矿、开采、卸载重载和重启后的真实方块、账本及客户端模型。
3. **资源包。** CE 默认 resource-pack.delivery.send-on-join 和 kick-if-declined 均为 true，reload_pack 工作流还有 send_pack。[Shepherd](../../src/main/java/ll/shepherd/PackDelivery.java) 按 UUID 管理请求。首轮禁用 CE 自动发送、拒绝踢出和工作流发送，保留 Shepherd 原策略。随后独立验证双包两种顺序、拒绝、重试、重连、裂纹和模型。仅关闭入服发送不够。
4. **配方与物品。** CE 默认开启 recipe.enable 和 recipe.inject-block-entities，ingredient-sources 为空。两个插件均监听合成预览及自动合成器，[MineralGuard](../../src/main/java/ll/shepherd/MineralGuard.java) 继续保护 ll 标记。首轮关闭 CE 配方和熔炉注入选项做对照，再逐项开启。保留 ll 命名空间，不复写 PDC，不将旧矿物直接接入 CE 配方。测试原版同载体、未知 schema、普通与 Shift 合成、自动合成、熔炼、燃料、村民交易和 CE 新配方，检查无误吞、复制或保护绕过。

## P1 放行条件

获得上述隔离试验许可后，用一次性副本和同一组 JAR 在两个 JVM 分别对照原服、精简 CE、最小新内容三种状态。未引入 CE 前留存世界、玩家、Foundry 数据及配置基线。除以上项目，还要验证 72 项物品、菜单、命令权限和补全、重载、跨区、停用，并检查日志。客户端未核对或任一功能退化均不得判定无损共存。试验结束停服并保留证据，生产环境不改动。

# Shepherd 0.1 候选版运维手册

适用 Folia 1.21.11-14，Java 21 或 25。交付包内的 Shepherd 0.1.0-SNAPSHOT 与 Foundry 0.0.1.4-SNAPSHOT（dev cfdce61）配套使用。同版本号旧 Foundry 可能缺少身份接口。以 SHA256SUMS.txt 为准，避免重复安装。RC01 交付包包含三项默认物品，当前开发版包含 72 项。数值与下载地址需服主定稿。

## 从 v0.1 迁移指令

停服替换插件并重启，单独重载配置不会更新指令注册。将脚本、菜单、命令方块中的根指令 `/ll` 更新为 `/shepherd`，控制台使用 `shepherd`。旧指令没有别名。只替换指令名，保留 `ll:lignite` 等物品 ID、资源包路径和原有权限。仅此次改名无需迁移世界或重新发布资源包。

## 升级到 65 项默认配置

此节记录早期 65 项配置的升级。当前 72 项配置的世界规则、补矿开关与黑玉限制见[配置指南](configuration.md#新区块生成)。

新装时自动生成[完整配置](../../src/main/resources/config.yml)。旧服升级前停服备份，换用新 JAR 后启动一次，插件会补齐 pack 目录缺失的内置素材，并保留已有同名文件。将新版 items 下从 sulfur 到 iron_chip 的 62 个条目合并到 plugins/Shepherd/config.yml 的 items 下。已有同名自定义项逐项核对，保留原有规则。执行 `/shepherd check` 和 `/shepherd reload`，确认 Published，再按[资源包说明](packs.md)检查、生成和发布。

新增的 62 个普通物品均已配图。旧服若仍有 ll:placeholder，请从新版配置合并对应的 model 字段并同步 pack 下的同名 PNG，再热加载配置、生成和发布资源包。

## 新增矿物

本节适用于 RC01 之后的多矿开发版。首次升级前停服备份世界、Foundry 和 Shepherd，替换 Shepherd JAR。旧版无法读回新版写入的区块记录，降级需一起恢复备份。升级后日常加矿只改 `plugins/Shepherd/config.yml`，无需改代码、矿物表或重启。

1. 参照[双矿完整配置](examples/multi.yml)，将 `amber_shard` 和 `amber_ore` 合并到已有的 `items`，将 `amber_ore` 的规则合并到 `ores`。已有的顶层键不要重复。物品键用小写英文、数字、下划线或短横线，引用写完整的 `ll:` ID。只加背包物品可省去矿石和生成规则。
2. 普通物品用 `minecraft:prismarine_crystals`，矿石用 `minecraft:brown_mushroom_block`。矿石的 `places` 和 `placement-item` 都填自身的完整 ID。已有 ID 不能在两类之间切换。按实际世界名填写 `worlds`，仅新区块生成。同世界各矿启用的最大矿脉数乘最大矿脉大小之和不得超过 256，重叠点按 ID 排序先到先得。
3. 在 `mining.drops` 明确指定掉落物。兼容旧配置时，未写 drops 的 xxx_ore 会尝试掉落同名 xxx 普通物品，没有匹配项则无普通掉落。空列表表示无普通掉落。原版矿额外奖励参见 [bonus-drops 示例](examples/p04.yml)。
4. 示例复用现有模型，两个矿石外观相同，身份与收益独立。执行 `/shepherd check`，确认新增项后执行 `/shepherd reload`，等待 Published。用 `/shepherd give @s ll:amber_ore 1` 放置测试，普通开采掉落琥珀碎片，精准采集返回琥珀矿石。重启读取 confirmed.yml，勿直接编辑它。
5. 独立外观可把模型改成 `ll:amber_shard` 和 `ll:amber_ore`，先在 pack 目录放入 amber_shard.png 和 amber_ore.png。可选配 amber_ore_crack_1.png 至 amber_ore_crack_10.png。平面物品和方块不能共用同一模型键。配置发布后按[资源包部署](packs.md)检查、生成及发布新包，在维护窗口完成两次发布。停用的历史定义仍参与打包，保留对应素材。

## RC01 安装与升级

1. 已有服务器先按下节停服备份。解压到临时目录，核对每个文件的 SHA-256。将 plugins 下两份 JAR 放入服务端 plugins，移走同名插件的旧版本并保留在备份里。不要把测试探针或离线服配置带上生产。
2. 在维护窗口内启动。确认 Foundry 启用，日志只出现一次 Shepherd ready。首次生成的 config.yml 提供三种身份。要启用新区块矿脉与原版矿额外奖励，先按实际世界名调整 examples/p04.yml，再将内容写入 plugins/Shepherd/config.yml。既有服逐项合并，保留其他定义及已有载体。
3. 执行 /shepherd check 和 /shepherd reload，核对变更并等待 Published。配置错误先修正再提交。重启优先使用 confirmed.yml。不要手改 confirmed.yml 或 pending.yml。可在隔离世界从只配置褐煤开始，加入示例的两个孔雀石条目及配套规则，预览应出现两个 added。
4. 资源包 Shepherd-P05.zip 可交给第三方托管。自管时编辑 plugins/Shepherd/pack.yml，默认回环 URL 只适合本机。执行 /shepherd pack check、/shepherd pack generate，检查 releases 下 ZIP 与地址。外部模式先上传，再 /shepherd pack publish。用 /shepherd pack status 核对当前版本和 loaded。换包前保留旧 URL、ZIP 和源素材。详见 [资源包说明](packs.md)。
5. 让测试账号重连，核对孔雀石身份、手持与掉落、旧区块奖励、新区块矿脉、精准采集后放置。若有重复掉落、越权、区域线程报错、非预期旧区补矿、普通方块冲突或存档不一致，继续封服排查。

## 命令与权限

矿物背包的 `shepherd.menu` 独立于 `shepherd.give`，允许玩家在任意游戏模式下反复给自己发放物品，不是只读浏览权限。左键领取 1 个，右键领取一组（取物品堆叠上限与 `limits.give-max` 的较小值）。空间不足时整次取消，不掉落。菜单打开期间无法整理背包。撤权或发布新配置后，点击旧菜单不会发放，请重新打开。

| 命令或行为 | 权限 | 默认 |
| --- | --- | --- |
| `/shepherd menu [名称或 ID]` 打开矿物背包并自取 | shepherd.menu | OP |
| /shepherd give <玩家名或选择器> ll:malachite 64 | shepherd.give | OP |
| /shepherd check 预览配置 | shepherd.check | OP |
| /shepherd reload 发布矿物配置 | shepherd.reload | OP |
| /shepherd retrogen preview、apply、status、cancel [旧区块补矿](configuration.md#旧区块补矿) | shepherd.retrogen | OP |
| 开采 | shepherd.mine | 所有玩家 |
| /shepherd pack check、generate、publish、status、rollback、send <玩家>、sendall | shepherd.pack.admin | OP |
| /shepherd pack reload 自助重新加载 | shepherd.pack.reload | 所有玩家 |

发放数量默认 1–4096。@a 为全部在线玩家，@s 和 @p 均指执行命令的玩家。控制台用准确玩家名或 @a。目标背包空间不足时整笔拒绝，其他目标独立结算。

## 同一停服点备份

1. 禁止新连接，等待重载、发包、补矿和预生成结束，使用 stop 并等待进程完全退出。记录时间、服务器与插件版本、世界名、启用的包版本和外部地址。备份置于服务目录之外，限制访问。
2. 一次复制所有世界目录（含 uid.dat、区域文件、实体、玩家数据及维度）、整个 plugins/Foundry（含 blocks.db 及存在的伴随文件）、整个 plugins/Shepherd（含 config.yml、confirmed.yml、pack.yml、pack、releases 及状态文件）。同时保留配套 JAR、服务端配置及相关插件数据。使用外置玩家存储时同时冻结其写入并保存同一时点快照。
3. 生成逐文件 SHA-256 清单和归档摘要，在空目录试解压并逐项比对。以只读方式检查 SQLite 的 PRAGMA integrity_check 返回 ok。在验证完成前保留旧备份。

## 回退与恢复

- 仅包有误时先确认上一版下载可用，执行 /shepherd pack rollback，用 status 和重连确认。该操作不改编辑中的 pack.yml 和源素材，下次生成前要同步修正。
- 仅配置有误且未产生不兼容世界变更时，将上一版配置写回 config.yml，重新 check 和 reload。改载体、已有世界记录异常或需要退回二进制版本时，执行完整恢复。
- 完整恢复会丢弃备份点之后的进度。先停服，另存当前现场。用全新目录恢复同一时点的完整文件集和配套运行环境，禁止混用不同时间的世界、数据库、确认配置或包清单。核对清单与数据库完整性，再在隔离地址启动，避免同时占用原服下载端口。
- 确认身份和放置实例 UUID、普通方块、天然矿数量、隔离记录、玩家库存与包下载摘要。检查旧区块无意外补矿、日志无跨区异常，验证正常停服后再切回。发现差异时保持维护状态，保留两份现场和日志，禁止清空索引强行上线。

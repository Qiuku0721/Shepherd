# Shepherd 配置指南与 AI 使用模板

适用 Folia 1.21.11 的 Shepherd 多矿版，配置格式为 `schema: 2`。以下路径以服务器的 `plugins/Shepherd/` 为起点。文中的琥珀和概率供试配使用。

[带注释的 YAML 模板](examples/config-template.yml) · [65 项默认配置](../../src/main/resources/config.yml) · [资源包配置](../../src/main/resources/pack.yml) · [给 AI 的任务单](#给-ai-的任务单)

## 第一次改配置

**已有服务器请在原文件上合并。** 模板只有琥珀碎片和琥珀矿石两个物品。整份覆盖现有 `config.yml` 会让模板遗漏的旧 ID 在发布时停用。默认 65 项配置完整合并示例后应有 67 项。

| 我想做什么 | 复制或修改的位置 | 结果 |
| --- | --- | --- |
| 改硫磺的名称或说明 | 找到 `items.sulfur`，只改 `name` 或 `lore` | 原 ID 保留 |
| 新增一个背包物品 | 将模板的 `amber_shard` 子项放入现有 `items` | 可发放，暂用硫磺图标 |
| 增加可放置的矿石 | 再合并 `items.amber_ore` 和 `ores.amber_ore` | 可以放置、开采和精准采集 |
| 让矿石自然生成 | 核对 `worlds` 下的世界名和高度，把对应世界的 `enabled` 改为 `true` | 仅新区块尝试生成 |
| 让天然煤矿额外掉落碎片 | 将模板的 `bonus-drops` 列表项追加一次 | 普通煤矿基础概率 5%，深层煤矿 8% |
| 换一张独立贴图 | 放入 `pack/amber_shard.png`，将碎片模型改成 `ll:amber_shard` | 发布新包后显示独立图标 |

1. 先保留当前 `config.yml`、`pack.yml`、`pack/` 和已发布的资源包。涉及世界或载体迁移时参照[停服备份与恢复](operations.md)。
2. 保留已有的顶层键。映射按名称合并，列表按条追加。使用 UTF-8 和空格缩进，建议每层两个空格。禁止重复键。含颜色标签或特殊字符的名称用双引号。
3. 先放好素材，再保存配置。执行下方指令时，游戏聊天框每次输入一条，等上一步返回结果。服务端控制台省略开头的斜杠。
4. 运行 `/shepherd check`，查看 `Preview`。完整合并本例应出现两个 `added` 和规则变更。若看到意外的 `disabled`，先恢复遗漏条目并重新预览。
5. 运行 `/shepherd reload`，等待 `Published`。这一步提交矿物配置。重启优先读取上次成功的 `confirmed.yml`。由插件管理 `confirmed.yml`、`pending.yml` 和 `releases/`，日常编辑使用 `config.yml`。
6. 复用客户端已加载的模型时可直接测试。涉及新模型、图片或推送策略变更时，完成下方资源包发布流程。

### 最小改动示例

已有的硫磺也可以通过原版矿伴生掉落。下面示例在天然煤矿正常开采时额外给予 1 个硫磺，概率为 5%。已有同一来源和奖励时请修改原条目。与模板的琥珀奖励可以共存。

```yaml
bonus-drops:
  - item: ll:sulfur
    sources:
      minecraft:coal_ore: {chance: 0.05, count: 1}
```

## 配置字段速查

根节点必须有 `schema: 2`、`namespace: ll` 和 `items`。可选节点为 `ores`、`bonus-drops`、`limits`。配置及序列化后的确认快照各限 512 KiB。插件会拒绝未知字段。按当前实现编写时，以本指南配套模板为准，历史 `examples/shepherd.yml` 包含规划字段。

### 物品和方块

| 字段 | 写法和约束 |
| --- | --- |
| `items.<id>` | 短键只用小写英文字母、数字、下划线和短横线。建议以字母开头。定义写 `amber_shard`，引用写 `ll:amber_shard` |
| `carrier` | 必填。普通物品使用 `minecraft:prismarine_crystals`，可放置矿石使用 `minecraft:brown_mushroom_block` |
| `name` / `lore` | 名称必填且非空。说明为可选文本列表。两者支持 MiniMessage，如 `"<gold>琥珀</gold>"` |
| `model` | 必填，使用 `ll:模型名`。模型名遵循短键字符集，避开 `_crack_数字` 结尾。同形状可复用，平面物品与方块分别使用模型 |
| `stack` / `enabled` | 堆叠上限为 1–64，默认 64。启用开关默认为 `true`，停用写 `false` |
| `places` | 只给矿石填写，值为自身完整 ID。只有名字带 `_ore` 仍会按普通物品处理 |
| `ores.<id>.placement-item` | 定义矿石规则时必填。短键与对应物品一致，值等于该物品的 `places` |

已有 ID 影响背包、箱子和世界记录。改显示名称只动 `name`。切换普通物品与方块需要新 ID 和迁移计划。停用某项时写 `enabled: false`，同步检查掉落引用并保留旧素材。停用会阻止新发放、放置和生成，历史定义仍参与素材检查。

### 新区块生成

在 `ores.<id>.worlds.<实际世界名>` 下配置。可为同一种矿写多个世界。省略整个 `worlds` 即可只做可放置矿石。完整规则即使暂时关闭，也应填齐参数。

| 字段 | 取值与含义 |
| --- | --- |
| `enabled` | 布尔值。矿石物品和该世界均启用时才生成 |
| `y` | 两个整数的闭区间，如 `[-32, 48]`。范围 −2032 至 2031，且在实际世界高度内。只写高度的旧配置按关闭处理 |
| `chance` | 0–1，每个新区块对该矿种判定一次。0.15 表示 15% |
| `veins` / `size` | 每区块矿脉数 1–256，每条矿脉大小 1–64。可写整数或 `[最小值, 最大值]`。可替换位置不足时实际数量会减少 |
| `replace` | 非空原版方块 ID 列表，带 `minecraft:` 前缀。可用 stone、deepslate、granite、andesite、diorite、tuff、netherrack、basalt、blackstone、end_stone |
| `seed-offset` / `version` | 可选。种子偏移为有符号 32 位整数，默认 0。记录版本为 1–2147483647，默认 1。增加版本不会给旧区块补矿 |

每条规则的最大脉数乘最大脉大小不得超过 256。同一世界所有 `worlds` 开关为真的规则还要把这些乘积相加，总和最多 256。模板占用 3 × 5 = 15，按最大值计算，不乘概率。不同矿脉撞在同一格时按矿物 ID 顺序优先占位。

### 开采与奖励

`ores.<id>.mining` 同时用于天然矿石和玩家放置的自定义矿石。生存模式使用石镐或更高等级的镐，玩家需要 `shepherd.mine`。

| 字段 | 取值与含义 |
| --- | --- |
| `hardness` | 0.1–100，默认 3。数值越高，同样条件下开采越慢 |
| `silk-touch` | 默认 `true`。精准采集命中时返回该矿石 1 个，跳过普通掉落与经验。关闭后按普通规则结算 |
| `xp` | 0–32767 的整数或闭区间，默认 `[0, 2]` |
| `drops` | 最多 32 条，逐条独立判定。写 `[]` 表示无普通掉落。省略时，`xxx_ore` 会尝试掉落 1 个已注册的普通物品 `xxx`，没有匹配则无普通掉落 |
| `drops[].item` | 完整 ID，允许已注册普通矿物和原版非空气物品。可放置的自定义矿石不能作为普通掉落 |
| `chance` / `count` | 概率必填，范围 0–1。数量为正整数或闭区间，普通掉落默认 1 |
| `fortune-extra-max-per-level` | 默认 0。命中后额外随机增加 0 到「时运等级 × 此值」个，时运按最多 III 计算 |

`bonus-drops` 面向天然原版矿石，玩家放置的原版矿、精准采集和不合适的工具不会触发。奖励为已注册普通矿物。每条 `sources` 下至少列一种原版矿石，分别填写 `chance` 和 `count`。普通矿和深层矿分别配置。最多 32 条奖励，来源与奖励的配对总数也最多 32，同一配对只能出现一次。

可选的 `fortune.chance-add-per-level` 每级增加 0–1 的绝对概率，最终封顶 100%。`fortune.extra-max-per-level` 控制额外数量。两者默认 0。模板里煤矿时运 III 的概率为 5% + 3 × 1% = 8%，命中得到 1–4 个碎片。两类掉落均须满足「基础最大数量 + 3 × 每级额外上限 ≤ 物品堆叠上限」。

### 全局限制

| `limits` 子项 | 默认值 | 允许范围 |
| --- | ---: | --- |
| `give-max` | 4096 | 1–4096，单次发放上限 |
| `refresh-slots-per-tick` | 18 | 1–18，每名玩家每 tick 检查的格数 |
| `reload-conflict-retries` | 1 | 0 或 1，注册表冲突时的重试次数 |

## 贴图与资源包

模型 `ll:amber_shard` 对应 `pack/amber_shard.png`。贴图必须为正方形 PNG，边长可用 16、32、64、128、256、512，每张最多 1 MiB。更换共享图片会影响全部引用者。矿石可选裂纹贴图，有裂纹时备齐 `amber_ore_crack_1.png` 到 `amber_ore_crack_10.png`。使用普通 PNG 新增模型时只需配置模型键和同名图片。

`pack.yml` 请从[完整样例](../../src/main/resources/pack.yml)修改并保留全部字段。默认 `builtin` 的回环地址只适合本机。外部托管使用 `external` 和含 `{sha1}` 的 HTTPS 地址。交给其他插件推送时使用 `delegated`。推送策略可选 `immediate`、`delayed`、`login`。详见[资源包部署](packs.md)。

| `pack.yml` 字段 | 规则 |
| --- | --- |
| `bind`、`port`、`url` | 内置监听地址、端口 1–65535、玩家下载地址。内置和外部托管的 URL 必须保留 `{sha1}`。远程玩家需要能访问该地址 |
| `base-version` | 1–2147483647，与 `pack/base.json` 的 `version` 一致 |
| `join`、`required` | 布尔值，分别控制进服推送和强制接受 |
| `delay-seconds`、`combat-seconds` | 各 0–3600 秒，分别控制延迟推送与战斗等待 |
| `batch-size`、`batch-ticks` | 每批 1–10000 人，批次间隔 1–1200 tick |
| `timeout-seconds`、`retries`、`retry-seconds` | 超时 1–3600 秒，重试 0–10 次，间隔 1–600 秒 |
| `failure-window-seconds`、`failure-limit` | 在 1–86400 秒窗口内统计失败，暂停阈值 1–10000 |
| `prompt`、`declined`、`failed`、`retry`、`notice` | 五条非空提示文字，延迟通知 `notice` 可使用 `{seconds}` |

| 顺序 | 指令 | 成功判据 |
| --- | --- | --- |
| 1 | `/shepherd pack check` | 校验已发布矿物引用的素材，返回 `checked` 和摘要 |
| 2 | `/shepherd pack generate` | 生成 `releases/<sha1>.zip`。外部托管先上传对应文件 |
| 3 | `/shepherd pack publish` | 推送配置与候选包一致，返回 `published` 或确认内容未变 |
| 4 | `/shepherd pack status` | 检查当前摘要、暂停状态和在线玩家的 `loaded` 数。玩家可用 `/shepherd pack reload` 重收已发布的包 |

## 验收和排错

以下指令适用于已合并完整模板的测试服。逐条执行，先发放碎片和矿石，再用生存模式放置并开采。模板复用硫磺和孔雀石矿石外观，显示名称及掉落应为琥珀。

```text
/shepherd give @s ll:amber_shard 1
/shepherd give @s ll:amber_ore 4
/give @s minecraft:iron_pickaxe
/gamemode survival
```

普通铁镐应掉落 1–2 个碎片和 1–3 点经验。另取一把铁镐，手持执行 `/enchant @s minecraft:silk_touch 1`，再挖应得 1 个矿石。控制台发放时将 `@s` 换成在线玩家名。管理权限见[运维手册](operations.md#命令与权限)。

| 现象 | 处理 |
| --- | --- |
| `unknown field` 或 `duplicate key` | 查报错路径、缩进和重复键。一个文件只保留一个顶层 `items` 和一个 `ores` |
| `invalid placement target` | 对照物品短键、`places`、矿石短键和 `placement-item` |
| `model missing` 或游戏内缺图 | 检查同名 PNG、大小写、模型形状和当前包摘要，先发布配置再生成包 |
| `exceeds 256` | 按世界重新计算最大生成量，降低脉数或大小上限 |
| `Unknown or disabled` | 核对完整 ID、启用状态和最近一次 `Published`。仅预览不会生效 |
| `Shepherd busy` | 等待上一个任务回执后重试 |
| 发布后需撤回 | 恢复备份的配置和素材，再检查并热重载。必要时用 `/shepherd pack rollback` 切换到上一包。资源包回滚不会还原配置或世界 |

## 给 AI 的任务单

复制下面整段，将方括号内容换成需求，并提供当前配置和可用 PNG 文件名。未确定的参数可写“待定”。

```text
请按 Shepherd schema 2 配置指南修改现有 config.yml。
目标文件或当前内容：[路径或粘贴配置]
操作：[新增 / 修改 / 停用]  普通物品短 ID：[例如 amber_shard]
中文名、说明、堆叠：[琥珀碎片 / 灰色说明 / 64]
模型与实际 PNG：[复用 ll:sulfur 或指定已有 PNG]
可放置矿石：[无需 / 短 ID、显示名、方块模型]
自然生成：[关闭 / 世界名、Y 区间、概率、脉数、大小、替换方块]
开采：[硬度、精准采集、经验、掉落 ID、概率、数量、时运]
原版伴生：[无需 / 原版来源、奖励 ID、概率、数量、时运]
执行范围：[只给差异 / 写入指定文件 / 已授权在指定测试服发布]

以当前文件为基础，保留已有 ID、载体、无关配置和注释。
仅使用指南列出的字段。按短键合并映射，按来源与奖励去重追加列表。
缺少图片时列出缺失文件，未指定生成或奖励时不要擅自开启。
先核对重复键、引用、模型、数量上限、世界高度和每世界 256 格预算。
交付改动摘要、可合并 YAML 或文件差异、素材清单、逐条测试命令和回退步骤。
区分离线校验和实服实测。发现意外停用时停止发布并列出受影响 ID。
```

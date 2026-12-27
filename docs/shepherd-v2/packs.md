# 矿物资源包

[配置指南](configuration.md) · [矿物配置](examples/p04.yml) · [资源包配置](../../src/main/resources/pack.yml) · [基础包清单](../../src/main/resources/pack/base.json)

## 首次部署

1. 启动后编辑 `plugins/Shepherd/pack.yml`。默认只在首次发布时启动本机 HTTP，地址为 `127.0.0.1:25980`。远程玩家不能用此地址。正式服填写玩家和服务端都可访问的版本化 URL，保留 `{sha1}`，不要写入密钥。默认要求玩家接受包。
2. 检查 `plugins/Shepherd/pack/`。插件启动时补齐缺失的[内置素材](../../src/main/resources/pack)，保留已有同名文件。孔雀石使用 malachite.png，矿石使用 malachite_ore.png 及十张 _crack_1 到 _crack_10 贴图。PNG 边长为 16–512 的二次幂，正方形，每张最多 1 MiB。褐煤从 base.json 指定的已有模型和贴图引入，版本必须与 base-version 相等。基础素材放在同一目录，清单按同名 JSON 和 PNG 成对引入平面模型。新增矿物可直接放入与模型键同名的 PNG，无需编辑基础清单。先用 /shepherd reload 发布矿物配置，生成器按已注册的模型键打包。矿石可省略整组裂纹，若提供则须备齐 1 到 10。见[双矿示例](examples/multi.yml)。
3. 以 OP 或 `shepherd.pack.admin` 执行 `/shepherd pack check`、`/shepherd pack generate`。校验通过后，候选文件在 `releases/<sha1>.zip`，版本 UUID、UTC 时间、配置快照在 candidate.json 和同 UUID 的 JSON 中。外部托管时先上传到返回的地址。ZIP、清单和配置在发布前必须一致。
4. 执行 `/shepherd pack publish`。插件重新生成并比对候选，核对本地文件，直接 GET 下载地址并检查长度和 SHA-1，成功后原子切换 active.json。没有自动发布。完整备份 releases、pack、pack.yml 以及矿物配置，保留历史文件和外部地址。重启恢复已发布版本。若启动时报 Pack delivery inactive，检查监听端口和文件，修复后重启或重新生成发布。
5. 用 `/shepherd pack status` 查版本、地址、是否暂停和在线会话状态。只有当前请求收到 SUCCESSFULLY_LOADED 才计 loaded。other 表示当前会话尚未请求这个版本。每次发送使用独立请求 UUID，成功后只移除本插件先前的包。
6. `/shepherd pack rollback` 再验证并交换当前和上一版本，包括对应托管及推送策略。不会改写编辑中的素材和 pack.yml。回退后需同步修正源文件再生成。内容相同不会自动重复发送，暂停后重新通过发布校验可恢复推送。历史文件需管理员自行归档。

## 托管与推送

| mode | 使用方式 |
| --- | --- |
| builtin | bind、port 控制监听，URL 路径默认 /{sha1}.zip。只提供小写 40 位摘要命名的 ZIP。可配反向代理 |
| external | 管理员部署静态文件，使用直达 HTTPS 地址，不跟随重定向。127.0.0.1 允许 HTTP 联调 |
| delegated | 交付 releases 中的 ZIP 给第三方，切换后停止自身分发。第三方负责上线、客户端状态与线上回退，本插件只切换本地记录 |

默认入服发送。strategy 为 immediate 时立即推送，delayed 时提前通知并按 delay-seconds、batch-size、batch-ticks 分批发送，login 时等下次登录。实体间有效伤害会给受击玩家和造成伤害的玩家记录战斗时间，combat-seconds 为 0 可关闭。暂缓期间只保留最新请求。玩家操作走实体调度器，后台任务负责命令触发的文件、压缩和下载校验。

管理员可用 `/shepherd pack send <玩家>` 和 `/shepherd pack sendall`。普通玩家默认有 `shepherd.pack.reload`，用 `/shepherd pack reload` 自助重试。可选包拒绝后本次会话不再自动请求该可选包，强制包拒绝时断开。下载失败或超时默认重试一次，耗尽后提示重连。时间窗口内达到最终失败次数阈值会暂停并通知管理员。状态和失败计数仅保存在内存中。

## 兼容边界

生成器按配置中的模型键输出 ll 命名空间的资源。背包、掉落、手持和世界 ItemDisplay 共用物品模型。矿石用 custom_model_data 的 1–10 级显示裂纹，不注册原版方块状态。

改名、描述、掉率和切换包内已有模型走 `/shepherd check`、`/shepherd reload`，不发包。只换贴图走上述发布流程，无需重写物品或区块。包管理器检查其能读取的基础清单与生成路径，无法扫描其他插件私下推送的 ZIP。

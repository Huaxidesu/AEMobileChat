# HorizonChat

| 仓库 | 是什么 |
|---|---|
| [Horizon](https://github.com/Huaxidesu/Horizon) | 服务端 mod：AE 监控器、TCP 服务、图标导出命令 |
| [HorizonApp](https://github.com/Huaxidesu/HorizonApp) | 手机端 App：AE 监控、物品 / 流体 / 源质终端、公屏聊天 |
| [HorizonIcoOutput](https://github.com/Huaxidesu/HorizonIcoOutput) | 图标库维护包：导出、建库、出包脚本 |
| [HorizonBridge](https://github.com/Huaxidesu/HorizonBridge) | 代理插件（BungeeCord）：App 命令桥、TAB 样式下发、超长聊天守卫 |
| **[HorizonChat](https://github.com/Huaxidesu/HorizonChat)** | 聊天增强与跨服转发 mod（本仓库）：富文本格式化、跨服转发、成就公告 |

面向 Minecraft 1.7.10（GTNH / Thermos）服务端的聊天格式化与跨服转发模组。

把玩家聊天渲染成带悬停提示和点击动作的富文本，并在同一代理网络内的多台服务器之间互相转发。
服务端装一个 jar 即可，**代理端不需要装任何东西**。

## 指令兼容

- 根指令 `/horizonchat ...` 为新主入口，`/gtchat ...` 继续作为永久兼容别名，原有 `reload`、`version`、`status`、`world`、`home`、`test ...` 等子命令不变。
- 服务端管理工具注册新名 `/horizonchat:kickall`、`/horizonchat:kick`、`/horizonchat:broadcast`，同时继续注册旧 `/gtchat:kickall`、`/gtchat:kick`、`/gtchat:broadcast`；既有 `essentials:*` 兼容名、权限与冲突跳过规则保留。
- Forge mod id 仍为 `gtnchat`，配置目录 `config/gtnchat/` 与存档内的世界/家名文件保持兼容。

## 特性

- 按权限和 op 等级匹配聊天规则，规则顺序就是配置里的书写顺序
- 不同身份可用不同样式，例如管理员的名字显示为红色
- 格式片段支持颜色码、多行悬停、点击执行命令 / 补全 / 打开链接
- 跨服聊天走代理内置的 `Forward` 子通道，转发原始数据、各服按自己的样式渲染
- 任务分享（任务书）跨服后仍可点击
- NEI 物品链接连物品数据一起转发，别的服也能点开
- 成就公告：客户端检测解锁并上报，服务端统一公告并转发
- 客户端本地聊天头像（SkinCache）：按 Mojang 优先、LittleSkin 回退解析皮肤，支持本地缓存，与 NecroTempus 共存时自动接管聊天头像绘制
- 服务端不检查更新、不上报数据、不加载远程配置；客户端仅在启用聊天头像时访问 Mojang / LittleSkin 的公开皮肤接口

## 环境要求

| 项 | 版本 |
|---|---|
| 服务端 | Minecraft 1.7.10 + Thermos / Cauldron 类实现 |
| Java | 8 |
| 代理（可选） | BungeeCord 或其 1.7 兼容分支 |
| 客户端 | 可选；装了才有成就公告与聊天头像 |
| 软依赖 | NEI（物品链接桥）、BetterQuesting（任务分享、电压提醒）、GTNHLib（`@` 提醒的屏幕标题，服务端与接收端客户端都需要）、[NecroTempus](https://github.com/CrucibleMC/NecroTempus)（客户端聊天头像） |

## 聊天头像（SkinCache）

本模组的客户端会在本地解析并绘制聊天头像，不经过服务端，也不增加服务端负担。

- 默认开启。头像仅在客户端绘制；专用服务端不创建 `SkinCache/`、不读取配置、不启动线程，也不参与皮肤查询。
- 配置与缓存位于客户端游戏目录的 `SkinCache/`：`config.json`、`records/`、`blobs/`、`tmp/`。
- 默认查询顺序：Mojang 按 UUID → Mojang 按玩家名 → LittleSkin 按玩家名。Mojang 未取得皮肤或不可用时自动回退到 LittleSkin；LittleSkin 只按玩家名查询。支持 64×32、64×64 及等比高清皮肤（如 128×128、1024×512），头像与 HorizonSkin 渲染时归一化到逻辑 64×64。
- 首次查询前显示默认头像；解析成功后异步下载并缓存 PNG，下次进入聊天优先使用本地缓存。
- 总开关 `enabled`、聊天开关 `chatAvatars.enabled`、NecroTempus 覆盖开关 `chatAvatars.overrideNecroTempus` 与 `queryPlan` 每步 `enabled` 都在 `SkinCache/config.json` 中配置；修改后重启客户端生效。

[NecroTempus](https://github.com/CrucibleMC/NecroTempus) 也提供客户端头像。两者共存时，默认由本模组接管聊天头像与 Tab 玩家列表头像绘制，并通过反射临时关闭 NecroTempus 的 `ChatHeadsEnabled`、`drawPlayersHeads`；接管期间暂停其 `modernFonts`、`glyphs` 改写并清理仅含格式码的空白占位行，保留 NecroTempus 的 Tab 布局、页眉页脚及其它功能。不修改它的配置文件。若关闭接管或关闭本模组头像，则按原方式使用 NecroTempus，服务端 `config.yml` 的 `chat.chat-heads` 留边开关继续有效。

- 头像绘制在聊天发送者、正文 `@在线玩家` 提及以及服务端系统消息中的在线玩家名之前；每个头像预留 4 个空格，支持同一条消息多个提及，折行后在所在显示行定位。聊天界面打开时在滚动条专用平移之前绘制，与文字保持同一坐标。
- 接管时 Tab 玩家列表头像同样由 SkinCache 绘制；关闭接管且 NecroTempus 的 Tab 头像也关闭时同样由本模组绘制。
- 发送者识别同时兼容新服务端玩家名的 `run_command @玩家名` 与已部署旧服务端的 `suggest_command /msg 玩家名 `，并校验名字后紧跟聊天冒号，避免把死亡消息里的 `/msg` 点击误判为发送者。`run_command @玩家名` 点击直接发送提及，接收端由服务端 `@` 提醒投递屏幕标题。
- 头像显示是纯客户端功能：旧客户端仍能正常读取新服务端消息；客户端未安装 HorizonSkin 时仅由本模组绘制聊天/Tab 头像，不会接管玩家身体模型皮肤。

## `@` 提醒标题的前置模组

点击聊天中的玩家名会直接发送 `@玩家名`，被提及的在线玩家会看到「有人@你」的屏幕标题。
该标题功能**不经过 NecroTempus 或 Crucible 的 `sendTitle` 接口**，而是调用
[GTNHLib](https://github.com/GTNewHorizons/GTNHLib) 的标题网络接口与客户端标题渲染器。

- **服务端**：需要安装带 `TitlePacketHandler` 的 GTNHLib（GTNH 整合包已内置）。
- **客户端**：接收标题的玩家客户端需要安装带标题渲染器的 GTNHLib（GTNH 整合包已内置）。
  未安装 GTNHLib 的原版 1.7.10 客户端收不到屏幕标题，但聊天消息仍可正常接收。
- GTNHLib 缺失或版本过旧时只会跳过标题提醒，聊天、点击玩家名发送 `@`、Tab 补全与其他功能不受影响。
- [NecroTempus](https://github.com/CrucibleMC/NecroTempus) 仅用于可选的客户端聊天头像兼容，不是标题功能的前置。

## 下载

打包好的 jar 挂在 [Releases](../../releases) 里：推一个 tag 时由 GitHub Actions 构建并附上产物，
`horizonchat-1.7.10-<版本>.jar` 就是放进服务端 `mods/` 的那一个。也可以自行编译，见下方「构建」。

## 构建

```bash
git clone <repo>
cd HorizonChat
./gradlew build
```

产物在 `build/libs/`。仓库里没有二进制文件，依赖由 Gradle 自行解析。

## 使用

1. 把 jar 放进服务端 `mods/`
2. 启动一次，生成 `config/gtnchat/config.yml` 与 `style.yml`
3. 按需修改，`/horizonchat reload` 生效
4. 多台服务器共用聊天时，给每台设置不同的 `server.id`
5. 装了 NecroTempus 的服一般不用额外配置，`chat.chat-heads` 保持 `auto` 即可

配置说明见文档。

## 服务端管理工具

`config.yml` 的 `server-tools` 段控制以下功能，默认均开启；模板支持 `&` 颜色码，替换值按纯文字处理。

| 原生入口 | 用途 | 权限 |
|---|---|---|
| `gtchat:kickall [理由...]` | 停服全体踢出；默认同时把本次理由上报 HorizonBridge 更新代理维护提示 | 仅控制台/RCON |
| `gtchat:kick [在线玩家] [理由...]` | 单玩家带理由踢出，不封禁；可提示其它在线 OP | OP |
| `gtchat:broadcast [内容...]` | 向当前后端全部在线玩家公告，不自动跨服 | OP |

未检测到 Essentials 时同时兼容其命令名与别名：`essentials:kickall`、`kickall`、`ekickall`（以及限定别名）；`essentials:kick`、`ekick`；`broadcast`、`ebc`、`bcast`、`ebcast`、`ebroadcast`、`shout`、`eshout` 及其 `essentials:` 限定名。裸 `kick` 属于原版命令，不覆盖；已被其它命令占用的兼容名跳过并写入日志。

检测到 Bukkit 的 Essentials / EssentialsX 已加载并启用时，三套命令全部自动停用且不注册，不提供强制覆盖；仅在启动时检测，之后安装或重新启用 Essentials 请重启服务端。停服踢出只要实际由 HorizonChat 执行，就会先经在线玩家连接向上代理发送 `aemobile:maintenance` 理由更新，不新建线程或目录。

`/horizonchat status` 显示各工具开关与已注册命令名。

## 版本兼容

**服务端升级功能不会强制客户端跟着升级。** 协议版本号只管一件事：帧结构是否还能读取；
其余差别全走能力位，对端不认识的位直接忽略。

- 服务端在握手时告知客户端「自身能提供什么」（跨服 / 成就公告 / NEI / 手机端 / 头像留边）；
- 客户端回执时告知服务端「自身能做什么」（会画头像 / 会报成就）；
- 双方均未上报的旧版本，按「全都有」处理，不会因任一侧升级而减少功能。

所以常见组合都能正常工作：新服务端 + 旧客户端、旧服务端 + 新客户端，功能按各自能力降级，
连接失败、强制断开连接、聊天无法送达这几种情况都不会发生。`/horizonchat status` 会列出当前上报了几台客户端、
各自什么协议、什么能力。

只有**改帧结构**时才需要大家一起换 jar（改魔数、帧长编码、字段含义或顺序这类），
那种情况下服务端会把 `relay.min-protocol` 抬上去并写明理由。日常加功能不改这两个号。

| 配置项 | 作用 |
|---|---|
| `relay.protocol` | 本端能读到的最高帧版本，只有改帧结构才动 |
| `relay.min-protocol` | 还能读懂的最低帧版本，是给别人的承诺，动格式必须一起抬 |

配置说明见文档。

## 许可

[MIT](LICENSE)

## 说明

本项目为独立实现。不包含、不复制任何第三方模组的代码；
与 NEI 的交互只通过反射与一处注入完成，与 NecroTempus 的交互只通过反射读它的配置项判断是否启用，
未打包对方任何代码或资源。

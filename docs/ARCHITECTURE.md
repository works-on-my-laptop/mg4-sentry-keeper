# 架构与实现

> 面向想了解内部实现的人。**使用方法见 [README](../README.md)**；界面规范见 [design/LAYOUT.md](../design/LAYOUT.md)。

## 1 目标与边界

- 目标：**保持车机哨兵模式开启**——观测到整车把哨兵关掉，就按退避重新申请，并回读确认。
- 只申请开、不主动关；关闭 App 只停自动补开，绝不向车机下发「关哨兵」。
- 不反编译、不替换车机系统包、不需要 root；不改车机音量、门锁等其它功能。只在单一车型/车机（Android 11）实测，车机 OTA 后厂商接口可能改名，失效时只记日志、界面显示通道异常。

## 2 为什么只能「关了再补」，不能常开

车机只提供「申请开启一次」的接口，没有「保持开启」的语义：解锁、拉门把手、无钥匙只开后备箱，整车都会把哨兵置 OFF，并主动回推状态。这个 OFF 是整车策略，不是 App 能阻止的，所以能做的是**订阅状态 → 看到 OFF → 重新申请 → 回读确认**。

触发点是**解锁（解防）**，不是锁车：实测锁车离车 9 分钟、以及整夜 17 小时 39 分，整车一次都没关过它。而且车机里没有「解防后自动恢复哨兵」的逻辑——除上电时 DVR 自己起一次、关上尾门后整车回推一次之外，它不会自己恢复。

两条否定式结论，改判定逻辑前先看：

- **不用门锁状态当信号**：车机侧门锁接口只有空回调，拿不到门锁/解防状态；只用两个可观测的代理信号——主开关变 OFF（整车刚关过）、屏幕熄灭（≈ 人走了 / 车进待机）。
- **不每 5 秒死循环压制**：车机自身对开关有防抖（已是目标态不发请求、下发后 500 ms 校验、带超时监控），死循环只会把「设置失败」刷满日志并烦到人；补开用有限枪数的绝对偏移，成功即停。

## 3 车机通道

不能直接绑定车机录像服务拿哨兵接口——它的 `onBind()` 返回的是生命周期通道，对它下发接口调用会被服务端拒绝（`SecurityException: Binder invocation to an incorrect interface`）。正确路径是先经车机核心服务管理器换到真正的 Binder：

```
我们的进程 ──bindService(ServiceManagerService)──▶ 车机核心服务管理器
    │  需声明核心服务的绑定权限（protectionLevel=normal，声明即授予）；-1 = 权限被拒
    ├ bindCoreService(listener) -> 会话句柄 ──▶ getServiceBinder(句柄, "DvrService") -> IDvr
    │                                            └ getService("sentrymode") -> ISentryModeManager
    └ startService(SUGGEST_CARD_SET_SWITCH) ──▶ 录像服务直接 setSwitch(主开关, true, 10000)
```

拿到 `ISentryModeManager` 后只有四个调用：`setSwitch` / `getSwitch` / `registerStatusListener` / `unregister`。链路上任何一步失败（绑定被拒 -1、换 Binder 失败、子服务不存在）都表示**通道就绪**尚未达成，按重试表重来，不降级成猜状态；最后一行是兜底，录像服务自己会去 setSwitch 主开关，不需要我们先拿到子服务。

电量（SOC）走**同一条核心服务管道**，只是换到整车服务：

```
我们的进程 ──同一条核心服务会话──▶ getServiceBinder(句柄, "VehicleServerService") -> 整车服务
    ├ queryBinder(10) ──▶ 整车 Binder 池里的 BMS 子服务（描述符 com.zone.api.vehicle.function.bms.IBmsService）
    └ read("BMS_SOC_PERCENT") ──▶ Float，0–100 的百分数本身
```

- 池索引 10 固定是 BMS；`read` 一次只读一个 key，只有成功码 2000 且回包里 `has` 非 0 才算有效读数，其余（未实现 / 无权限 / 键不存在）一律当读不到。
- 读 key 需要 `zone.permission.vehicle.DEVICE_GET`（protectionLevel=normal，声明即授予）：缺它不是返回空值，而是直接抛 `SecurityException`。
- `BMS_SOC_PERCENT` 是百分数原值（实测 27.9），不要再除 10 / 100；同类的 `BAT_SOC_PERCENT` 在本固件无效（返回 3000005），别用。
- 这条通道**只读**：不订阅推送、不写任何值；它随时可能随 OTA 失效，所以读不到一律按「不可用」处理（闸门 fail-open，见 §8.3 与 §17 第 9 条）。

## 4 协议常量

| 常量 | 值 | 含义 |
|---|---|---|
| `SW_MAIN` / `ALARM` / `OUT_REMOTE` / `RECOMMEND` | 0 / 1 / 2 / 3 | `setSwitch` 的开关类型；只有 0（主开关）是本 App 关心的 |
| `STS_ON` / `STS_OFF` | 1 / 2 | `getSwitch` 返回与状态回调里的状态值 |
| `CLIENT_AUTO` | 10000 | clientId，车机内部「建议/自动」通道用的值 |
| 事务码 | `setSwitch=4`、`getSwitch=3`、`register=1`、`unregister=2` | 哨兵子服务接口 |
| 回调 | 描述符 `ISentryModeStatusListener`，`code=1` = `onSwitchStsChanged(type, sts)` | 回调桩只处理这一条，其余回成功，避免车机侧广播时抛 `RemoteException` |
| 整车服务事务码 | `queryBinder=1`、`read=4` | 整车 Binder 池取子服务 / 按 key 读值 |
| `POOL_BMS` | 10 | 整车 Binder 池里 BMS 子服务的索引 |
| `READ_SUCCESS` / `READ_REQUESTED_CODE` | 2000 / 2000 | 回包成功码（且回包里 `has` 非 0）才算有效读数 ／ 请求里写的「期望返回码」；两者碰巧同值，语义不同，别合成一个 |

## 5 分层与模块

依赖方向：`ui → core/model`；`service → core/dvr + core/rearm + core/data`；`core/dvr → core/rearm 接口 + core/model`。`core/rearm` 与 `core/model` 是纯 Kotlin（可 JVM 单测）；`core/data` 多数依赖 Android，例外是 `EventCodec`/`LogRetention`。
`DvrSentryChannel` 同时实现 `SentryChannel` 与 `SocSource`：同一条 Binder 会话里既下发哨兵指令，也读电量——控制器只认两个接口，不知道 Binder 长什么样。

```mermaid
flowchart TB
  subgraph UI[ui · Compose]
    Screen[KeeperScreen / AboutDialog]
    VM[KeeperViewModel / KeeperUiState]
  end
  subgraph SVC[service · Android 生命周期]
    KService[KeeperService ForegroundService]
    Boot[BootReceiver]
  end
  subgraph REARM[core/rearm · 纯 Kotlin]
    KC[KeeperController]
    RP[RearmPolicy]
    IF[SentryChannel / ChannelEvent / RequestResult]
    SOC[SocSource]
  end
  subgraph DVR[core/dvr · Binder 适配]
    DS[DvrSentryChannel]
    DB[DvrBinder]
    VB[VehicleBinder 电量]
    CSL[CoreServiceLink]
    SCB[StatusCallback]
    PROTO[DvrProtocol 常量]
  end
  subgraph DATA[core/data · 存储与日志]
    AC[AppContainer]
    SR[SettingsRepository DataStore]
    EL[EventLogger]
    EC[EventCodec]
    LR[LogRetention]
  end
  MODEL[core/model · Models/SentryStatus]
  Screen --> VM
  VM --> AC
  VM --> KService
  KService --> KC
  KService --> AC
  Boot --> AC
  Boot --> KService
  KC --> IF
  KC --> SOC
  KC --> RP
  IF -.实现.-> DS
  SOC -.实现.-> DS
  DS --> DB
  DS --> VB
  DS --> CSL
  DS --> SCB
  DB --> PROTO
  VB --> PROTO
  CSL --> PROTO
  KC --> MODEL
  VM --> MODEL
  AC --> SR
  AC --> EL
  EL --> EC
  EL --> LR
```

补开时序只写在 `KeeperController`；`ui/` 只读状态流，不直接摸 Binder/Parcel；`core/dvr` 是源码里唯一直接依赖 `android.os` 的核心包。

## 6 运行时对象与生命周期

- `SentryKeeperApp.onCreate()` 建唯一 `AppContainer`：`applicationScope`（Default）、`EventLogger`、`SettingsRepository`、`KeeperRuntime`（`MutableStateFlow`）。`EventLogger.start()` 在 `AppContainer.init` 里调用。
- `KeeperService.onCreate()`：前台通知 + 通知文案跟随 `runtime`；用 `lifecycleScope` 建 `DvrSentryChannel` 和 `KeeperController`，`controller.start()`；注册屏幕开关广播。
- `KeeperController.start()`：重置运行时 → 订阅 `channel.events`、订阅设置变化 → `startAttach()` → `pollLoop()`。服务销毁走 `controller.stop()`：取消全部 Job、`channel.close()` 注销监听 + 解绑、取消通知、注销广播、`stopForeground`。进程死亡走 `START_STICKY`，重建时不再判断开关（服务已被拉起），开机自启只由 `BootReceiver` 判断。
- `KeeperRuntime` 里多三格电量：`socPercent`（0–100，null = 读不到）/ `socReadAt`（那次读数的时刻）/ `gateBlocked`（闸门是否正拦着，带「阈值 + 3」滞回）。界面只读这三格，不自己读通道；读数只在内存、不持久化，服务停止即清零。
- `gateBlocked` 在**每次电量刷新之后**与**闸门设置变化时**即时重算（只写这一格，不写事件、不碰轮次），所以阈值一拖过当前电量，卡上立刻「已拦截」、手动按钮立刻置灰；电量回升过放行线也立刻恢复。

## 7 线程与调度

| 执行环境 | 职责 |
|---|---|
| 主线程 | Compose、`KeeperService.onCreate` / `onStartCommand` |
| `lifecycleScope`（Main.immediate） | 控制器 Job：attach / 巡检 / 轮次定时、事件处理 |
| `Dispatchers.IO.limitedParallelism(1)` | 所有 Dvr Binder 调用（`DvrSentryChannel.io`） |
| `applicationScope`（Default） | `EventLogger` 单写协程、`BootReceiver` 的 `goAsync` 读设置 |
| Binder 回调线程 | `StatusCallback.onTransact` → `ChannelEvent.Status`（只投递，不做重活） |
| 日志写线程 | `EventLogger` Channel(1024) + 单 IO writer，保证顺序 |

Parcel 调用全部串行在同一条 IO 线程上，控制器状态只在 `lifecycleScope` 推进，所以「定时器到点」与「状态变化」天然顺序执行，不需要额外锁。

## 8 关键流程

### 8.1 开机 / 装包替换自启

```mermaid
flowchart TD
  A[BOOT_COMPLETED / LOCKED_BOOT_COMPLETED / MY_PACKAGE_REPLACED] --> B[BootReceiver.goAsync]
  B --> C{settings.keeperEnabled 首次读取}
  C -- true --> D[KeeperService.start 前台服务]
  D --> E[record boot_start why=keeperEnabled=true]
  C -- false --> F[record boot_skip reason=disabled]
  C -- null 读不到 --> G[record boot_skip reason=unknown]
  F --> H[不启动]
  G --> H
```

### 8.2 通道 attach 与重连

```mermaid
sequenceDiagram
  participant KC as KeeperController
  participant DS as DvrSentryChannel
  participant Core as ServiceManagerService
  participant Dvr as DvrService
  KC->>DS: connect()
  DS->>Core: bindService(BIND_AUTO_CREATE)
  Core-->>DS: onServiceConnected(IBinder)
  DS->>Core: bindCoreService(listener)
  Core-->>DS: 会话句柄（-1 = 权限被拒）
  DS->>Core: getServiceBinder(句柄, DvrService)
  Core-->>DS: IDvr binder
  DS->>Dvr: getService("sentrymode")
  Dvr-->>DS: ISentryModeManager binder
  DS->>Dvr: registerStatusListener(10000, callback)
  DS-->>KC: true（isConnected=true）
  KC->>DS: readStatus() getSwitch(0)
  Note over KC: 失败按 5s / 15s / 30s / 60s 重试 attach；<br/>收到 Disconnected 也重启 attach
```

### 8.3 一次 OFF → 补开轮次（episode）

```mermaid
flowchart TD
  S[触发源] --> T{来源}
  T -- 回调 onSwitchStsChanged(0,2) --> O1[observe src=callback]
  T -- 巡检 getSwitch==OFF 且本轮已收工 --> O1
  T -- 屏幕熄灭 10s 后仍 OFF --> O1
  T -- 服务 attach 后 20s（rearmOnBoot） --> O1
  T -- 手动按钮 --> M[requestOn 手动，不走 episode]
  O1 --> P{paused?}
  P -- 是 --> X[忽略本轮]
  P -- 否 --> Q{30min 内成功 >= 4 次?}
  Q -- 是 --> PAUSE[暂停 reason=frequency]
  Q -- 否 --> R[generation++ / episodeStart=now / attempts=0]
  R --> S1{autoRearm?}
  S1 -- 否 --> SKIP[record episode_skip]
  S1 -- 是 --> G{低电量闸门放行?}
  G -- 否 --> GS[record gate_skip<br/>结束本轮：不下发 / 不回读 / 不进暂停]
  G -- 是 --> L[record episode_start]
  L --> W[按绝对偏移 15s/40s/80s/150s/300s 逐枪]
  W --> C1{generation 变了?}
  C1 -- 是 --> SK1[attempt_skip 轮次已更换]
  C1 -- 否 --> C2{autoRearm 仍开?}
  C2 -- 否 --> SK2[attempt_skip autoRearm=false]
  C2 -- 是 --> C3{状态已是 ON?}
  C3 -- 是 --> SK3[attempt_skip 状态已变]
  C3 -- 否 --> G2{闸门放行?}
  G2 -- 否 --> GS
  G2 -- 是 --> SEND[requestOn → 3s 回读 → observe src=verify]
  SEND --> ONQ{回读 ON?}
  ONQ -- 是 --> END[episode 结束]
  ONQ -- 否 --> W
```

闸门只有两个判定点，都在「准备下发」之前：`startEpisode` 决定开不开轮次时判一次（整轮直接不开，连 `episode_start` 都不写），`requestOn` 真正下发前再判一次（手动入口、以及轮次开始后电量回落都靠它）。命中即结束本轮：`gate_skip` 只在**一段连续拦截**的第一条记一次，之后每次判定只写 `log()`；不下发、不回读、不累计失败、也不进「已暂停」。电量读数 5 分钟内复用，判定本身不额外发读请求。

闸门的**状态重算**与**判定**是两件事，别混。重算（`evaluateGate`）由电量刷新、闸门设置变化触发，只把「拦没拦」写进 `KeeperRuntime.gateBlocked`、不写事件、不动轮次；判定（`gateAllows`）只在上面两个下发点各调一次，命中才写 `gate_skip` 并结束本轮。滞回只在内存里：已拦时需回升到「阈值 + 3」才放行；**阈值或闸门开关一变就清掉粘滞状态、按新设置重算一次**（拦不拦只看 `soc < 新阈值`），所以把阈值调低到当前电量以下，下一次判定立即放行，不会被旧滞回线多拦一轮。

界面文案（规范见 `design/LAYOUT.md`）：状态行按三档写——未拦 `电量 62% · 高于阈值，正常补开`；跌破阈值 `已拦截：电量 18% < 20%`；落在滞回带（`阈值 ≤ 电量 < 阈值 + 3`）写 `已拦截：电量 22% · 回升到 23% 自动放行`（此时电量已经高于阈值，不许再写「< 阈值」）。说明行在被拦时改说 `需要时可从车机下拉菜单开启哨兵`，闸门开但未拦截 / 闸门关时仍说阈值。只有状态行用 `error` 色。

`observe(src=verify)` 收到 OFF **不会**再开新轮（避免回读又触发一轮）；ON 才 `recordSuccess + endEpisode`。

### 8.4 单次补开请求与回读

```mermaid
sequenceDiagram
  participant KC as KeeperController
  participant DS as DvrSentryChannel
  participant Dvr as DvrService
  KC->>KC: gateAllows()（见 8.3；不放行就到此为止）
  KC->>KC: record attempt_send
  KC->>DS: requestOn()
  alt sentry binder 可用
    DS->>Dvr: setSwitch(0, true, 10000)
    DS-->>KC: RequestResult.BINDER
  else binder 不可用/抛异常
    DS->>Dvr: startService(SUGGEST_CARD_SET_SWITCH)
    DS-->>KC: RequestResult.FALLBACK 或 FAILED
  end
  KC->>KC: delay 3000ms
  KC->>DS: readStatus()
  DS->>Dvr: getSwitch(0)
  Dvr-->>DS: sts (1/2)
  KC->>KC: record attempt_verify ok=…，observe(src=verify)
```

### 8.5 失败保护状态机

```mermaid
stateDiagram-v2
  [*] --> Normal
  Normal --> Normal: 补开成功（记 success 时间/30min 滑动窗口）
  Normal --> Normal: 60s 内又被关（consecutiveUnstable++，记 rearm_unstable）
  Normal --> Paused: consecutiveUnstable >= 3（reason=unstable）
  Normal --> Paused: 30min 内成功 >= 4（reason=frequency）
  Paused --> Paused: 新的 OFF 只记录、不补开
  Paused --> Normal: 用户点「恢复」（清空计数，若 OFF 立即开一轮）
  Paused --> [*]: 进程重启 / 下次开机（暂停不持久化，按 keeperEnabled 自动起服务）
```

### 8.6 UI 状态流与操作

```mermaid
flowchart LR
  S[SettingsRepository.settings] --> C[combine]
  E[EventLogger.entries] --> C
  R[AppContainer.runtime] --> C
  C --> VM[KeeperViewModel.state]
  VM --> UI[KeeperScreen]
  UI -- 手动开启一次 --> A1{服务在跑?}
  A1 -- 是 --> A2[startForegroundService ACTION_REARM_NOW]
  A1 -- 否 --> A3[startService SUGGEST_CARD_SET_SWITCH]
  UI -- 开启/关闭 --> B1[KeeperService.start/stop + 写 keeperEnabled]
  UI -- 恢复 --> C1[startForegroundService ACTION_RESUME_REARM]
```

「手动开启一次」在界面上还有一道守卫：`KeeperUiState.gateBlocking` 为真时直接提示「低电量已拦截，未下发」、不发 Intent——界面状态可能比判定晚一拍，不拦就会谎报「已下发一次」；真正的判定仍只在 `gateAllows`。

## 9 参数与常量

| 项 | 值 | 位置 |
|---|---|---|
| 补开偏移（绝对） | 15s / 40s / 80s / 150s / 300s，共 5 枪 | `RearmPolicy` |
| attach 重试 | 5s / 15s / 30s / 60s（循环） | `KeeperController.ATTACH_RETRY` |
| attach 后开机补开 | 20s（`startAttach`） | `KeeperController` |
| 屏幕熄灭后补开 | 10s（`onScreenOff`） | `KeeperController` |
| 巡检间隔 | 未连接 15s；屏亮 60s；屏灭 20s；首次 8s 后开始 | `pollLoop` |
| 巡检续轮门槛 | 本轮已收工且距 episodeStart > 60s | `pollLoop` |
| 补开无效窗口 | 补开后 60s 内又被关记一次 | `UNSTABLE_WINDOW_MS` |
| 连续无效上限 | 3 次 → 暂停 | `MAX_CONSECUTIVE_UNSTABLE` |
| 成功频率窗口 | 30min 内成功 >= 4 次 → 暂停 | `SUCCESS_WINDOW_MS` / `MAX_SUCCESS_IN_WINDOW` |
| 下发后回读延迟 | 3s | `requestOn` |
| 闸门阈值 | 默认 20%，范围 15–50%，步长 5（8 档） | `KeeperSettings.GATE_THRESHOLD_*` |
| 闸门滞回 | 已拦截时需回升到「阈值 + 3」才放行 | `KeeperSettings.GATE_HYSTERESIS_PERCENT` |
| 闸门状态重算 | 每次电量刷新后、闸门设置（开关 / 阈值）变化后；只改运行态、不写事件 | `refreshSoc` / `observeSettings` |
| 电量读数复用 | 5 分钟；过期在判定前重读一次 | `KeeperController.SOC_TTL_MS` |
| 电量读数时机 | 巡检（已连接）顺带读；闸门判定前按需读（共用同一份缓存） | `pollLoop` / `gateAllows` |

偏移是**绝对偏移**（相对 episodeStart 计时，不累加）：每枪执行前先看当前状态，已变开就取消后续轮次；5 枪打完仍为关且车机还醒着，最后一枪 5 分钟后由巡检再续一轮。

## 10 开关与持久化

- 补开服务开关存 DataStore（`sentry_keeper_settings`）：只有用户在界面点过「开启 / 关闭」才写入；开机（含升级后装包替换）读到「开」才自启，读不到视为关——首次安装、升级后都不会自启。
- 进程被系统杀掉后由 `START_STICKY` 拉起时不再判断开关（服务已被拉起即视为该跑）；开机自启只由 `BootReceiver` 判断，两处不重复决策。不做旧版本迁移，升级直接卸载重装。

| key | 默认 | 说明 |
|---|---|---|
| `auto_rearm` | true | 自动补开总开关（界面当前未暴露） |
| `rearm_on_boot` | true | attach 后 20s 是否补一枪 |
| `rearm_on_screen_off` | true | 屏幕熄灭 10s 后仍 OFF 是否补开 |
| `theme_mode` | SYSTEM | 自动 / 浅色 / 深色 |
| `keeper_enabled` | null | 用户上次显式开/关；null=未知→开机不自启 |
| `gate_enabled` | true | 低电量闸门总开关；关掉 = 电量不再影响补开（滑杆置灰） |
| `gate_threshold` | 20 | 闸门阈值（15–50，写入前夹紧到范围内） |

## 11 失败兜底（静默）

| 场景 | 行为 |
|---|---|
| 主路径抛异常 / 拿不到 sentrymode 子服务 | 回落「建议卡片-开启」通道（`startService(SUGGEST_CARD_SET_SWITCH)`），记 `FALLBACK` |
| 回读仍为关 | 记 `attempt_verify` 失败，按偏移表继续下一枪；不弹窗、不打断用户 |
| 通道 attach 失败 | 静默失败：按 5s / 15s / 30s / 60s 循环重试，界面显示「通道连接中…」，不打断用户 |
| 收到 Disconnected（binder 死亡 / 服务重启） | 重启 attach；期间不补开、不刷请求 |
| 连续补开无效 / 频率超限 | 暂停自动补开（服务继续跑、继续监听），只记日志；界面给出手动「恢复」入口 |
| 前台通知失败 / 车机 OTA 改名 | 通知失败不影响补开；OTA 后只记日志、界面显示通道异常，不崩、不刷到打爆日志 |

## 12 日志

```mermaid
flowchart LR
  L[LogSink.log / record] --> Q[Channel 1024]
  Q --> W[单 IO writer]
  W --> LOGCAT[logcat E/SentryKeeper]
  W --> MEM[_entries 最近 300 条 → UI]
  W --> FILE[files/logs/events-yyyyMMdd.jsonl]
  FILE --> ROT{>2MB?}
  ROT -- 是 --> R1[改名 .1（旧 .1 删除）]
  START[EventLogger.start 每次进程启动] --> PRUNE[LogRetention：>7 天 / 总量>5MB 从最旧删]
  PRUNE --> FILE
```

- logcat 标签 `SentryKeeper`（E 级）；同一事件写 JSONL、写界面最近 300 条；进程启动时回填当天文件最后 200 条，重启后仍有上下文。保留策略：按天分文件，单文件 2 MB 轮转，只保留最近 7 天、总量 ≤ 5 MB，超出从最旧删；清理只在 `EventLogger.start()`（进程启动）跑一次，不是定时清理。
- 事件类型：轮次开始 / 每枪结果 / 回读结论 / 通道状态 / 服务启停 / 开关切换。新增事件只加 `EventLogger.record(...)` 调用点，界面自动显示。判定「哨兵是否生效」看事件日志与车机系统日志，不看截图。
- 电量两个事件：`soc_unavailable`（`err` = 读不到的原因：`null`（车机明确回了非成功码）/ `越界或非有限: …` / 异常串——电量源用异常表达原因，例如 `java.lang.SecurityException: …`、`java.lang.IllegalStateException: 整车服务不可用`、`RemoteException`；**一段连续读不到只记一条**）与 `gate_skip`（`soc` / `threshold` / `reason`；同样只在**一段连续拦截**的第一条记一次，避免每枪刷屏；每枪细节走 `log()`）。

## 13 代码地图

| 文件 | 职责 |
|---|---|
| `SentryKeeperApp.kt` | Application，建 `AppContainer` |
| `MainActivity.kt` | Compose host、首帧主题、Toast 事件 |
| `ui/KeeperScreen.kt` | 主界面：两列（左列哨兵卡/补开卡/使用说明，右列日志）、顶栏、关于入口 |
| `ui/KeeperViewModel.kt` | 聚合 settings/log/runtime → `KeeperUiState`；操作转发服务 |
| `ui/SentryKeeperTheme.kt` | M3 baseline 配色、系统栏、`isSystemInDarkTheme` |
| `ui/AboutDialog.kt` | 关于弹窗（版本、构建信息、许可、仓库地址） |
| `service/KeeperService.kt` | 前台服务；建控制器/通道；通知；屏幕广播；start/stop 入口 |
| `service/BootReceiver.kt` | 开机/装包替换按 `keeper_enabled` 决定是否起服务 |
| `core/rearm/KeeperController.kt` | 全部补开时序：attach、巡检、episode、失败保护、手动恢复 |
| `core/rearm/RearmPolicy.kt` | 绝对偏移表 + 描述 |
| `core/rearm/SentryChannel.kt` | 通道接口：events / connect / requestOn / readStatus / close |
| `core/rearm/SocSource.kt` | 电量能力接口（纯 Kotlin）：`readPercent()`；读不到抛异常说明原因，车机明确回非成功码才返回 null |
| `core/dvr/DvrSentryChannel.kt` | Binder 实现：绑定、换取 Binder、注册监听、set/get、断线重连；同时实现 `SocSource`（取 / 缓存 BMS 子服务、读电量） |
| `core/dvr/DvrBinder.kt` | `IDvr` / `ISentryModeManager` 的 Parcel 调用（取子服务、getSwitch、setSwitch、注册/注销回调） |
| `core/dvr/VehicleBinder.kt` | 整车服务：从 Binder 池取 BMS 子服务、按 key 读 Float（只读电量） |
| `core/dvr/CoreServiceLink.kt` | 核心服务管理器调用（绑定 / 换 Binder / 注销三段）+ 监听桩 |
| `core/dvr/StatusCallback.kt` | 状态回调桩（`code=1`：type、sts） |
| `core/dvr/DvrProtocol.kt` | 包名 / 描述符 / 开关事务码 / 开关类型常量 |
| `core/model/Models.kt` | `ThemeMode` / `KeeperSettings` / `KeeperRuntime` / `SentryStatus` |
| `core/data/AppContainer.kt` | 单例容器（scope / logger / settings / runtime） |
| `core/data/SettingsRepository.kt` | DataStore 读写（上表 key） |
| `core/data/EventLogger.kt` | 日志出口：内存 / JSONL / logcat、轮转、启动清理 |
| `core/data/EventCodec.kt` | JSONL 编解码 |
| `core/data/LogRetention.kt` | 7 天 / 5 MB 保留策略（纯 Kotlin） |

## 14 常见改动指引

| 想改什么 | 去哪 |
|---|---|
| 补开时间表 / 枪数 | `RearmPolicy.offsets`（同步 README、本文件、LAYOUT 文案） |
| 闸门阈值范围 / 滞回 | `KeeperSettings.GATE_THRESHOLD_*`（范围、步长）、`KeeperSettings.GATE_HYSTERESIS_PERCENT`（判定与界面文案共用）；文案同步 `design/LAYOUT.md` |
| 失败保护阈值 | `KeeperController` 的 `UNSTABLE_WINDOW_MS` / `MAX_CONSECUTIVE_UNSTABLE` / `SUCCESS_WINDOW_MS` / `MAX_SUCCESS_IN_WINDOW` |
| 巡检 / 重试节奏 | `pollLoop` / `ATTACH_RETRY` |
| 新增事件类型 | `EventLogger.record(...)` 调用点；界面自动显示，无需改 UI |
| 日志保留策略 | `LogRetention`（+ `LogRetentionTest`） |
| 界面结构 / 组件 | 先改 `design/preview/index.html` + `design/LAYOUT.md`，再改 `KeeperScreen.kt` |
| 主题 / 颜色 | `SentryKeeperTheme.kt`（只允许 M3 baseline） |
| 开机自启语义 | `BootReceiver` + `keeper_enabled` 写入点（`KeeperViewModel.toggleKeeper`） |

## 15 测试地图

| 测试 | 覆盖 |
|---|---|
| `KeeperControllerTest` | 绝对偏移定时、状态变化取消、verify=OFF 不开新轮、新 OFF 作废旧轮、autoRearm 关闭、屏幕熄灭 10s、attach 后 20s 补开、3 次无效暂停、频率超限暂停、手动恢复、stop 取消；电量：巡检写入运行态、读数 5 分钟复用、0% 是合法读数、null / 越界 / 非有限 / 抛异常一律不可用且只记一条、跌破阈值拦截且不进暂停、手动入口同样被拦、回升到阈值 + 3 才放行、调低阈值后下一判定即放行、一段连续拦截只记一条 `gate_skip`、拦截不计失败也不挡失败保护、电量刷新与设置变化即时重算闸门状态（不写事件）、阈值调低到电量以下立刻放行、闸门关掉照常补开、`soc_unavailable` 的 `err` 带原因文本 |
| `RearmPolicyTest` | 偏移表顺序 / 越界 / 描述 |
| `EventCodecTest` | 字段顺序 / 转义、解析、空 detail、坏行 |
| `LogRetentionTest` | 轮转阈值、7 天过期、总量超限按最旧删、空列表 |
| `ThemeModeTest` | key 映射与未知回退 |

## 16 验证环境

- 真车（单一车型，Android 11）：解锁后状态回调约 2 ms 到达；补开在 +20 s 下发，整车约 94 ms 回推「开」；轮次令牌生效，无多余下发；离车 5 分钟车机未下电、哨兵保持开。
- 多轮解锁后 15 s 补开、回读确认；锁车后 2 分钟以上没有新的 OFF。升级安装后按「无记忆值不自启」运行，界面点「开启」后服务起、通道接入、回读「开」并补开成功。开机自启：完整重启车机后（开关为开、期间未打开 App）自动补开，开关为关时重启不起服务。
- 模拟器（无车机服务）：`bindService` 返回 false 属预期，界面一直「通道连接中…」并重试；主题切换、关于弹窗、日志条数上限可验，界面不崩。
- 模拟器验收（2026-12-06，debug 包，`wm size 1706x880` / `wm density 160`）：闸门卡在左列第三张（补开卡与使用说明之间），标题 / Switch / 状态行 / 滑杆 / 说明行与 `design/preview/index.html` 的 `soc-missing` 场景一致；关掉闸门 → 状态行仍是「电量不可用 · 照常补开」（模拟器读不到电量，对应预览里的 `soc-missing`）、说明行变「闸门已关闭，电量不再影响补开」、滑杆置灰；滑杆拉到 50 → 说明行变「电量低于 50% 时不补开（自动与手动都不发）」；`am force-stop` 后重启，开关与阈值都从 DataStore 复原；矮窗口左列滚动可达说明卡；`logcat -b crash` 为空。
- **这一轮没验到的**：真车上的电量通道（`VehicleServerService` → BMS → `BMS_SOC_PERCENT` 实读）与「已拦截」态（要真实低电量再触发一次 OFF）。模拟器没有整车服务，也不为验收造假数据；判定分支由单测覆盖、界面四态由设计预览覆盖，真车补验要等车机可连。

## 17 行为约定（改代码时不要破）

1. **只申请开、不主动关**：关闭 App 只停自动补开，绝不向车机下发「关哨兵」。
2. **退避 + 一次 OFF 一轮**：`15s / 40s / 80s / 150s / 5min` 绝对偏移，成功即停；**不许死循环刷请求**（车机自身有防抖，死循环只会刷屏并烦到人）。
3. **下发必回读**：3 秒后回读状态、写「整车已接受 / 拒绝」；主路径失败回落车机自带的「建议卡片-开启」通道。没有回读的动作不算成功。
4. **失败保护与恢复**：连续 3 次「补开后 60 秒内又被关」或 30 分钟内成功 ≥ 4 次 → 暂停自动补开；本次运行内只能手动恢复，暂停状态不持久化——进程重启 / 下次开机按开关记忆自动恢复补开。
5. **服务开关记忆**：只有用户在界面点过「开启 / 关闭」才写 `keeper_enabled`；读不到视为关，首次安装/升级后不自启。
6. **不依赖门锁状态**：车机拿不到门锁/解防状态，只用「哨兵变 OFF」与「屏幕熄灭」两个可观测信号。
7. **不改车机系统**：不反编译、不替换系统包、不 root；OTA 改名导致失效时只记日志、界面显示通道异常。
8. **回调内不做重活**：Binder 回调只更新状态与投递事件，IO 与定时动作交给协程/服务。
9. **低电量闸门**：电量低于阈值时不补开——「不补开」限定为**补开服务运行期间**的补发入口（四路自动触发 + 手动补发）：不下发、不回读、不累计失败、不进「已暂停」；服务停止时界面上的「手动开启一次」走建议卡片通道、没有电量读数，按 fail-open 放行。电量读不到就放行（fail-open），不让逆向通道的失效拖死主功能；拦截不等于暂停，也不改变「只申请开、不主动关」。

## 18 已知限制

- 无钥匙「只开后备箱」超过约 1 分钟会丢哨兵（尾门开着整车拒绝补开，而车机在下电流程里先把 App 杀掉），只能等下次上电补——见 README「使用注意」。电量低时补开也可能一直不成功：车机侧只有 15% / 20% 两条电量提示，是否拒开哨兵未证实。
- 车机 OTA 后厂商接口 / 权限 / action 可能变化，失效时自动补开不动作，只记日志并在界面显示通道异常。
- 前台服务保活与开机自启受车机省电策略影响，极端情况下可能被拦截；模拟器没有车机 Binder，`bindService` 返回 false 属预期。
- 暂停状态只在内存：进程重启 / 下次开机按 `keeper_enabled` 自动恢复补开，别把它当持久状态用。
- `observe(src=verify)` 的 OFF 不触发新轮，否则回读会形成自激——改判定逻辑时别顺手放开。
- `keeper_enabled` 只在用户点开启/关闭时写；开机自启、进程拉起都不写；targetSdk 30 不需要 `POST_NOTIFICATIONS`。

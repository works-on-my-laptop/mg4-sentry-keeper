# 架构与实现

> 面向想了解内部实现的人。**使用方法见 [README](../README.md)**。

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
    Screen[KeeperScreen：144dp 顶栏 + 五个顶层页面]
    VM[KeeperViewModel / KeeperUiState / AppPage]
    Theme[theme：Color.kt 浅深配色 · Type.kt 字阶 · Shape.kt 形状]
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
    RS[RearmStatsSink]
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
    STR[StatsRepository DataStore]
    EL[EventLogger]
    EC[EventCodec]
    LR[LogRetention]
  end
  MODEL[core/model · Models / SentryStatus / WatchingView / RearmStats]
  Screen --> VM
  Screen --> Theme
  VM --> AC
  VM --> KService
  KService --> KC
  KService --> AC
  Boot --> AC
  Boot --> KService
  KC --> IF
  KC --> SOC
  KC --> RP
  KC --> RS
  IF -.实现.-> DS
  SOC -.实现.-> DS
  KService -.实现.-> RS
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
  AC --> STR
  AC --> EL
  STR --> MODEL
  EL --> EC
  EL --> LR
```

补开时序只写在 `KeeperController`；`ui/` 只读状态流，不直接摸 Binder/Parcel；`core/dvr` 是源码里唯一直接依赖 `android.os` 的核心包。
导航是纯 Kotlin `AppPage` + `StateFlow`，不引入导航库；颜色 / 字阶只来自 `ui/theme`，组件不自己拼色值。状态页的文案与可见性判断不写在 Composable：`core/model/WatchingView` 是纯 Kotlin 展示模型，`ui/` 与 JVM 单测共用同一份规则。

## 6 运行时对象与生命周期

- `SentryKeeperApp.onCreate()` 建唯一 `AppContainer`：`applicationScope`（Default）、`EventLogger`、`SettingsRepository`、`KeeperRuntime`（`MutableStateFlow`）。`EventLogger.start()` 在 `AppContainer.init` 里调用。
- `KeeperService.onCreate()`：前台通知 + 通知文案跟随 `runtime`；用 `lifecycleScope` 建 `DvrSentryChannel` 和 `KeeperController`，`controller.start()`；注册屏幕开关广播。
- `KeeperController.start()`：重置运行时 → 订阅 `channel.events`、订阅设置变化 → `startAttach()` → `pollLoop()`。服务销毁走 `controller.stop()`：取消全部 Job、`channel.close()` 注销监听 + 解绑、取消通知、注销广播、`stopForeground`。进程死亡走 `START_STICKY`，重建时不再判断开关（服务已被拉起），开机自启只由 `BootReceiver` 判断。
- `KeeperRuntime` 里多三格电量：`socPercent`（0–100，null = 读不到）/ `socReadAt`（那次读数的时刻）/ `gateBlocked`（闸门是否正拦着，带「阈值 + 3」滞回）。界面只读这三格，不自己读通道；读数只在内存、不持久化，服务停止即清零。
- `gateBlocked` 在**每次电量刷新之后**与**闸门设置变化时**即时重算（只写这一格，不写事件、不碰轮次），所以阈值一拖过当前电量，状态页（通道就绪时）立刻显示「已暂停 · 低电量」；电量回升过放行线也立刻恢复。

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
  B --> C{settings.enabled 首次读取}
  C -- true --> D[KeeperService.start 前台服务]
  D --> E[record boot_start why=enabled=true]
  C -- false --> F[record boot_skip reason=disabled]
  C -- null 从未设置 --> G[record boot_skip reason=unknown]
  F --> H[不启动]
  G --> H
```

开机自启只由 `BootReceiver` 判定。界面另有一处**补启动**，不参与这里的决策：`MainActivity` 读到初始设置后，若 `enabled == true` 而 `runtime.running == false`（用户 force-stop 后再打开 App、进程被系统回收而界面先到），直接 `KeeperService.start`。它不判断也不写 `enabled`，重复调用幂等；不补这一下，开关开着但服务没起来时界面会永远停在「正在连接」。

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
  T -- 通道就绪后 20s --> O1
  O1 --> P{paused?}
  P -- 是 --> X[忽略本轮]
  P -- 否 --> Q{30min 内成功 >= 4 次?}
  Q -- 是 --> PAUSE[暂停 reason=frequency]
  Q -- 否 --> R[generation++ / episodeStart=now / attempts=0]
  R --> G{低电量闸门放行?}
  G -- 否 --> GS[record gate_skip<br/>结束本轮：不下发 / 不回读 / 不进暂停]
  G -- 是 --> L[record episode_start]
  L --> W[按绝对偏移 15s/40s/80s/150s/300s 逐枪]
  W --> C1{generation 变了?}
  C1 -- 是 --> SK1[attempt_skip 轮次已更换]
  C1 -- 否 --> C2{状态已是 ON?}
  C2 -- 是 --> SK2[attempt_skip 状态已变]
  C2 -- 否 --> G2{闸门放行?}
  G2 -- 否 --> GS
  G2 -- 是 --> SEND[requestOn → 3s 回读 → observe src=verify]
  SEND --> ONQ{回读 ON?}
  ONQ -- 是 --> END[episode 结束]
  ONQ -- 否 --> W
```

触发源只有上面四路，全是自动的：不在 App 内提供手动补发入口（要手动开哨兵走车机通知栏）；开机补开与屏幕熄灭都不再有独立开关，服务在跑就按这两路走。

闸门只有两个判定点，都在「准备下发」之前：`startEpisode` 决定开不开轮次时判一次（整轮直接不开，连 `episode_start` 都不写），`requestOn` 真正下发前再判一次（轮次开始后电量回落靠它）。命中即结束本轮：`gate_skip` 只在**一段连续拦截**的第一条记一次，之后每次判定只写 `log()`；不下发、不回读、不累计失败、也不进「已暂停」。电量读数 5 分钟内复用，判定本身不额外发读请求。

闸门的**状态重算**与**判定**是两件事，别混。重算（`evaluateGate`）由电量刷新、闸门设置变化触发，只把「拦没拦」写进 `KeeperRuntime.gateBlocked`、不写事件、不动轮次；判定（`gateAllows`）只在上面两个下发点各调一次，命中才写 `gate_skip` 并结束本轮。滞回只在内存里：已拦时需回升到「阈值 + 3」才放行；**阈值或闸门开关一变就清掉粘滞状态、按新设置重算一次**（拦不拦只看 `soc < 新阈值`），所以把阈值调低到当前电量以下，下一次判定立即放行，不会被旧滞回线多拦一轮。

界面文案由 `core/model/WatchingView`（纯 Kotlin）决定，不写在 Composable 里：闸门拦着、哨兵不是 ON 且电量可读时，自动补开卡标题写「已暂停 · 低电量」、副文写「电量回升至阈值 + 3 个百分点后自动继续。」（如阈值 20% 时为 23%）、**不显示**恢复按钮；动力电池卡数值与电量条用 `error` 色、副文写 `低于阈值 20%`。电量条进度只认展示模型的 `socFraction`（原始电量 0f–1f，由有效百分比除以 100 并截断，不从百分比文案反解析）：无读数时 `socFraction` 为 `null`，电池卡不画条、显示 `— / 读不到` 且用中性 `onSurfaceVariant`；有效的 0% 是 `0f`，照常画进度 0 的条并显示 `0%`。未被拦时电量卡写 `高于阈值 20%`、强调色为 `primary`；闸门关掉写 `低电量保护已关闭`（电量条仍按有效读数画）。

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

回读 `sts == 1`（`accepted`）才算一次成功：`requestOn` 在写完 `attempt_verify` 之后把这一刻交给 `RearmStatsSink`，由 `StatsRepository` 在应用级协程里异步落盘，更新「上次补开」与「今日补开」。统计口径只有这一处——attach / 回调 / 巡检读到的 ON 不算补开成功，请求发出但回读仍为关也不算，回读失败（`verify_error`）同样不写。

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
  Paused --> [*]: 进程重启 / 下次开机（暂停不持久化，按 enabled 决定起不起服务）
```

统计与失败保护共用「回读确认」这一个成功口径，但互不影响：统计在 `requestOn` 的 `accepted` 分支单独记一次，写失败只记日志；失败保护仍只看本轮内存里的计数器与暂停条件，不读持久化统计，`RearmStatsSink` 也不参与暂停判定。

### 8.6 UI 状态流与操作

```mermaid
flowchart LR
  S[SettingsRepository.settings] --> C[combine]
  E[EventLogger.entries] --> C
  R[AppContainer.runtime] --> C
  P[KeeperViewModel._page] --> C
  ST[StatsRepository.stats] --> C
  C --> VM[KeeperViewModel.state]
  VM --> W[WatchingView.from：纯 Kotlin 展示模型]
  W --> UI[KeeperScreen：顶栏 + 五个顶层页面]
  UI -- 导航 --> N[onNavigate：只改 AppPage]
  UI -- 唯一的自动补开开关 --> B1[KeeperService.start/stop + 写 enabled]
  UI -- 低电量开关与阈值 --> T[SettingsRepository]
  VM -- 恢复 --> C1[startForegroundService ACTION_RESUME_REARM]
```

- 页面切换只改 `KeeperViewModel` 的 `AppPage` 状态流，不引入导航库；Android 返回键在次页面回到「看守状态」（车机没有返回键，但模拟器 / 手机有）。
- 界面只读 `KeeperUiState`，不自己读 Binder；`KeeperScreen` 按当前页面分发到看守状态 / 最近活动 / 设置 / 使用说明 / 关于。
- 状态页的文案、双栏与整幅不可用面板的可见性、恢复按钮都由 `core/model/WatchingView`（纯 Kotlin，无 Compose）决定，Composable 只按结果渲染；其中低电量标题为「已暂停 · 低电量」、副文为恢复线（阈值 + 3 个百分点），电量条进度由同模型的 `socFraction` 给出（原始 0f–1f，无读数为 `null`、有效 0% 为 `0f`），界面不从 `socLabel` 文案反解析。倒计时的走秒只推进一个 `now`，`nextAttemptAt != null` 时每秒 tick 一次。
- 补开统计的原始值（`lastSuccessAt` / `successCountToday`）来自 `StatsRepository.stats`；`KeeperViewModel` 用注入的 `Clock`（默认车机时区）调 `RearmStats` 的纯函数，把「上次补开」与「今日补开」格式化成 `HH:mm` / `MM-DD HH:mm` / `N 次` 后再进 `KeeperUiState`。关闭服务或关开关只隐藏哨兵、电量与统计读数，不清空统计。
- 文案里的「今天」是在 `combine` 里按 `Clock` 现算的，光有数据流变化不会在跨天时重算，所以 `StatsRepository.stats` 里另挂了一个本地午夜 ticker：`nextLocalMidnightMillis` 算出到下一次本地零点的毫秒差，`delay` 到点后发一次信号、再等下一次，零点后 `combine` 自然重算一次。它是冷流，只在有订阅者时跑（界面用 `stateIn(WhileSubscribed)`），不轮询每分钟、不睡真实时间。
- 自动补开开关通过 `onToggleEnabled` 启停服务。设置页的低电量保护开关和阈值独立保存，滑杆拖动时即时显示当前值。
- 五页共用一套布局。以 2560×1232 为参考，固定尺寸、字号和圆角乘以应用可用窗口宽高比中的较小值，缩放上限为 1。横向卡片保留原有权重，页面保留纵向滚动。
- 全部页面固定使用鲜艳车机蓝配色，浅色和深色跟随系统。设置页用一张整宽卡呈现低电量保护开关及 15–50% 的阈值滑杆；关于页显示版本、构建时间、提交和开源许可。

## 9 参数与常量

| 项 | 值 | 位置 |
|---|---|---|
| 补开偏移（绝对） | 15s / 40s / 80s / 150s / 300s，共 5 枪 | `RearmPolicy` |
| attach 重试 | 5s / 15s / 30s / 60s（循环） | `KeeperController.ATTACH_RETRY` |
| attach 后开机补开 | 20s（通道就绪即安排，无独立开关；`startAttach`） | `KeeperController` |
| 屏幕熄灭后补开 | 10s（仍为 OFF 就开一轮，无独立开关；`onScreenOff`） | `KeeperController` |
| 巡检间隔 | 未连接 15s；屏亮 60s；屏灭 20s；首次 8s 后开始 | `pollLoop` |
| 巡检续轮门槛 | 本轮已收工且距 episodeStart > 60s | `pollLoop` |
| 补开无效窗口 | 补开后 60s 内又被关记一次 | `UNSTABLE_WINDOW_MS` |
| 连续无效上限 | 3 次 → 暂停 | `MAX_CONSECUTIVE_UNSTABLE` |
| 成功频率窗口 | 30min 内成功 >= 4 次 → 暂停 | `SUCCESS_WINDOW_MS` / `MAX_SUCCESS_IN_WINDOW` |
| 下发后回读延迟 | 3s | `requestOn` |
| 闸门阈值 | 默认 20%，范围 15–50%，步长 5（8 档） | `KeeperSettings.GATE_THRESHOLD_*` |
| 闸门滞回 | 拦着时需回升到「阈值 + 3」才放行 | `KeeperSettings.GATE_HYSTERESIS_PERCENT` |
| 闸门状态重算 | 每次电量刷新后、闸门设置（开关 / 阈值）变化后；只改运行态、不写事件 | `refreshSoc` / `observeSettings` |
| 状态页倒计时 | `nextAttemptAt` 每秒重算一次，只推进展示用的 `now` | `KeeperScreen` / `WatchingView` |
| 电量读数复用 | 5 分钟；过期在判定前重读一次 | `KeeperController.SOC_TTL_MS` |
| 电量读数时机 | 巡检（已连接）顺带读；闸门判定前按需读（共用同一份缓存） | `pollLoop` / `gateAllows` |
| 统计成功口径 | 只有回读 `sts=1`（整车已接受）记一次；attach / 回调 / 巡检的 ON 不算 | `KeeperController.requestOn` |
| 上次补开格式 | 今天 `HH:mm`；跨天 `MM-DD HH:mm`；无记录 `—`（副文 `暂无记录`） | `RearmStats` |
| 今日补开计数 | 按车机本地日期（默认时区）累计成功次数，跨午夜从 0 重新起算 | `RearmStats` / `StatsRepository` |
| 今日补开副文 | 0 → `今日暂无成功`；有成功 → `全部成功` | `RearmStats` |
| 统计跨天重算 | 本地午夜 ticker：算到下一次本地零点的毫秒差后 `delay`，只发一次信号，不轮询、不睡真实时间 | `StatsRepository.localMidnightTicks` / `RearmStats.nextLocalMidnightMillis` |

偏移是**绝对偏移**（相对 episodeStart 计时，不累加）：每枪执行前先看当前状态，已变开就取消后续轮次；5 枪打完仍为关且车机还醒着，最后一枪 5 分钟后由巡检再续一轮。

## 10 开关与持久化

- 只有一个用户开关 `enabled`，存 DataStore（`sentry_keeper_settings`）：打开 = 启动看守服务 + 补开 + 开机自启，关闭 = 停服务、不补开、读不到哨兵和电量。只有用户在界面点过这个开关才写入；开机（含升级后装包替换）读到 `true` 才自启，`false` 或从未设置（null）都不自启——首次安装、升级后都不会自启。
- 进程被系统杀掉后由 `START_STICKY` 拉起时不再判断开关（服务已被拉起即视为该跑）；开机自启只由 `BootReceiver` 判断。界面打开时再兜一次：`enabled == true` 而服务没在跑（用户 force-stop 后再打开 App），`MainActivity` 补一次 `KeeperService.start`——幂等、不判断也不写设置，两处不重复决策。兼容签名的覆盖安装沿用已保存的开关和低电量设置。
- 补开统计另存一个 DataStore 文件（`sentry_keeper_stats`）：上次成功时刻、今日计数与计数所属日期。只有回读确认成功才写；关闭服务、关开关、进程重启都不清空，下次显示仍是上次的值。

| key | 默认 | 说明 |
|---|---|---|
| `enabled` | null | 唯一的开关：用户上次显式开/关；null = 从未设置 → 开机不自启 |
| `gate_enabled` | true | 低电量闸门总开关；关掉 = 电量不再影响补开 |
| `gate_threshold` | 20 | 闸门阈值（15–50，写入前夹紧到范围内） |
| `last_success_at` | null | 最近一次回读确认成功的时刻（epoch 毫秒）；null = 还没有成功记录 |
| `today_day` | null | 计数所属的车机本地日期（`yyyy-MM-dd`，默认时区） |
| `today_count` | 0 | `today_day` 那天的成功次数；不是今天就按 0 显示，旧值不删 |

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
- 界面行由 `EventCodec` 的展示函数拆成两段：`displayTime` 给 `MM-DD HH:MM:SS`（活动页用 `onSurfaceVariant`），`displayBody` 给 `event  detail`（用 `onSurface`）；`human()` 保留为两段用两空格拼起来的整行，测试与对拍用。JSONL 原文不变：`LogEntry.timestamp` 保留 `t` 的完整日期时间（`yyyy-MM-dd HH:mm:ss.SSS`），展示时才缩到分钟级；时间解析不出来就原样输出。
- 电量两个事件：`soc_unavailable`（`err` = 读不到的原因：`null`（车机明确回了非成功码）/ `越界或非有限: …` / 异常串——电量源用异常表达原因，例如 `java.lang.SecurityException: …`、`java.lang.IllegalStateException: 整车服务不可用`、`RemoteException`；**一段连续读不到只记一条**）与 `gate_skip`（`soc` / `threshold` / `reason`；同样只在**一段连续拦截**的第一条记一次，避免每枪刷屏；每枪细节走 `log()`）。

## 13 实现入口

| 模块 | 主要职责 |
|---|---|
| `MainActivity`、`ui/` | Compose、页面分发、系统明暗与应用窗口缩放 |
| `service/` | 前台服务、开机与屏幕事件、控制器生命周期 |
| `core/rearm/` | 补开轮次、状态回读、低电量与失败保护 |
| `core/dvr/` | Binder 通道及请求和状态适配 |
| `core/data/` | 设置、补开统计与滚动事件日志 |

## 14 常见改动指引

| 想改什么 | 去哪 |
|---|---|
| 补开时间表 / 枪数 | `RearmPolicy.offsets`（同步 README、本文件与界面文案） |
| 闸门阈值范围 / 滞回 | `KeeperSettings.GATE_THRESHOLD_*`（范围、步长）、`KeeperSettings.GATE_HYSTERESIS_PERCENT`（判定与界面文案共用）；文案改了要同步界面 |
| 失败保护阈值 | `KeeperController` 的 `UNSTABLE_WINDOW_MS` / `MAX_CONSECUTIVE_UNSTABLE` / `SUCCESS_WINDOW_MS` / `MAX_SUCCESS_IN_WINDOW` |
| 巡检 / 重试节奏 | `pollLoop` / `ATTACH_RETRY` |
| 新增事件类型 | `EventLogger.record(...)` 调用点；界面自动显示，无需改 UI |
| 日志保留策略 | `LogRetention`（+ `LogRetentionTest`） |
| 界面结构 / 组件 | `KeeperScreen.kt`（五页分发、看守页 3:2 双栏）；组件只用 M3 组件与 `ui/theme` 的 token（颜色 `Color.kt`、字阶 `Type.kt`、形状 `Shape.kt` 的 `KeeperShapes`），不自造控件语义 |
| 状态页文案 / 哪张卡显示 / 恢复按钮 | `core/model/WatchingView.kt`（纯 Kotlin，改完跑 `WatchingViewTest`）；Composable 里不写判断 |
| 统计口径 / 两张补开卡的文案 | `core/model/RearmStats.kt`（改完跑 `RearmStatsTest`）；写入点只有 `KeeperController.requestOn` 的 `accepted` 分支 |
| 主题、形状与缩放 | `SentryKeeperTheme.kt` 装配固定配色、字阶和形状，`LayoutScale.kt` 根据可用窗口计算比例 |
| 开机自启语义 | `BootReceiver` + `enabled` 写入点（`KeeperViewModel.onToggleEnabled`） |

## 15 测试地图

| 测试 | 覆盖 |
|---|---|
| `KeeperControllerTest` | 绝对偏移定时、状态变化取消、verify=OFF 不开新轮、新 OFF 作废旧轮、屏幕熄灭 10s、attach 后 20s 补开（无独立开关）、3 次无效暂停、频率超限暂停、恢复、stop 取消；统计：回读确认记一次、回读拒绝 / 请求失败 / attach 与回调的 ON 都不记；电量：巡检写入运行态、读数 5 分钟复用、0% 是合法读数、null / 越界 / 非有限 / 抛异常一律不可用且只记一条、跌破阈值拦截且不进暂停、自动路径同样被拦、回升到阈值 + 3 才放行、调低阈值后下一判定即放行、一段连续拦截只记一条 `gate_skip`、拦截不计失败也不挡失败保护、电量刷新与设置变化即时重算闸门状态（不写事件）、阈值调低到电量以下立刻放行、闸门关掉照常补开、`soc_unavailable` 的 `err` 带原因文本 |
| `WatchingViewTest` | 六个优先级分支（关闭 / 正在连接 / 失败暂停 / 低电量暂停 / 正在补开 / 运行中）、双栏与整幅面板可见性、恢复按钮有无（只有失败暂停）、失败优先于低电量（同时成立时标题为「已暂停」不带低电量、且有恢复按钮）、低电量标题「已暂停 · 低电量」与恢复线副文（阈值 + 3）、电量三种文案与 `socWarn`、`socFraction` 透传（百分比除以 100 截断到 0f–1f、无读数为 `null`、有效 0% 为 `0f`、小数与一位小数、闸门关掉时也有值、关闭时即使有电量也为 `null`）、倒计时 `mm:ss` 与到点后的「补开中…」、关闭后哨兵与电量不显示旧值、两张统计卡文案透传与空状态默认值 |
| `RearmStatsTest` | 成功记账并写上次时刻、同一本地日累加、跨午夜清零、重启后从持久化值恢复、空状态（`—` / `暂无记录` / `0 次` / `今日暂无成功`）、今天 `HH:mm` 与跨天 `MM-DD HH:mm` 的补零、按车机时区而不是 UTC 判「今天」、`nextLocalMidnightMillis` 给出明天的零点（正好零点时也严格向后） |
| `RearmPolicyTest` | 偏移表顺序 / 越界 / 描述 |
| `EventCodecTest` | 字段顺序 / 转义、完整时间戳解析、展示行 `MM-DD HH:MM:SS  event  detail`、两段拆行（时间 / 正文）拼回去与 `human()` 一致、跨天日期可区分、空 detail、坏时间退回原串、坏行 |
| `LogRetentionTest` | 轮转阈值、7 天过期、总量超限按最旧删、空列表 |
| `SentryPanelColorsTest` | 浅深车机蓝面板配色和文字对比度 |
| `LayoutScaleTest` | 缩放由较短的窗口比例限制，且不大于 1 |

## 16 验证环境

- 真车（单一车型，Android 11）：解锁后状态回调约 2 ms 到达；补开在 +20 s 下发，整车约 94 ms 回推「开」；轮次令牌生效，无多余下发；离车 5 分钟车机未下电、哨兵保持开。
- 多轮解锁后 15 s 补开、回读确认；锁车后 2 分钟以上没有新的 OFF。升级安装后按「无记忆值不自启」运行，界面点「开启」后服务起、通道接入、回读「开」并补开成功。开机自启：完整重启车机后（开关为开、期间未打开 App）自动补开，开关为关时重启不起服务。
- 模拟器（无车机服务）：`bindService` 返回 false 属预期，界面一直「正在连接」并重试；日志条数上限可验，界面不崩。
- 上面这条里模拟器造不出来的状态——运行中、失败暂停、低电量暂停、有日志的活动页——外观是用**状态注入**看的：本地临时改 `MainActivity` 塞一个假 `KeeperUiState`（不入库）逐页截图，判定本身仍由 `WatchingViewTest` 覆盖。
- 模拟器验收（2026-12-06，debug 包，`wm size 1706x880` / `wm density 160`，**旧两列布局时期**的记录，布局已被五页界面取代）：闸门卡在左列第三张（补开卡与使用说明之间），标题 / Switch / 状态行 / 滑杆 / 说明行与预览稿的 `soc-missing` 场景一致；关掉闸门 → 状态行仍是「电量不可用 · 照常补开」（模拟器读不到电量，对应预览里的 `soc-missing`）、说明行变「闸门已关闭，电量不再影响补开」、滑杆置灰；滑杆拉到 50 → 说明行变「电量低于 50% 时不补开（自动与手动都不发）」；`am force-stop` 后重启，开关与阈值都从 DataStore 复原；矮窗口左列滚动可达说明卡；`logcat -b crash` 为空。
- **这一轮没验到的**：真车通道（`VehicleServerService` → BMS → `BMS_SOC_PERCENT` 实读）；运行中（通道在线时）的四卡、失败暂停与低电量暂停这三个**真实状态**在模拟器上造不出来——没有车机、没有真实电量，也不为验收造假数据。外观由状态注入与设计预览覆盖、判定由 `WatchingViewTest` 覆盖；真车与卡机可连时补验。

## 17 行为约定（改代码时不要破）

1. **只申请开、不主动关**：关掉那个唯一的开关 = 停看守服务 + 不再补开 + 读不到哨兵和电量，**绝不下发「关哨兵」**；App 退到后台、划掉界面同样只停补开，不下发任何关闭动作。
2. **退避 + 一次 OFF 一轮**：`15s / 40s / 80s / 150s / 5min` 绝对偏移，成功即停；**不许死循环刷请求**（车机自身有防抖，死循环只会刷屏并烦到人）。
3. **下发必回读**：3 秒后回读状态、写「整车已接受 / 拒绝」；主路径失败回落车机自带的「建议卡片-开启」通道。没有回读的动作不算成功。
4. **失败保护与恢复**：连续 3 次「补开后 60 秒内又被关」或 30 分钟内成功 ≥ 4 次 → 暂停自动补开；本次运行内只能在状态页点「恢复自动补开」，暂停状态不持久化——进程重启 / 下次开机按开关记忆自动恢复补开。
5. **开关记忆**：只有用户在界面点过这个唯一的开关才写 `enabled`；读不到（从未设置）视为关，首次安装/升级后不自启。除用户显式操作外没有任何写入点——开机自启、进程被拉起都不写。
6. **不依赖门锁状态**：车机拿不到门锁/解防状态，只用「哨兵变 OFF」与「屏幕熄灭」两个可观测信号。
7. **不改车机系统**：不反编译、不替换系统包、不 root；OTA 改名导致失效时只记日志、界面显示通道异常。
8. **回调内不做重活**：Binder 回调只更新状态与投递事件，IO 与定时动作交给协程/服务。
9. **低电量闸门**：电量低于阈值时不补开——「不补开」限定为**补开服务运行期间**的自动补发入口（回调 / 巡检 / 屏幕熄灭 / 通道就绪后 20s 四路）：不下发、不回读、不累计失败，不进失败保护那类需要手动恢复的「已暂停」。界面显示与此同步：通道就绪、闸门开着且真的拦住、电量可读、哨兵不是已开启时，自动补开卡显示「已暂停 · 低电量」、副文「电量回升至阈值 + 3 个百分点后自动继续。」、无恢复按钮，动力电池卡写「低于阈值 X%」且数值与电量条用 `error` 色——这只是显示口径，内部仍是闸门拦截，电量回升自动继续。App 内没有手动补发入口（要手动开哨兵走车机通知栏），服务停着时也不存在电量闸门问题。电量读不到就放行（fail-open），不让逆向通道的失效拖死主功能；拦截不等于失败保护暂停，也不改变「只申请开、不主动关」。

## 18 已知限制

- 无钥匙「只开后备箱」超过约 1 分钟会丢哨兵（尾门开着整车拒绝补开，而车机在下电流程里先把 App 杀掉），只能等下次上电补——见 README「使用注意」。电量低时补开也可能一直不成功：车机侧只有 15% / 20% 两条电量提示，是否拒开哨兵未证实。
- 车机 OTA 后厂商接口 / 权限 / action 可能变化，失效时自动补开不动作，只记日志并在界面显示通道异常。
- 前台服务保活与开机自启受车机省电策略影响，极端情况下可能被拦截；模拟器没有车机 Binder，`bindService` 返回 false 属预期。
- 暂停状态只在内存：进程重启 / 下次开机按 `enabled` 决定起不起服务，起来就自动恢复补开，别把它当持久状态用。
- `observe(src=verify)` 的 OFF 不触发新轮，否则回读会形成自激——改判定逻辑时别顺手放开。
- `enabled` 只在用户点这个开关时写；开机自启、进程拉起都不写；targetSdk 30 不需要 `POST_NOTIFICATIONS`。

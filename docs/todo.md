# SyncPlay 待办事项

> 最后更新：2026-12-18。当前 SDL 5.8 版按 [统一上车测试大纲](统一上车测试大纲.md) 验收。下文保留早期试验记录。

## AppLink 基础框架

- [ ] ⏸ 模拟车机框架。提供离线能力、权限与会话脚本，模拟延迟和断线。现有 JVM 单项回放继续保留。
- [ ] ⏸ SDL 4.x 适配器。独立核对管理器、注册字段、Router、目标平台和依赖版本，在相同场景下对照 5.8。

按[框架架构](AppLink框架架构设计.md)推进。[注册研究](SDL注册与恢复机制研究.md)、[权限与能力](车机能力与权限管理设计.md)、[RPC 调度](RPC调度器设计.md)分别维护。调度器、菜单分组、优先级和权限模块均为必做项。手机上的 `fcc5657b` 作为独立实测基线，框架开发期间不覆盖安装。
> 状态：🔴 未开始 / 🟡 进行中 / 🟢 已完成 / ⏸ 搁置

---

## 一、已完成

| # | 事项 | 完成日期 | 说明 |
|---|---|---|---|
| ✅ | 按键 300ms 去抖 | 11-19 | 修 OK 与 PLAY_PAUSE 同键双触发 |
| ✅ | `MY_PACKAGE_REPLACED` 重连 | 11-19 | 装包/升级后自动重连 |
| ✅ | 菜单名 / 标题栏名分离 | 11-19 | 列表「西改改的Sync」/ 标题「SyncPlay」 |
| ✅ | `Show.softButtons` 验证 | 11-19 | 实车确认可用，回调 `CUSTOM_BUTTON` |
| ⛔ | ~~通知栏实时状态~~ | 11-19 → 11-22 移除 → 11-22 晚恢复 | 跟随 `SyncLifecycle` 刷新；恢复后文案改成 `Connected through SDL (HMI: 内容)`，见 `docs/通知移除与存活权衡.md` §12 |
| ✅ | 播放位置心跳 | 11-19 | 修「只有开预览页歌词才滚动」 |
| ✅ | 歌词半角宽度分行 | 11-19 | 修纯 ASCII 歌词永不换行 |
| ✅ | **旧分支 autoActivateID 持久化** | 11-19 | 仅确认传入 4.x Builder，未确认实际上行 |
| ✅ | **`languageDesired` 传 null** | 11-19 | 跟随车机语言，避免 WRONG_LANGUAGE |
| ✅ | **按键别名去重（重写）** | 11-19 | 按 OK/PLAY_PAUSE 硬件别名合并，不再误伤快速连按 |
| ✅ | **启动时按 lifecycle 判断重建** | 11-19 | 修「蓝牙断开后手动开 App 监听死掉」 |
| ✅ | **蓝牙 MAC 白名单（集合）** | 11-19 | 不限数量，车机+测试电脑都记住 |
| ✅ | **转向码 21/23/24/25 映射纠错** | 11-20 | 原来写成「进入辅路/靠左/靠右/进入主路」全错，按高德 v11.1 重写 |
| ✅ | **补 65/66 靠左靠右** | 11-20 | 实车 66 出现在辅路分岔，之前显示成「未知(66)」 |
| ✅ | **type=5 抢跑导致箭头闪跳** | 11-20 | type 5 比 4 早 200ms 且编号不同，改为仅兜底 |
| ✅ | **ETA 借用 mm:ss 位** | 11-20 | `StartTime(16,21,0)`→`(0,16,21)`，修 REJECTED |
| ✅ | **ETA 只在换歌时刷新** | 11-20 | `setNavigation()` 补 `pushClock()`，导航推送即更新 |
| ⛔ | ~~倒计时上限 59:59~~ | 11-20 建 / 11-27 废除 | 车机时钟格有小时位；**参数上限 `9:59:59`**（`hours=10` 起 ABORTED）；但**正计时能涨到 `18:10:35`**（11-30 固件：16 位字段 65535−100 秒），见 §5.3 |
| ✅ | **软键 6 个实测可用** | 11-20 | 车机底部 3 格 + `>` 翻页，送 2~6 个均 SUCCESS |
| ✅ | **指示符全部关闭** | 11-20 | 车机字库不认 ⧗▶⏸箭头，统一收进 `Glyphs` 开关 |
| ⛔ | ~~字符测试按钮~~ | 11-20 建 / 11-22 移除 | 16 组字符用 ScrollableMessage 逐组探测；调试功能清理时随 `CharProbe` 一起删（`130d078`） |
| ✅ | **车机名统一 SyncPlay** | 11-20 | `APP_NAME` 改 SyncPlay；手机桌面仍是「西改改的Sync」 |
| ✅ | **软键上限提到 12** | 11-20 | `SOFT_KEY_MAX = 12`，测试车机最多认几个 |
| ✅ | **SDL 官方生命周期** | 11-20 | 加 `SyncRouterService` + `SdlReceiver` + `queryForConnectedService`，废弃看门狗 |
| ✅ | **应用分身抢启动** | 11-20 | 本机特有问题；`install` 之后再 `pm uninstall --user 900` |
| ✅ | **串烧歌词误配** | 11-21 | 《艳舞台+烈焰红唇》显示成《烈焰红唇》的词；改 MEDIA_ID 直取 + 档位硬门槛 |
| ✅ | **仅歌曲两屏对调** | 11-21 | 车机会自己跳回第 1 屏；有歌词时第 1 屏给歌词、第 2 屏给歌名歌手 |
| ✅ | **清空歌词缓存按钮** | 11-21 | 删 `.lrc`/`.sync.lrc`/`.none` 并重查；替代掉「始终解析导航包」开关 |
| ✅ | **导航包按需解析** | 11-21 | 非 FULL 时只有信息页可见才解密，关掉页面就只读 fd |
| ✅ | **AmapLink 日志降噪** | 11-21 | 重试过程静默，只留「连接成功」「重试用尽」两条结果日志 |
| ✅ | **连接状态通知** | 11-21 建 / 11-22 移除 / 11-22 晚恢复 | 正文只报状态枚举；现格式 `Connected through SDL (FULL: PLY)`，见 design.md §5.7 |
| ✅ | **Router 存活上报** | 11-21 | SDL 5.8 无 `isRouterServiceRunning()`；由 `SyncRouterService` 发应用内广播自报生死 |

---

## 二、待办

### 一键诊断 · MFD3 与 MFD4 对照（2026-12-14）

- [x] 信息页增加 17 项时钟、倒计时和弹窗诊断，保存独立报告。步骤见[统一上车测试大纲](统一上车测试大纲.md)。
- [x] 12 月 15 日 MFD4 实车跑完 17 项，58 条 RPC 全部成功。12 月 16 日用户补充确认测试中的倒计时均正常，连续两天使用也正常。保留原始报告的「未确认」记录。此前偶发不显示尚未复现，维持现有逻辑，不额外插入 CLEAR，不调整 endTime 或播放指示。复发时记录时间、前一条时钟指令及屏幕表现。
- [x] MFD4 五项弹窗均人工确认正常。有声弹窗期间 MFD4 上报音频状态切换，MFD3 未上报切换也能显示弹窗。实际屏幕型号由用户确认。
- [ ] 优化诊断反馈。区分准备、可反馈和已结束阶段，延长 6 秒反馈窗口。提前或迟到的按键也记录原项目、按键 ID、选项和时间，避免误计到下一项。实车 T07、T08 分别晚到 146 ms 和 52 ms。

### MFD3 台架与 MFD4 实车的歌名滚动宽度适配

- [ ] 两块屏的可见长度略有差异。当前 MFD3 台架暂用 MFD4 的 `mfd4_track_units`（6 个半角或 3 个汉字），先不单设参数。
- [ ] 用相同的英文、中文和混排歌名分别实测两块屏的 `mediaTrack` 可见宽度。根据注册响应中的 `displayType` 选择配置，传给 `setTrackUnits`。报文中的 `width=40` 是协议上限，不能直接作为滚动窗口宽度。

### N1 · 手机通知预览与详情 🔴

- [ ] 通过 NotificationCatcher 接收通知，按来源包名检查屏蔽列表，同一通知更新合并。过滤自身通知、媒体控制和导航常驻通知。
- [ ] 在 FULL 时用 Alert 显示应用名和消息摘要，按每行 14 半角排版。提供「查看」「忽略」「屏蔽」三个软键，使用独立按钮 ID，并关联当前通知，防止误操作后来消息。
- [ ] 「查看」关闭预览后再次确认 FULL，用 ScrollableMessage 显示详情。正文遵守 200 字符上限，超长内容分段，timeout 用毫秒。处理消息撤回和系统隐藏正文。
- [ ] 「忽略」只结束这次车机提示。「屏蔽」按应用包名持久化，手机设置可解除。两者都保留手机原通知。
- [ ] 处理超时、失焦、断连和连续来消息，与到期提醒和语音选择协调。退出后恢复画面。通知正文不写入日志。

### A0 · 计时器与轮询的结构优化 🟡

12-13 已抽出 ClockState，按 FULL 会话管理时钟队列，到期检查独立于歌曲和导航刷新。统一轮询调度仍待评估。以下是拆分前记录。

**现状**：`StateRenderer` 里有 **3 个彼此独立的轮询**，各管各的启动条件，
互相不知道对方存在：

| 轮询 | 间隔 | 启动条件 |
|---|---|---|
| `positionTicker` | 900ms | `song != null && anyoneWatching()` |
| `staleWatchdog` | 2s | `nav.hasData()` |
| `timerExpiryWatchdog` | 500ms | `timerActive && timerRunning && timerCountdown && !expiryNotified` |

**引出的问题**：

1. **`timerRunning` 同时承担两种语义**
   - 「计时器还在走」（决定要不要轮询）
   - 「计时器占着屏幕」（决定要不要显示）

   倒计时走完后 `timerRunning` **不会自动变 false**（只有 PAUSE / CLEAR 会置 false）。
   于是到期后 `timerActive && timerRunning && timerCountdown` 依然全部成立 ——
   看门狗分不清「还在走」和「走完了但没清」，只能靠 `expiryNotified` 这个额外标记兜住。

2. **`timerActive` 也一样**：到期不清屏是**有意设计**（2026-11-27 的设计决定），
   所以它必须保持 true；但「占屏」和「该不该轮询」被绑在同一个字段上。

3. **三个轮询各自 `postDelayed` 自己**，没有统一的生命周期管理。
   新增一个轮询就要再想一遍"什么时候启、什么时候停"，
   `ensureTickers()` 已经变成三个 if 的堆叠。

**想法**：

- **收口到一处统一调度**：一个 `Ticker` 管理器，注册「任务 + 条件 + 间隔」，
  由它统一启停、统一在 `ensureTickers()` 里评估
- **给计时器拆出独立状态**：例如
  - `timerDisplayed` —— 是否占着屏幕（到期仍为 true）
  - `timerTicking` —— 是否真的还在走（到期即 false）
  这样「要不要显示」看前者、「要不要轮询」看后者，互不干扰
- 「计时器是否在走」与「是否显示在屏幕上」**彻底解耦**之后，
  到期看门狗可以在 `timerTicking` 变 false 时自然停止，不再需要 `expiryNotified` 兜底

**风险**：这是纯重构，但 `timerRunning` / `timerActive` 被
`ClockPlanner`、软键高亮、`CommandRouter.handleTimerKey` 多处读取，
改动前要先把所有读取点列出来，确认语义再动。

---

### A · 生命周期

#### A1 · 按官方 Must 用 PendingIntent 启动 `SdlService` —— ✅ 已完成（2026-11-29，与官方示例逐句一致）

> 前后反转四次。**最终结论：这条路一直是通的，我们从头到尾漏了一行 `setClass`。**

**现在怎么做的**：`SdlReceiver.onSdlEnabled` 直接照抄官方示例
[`hello_sdl_android/SdlReceiver.java`](https://github.com/smartdevicelink/sdl_java_suite/blob/master/android/hello_sdl_android/src/main/java/com/sdl/hellosdlandroid/SdlReceiver.java)
（只把 `printStackTrace` 换成 `Log2`，另加两条日志）：

```java
intent.setClass(context, SdlService.class);        // ★ 官方第一行，唯一关键的一句

if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
    PendingIntent pi = (PendingIntent) intent
            .getParcelableExtra(TransportConstants.PENDING_INTENT_EXTRA);
    if (pi != null) {
        if (SDK >= 34 && !AndroidTools.hasForegroundServiceTypePermission(context)) return;
        pi.send(context, 0, intent);               // fillIn 把 component 填进去
    }
    // pi == null → 什么都不做（官方就是如此，没有兜底）
} else {
    SDK >= O ? startForegroundService(intent) : startService(intent);
}
```

**库侧事实**（`SdlRouterService` 反编译，2026-11-29 复核）：

```java
if (Build.VERSION.SDK_INT >= 31) {
    Intent svc = new Intent();                    // 空：无 action、无 component
    PendingIntent pi = PendingIntent.getForegroundService(
            ctx, (int) System.currentTimeMillis(), svc, 0x02000008);
            // 0x02000008 = FLAG_MUTABLE | Intent.FILL_IN_COMPONENT
    intent.putExtra("pending_intent", pi);
}
```

`FILL_IN_COMPONENT` 的语义就是「component 由 fillIn Intent 提供」——
它**故意**是个空 Intent，等着应用填。调用方不填 → 实际执行「只有包名」的服务启动
→ system_server 报 `not found` → **而且该失败不回传发送方**，`send()` 照样正常返回。

**四次反转**：

| 时间 | 当时的判断 | 实际 |
|---|---|---|
| 11-21 | 加了 PI 路径，`send()` 成功但服务没起 | 漏了 `setClass` |
| 11-22 | 以为是「service 没声明 action」，加 intent-filter + 改双路 | 与 action 无关 |
| 11-24 | 判「结构性走不通」，**整条删除**（含 intent-filter） | ❌ 误判。删掉之后实车依然是「首次连不上、重试 1 次成功」——说明根因不在 PI，而在连接时序（已由 2s×4 受控重试覆盖） |
| 11-29 | 对照官方示例源码，看清 `setClass` 是第一行 → 补上并逐句对齐 | ✅ 一次成功 |

**台架验证**（2026-11-29 18:17，SYNC 模块 + adb 同时连着，详见
`docs/sdl生命周期-场景对照.md` 注②）：

```
18:17:05.075  [SdlReceiver] SDL Enabled
18:17:05.091  服务创建                                (+16ms)
18:17:05.102  服务启动来源: SdlReceiver（官方启动路径）   ← 只有一条
18:17:06.627  Proxy is connected. Now initializing.
18:17:06.741  OnHMIStatus → NONE
18:17:28.859  → BACKGROUND → 18:17:30.086 LIMITED → 18:17:30.479 FULL
18:17:30.490  进入 FULL
```

- `服务启动来源` 只出现一次，无第二条路径；
- **无秒失败、重试计数 0/4**；
- `SdlRouterService`（通知 id 849）与 `SdlService`（id 1）都在前台。

**同一轮删掉的 `wakeRouter()`**：原本在 `onSdlEnabled` 开头调一次，想让 Router
"重新进前台窗口"。加它的依据是**没有同步 adb 日志**时的实车推测。删掉后上面这轮
实测一次到 FULL、零秒失败 —— 说明它多余（`onSdlEnabled` 触发时 Router 必然已在
前台，那条广播就是它自己发的）。机制本身是真的，将来若需要「手动开窗」可照
`TransportConstants.FOREGROUND_EXTRA` 重写。

**11-24 为什么会误判（值得记住）**：那轮是**双路**都发，两条相隔几毫秒。
`onStartCommand` 只被调用一次、来源是 `startSelf`，就被读成「PI 那条什么都没启动，
所以 PI 不可用」。真实情况是 **PI 那条自己因为缺 component 失败了**，与 `startSelf`
能否干成无关。→ 所以改单路：一条路失败就是失败，不会被另一条掩盖。


---

#### A2 · 在 `ACL_CONNECTED` 时预热 RouterService（已恢复到主线，继续验证）

2026-12-18 主线 `6620e27` 恢复了 `a3b9e0c` 的可选预热，默认关。随后 `c596bb7` 保留 MEDIA，显式设置 `setRequiresAudioSupport(false)`。未引入等待 A2DP 的两个实验。
证据见[连接恢复问题分析第十、十一节](连接恢复问题分析.md)，操作见[统一上车测试大纲 A](统一上车测试大纲.md)。

- [x] CAN 模拟熄火与点火，回滚版一次、预热版两次自动进入 FULL。已有 Router 时跳过，回收后能发出预热请求。
- [x] 12 月 18 日预热版四次连接均由预热请求首先到达 Router，最终进入 FULL，三次发生快速失败重试。
- [ ] 对照四次基线，验证关闭音频前置检查后首次启动成功率、无音乐时的连接、媒体功能和断开恢复。核对双端关于页编译信息。
- [ ] 同一实验包固定 CAN 操作，仅切换预热开关。区分 Router 存活、已回收、系统待重启，分别统计成功率与监听耗时。
- [ ] 固定预热设置，对照面板开关、CAN 点火和实车熄火。记录弹窗、手动选择及手动查找，分别统计发现和自动激活。
- [ ] 核实实际 RAI 上行是否带 hashID、是否匹配车机最近下发值，以及跨点火周期的资源保留情况。日志只记录是否有值和匹配结果。单独回归多 SDL 应用共存。

以下保留早期方案供对照，实际行为以实验提交及第十节为准。

> 背景与实测数据见 **[连接恢复问题分析.md](连接恢复问题分析.md)**。
> 一句话：Router 进程要重新 fork 时，`ACL_CONNECTED → SDP record 就绪` 要 **2.6~3.3 秒**，
> 而车机在 **2.5 秒（±0.3）** 做最后一次 SDP 查询 —— 差 0.1~0.4 秒，车机就认定
> 「这台手机没有 SDL 应用」，然后 20 秒超时放弃，且**不会自己重查**。

##### 方案

在 `BootReceiver` 的 `ACL_CONNECTED` 分支里（白名单判断通过之后），**主动启动 RouterService**，
不等库的异步唤醒链：

```java
// 就是已删除的 SdlReceiver.wakeRouter() 那段逻辑，原样搬到这里
Intent i = new Intent(context, SdlRouterService.class);
i.setAction(TransportConstants.ROUTER_SERVICE_ACTION);
i.putExtra(TransportConstants.FOREGROUND_EXTRA, true);
if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
    context.startForegroundService(i);
} else {
    context.startService(i);
}
```

##### 为什么理论上有效（时间分解）

| 阶段 | 现在 | 改后（估算） |
|---|---|---|
| `ACL` → Router 进程 fork | **2.24~2.97s**（库的 `wakeUpRouterService` 异步链） | **0.1~0.5s**（直接 `startService`） |
| fork → `Starting bluetooth transport` | 0.36s | 0.36s（不变） |
| → **SDP record 注册** | 0.014s | 0.014s（不变） |
| **合计** | **2.62~3.27s** | **约 0.5~0.9s** |

只要压到 2.5 秒以内就能覆盖车机的抖动区间，而这个方案能压到 1 秒以内，**余量很大**。

##### 可行性评估：**中高**

| 前提 | 状态 |
|---|---|
| `ReceiverRestrictedContext` 能否 `startService` | ✅ **能**。它只禁止 `bindService`（2026-11-21 那次 `ReceiverCallNotAllowedException` 闪退是 `bindService`，不是启动服务） |
| 满足 `startForegroundService` 的 5 秒契约 | ✅ 库的 `SdlRouterService.onStartCommand` 自己会 `enterForeground` |
| 重复启动是否幂等 | ✅ 我们的子类 `onStartCommand` 只是 `super` + 发一条广播，无状态 |
| 后台启动 FGS 是否被系统拦 | ⚠ 广播接收期间 app 在临时白名单，理论允许；但 API 34+ 要 catch `ForegroundServiceStartNotAllowedException` |
| 与库的启动竞争 | ⚠ 两边都会 `startService`，Service 幂等所以无害，但**未实测** |

##### 优点

1. **唯一能在应用层把 2.6 秒压到 1 秒以内的方案**，能真正解决「上车要手动点查找应用」；
2. 改动极小：`BootReceiver` 里加 6 行，`SdlReceiver`（已逐句对齐官方示例）**完全不用动**；
3. 有现成代码可抄：`wakeRouter()` 的方法体在 git 历史里（`git log -S wakeRouter --oneline`）；
4. 白名单已经现成（`isSyncHeadUnit()`），不会因为蓝牙耳机/音箱误触发。

##### 缺点 / 风险

| 风险 | 说明 |
|---|---|
| **接管了 RouterService 的「启动权」** | 本方案最重的偏离点：官方示例里 RouterService **完全由库负责启动**（`SdlBroadcastReceiver.onReceive → wakeUpRouterService`，或 `queryForConnectedService` 的 fallback），**应用层从不直接 `startService` 它**。这里等于把「什么时候叫醒 Router」从库手里拿了过来 —— 比「多调一次探测 API」重得多。辩护理由：`ROUTER_SERVICE_ACTION` / `FOREGROUND_EXTRA` 都是库的 **public 常量**，`SdlRouterService.onStartCommand` 有专门分支处理 `FOREGROUND_EXTRA`（`enterForeground` + `resetForegroundTimeOut`），属于「库有意支持的外部唤醒」，不是 hack；Router 已在跑时这次启动也是幂等的 |
| `BootReceiver` 里的 context 类型 | 虽然 `startService` 合法，但库的 `SdlRouterService.onCreate` 内部会不会用到受限 API（`bindService` / `registerReceiver`）**未逐行确认**，要实测 |
| 被系统拦的降级路径 | 若抛 `ForegroundServiceStartNotAllowedException`，必须 catch 并降级为「不预热」，否则可能影响后续官方链路 |
| 多一条通知闪现 | `FOREGROUND_EXTRA=true` 会让 Router 进前台（那条 849 通知），冷启动时会短暂出现 |
| 每次 ACL 多一次启动 | 正常使用下 Router 本来就在，这次 `startService` 是 no-op（只多一次 `onStartCommand`） |
| 收益上限 | 只是「省掉用户点一次查找移动应用」。不改的话也不会丢数据，只是需要人工点一下 |

##### 验证方法（真要做的话按这个测）

```powershell
# 1) 造冷场景：只杀 Router（am kill 对前台服务无效，连接断开后才有效）
& $adb shell am kill com.xigaigai.syncglance
# 2) 车机重连，然后看日志里三个锚点的时间差
#    ACL_CONNECTED
#    Zygote + "vicelink.router Late-enabling"      ← 目标：< 1 秒
#    on_srv_rfc_listen_started ... scn: NN          ← 目标：< 1.5 秒
# 3) 判据：连续 3 次冷启动都能在车机查询前注册好 SDP record，且不需要手动点查找应用
# 4) 回归：热场景（Router 已在）行为不变、无 ForegroundServiceStartNotAllowedException
```

##### 为什么现在不做（2026-11-29 决定）

- 当前 `onSdlEnabled` 刚刚做到与官方示例逐句一致，**先让主链路干净一段时间**；
- 失败的代价很低：车机上点一次「查找移动应用」，实测 **0.19 秒** 就连上；
- 真正的诱因是用户主动清理后台，属于可避免的操作（见报告第四节）。

> 想做的时候，把上面的代码加进 `BootReceiver` 的 `ACL_CONNECTED` 分支（白名单判断之后、
> `dumpKnownDevices` 附近），然后按「验证方法」跑一轮冷启动即可。

---

#### A3 · 把「补连接探测」收回官方位置（只留在 `MainActivity`）—— ✅ 已完成（2026-12-01）

**做了什么**：删掉 `SyncGlanceApp.onCreate` 里的 `queryForConnectedService`（连同失败后 2 秒的
重试那次），只在 `MainActivity.onCreate` 保留一次 —— 与官方示例 `hello_sdl_android` 的位置一致。
同时删掉因此不再使用的 `SdlReceiver` import 与相关注释。

**为什么**：那个调用在「蓝牙已连接、Router 进程还没起来」时会触发库的 `SdlDeviceListener`
在主进程开一个临时 RFCOMM server socket，与 Router 抢同一条 SDP record，抢走车机的第一次连接。
机制、日志与五种方案对比见 [连接可靠性排查.md](连接可靠性排查.md) 第 13 节。

**它解决了什么 / 没解决什么**：

| 项 | 结果 |
|---|---|
| 少一处应用层偏离 | ✅ 回到官方位置（官方 Application 里没有任何 SDL 代码） |
| 每个进程少一半探测机会 | ✅ 以前 Application + MainActivity 各触发一次，现在只剩 MainActivity |
| 进程被广播拉起（界面没开）时不再主动补探测 | ⚠ 可接受的代价：那条场景的主力一直是 `ACL_CONNECTED → 库唤醒 Router`，探测只是补充 |
| **装完 app 后首次查找仍会失败** | ❌ **没解决** —— 装完流程必然 `am start` 打开 `MainActivity`，那里照样会探测、照样抢跑 |

**台架实测（2026-12-01 21:25，装机后首轮）**：结果与预期完全一致 —— 仍会失败，但这次点了
**3 次**才对上，因为期间进程被重启了 3 回（`32355` → `32505` → `356`），每个进程开一个 listener：

```
进程 32355 → listener scn=12
进程 32505 → listener scn=13   车机连 13 → Lost connection ❌
进程   356 → listener scn=15   车机连 15 → Lost connection ❌
Router 的  scn=16              车机连 16 → SDL Enabled ✅
```

> 由此得到一条比之前更准的经验：**「点几次」取决于当时积压了几个 listener socket，
> 也就是期间进程重启了几回** —— 不是固定的「两次」。

> **结论：A3（原 §13.6 的 D 方案）只减偏离、不治病。**
> 真要治，只有两条路：**改操作习惯**（重启蓝牙 / 点两次查找，零偏离）或
> **先唤醒 Router 再探测**（原 §13.6 的 B 方案）。

**B 与 A2 的关系**：两者用的是同一段
`startForegroundService(SdlRouterService + FOREGROUND_EXTRA)` 代码，只是触发时机不同
—— A2 在 `ACL_CONNECTED` 时，B 在 app 启动时。两条路径分开验证，先排查 A4。

#### A4 · 避免主动探测占用车机首次「查找应用」连接（待修复）

**2026-12-13 台架复现**：强停 AppLinkPro 并重装 SyncPlay，确认 AppLinkPro 仍处于停止状态。
第一次查找失败，第二次手动查找成功。单独运行 SyncGlance 也会复现。

- 主进程调用 `queryForConnectedService` 后出现 `SdlListener: No supplied bluetooth device`，随后开始临时监听。
- 首次查找时，主进程记录 `Saving connected status`，连接建立约 84 ms 后主动关闭连接和监听。约 386 ms 后正式 Router 才开始监听另一通道。
- 第二次查找触发 `SDL Enabled`，随后应用注册成功。此次证据仅覆盖主动探测路径，车辆断电重连另测。

**2026-12-14 MFD3 台架预热实验**：重装后临时监听器等待 15 秒退出。通过 USB 调试单独启动 SyncPlay 的前台 Router，20:49:49 确认 RFCOMM 开始监听，20:49:59 收到 `SDL Enabled`，20:50:34 进入 FULL。该次验证了手动唤醒后能连接，应用自动预热的权限、时机和首次查找成功率仍需验证。

**研究如何在应用内预热 Router**

- [ ] 核对 SDL 5.8.0 中 `queryForConnectedService`、`wakeUpRouterService` 和 `SdlDeviceListener` 的分支条件，优先找能避免临时监听的公开接口。
- [ ] 先验证蓝牙已连接时从 `MainActivity` 启动正式 Router，再单独验证 A2 的后台蓝牙事件路径。分别核对前台服务启动限制、已有 Router 复用、重复触发去重和无人连接时的超时退出。
- [ ] 区分服务上线与 RFCOMM 监听就绪。对照时间戳查找可靠的就绪信号，比较预热后直接等 `SDL Enabled` 和就绪后补探测两种方式，检查是否又创建了临时监听器。
- [ ] 单应用复测重装后首次查找。按进程和 RFCOMM 通道核对，确认主进程未抢先接收连接，首次查找直接连到正式 Router 并完成注册，无需再点一次。
- [ ] 分别回归 AppLinkPro 共存、Router 已运行和车辆断电重连场景，确认已有连接和多应用共享不受影响。

---

### B · Ford 官方验证项

#### B1 · 锁屏界面 🔴

**优先级**：高（Ford 强制项）

**做什么**
- 用前台服务的 `fullScreenIntent` 起锁屏 Activity（前台服务已恢复，这条路可用）
- 显示 `SYNC AppLink` 文案 + 退出按钮
- HMI FULL 时显示，BACKGROUND / NONE 时关闭

**影响用例**：4.6.7 / 4.6.8 / 4.6.10 / 4.6.11 —— **目前这四条必失败**

**工作量**：中（新增 Activity + 布局 + 与 `SyncLifecycle` 联动）

**风险**：中。锁屏会干扰日常使用，需确认显示时机

**待决策**
- [ ] 锁屏上放什么？只放 logo，还是加「退出 SyncPlay」按钮
- [ ] 锁屏是否要在每次 FULL 都弹，还是只在车机要求时弹
  （车机通过 `OnLockScreenStatus.showLockScreen` 给了 `OFF / OPTIONAL / REQUIRED` 三级信号，可以据此决定）

**相关日志**（已能收到，只是没处理）
```
OnLockScreenStatus { showLockScreen: REQUIRED, driverDistraction: true, hmiLevel: FULL }
```

---

#### B2 · VR Help 文本 🟡 已实现，待实车确认

**优先级**：中

**做什么**
- FULL 后发 `SetGlobalProperties`
- `helpPrompt` 填中文提示语

**影响用例**：4.6.6（原文要求「不是只听到 Help, cancel, and exit」）

**工作量**：小

**待决策**
- [x] 屏幕示例改为四行分组，SetGlobalProperties 同发 vrHelpTitle 和 vrHelp。内置帮助提示与「语音帮助」命令共用完整播报文案。
- [ ] 分别确认语音键后的列表和说「帮助」后的播报。语音倒计时单独验证 PerformInteraction.vrHelp 和兼容回退。

---

### C · 交互完整性

#### C1 · 长按支持 🔴

**优先级**：低

**做什么**
- `CommandRouter.handleButton()` 目前 `if (mode != SHORT) return`，长按完全忽略
- 加 SEEK 长按 = 快进 / 快退 10 秒

**影响用例**：6.1 硬按键清单里的 SEEK 长按

**工作量**：小

**注意**：长按需配合 `OnButtonEvent` 的 `BUTTONDOWN` / `BUTTONUP`，
判断按住时长或直接依赖 `OnButtonPress { LONG }`。本车
`buttonCapabilities` 里 SEEK 是 `longPressAvailable: true`。

---

#### C2 · PRESET 0-9 默认绑定待定

**优先级**：低

**做什么**
- 已有按键订阅和自定义绑定，默认映射待定。
- 给它们分配常用动作

**影响用例**：6.1 的 preset 项

**工作量**：小

**待决策**
- [ ] 映射表。建议：
  - PRESET_0 → 回家
  - PRESET_1 → 去公司
  - PRESET_2 → 正计时
  - PRESET_3 → 清零
  - PRESET_4 → 显示/隐藏歌词
  - PRESET_5~9 → 留空或自定义

---

### D · 健壮性

#### D1 · `OnPermissionsChange` 缓存 ⏸ 搁置

**优先级**：等真要用 `ScrollableMessage` 时再做

**做什么**
- 现在 `onOnPermissionsChange` 只记日志
- 缓存成 `Map<rpcName, Set<HMILevel>>`
- `sendRpc` 时按 RPC 名判断，避免在 LIMITED 发 FULL-only 的 RPC

**为什么搁置**：目前只在 FULL 发 RPC，暂未暴露。
如果以后用 `ScrollableMessage` 做「更多」动作表，这个就必须有
（`ScrollableMessage` 和 `Slider` 本车都只允许 FULL）。

**工作量**：中

---

#### D2 · 电池优化白名单引导 🔴

**优先级**：低（一次性体力活）

**做什么**
- 「权限检查」里加一项，检测是否在电池优化白名单
- 不在就跳系统设置

**影响**：4.2.16 / 4.2.17（手机休眠场景）的实际表现

**工作量**：小

**说明**：国产 ROM（小米/华为/OPPO/vivo）的自启动管理没有标准 API，
只能引导用户手动开，无法代码绕过。

---

### E · 长句翻页优先按空格分页 ⏸ 搁置（折行部分已完成）

**优先级**：低（纯观感优化，不做也能正常用）

**想法**

超过一屏（>28 半角）的歌词按宽度**硬切**分页，翻页点可能落在词中间
（`kimi ga ire|ba`）。希望分页点优先落在空格上：中文歌词本身带空格的、
日文转写后的词间空格、英文/德文，都断在词边界。

**已完成（2026-11）**

- **折行**改成「优先在空格处断」：`SyncLyric.splitTwo()` 现在走
  「对半但只在空格断 → 填满第一行（仍在空格断）→ 整屏无空格才硬切」。
  实测 `NO KONPYUUTAA NO` 以前会折成 `NO KONPY` / `UUTAA NO`，
  现在是 `NO KONPYUUTAA` / `NO`。
- **每屏时长**改成按字数比例分配（`Lrc.planPages()`），不再是平均分。
- 成品缓存签名升到 **v2**，旧 `v1-14x2.sync.lrc` 自动失效（文件会残留，见下）。

**仍搁置：翻页切片本身的词边界**

翻页时仍是「每屏 28 宽硬切」，所以**长句的翻页点仍可能落在词中间**。
彻底修法是让翻页切片也回退到空格，但代价是页数可能 +1、每页停留时间变短，
极窄页可能不到 1 秒（车机最快 1 秒刷一次）。要实车看过观感再决定。

**若恢复，先拍板**

- [ ] 回退门槛：空格离片尾多远就不回退（例如页宽 ≥22 才回退）
- [ ] 是否接受页数增加

**影响面**：车机可见（翻页点、页数）；恢复时需上车重验。
无空格的中文歌词行为不变。

---

## 二·五、可优化的地方（2026-11-30 全项目回顾）

> 按「收益 ÷ 风险」大致排序。**都不是 bug**，是结构/体验上的欠账。
>
> O1 那种大范围重构要慎重：当前代码虽然臃肿，但都在实车上跑通了，
> 重构的收益要明确大于回归风险才值得做。

### O0 · 统一的车机渲染控制队列（最想做的那个）

**现状**：往车机发的东西分成好几条独立的路，谁也不管谁：

| 发送物 | 现在的出口 | 有没有顺序/优先级控制 |
|---|---|---|
| `Show` | `ShowBuilder` 按已确认帧做差分 | 同时一条，失焦清基线，失败后完整重投一次 |
| `SetMediaClockTimer` | `ClockDispatcher`（单 in-flight 串行队列） | ✅ 有 |
| `Alert` | `SyncPlayCore.onTimerExpired()` / `SdlService.doAlert()` 直接发 | ❌ 没有 |
| `Speak` | `SdlService.doSpeak()` 直接发 | ❌ 没有 |
| `PerformInteraction` | `SdlService` 直接发 | ❌ 没有 |

**已知会互相打架的现象**（2026-11-30 实车）：

1. **到期 Alert 被 Show 盖掉**：
   ```
   22:03:15.055  → Show #13（欢迎页，因为「暂停超 60 秒」清空了歌曲）
   22:03:15.536  → Alert #14「倒计时结束」
   22:03:21.173  ← Alert SUCCESS（5 秒后）
   ```
   两者相隔 0.5 秒，车机上先刷屏再弹窗，用户不一定看得到那条 Alert。

2. **暂停 60 秒退出歌曲界面**与**倒计时到期**可能同帧发生，互相干扰
   （上例就是：`22:03:15.024` 暂停超时 → `22:03:15.529` 倒计时到期）。

3. `Alert` / `Speak` / `PerformInteraction` 之间文档有明确的**互斥规则**
   （§6.9 / §6.14 / §6.21：Alert 打断 Speak 和 PerformInteraction；
   Speak 打断 Speak；PerformInteraction 打断 Speak），现在全靠在业务代码里自觉。

**想法**：做一个统一的 `HmiDispatcher`，像 `ClockDispatcher` 那样：

- **单一发放入口**：所有 `Show` / `Alert` / `Speak` / `SetMediaClockTimer` 都从这里走
- **优先级**：`Alert`（必须让用户看到）> `Show` > 时钟 > `Speak`
- **互斥**：遵守文档里 Alert / Speak / PerformInteraction 的打断规则
- **合并**：`Show` 排队期间又有新 `Show` → 覆盖旧的（内容类"最新即真理"）；
  `Alert` 不合并（每一条都要弹）
- **关键约束**：`Alert` 弹出期间（5 秒）不要让 `Show` 把它盖掉 ——
  可以等 Alert 响应回来再发下一帧 `Show`

**收益**：到期提醒不再被刷屏吃掉；暂停超时与倒计时的冲突自动解决；
业务代码不用再各自操心顺序。

**风险**：这是动所有下发路径的大重构，必须**实车逐项回归**
（四状态显示、时钟、软键高亮、语音反馈、倒计时全流程）。

---

### O1 · 两个巨型文件该拆了

| 文件 | 行数 | 问题 |
|---|---|---|
| `display/StateRenderer.java` | ~1840 | 塞了：四状态渲染、歌词分行、软键管理、时钟规划入口、**3 个轮询**、计时器状态机、`DoShow` 构造 |
| `service/SdlService.java` | ~1770 | 塞了：生命周期、连接管理、**所有 RPC 的构造与下发**、菜单构建、通知、语音、`DoShow` 组装 |

**建议**：
- `SdlService` 里的 RPC 构造抽成 `RpcFactory`（`doAddCommand` / `doAddSubMenu` /
  `doSetGlobalProperties` / `doCreateCountdownChoiceSet` / `doPerformInteraction` /
  `doSpeak` / `doAlert` 全是纯构造，不依赖连接状态）
- `StateRenderer` 里的「DoShow 组装」（软键 + 显示字段）抽成 `ShowBuilder`
- 好处：单文件过千行之后，改一处要上下翻几百行，注释已经比代码多了

**风险**：纯搬运，但 `StateRenderer` 是预览器的核心依赖，动完要把预览回归一遍。

### O2 · 「关于」菜单项数会溢出预留区间

`CommandRouter.CMD_ABOUT_MAX = 60`，`isAboutItem()` 用 `n > 0 && n <= 60` 判断。
目前实际约 11 项，但**版本号/作者/地址变长会折出更多行**。
若某天超过 60，超出的项会被当成「未知 cmdID」——不会崩，但那几项点了没反应。

**建议**：把 `addAboutField` 的 `nextId` 记到一个字段里，
`isAboutItem` 改成读这个字段（实际用掉多少就认多少）。

### O3 · 语音反馈的开关状态没有「变更即生效」的提示

设置页切开关只写 `SharedPreferences`，**车机侧**下一次操作才读到。
功能上没问题（`VoiceFeedback.isSpeakEnabled()` 每次现读），
但用户在设置页切完没有即时反馈（不会试着喊一句验证）。

**建议**：切开关时在手机上 toast 一句「已关闭语音复述，下次操作生效」。
低优先级。

### O4 · 查找界面优化灵感

主界面**已经是卡片式**（音乐 / 导航 / 计时器各自成卡 + 设置齿轮），
不是"待改造的老界面"——这一条不是要修什么，是**持续找灵感**。

**当前界面构成**：
- 顶部状态区（车机连接 / 当前媒体 / 导航连接三条）
- 音乐卡、导航卡、计时卡
- 右上角齿轮 → 设置页（外观 / 空闲界面 / 语音反馈 / 连接与权限 / 调试工具 / 关于）

**可以留意的方向**（都不是必须做）：
- **车机侧的新状态在手机端没有体现**：比如「导航优先」开关的当前值，
  手机上只能在设置页切，主界面看不到它在开还是关
- **计时卡的交互**：现在是短按三态循环、长按设倒计时，
  这个约定对第一次用的人不直观
- **参考对象**：CarPlay / Android Auto 的手机端、其他 AppLink 应用

**做法**：看到好的交互或视觉做法就记下来，攒够几条再一次性设计，不要零敲碎打。

### O5 · `Log2.raw` 会无条件落盘全部 RPC 原文

`Log2.raw("←auth", ...)` / `Log2.rawMsg("←", response)` 这类调用会把
每条 RPC 的 JSON 原文都写进 `syncplay.log`。

好处是排障时信息全；坏处是**日志 10MB 上限**（`Log2` 里有轮转）
在导航 + 歌词的场景下消耗很快，把更早的关键日志冲掉。

**建议**：加一个「调试详细日志」开关（默认关），
关掉时 `raw` 只保留最近 N 次或按 FunctionID 白名单。

### O6 · 缺少单元测试

已有歌词、转写、车机文本、时钟、Show 差分、媒体排序和语音帮助测试。还需覆盖跨会话迟到响应、通知移除、导航重绑等场景。
几块**纯逻辑、非常值得测**的地方：

| 地方 | 测什么 |
|---|---|
| `ClockPlanner.plan()` | 四种来源的优先级、指纹生成、`songSeekEpoch` 掺入 |
| `Lrc.paged()` / `SyncLyric.pageAt()` | 长句翻页的时长分配 |
| `VoiceCommandTable.findDuplicates()` | 说法唯一性（这个已经写好了自检，只差断言） |
| `SdlService.wrapForMenu()` | 14 半角折行、分隔符断点 |
| `Romaji` / `Kana` | 假名转写边界 |

这些都不依赖 Android 框架，加测试成本低、收益高（目前全靠实车回归）。

### O7 · `AGENTS.md` 里记的「台架实测：hours 只到 9」

`AGENTS.md` §5 和 §6.6.1 都写了「小时位只到 9，`10` 起 ABORTED」，
但这条是在**台架**（RPC Builder）测的，不是本车机实车。
代码里 `ClockRpc.HOURS_MAX = 9` 是按它夹的。

**建议**：实车时试一次 `hours = 10` 的倒计时，确认车机到底是拒还是显示截断。
如果实车其实能显示 `10:05:00`，就能放开到 59。

### O8 · 预览器与实车的「同一套计算」只在部分环节成立

`docs/design.md` 说预览「复用实车同一套计算函数」。实际：
- 时钟 ✅ 共用 `ClockPlanner`
- 歌词分行 ✅ 共用 `computeLyricLines`
- **软键文案**：预览走 `getSoftKeyTexts()`，实车走 `buildFrame()` 里的同一个方法 ✅
- **但高亮**：预览读 `frame.softKeyHighlighted`，实车 `doShow` 也是读它 ✅

按已确认帧做字段差分的逻辑（内容没变就不发 Show）
只在实车路径生效，预览每次 `markDirty` 都重画 —— 两边节奏不同，
之前踩过「预览跟得上、实车不动」的坑。

**建议**：暂不动，但要在 `design.md` 里把这个差异写明白。

---

## 三、暂时不做的

| 功能 | 原因 |
|---|---|
| 读取车辆数据（转速/车速/油量） | 策略表封锁，`DISALLOWED` |
| 诊断接口（ReadDID / GetDTCs） | 同上 |
| 过滤歌词元信息行（作词/作曲等） | 按需求保留显示 |
| 高德广播协议 | 手机版高德不发 |
| 自动拉起高德/网易云 | 手动控制更可控 |

---

## 四、已知但无法解决

| 问题 | 原因 |
|---|---|
| force-stop 后蓝牙自动拉起失效 | Android 的 stopped state 机制，广播不送达，需手动开一次 App |
| `⧗` / `▶` / `⏸` 字形未验证 | 车机点阵字体可能缺这些字，上车确认 |

---

## 五、上车测试待确认项

### 5.1 本轮（2026-11-22 晚）改动专项 —— 实车结果（23:36~23:45，3 轮连接）

> 本轮改了：PendingIntent 启动、通知恢复 + 新文案/图标、BootReceiver 日志措辞。

**T1 · PendingIntent 路径 —— 🟢 2026-11-29 已定案（`setClass` + 逐句对齐官方示例）**
- [x] 启动链路出现 `[SdlReceiver] SDL Enabled` → `服务创建` → `服务启动来源: SdlReceiver（官方启动路径）`（只一次）
- [x] **没有** `Unable to start service ... : not found`
- [x] **没有** `ForegroundServiceStartNotAllowedException` / `★ 启动 SdlService 失败`
- [x] HMI 一路走到 `FULL`
- [x] ⚠ 11-22 那三轮是双路，`onStartCommand` 只被调一次、来源 `startSelf` —— 11-24 据此
      误判「PI 不可用」；11-29 查明是漏了 `intent.setClass(...)`。现已逐句对齐官方示例，
      见 A1。

**T2 · 通知外观 —— ✅ 用户确认「通知没有问题」**

**T3 · 文案随状态 —— ✅**（用户确认；日志里状态流转正常，全程无异常）

**T4 · 秒失败与重试 —— ✅ 2 次，均第 1 次重试即成功**
- `23:38:58.441` 建连 5ms、`RouterAlive=false` → 2s 后重试 → 车机回话 +2.40s
- `23:43:26.092` 建连 1ms、`RouterAlive=false` → 2s 后重试 → 车机回话 +2.06s

**T5 · 日志措辞 —— 🟡 判定正确，但没覆盖冷启动**
- 三次都是 `【进程已运行】收到 蓝牙 ACL_CONNECTED`，且**判定是对的** ——
  该进程自 21 点多起就没死过（这段日志里完全没有 `应用启动`）
- [ ] **`【进程被拉起】` 这个分支还没被触发过**，要等进程真被系统杀掉再上车才能验

**T6 · 回归 —— ✅**
- 三轮全部进入 FULL，会话时长 92s / 230s / 18s
- 中间的正常事件：`失去焦点（LIMITED）` 后重新 FULL、`导航数据已过期 8 秒` 降级
  （注：该日志文案与阈值在 2026-11-28 已改，现为 10 秒 + 探活，见 development.md §8.28）
- **无任何异常 / 崩溃**

**本轮耗时数据**（与前几轮一致，没有退化）

| 指标 | 第 1 轮 | 第 2 轮 | 第 3 轮 |
|---|---|---|---|
| onSdlEnabled → 服务创建 | 22ms | 17ms | 19ms |
| SdlManager 启动 → 车机回话 | 2.00s | 2.40s（重试后） | 2.06s（重试后） |
| 车机回话 → 进入 FULL | 24.1s（人工选应用） | 1.25s | 1.34s |

### 5.2 早前遗留项（有空再看）

按 14 章清单执行，重点这几条：

- [ ] 点「播放网易云」会不会跳转网易云界面
- [ ] 纯英文 / 德语歌词能否折成两行
- [ ] 不打开信息页时歌词是否自动滚动
- [ ] 计时器暂停时数值是否留在屏上（现在是两步法定格，见 5.3）
- [ ] 按 OK 键只触发一次
- [ ] 验证主进程和 Router 均被回收后的实车恢复。仅 Router 被回收的台架样本见 A2。
- [ ] **ETA 用 mm:ss 位承载后，那一格是否显示成 `16:21` 而不是别的**
- [x] ~~倒计时设 59:59，车机是否接受并正常倒数~~ → 上限已取消，改测 5.3 的小时位项
- [ ] **车机标题栏是否变成 `SyncPlay`**（appName 已改）
- [ ] 软键测试 3 → 4 → 8 → 3，检查翻页、「更多」位置及缩减后的残留。
- [ ] ~~**字符测试 16 组逐组看**~~：工具已在 `130d078` 移除；要复测需先加回 `CharProbe`。
      当时的结论已记在 `docs/development.md`
- [ ] **上车时先别开 App**，等车机显示「连接中」，再打开 App 看能否补连
- [ ] **仅歌曲模式下第 1 屏的歌词能不能一直看下去**（车机不再跳回歌名歌手）
- [ ] **通知栏文案是否跟着状态走**：`Waiting for connection (…)` → `Connecting through SDL (…)`
      → `Connected through SDL (FULL: PLY)`；格式见 `docs/通知移除与存活权衡.md` §12.3
- [ ] **断开后通知是否随服务一起消失**（官方语义：通知寿命 = 服务寿命）
- [ ] **两条通知图标是否一致**：我们那条用 `sdl_tray_icon`、无大图标；
      库那条 `SDL: 包名` 带绿色大图标（预期不一致，符合官方设计）
- ✅ **通知前后的短时稳定性**（11-22 已验）：清后台 / 不清后台各测，5 次连接全成功，
  响应时间与改动前持平；重试 3 次全部第 1 次就成功。数据见
  `docs/连接可靠性排查.md` §11。注意当晚通知已恢复，这组数据的价值在于
  「连接链路本身与通知无关」。
- [ ] **长时段稳定性**（11-22 新增，唯一剩余项）：熄火 30~60 分钟后再上车
  能否连上、手机后台放置超过 10 分钟服务是否还活着 —— 详见
  `docs/通知移除与存活权衡.md` §6.1 与 §7.4

### 5.3 2026-11-27「时钟格有小时位」改动 —— 待确认

**背景**：确认时钟格**有小时位**（`startTime.hours` 生效，能渲染 `1:23:45`），
但**上限分两层**（2026-11-30 屏幕固件分析补齐了第二层）：

| 层面 | 限制 |
|---|---|
| APIM 侧（`startTime` 参数） | `hours ∈ 0~9`，`10` 起 **ABORTED** → 起点/倒计时最大 `9:59:59` |
| 车机内部走表 | 16 位字段 `0x0000~0xFFFF`，**正计时继续涨到 `18:10:35`**（65535−100 秒） |

时钟格显示格式为 `H:MM:SS`；起点 / 倒计时上限 `9:59:59`，内部走表上限 `18:10:35`。
六条 `COUNTDOWN` 实测表与固件结论见 `docs/development.md` §8.4.1。

#### 1. 计时器 / 倒计时（小时位本身）

- [ ] 倒计时设 `1:00:00` 是否被接受、是否正常从 1 小时往下倒数
- [x] ~~倒计时设 `59:59:59` 是否被接受~~ → **实测上限 `9:59:59`**：
      `{9,59,59}` SUCCESS、`{10,5,0}` ABORTED（2026-11-27 台架）
- [ ] 界面小时滚轮已压到 0~9，确认选不到 10
- [ ] 正计时走过 `59:59` 后是否继续走到 `1:00:00`（不再停格）
- [ ] 正计时走过 `9:59:59` 后是否继续涨（固件说能到 `18:10:35`）；到顶后是停格还是回绕
- [ ] 倒计时到 `00:00` 是否**停住且不清屏**，底栏「计时」键保持高亮
- [ ] 此时点底栏「计时」键 → 是否发 `CLEAR` 并清掉（一次生效）
- [ ] 暂停中的计时器再点车机菜单「计时 → 继续」是否能接着走

#### 2. 歌曲播放时间

- [ ] 播放正计时是否带 `endTime`（歌曲总时长）
- [ ] 若被拒：日志应出现 `车机不接受 endTime（…），关闭「歌曲总时长」并重推时钟`，
      且随后自动降级、播放时间正常显示
- [ ] 播放暂停时那一格是否**定格在最后读数**（以前直接清空，与预览不一致）

#### 3. 导航 ETA

- [ ] 导航中那一格是否仍显示 `16:21`（借位策略**未改**，这条只是回归）

#### 4. 时钟串行队列

- [ ] 导航中同时操作计时器（开始 / 暂停 / 清零），定格读数是否还正确
      （以前两条两步法可能交错：`COUNTUP(ETA) → COUNTUP(timer) → PAUSE → PAUSE`）
- [ ] 日志里应能看到成对的 `开始发送时钟批次: … （2 条，严格按序）`

### 5.4 待调查：车机把 COUNTUP 表现成「倒计时」（2026-11-30 用户报告）

**现象**：连车机后自动冒出来的那块表，App 日志明确发的是**正计时**：

```
20:13:49.783  [Render] 时钟 → 正计时走表 21:13:00
20:13:49.785  → {"startTime":{"hours":9,"minutes":59,"seconds":59},"updateMode":"COUNTUP"}
20:13:51.507  ← SUCCESS
```

但用户在车机上看到的是**在递减**（count down），不是正着数。

**已知上下文**

- `9:59:59` 不是原始值：真实读数是 `21:13:00`，被 `ClockRpc.time()` 夹到了
  **参数层**上限 `MAX_TOTAL_SECONDS`（`9:59:59`），**而且夹取时没有日志**（第二个可疑点）
- **车机那侧不会回绕**（2026-11-30 固件分析）：字段是 16 位（`0xFFFF` 不溢出），
  正计时能继续涨到 `18:10:35`。所以「发 `9:59:59` → 车机往上走」本身是正常路径，
  解释不了「递减」
- 台架/历史日志里单独发 `COUNTUP` 是正常的（例：`23:04:57 正计时走表 04:08`
  → `COUNTUP {0,4,8}`，车机正常往上数）
- 该计时器来源：昨晚 23:00:49 按「计时」键开始的正计时，进程一夜未死，
  跨天存活了 21 小时 13 分（详见 §5.5）

**要查的方向**

1. 单发 `COUNTUP {9,59,59}`，盯 10 秒看读数往哪走 —— 这是最直接的判据
   （用 `AppLinkTester` / RPC Builder，排除 App 状态干扰）
2. `hours = 9`（参数天花板）+ `COUNTUP` 是否被固件当成"剩余时间"来解释
   —— 对比 `{1,0,0}`、`{0,59,59}`、`{9,0,0}`
3. `audioStreamingIndicator: PLAY` 是否参与了这个解释（试 `PAUSE`、或不传）
4. 是否与「刚连上时车机内部时钟还没初始化」有关 —— 同一条指令等连上 30 秒后再发一次
5. 若确认是「参数满格触发」，修法应是**避免发满格值**（例如正计时读数逼近
   `9:59:59` 时改发 `CLEAR` 再从 0 重起，或本地停格），而不是依赖车机行为

**顺带两条待办**

- [x] `ClockRpc.time()` 已记录超限夹取警告。
- `ClockInstruction.MAX_SECONDS` 是 `99:59:59`，比实车的 `18:10:35` 宽 ——
  建议改成 65435 与实车对齐（否则预览能显示车机永远显示不出来的值）

### 5.5 2026-11-30 计时器保鲜期（12 小时）

- **背景**：连车机时自动恢复了一块「昨晚按了一下的正计时」，读数已经 21:13:00
  （`pushClockForce()` 的「跨失焦存活」没有时效判断）
- **改法**：`StateRenderer.timerLastTouchedMs` + `TIMER_FRESH_WINDOW_MS = 12h`；
  `SyncPlayCore.pushClockForce()` 先调 `discardTimerIfStale()`，
  过期就清本地状态、不恢复（时钟格正常回落 ETA / 播放时间）
- 只作用于**恢复路径**：一块正在显示的计时器跑多久都不会被踢掉
- [ ] 上车确认：超过 12 小时没碰过的计时器，连车机时**不会**再冒出来
- [ ] 上车确认：12 小时内设的计时器，掉线重连后**仍能**恢复（不能误杀）

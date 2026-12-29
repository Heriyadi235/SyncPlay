# SyncPlay

把 Android 手机变成 **福特 SYNC 1.1 车机信息面板**的 AppLink 应用：
歌名 / 歌词 / 导航指令 / 计时器，全部推送到 4 寸非触摸屏上，开车时不用掏手机。

## SyncPlay 手机预览

| 浅色 · 天气与快捷导航 | 车机预览 · 歌词与曲目 | 深色 · 计时与音乐 |
| :---: | :---: | :---: |
| ![浅色首页，显示连接状态、天气和回家、去公司快捷键](docs/images/nxt-home.png) | ![车机与仪表，在手机上预览车机两屏歌词和曲目信息](docs/images/nxt-preview.png) | ![深色首页，横滑查看计时器和网易云音乐播放卡片](docs/images/nxt-media.png) |

在首页左右滑动切换卡片。点首页右上角的「车机与仪表」图标，即使车机还没连接，也能在手机上预览小屏排版。在预览下方点「编辑车机仪表」可[配置数字键和显示内容](docs/车机仪表.md)。中图由实机截图拼接，省略了通讯日志区。

[使用与验收](docs/SyncPlay-NXT.md) · [下载测试版](https://github.com/Heriyadi235/SyncPlay/releases)。手机应用和车机均显示为 SyncPlay，截图来自 NXT 测试阶段。

## SYNC 1.1 车机实拍

| MFD3 台架 · 高德导航 | MFD4 实车 · 音乐播放 |
| :---: | :---: |
| ![MFD3 显示剩余距离、预计到达时间和导航指令](docs/images/mfd3-bench.jpg) | ![MFD4 显示歌名、歌手和播放进度](docs/images/mfd4-car.jpg) |

## 向开发者反馈问题

停车后打开「车机与仪表 → 设置 → 通信日志与问题反馈 → 上传日志」，选择邮件应用，补充车型、问题发生时间、操作步骤和实际现象，核对收件人和附件后发送。

附件包含版本、Android API 级别、部分权限与开关、连接事件、RPC 统计和异常类型。「记录原始 RPC JSON」默认开启，邮件会附带近期车机报文，可能包含位置、媒体信息及设备标识。关闭开关后再生成邮件即可排除原始报文。开发者可通过 Gradle 属性 `syncplayFeedback` 设置收件人，未配置时由测试者填写。

## 目标环境

| 项 | 值 |
|---|---|
| 车型 | 2012 款福特福克斯（中国） |
| 车机 | SYNC 1.1，MFD4 四寸屏，`graphicSupported = false` |
| 协议 | SDL 2.1（`syncMsgVersion 2.0.0`），蓝牙 SPP 传输 |
| SDK | `sdl_android:5.8.0` + `MultiplexTransportConfig`（4.12.2 的旧实现见 `legacy/sdl4` 分支） |
| 构建 | AGP 9.5.1 / Gradle 9.6.0 / `compileSdk 37`、`minSdk 24`、**`targetSdk 35`**；Java 源/目标级别 11 |

## 支持的数据源

| 手机应用 | 车机显示 | 如何启用 |
|---|---|---|
| **高德地图** | 转向指令、路名、剩余距离和预计到达时间 | 在手机高德地图中开始导航，SyncPlay 通过 AmapLink 接收引导信息。仅选好目的地时还没有导航指令。 |
| **网易云音乐** | 歌名、歌手、播放进度和同步歌词 | 在系统设置中为正在使用的 SyncPlay 版本开启「通知使用权」，再播放歌曲。播放信息来自 Android MediaSession，歌词按曲目单独匹配。 |

高德导航和音乐可以同时使用。没有匹配到歌词时仍可显示曲目信息。其他播放器若提供兼容的媒体会话，也可能显示歌名和进度，只有网易云音乐的媒体会话会触发网易云歌词查询。

### 在手机上查看车辆数据

车机通过 AppLink 提供车辆数据。可读字段取决于车机授权、车型和车辆当前状态。缺少车辆数据权限时，音乐、导航和计时仍可使用。

| 想看什么 | 从哪里进入 |
|---|---|
| 里程、油量和四轮胎压 | 首页点「查看车辆详情」。各项分别更新，下车后可查看本车最近一次有效读数和日期。 |
| 车速、转速等实时变化 | 打开「遥测数据」卡片，点「＋」选择当前配置支持的参数。手动开启记录后可离开页面，断开连接时结束记录。 |
| 车机授予了哪些权限 | 首页右上角打开「车机与仪表 → 设置 → 车机 RPC 权限」。授权后仍需实际读取，才能确认某个字段有值。 |

如果车机没有返回车型，可在「设置 → 车型选择与车辆能力探测」手动选择。探测是可选步骤。请在通风处停稳车辆、保持发动机运转并在车机前台打开 SyncPlay，按模块测试后再决定是否应用结果。福克斯、蒙迪欧、翼虎各有候选地址，覆盖范围以实车验证为准。

## 能做什么

四种状态由「有没有导航数据」×「有没有歌曲数据」决定，两屏各两行文本 + 一行 `mediaTrack`：

| 状态 | 第 1 屏 | mediaTrack |
|---|---|---|
| A 空闲 | 问候语 / SyncPlay | 空 |
| B 仅导航 | 转向+距离 / 路名 | 剩余距离 |
| C 仅歌曲 | 歌名 / 歌手，第 2 屏两行歌词 | 歌名 |
| D 导航+歌曲 | 见下面「导航优先」开关 | 剩余距离 |

- **导航优先开关**（仅 D 混合状态）：车机底栏第 2 格「导航」键（或手机「导航模式」按钮）切换
  · **开**（默认）：第 1 屏导航、第 2 屏歌词（无歌词时显示歌名 / 歌手）
  · **关**：第 1 屏歌词（无歌词时歌名 / 歌手）、第 2 屏导航
  · 非混合状态下该格退回占位 `-`，按压不响应
- **歌词**：带时间轴自动跟随，一行 7 汉字宽，长句折两行、超屏按时长翻页
- **导航**：高德 AmapLink（AIDL + AES-GCM）取转向/路名/剩余距离/ETA。
  高德是**按需推送**（车停着不动就不发数据），所以降级判定是
  **数据停 10 秒后先探活**：高德进程没了→立即降级；进程还在→保持画面，直到停满 3 分钟才兜底降级
- **计时器**：正计时 / 倒计时（时:分:秒；**倒计时最大 `9:59:59`** —— APIM 小时位单字符；
  **正计时能一直涨到 `18:10:35`** —— 车机 16 位字段）/ 暂停 / 清零，暂停时数字定格在屏上；
  倒计时走到 `00:00` 不自动清屏，点一下车机底栏「计时」键才清
- **时钟格**：`SetMediaClockTimer` 实测**有小时位**（能显示 `1:23:45`），
  导航 ETA 仍借分秒位显示到达时刻（`16:21`）
- **交互**：3 个父菜单 + 12 个子项、15 个物理键（OK 与 PLAY_PAUSE 是同一物理键，已做别名去重）、底栏软键
- **调试**：手机端车机屏幕预览、通信日志（含原始 JSON，可复制/分享）

## 数据流

### 手机如何生成画面

`SyncPlayCore` 在主进程中维护播放、歌词、导航和计时状态。手机「车机与仪表」直接预览当前排版。车机断开时，`SdlService` 通过 `detachSender()` 摘掉发送通道，手机仍能预览和更新歌词。新连接通过 `attachSender()` 接回通道。

```mermaid
flowchart TB
    M["MediaSession · NotificationCatcher"] -->|NowPlaying| C["SyncPlayCore"]
    M -->|曲目信息| L["LyricManager"]
    L -->|同步歌词| C
    A["高德 AIDL · AmapLinkClient"] -->|Navigation| C
    T["计时器"] --> C
    C --> R["StateRenderer"]
    R --> F["ScreenFrame"]
    F --> P["手机预览"]
    F --> D["ShowBuilder · 字段差分"]
    C --> K["ClockState"]
    K --> H["ClockPlanner · 选择时钟"]
    H --> Q["ClockDispatcher · 串行发送"]
    D -->|Show| S["SdlService"]
    Q -->|SetMediaClockTimer| S
    classDef local fill:#e0f2fe,stroke:#0284c7,color:#0c4a6e
    class C,P local
```

画面和时钟独立更新。曲名滚动时，若只有 `mediaTrack` 变化，`Show` 只带这个字段。时钟按 **计时器 > 导航到达时间 > 播放时间 > 清空** 选择内容，`ClockDispatcher` 等上一条指令完成后再发下一条，保证定格读数时先起表、再暂停。

### 车机如何建立会话和加载功能

1. **注册。** `SdlService` 通过 `SdlSdk` 创建连接，默认使用 SDL 5.8 适配器。每次新连接独立维护一个 `RegistrationSession`。`SdlProfiles` 从注册响应提取车机能力（`HeadUnitProfile`），从 `OnPermissionsChange` 更新权限（`PermissionProfile`）。注册成功后仍需等到 `HMI_FULL` 才发送业务 RPC。
2. **加载。** 首次进入 FULL 时，`Initialization` 将倒计时选择集、按键订阅和菜单交给 `FeatureRegistry`。注册表检查依赖与权限。例如倒计时入口同时依赖计时菜单和选择集，选择集不可用时，其他计时命令仍可加载。已有功能在权限未知时允许尝试，明确拒绝时暂停对应资源。
3. **调度。** `RpcDispatcher` 在后台按优先级选择待发请求组，组内按顺序推进，单条初始化请求超时为 3 秒。「关于」菜单排在普通初始化任务之后。优先级不抢占在途请求。`Show`、时钟和等待用户选择的 `PerformInteraction` 各走独立路径，不占用初始化队列。
4. **恢复。** 离开 FULL 时暂停初始化。同一会话重新进入 FULL 或权限恢复时，继续发送符合条件的未发项，已确认或超时的项不重复提交。会话结束时释放初始化资源，新会话重新建立进度。

```mermaid
flowchart TB
    A["注册响应 · HeadUnitProfile"] --> R["RegistrationSession"]
    B["权限变更 · PermissionProfile"] --> R
    R -->|首次 FULL| I["Initialization"]
    I --> F["FeatureRegistry · 检查权限和依赖"]
    F --> D["RpcDispatcher · 分组调度"]
    D -->|按优先级出队| S["SdlService"]
    U["画面、时钟、语音交互"] --> S
    S -->|校验会话、FULL 和权限| T["SdlConnection · SDL 5.8"]
    T --> V["SYNC 1.1"]
    V -.->|命令与按键事件经 SDK 回传| X["SdlService → CommandRouter"]
    S -.->|请求与响应耗时| P["SessionTrace → 手机性能面板"]
    classDef dispatch fill:#dcfce7,stroke:#16a34a,color:#14532d
    class F,D dispatch
```

详细流程见[设计文档中的连接生命周期、RPC 调度和功能依赖](docs/design.md#五生命周期)，以及[时钟管理](docs/design.md#时钟管理流程)。

### 请求、回调与性能统计

车机菜单、语音命令和按键事件经 SDK 回到 `SdlService`，由 `CommandRouter` 分派到对应操作。

`SessionTrace` 记录从会话开始到注册、首次 FULL、首次 `Show` 成功响应的耗时，以及各类 RPC 的成功率和响应耗时。手机读取当前或最近一次会话的内存快照，刷新面板不会向车机发请求。首次 `Show` 确认只代表车机已成功响应，屏幕实际亮出画面的时间仍需实测。

## 构建

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat :app:assembleDebug
```

产物：`app\build\outputs\apk\debug\app-debug.apk`

## 核对安装版本

手机「设置 → 关于 SyncPlay」和车机「关于」末页显示同一份编译时间（北京时间，精确到秒）和 Git 短提交号。
标识在构建时生成，重装同一 APK 不会变化。提交号取构建时的 HEAD，不包含未提交改动；无可用 Git 信息时显示 `unknown`。
车机菜单需进入 FULL 后核对。复测时请记录这两项和 Router 预热开关状态。

## 安装（顺序不能错）

```powershell
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
$pkg = "com.xigaigai.syncglance"

& $adb install -r app\build\outputs\apk\debug\app-debug.apk
& $adb shell pm uninstall --user 900 $pkg    # ★ 必须在 install 之后：清掉「应用分身」副本
& $adb shell pm grant $pkg android.permission.BLUETOOTH_CONNECT
& $adb shell pm grant $pkg android.permission.BLUETOOTH_SCAN
& $adb shell am start -n $pkg/.activity.MainActivity
```

跳过第 2 行会出现「选择要使用的应用程序」弹窗（两个同名图标），表现得像闪退。

## 首次使用

1. 打开 App →「权限检查」授予蓝牙权限
2. 系统设置 → 通知使用权 → 打开「SyncGlance 通知读取」
3. 车机蓝牙连上 `SYNC`，App 会自动启动（也可手动开一次）
4. 在高德地图开始导航，或用网易云音乐播放歌曲。可先在「车机与仪表」核对手机预览。

## 改代码前必须知道的硬约束

| 约束 | 原因 |
|---|---|
| `targetSdk` 现在是 **35** | 4.12.2 时代只能锁 32：库内部老式两参 `registerReceiver` 会抛 `SecurityException`；sdl_android 5.7.0 修好后才允许提高（`legacy/sdl4` 分支仍是 32） |
| 手机页面需使用兼容 AppCompat 的主题 | 当前各页继承 `AppCompatActivity`。自定义主题可通过父主题继承所需属性，名称不限，见 [themes.xml](app/src/main/res/values/themes.xml) |
| 只有 `HMI_FULL` 能发 RPC | 其他等级发出去直接抛「没有有效连接」 |
| `mediaTrack` 两屏共用一个值 | SYNC 协议限制，无法分屏 |
| 一行只有 **7 个汉字 = 14 半角** | 实车照片实测（字段声明的 width=40 是假的） |
| `SetMediaClockTimer`：`PAUSE`/`RESUME`/`CLEAR` 不能带时间参数 | 带了必被拒；定格读数要两步法（`COUNTUP` → `PAUSE`），见 [AGENTS.md §6.6.1](AGENTS.md) |
| 时钟格**有**小时位，上限分两层 | **参数层**：`hours` 有效（`1:23:45`）但 `10` 起 ABORTED → 起点/倒计时最大 `9:59:59`；**运行层**：正计时可继续涨到 `18:10:35`（16 位字段）。ETA 仍借 `mm:ss` 位显示 `16:21` |
| 车机不认 ⧗ ▶ ⏸ 和箭头 | 点阵字库缺字形，会渲染成「·」；统一由 `Glyphs.ENABLED` 控制 |
| 日文转写走 kuromoji 分词 | 不是逐字加空格；规则见 [design.md §2.5.1](docs/design.md)，别自己加空格 |
| 软键靠 `Show.softButtons` | **不是** `AddCommand`；回调走 `OnButtonPress{CUSTOM_BUTTON}` |
| 车机识别只看名字含 `SYNC` | 外加 MAC 白名单兜底，避免蓝牙耳机误触发 |
| `appName` 一旦定下永不改 | 它是车机策略表的查表键 |

## 目录结构

```
app/src/main/java/com/xigaigai/syncglance/
├── SyncGlanceApp 应用入口（进程名过滤、崩溃日志兜底、启动补连接探测）
├── vehicle/    车辆数据接口、车型配置解析与按需采集调度
├── activity/   MainActivity（首页）、SettingsActivity、LogActivity、RpcPerformanceActivity
├── core/       SyncPlayCore（应用级单例：数据采集/渲染与连接层解耦）
├── service/    SdlService（会话与收发）、NotificationCatcher、CommandRouter、KeyMap
├── sdl/        RegistrationSession、HeadUnitProfile、PermissionProfile、SessionTrace
│   ├── feature/ FeatureRegistry、Initialization、菜单、按键、倒计时、语音帮助与消息
│   ├── rpc/     RpcDispatcher（异步调度、优先级、分组与超时）
│   └── sdk/     SdlSdk、SdlConnection、RpcTransport 与 SDL 5.8 适配器
├── display/    StateRenderer（四状态渲染）、SyncLifecycle、ConnectionStatus、ScreenFrame、
│               ScreenPreviewView、ClockState、ClockPlanner、ClockDispatcher、ClockRpc
├── lyric/      LyricManager（降级链 + 四级缓存）、SyncLyric（成品歌词）、Romaji（假名转写）、NeteaseLyric、TitleNorm、Lrc
├── nav/        AmapLinkClient（高德 AIDL）、LinkEnvelope（信封解密）
├── receiver/   SdlReceiver、BootReceiver、SdlRouterService（SDL 官方链路）
├── media/      NeteaseControl（系统媒体键）
├── model/      NowPlaying、Navigation
└── util/       Log2（日志中枢）、Kana（假名罗马音底层表 + 降级兜底）
```

## 文档

| 文件 | 内容 |
|---|---|
| [docs/design.md](docs/design.md) | **设计规格**：屏幕布局、四状态、歌词规则、数据来源、生命周期决策 |
| [docs/development.md](docs/development.md) | **实现与踩坑**：连接坑、按键去重、ETA 时刻、缓存策略、20+ 条实测教训 |
| [车辆数据需求](docs/车辆数据接口需求报告.md) | 功能范围、验收场景与后续计划 |
| [车辆数据接口](docs/车辆数据接口.md) | 车型配置、能力探测与实车验证 |
| [调度器接入指南](docs/车辆数据调度器.md) | 单次读取、连续采样和记录示例 |
| [待办清单](docs/todo.md) | 后续改进计划 |
| [docs/语音交互设计.md](docs/语音交互设计.md) | **语音**：官方依据、`vrSynonyms`、命令表与说法、倒计时 ChoiceSet、反馈开关 |
| [docs/device-connection.md](docs/device-connection.md) | 设备型号、adb 路径、安装/调试命令、启动失败对照表 |
| [docs/连接可靠性排查.md](docs/连接可靠性排查.md) | **连接问题必读**：秒退根因、受控重试、唤醒链路卡口、复测数据 |
| [docs/连接恢复问题分析.md](docs/连接恢复问题分析.md) | **「上车要手动点查找应用」的根因分析**：SDP 查询窗口 vs Router 进程冷启动的 0.1~0.4 秒差距、7 轮对照实测 |
| [docs/通知移除与存活权衡.md](docs/通知移除与存活权衡.md) | 通知「移除→恢复」全过程：两条通知的 SDL 固有设计依据、**文案状态矩阵**、图标规格、可回退步骤 |
| [docs/两分支维护.md](docs/两分支维护.md) | `main`（SDL 5.8）与 `legacy/sdl4`（4.12.2）的同步规则与有意差异 |
| [docs/sdl5-机制与生命周期.md](docs/sdl5-机制与生命周期.md) | 5.x 与 4.x 的 API 对照、按 FunctionID 注册回调等机制差异 |
| [docs/sdl生命周期-场景对照.md](docs/sdl生命周期-场景对照.md) | 官方要求逐条对照 + 实车场景时间线 |

> 外部资料（Ford 官方 1.6 文档、车机权限矩阵、固件逆向结论）不在本仓库内。
> 注意它们在个别结论上已过时：例如旧资料说车机语言是 `EN-GB`、软键必须用
> `AddCommand`、`customButtonID` 不支持 —— 实车日志已推翻，以 `docs/development.md` 为准。

## 当前状态

核心功能（R1–R17）均已实车验证可用。已知未完成项见 [docs/todo.md](docs/todo.md)，
其中 **锁屏界面**是福特官方验证项的强制要求，目前缺失会导致 4 条用例失败。

## 许可

本项目采用 **GNU General Public License v3.0**（GPL-3.0）发布，
完整条款见 [LICENSE](LICENSE)，版权与免责声明见 [NOTICE](NOTICE)。

- 允许：使用、修改、再分发，**包括商业性使用**
- 要求：分发（不管是修改版还是原版）必须**同样以 GPL-3.0 开放源代码**，
  并保留版权声明；不提供任何担保

第三方依赖的许可：

| 依赖 | 许可 |
|---|---|
| [smartdevicelink/sdl_java_suite](https://github.com/smartdevicelink/sdl_java_suite)（`sdl_android:5.8.0`） | BSD-3-Clause |
| [atilika/kuromoji](https://github.com/atilika/kuromoji)（日文分词，间接依赖） | Apache-2.0 |

GPL-3.0 与上述两个许可兼容（两者都是 GPL 兼容的宽松许可）。

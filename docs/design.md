# SyncPlay —— 设计文档

> SYNC 1.1 / AppLink 车载信息面板
> 歌曲 · 歌词 · 导航 · 计时器 · 车辆详情 · 驾驶遥测
> 本文说明 SyncPlay 的显示规则、会话管理与请求调度。构建与排查见[开发文档](development.md)。
>
> 架构图索引：[连接生命周期](#连接生命周期) · [初始化请求调度](#初始化请求调度) · [功能依赖](#功能依赖) · [时钟管理流程](#时钟管理流程)
> 车辆功能见[车辆数据流](#车辆数据流)和[需求与验收](车辆数据接口需求报告.md)。

---

## 一、项目定位

在 2012 款福特福克斯（中国）的 SYNC 1.1 车机（MFD4 四寸屏）上，
把手机变成一块**车载信息面板**：

1. **歌曲信息** —— 歌名、歌手、播放状态
2. **歌词** —— 带时间轴自动跟随，长句自动翻页
3. **导航信息** —— 转向指令、路名、剩余距离、预计到达时刻
4. **计时器** —— 正计时 / 倒计时，常驻第 3 行右侧

### 1.1 应用身份

本分支手机名称、车机注册名和短名均为 **SyncPlay**，语音名称为 **sync play**。包名为 `com.xigaigai.syncglance`，SDL ID 为 `1397139053`。

### 1.2 技术底座

- Android `targetSdk = 35`，`sdl_android 5.8.0`。业务层通过 `SdlSdk` 创建 `SdlConnection`，SDK 版本相关的管理器配置、事件监听与传输实现在 `sdl/sdk/`。
- `MultiplexTransportConfig` 使用蓝牙 SPP。保留 `MEDIA` 身份，设置 `setRequiresAudioSupport(false)`，允许音频输出尚未就绪时启动连接。

---

## 二、屏幕布局

### 2.1 硬件约束（实车实测）

- 车机是 **MFD4**，`graphicSupported = false`（不能用图片）
- 文本字段 16 个，`width = 40`，但**实际可见宽度只有 7 个汉字**
  （`scrollableMessageBody` 例外，宽度 200）
- **底栏 4 格**：前 3 格归我们（`Show.softButtons`），
  第 4 格固定是车机自带的「更多…」，点进去是 `AddCommand` / `AddSubMenu` 建的菜单页
- 两屏由**右侧滚动条上下翻页**切换，app 无法控制

### 2.2 两屏三行

```
第 1 屏                          第 2 屏
┌──────────────────┐            ┌──────────────────┐
│ SyncPlay   20:18 │            │ SyncPlay   20:18 │
├──────────────────┤            ├──────────────────┤
│ mainField1       │            │ mainField3       │
│ mainField2       │  ←翻页→    │ mainField4       │
│ mediaTrack  clock│            │ mediaTrack  clock│
├──────────────────┤            ├──────────────────┤
│ 软键1 导航/— 计时 更多…│        │ 软键1 导航/— 计时 更多…│
└──────────────────┘            └──────────────────┘
```

**关键约束**：`mediaTrack` 是**全局唯一字段，两屏共用同一个值**，
无法给两屏设不同内容。第 3 行右侧的时钟由 `Show.mediaClock`（文本，`CLOCKTEXT4`）或
`SetMediaClockTimer`（数值走时，`CLOCK3`）驱动；项目当前使用后者。

### 2.3 四种状态

状态由「有没有导航数据」×「有没有歌曲数据」决定：

| 状态 | 导航 | 歌曲 | 第 1 屏 | 第 2 屏 | mediaTrack |
|---|---|---|---|---|---|
| **A** 空闲 | ✗ | ✗ | 问候语 / 西改改 | （空） | （空） |
| **B** 仅导航 | ✓ | ✗ | 转向+距离 / 路名 | ETA 文字 / 剩余距离 | 剩余距离 |
| **C** 仅歌曲 | ✗ | ✓ | 歌词两行<br>（无歌词时：歌名 / 歌手） | 歌名 / 歌手<br>（无歌词时：「无歌词信息」） | 歌名 |
| **D** 导航+歌曲（导航优先**开**，默认） | ✓ | ✓ | 转向+距离 / 路名 | 歌词两行<br>（无歌词时：歌名 / 歌手） | 剩余距离 |
| **D** 导航+歌曲（导航优先**关**） | ✓ | ✓ | 歌词两行<br>（无歌词时：歌名 / 歌手） | 转向+距离 / 路名 | 剩余距离 |

**D 状态的设计取舍**：默认导航优先 —— 第 1 屏给导航（开车时最重要），第 2 屏给歌词，
`mediaTrack` 给剩余距离（导航信息比歌名更需要余光可见）。

**导航优先开关（2026-11-28 新增）**：D 状态下由用户决定谁占第 1 屏。

| 入口 | 说明 |
|---|---|
| 车机底栏**第 2 格软键**（ID `9002`） | 只在 D 状态下显示为「导航」；其他状态退回占位 `-`，按压不响应 |
| 手机主界面「导航模式」按钮 | 同一个开关 |

- **开（默认）**：导航占第 1 屏，歌词/歌名歌手占第 2 屏
- **关**：歌词/歌名歌手占第 1 屏，导航退到第 2 屏
  —— ⚠️ 此时导航会被车机跳回第 1 屏的行为"吃掉"，转向提示看不见（见 §2.5）。
  **这是用户明确接受的行为，不是 bug。**
- 软键第 2 格在「开」时高亮；与计时键可以**同时高亮**（`isHighlighted` 是每个
  `SoftButton` 各自的布尔字段，规格上不互斥；本车机是否同时渲染待实车确认）
- 混合模式下**无歌词**时，歌曲那两行显示 **歌名 / 歌手**（不再显示「无歌词信息」）
- 两种模式下 `mediaTrack` 都保持剩余距离；ETA 始终走时钟格，不占主文本行

**C 状态为什么把歌词放第 1 屏**：车机会自己跳回第 1 屏，详见 §2.5。

**距离的显示精度（2026-11-26 起分档）**：高德每秒推一次剩余距离，如果显示到米，
`Show` 的 payload 每秒都变 → 每秒一条 Show RPC（长途实测 20 秒 18 条）。
所以给人看的距离字符串按量级取整：

| 剩余距离 | 精度 | 例子 |
|---|---|---|
| < 50 m | 1 m | `左转 38 m` |
| 50 ~ 999 m | 50 m | `左转 350 m` |
| ≥ 1000 m | 0.1 km | `左转 2.1 km` |

取整后 `Show` 频率降到原来的 1/3 ~ 1/6，4 寸屏上也可读性更好。
注意 **`Navigation.remainDistanceMeters` 仍存原始米数**，ETA 等计算不受影响。

**C 状态为什么把歌词放第 1 屏**：车机会自己跳回第 1 屏，详见 §2.5。

### 2.4 文字宽度口径

统一用**半角单位**：

- 汉字 / 假名 / 全角标点 = 2
- ASCII 字母数字 = 1
- **一行容量 = 14 半角**（= 7 个汉字 = 14 个英文字母）

这个口径同时用于：歌词分行、歌词翻页切段、预览截断。

> 早期实现按「汉字个数」算，导致纯英文/德文歌词被误判成放不下、
> 且永远折不了行。改用半角单位后中英日文都正确。

### 2.5 车机会自己跳回第 1 屏（★ 决定布局的铁律）

**实车观察：停在第 2 屏一段时间后，车机会自动跳回第 1 屏。**

不是我们发的 `Show`（`Show` 是覆盖式写入，不会自己翻页），是车机自己的行为。

后果：

| 屏 | 可见性 |
|---|---|
| 第 1 屏（`mainField1/2`） | **稳定可见** |
| 第 2 屏（`mainField3/4`） | 看一会儿就没了 |

所以 **「需要持续看」的内容必须放第 1 屏**。据此调整过两处：

- **仅歌曲（C 状态）**：有歌词时第 1 屏给歌词两行、第 2 屏给歌名/歌手。
  （早先是反过来，结果歌词刚显示就被跳走，屏幕上只剩歌名歌手）
- **没歌词时**：第 1 屏仍给歌名/歌手（没有"要一直看"的东西，不必让位），
  第 3 行给一句「无歌词信息」。
- **导航+歌曲（D 状态）**：默认导航指令在第 1 屏、歌词在第 2 屏 ——
  开车时导航比歌词更不能丢。用户把「导航优先」关掉后反过来
  （歌词第 1 屏、导航第 2 屏），此时导航会被跳走，**这是用户接受的取舍**。


### 2.6 歌词显示规则

| 情况 | 显示 |
|---|---|
| 一句 ≤ 一行（14 半角） | 第 1 行显示，**第 2 行留空** |
| 一句 ≤ 一屏（28 半角） | 折成两行，**优先从空格处断开** |
| 一句 > 一屏 | 按时间轴切成多段轮流显示（翻页） |
| 无歌词（**C 仅歌曲**） | 第 2 屏第 1 行显示「无歌词信息」 |
| 无歌词（**D 混合**） | 歌曲那两行显示 **歌名 / 歌手**（不占屏提示，把位置让给有用信息） |

**翻页算法**：

```
段数 = ceil(总宽度 / 28)
每段时长 = 本句总时长 × (该段宽度 / 本句总宽度)   ← 按字数比例，不是平均分
当前段   = 按各段起始时间查表
```

一句 35 宽、给了 8 秒，两段宽度 27 : 7，就是 6.3 秒 + 1.7 秒。

> **为什么按比例**：宽的一段唱得内容多，理应停久一点；平均分会让只剩两三个字
> 的最后一段也占掉同样长的时间。代价是极窄的一段可能不足 1 秒，而车机最快
> 1 秒才刷一次 —— 已知取舍，段数本身不会因此变化。

**折行的空格策略**（一屏内两行，2026-11 收紧）：

| 顺序 | 策略 |
|---|---|
| ① | **对半，但只在空格处断**（中点附近 3 字符内找空格） |
| ② | ① 找不到空格（中点落在长单词里）→ 尽量填满第一行，仍只在空格处断 |
| ③ | 整屏一个空格都没有（纯中文 / 一个超长单词）→ 按宽度硬切 |

之前 ① 是「±3 内找不到空格就硬切」，于是 `NO KONPYUUTAA NO` 会被折成
`NO KONPY` + `UUTAA NO`（词中被切断）。现在②会兜住这种情况。

**时间轴提前 0.5 秒**：车机屏幕最快 1 秒刷一次，算歌词时拿到的是「此刻」位置，
等 `Show` 送到车机再画出来已经过去几百毫秒。提前量让新句在它该唱之前就送到。

#### 2.5.1 假名 → 罗马音（词级，平文式）

车机没有日文字库，假名必须转写。**不是逐字加空格**（旧实现 `ki mi ga i re ba`
太长、且一行放不下），而是**按词切分**：

| 原文 | 输出 | 体现的规则 |
|---|---|---|
| `私 は 学生 です` | `私 wa 学生 desu` | 助词读 `wa`；词与词之间一个空格 |
| `新しい` | `新shii` | 送假名紧跟汉字，不空格 |
| `きみがいれば` | `kimi ga ireba` | 接续助词「ば」粘前词 |
| `カラオケ` | `KARAOKE` | 片假名词段 → 大写 |

**规则（项目内规范）**：

| 编号 | 规则 |
|---|---|
| R1 | 汉字 / ASCII / 数字 / 标点原样保留，不转写 |
| R2 | 平假名 → 小写；片假名 → 大写（按**词段**整体判定，不逐字符） |
| R3 | 助词按平文式读音：は→`wa`、へ→`e`、を→`o`（仅词性判定为助词时） |
| R4 | 长音 `ー` 重复前一元音（ラーメン→`raamen`）；**不用 macron**（车机字库只认 ASCII） |
| R5 | 促音 `っ`：双写，且 `sh→ssh`、`ch→tch`、`ts→tts`（こっち→`kotchi`） |
| R6 | 拨音 `ん` 后接元音 / y 时写 `n'`（しんよう→`shin'you`） |
| R7 | 词间 1 个空格；送假名与前面汉字之间**不**空格 |
| R8 | 接续助词（ば・て・ても・ながら・から（因为）…）粘在前一个词尾，不空格 |
| R9 | 原文空格视为词边界并保留（输出统一压缩成单空格） |

**规范依据**：拼写采用**平文式罗马字（Hepburn）**，它是目前最通用的方案，
日本护照也用它；R3 是平文式明文规定的助词读法。「平假名小写 / 片假名大写」
**没有官方标准**，是本项目自定义的显示约定（目的是一眼区分外来语），
写在这里作为唯一口径；代价是懂日文的人会觉得和标准写法不一致。

**实现**：`lyric/Romaji.java`

- 词边界用 kuromoji（IPADIC 词典）切，词性由分词器给出，不靠猜
- 依赖 `com.atilika.kuromoji:kuromoji-ipadic:0.9.0`（Apache-2.0），
  词典在 jar 内（**12.7 MiB**），从 classpath 资源加载，无需运行时下载
- 首次初始化 1~2 秒、内存峰值较高，所以**惰性**初始化；失败（老设备 OOM /
  资源缺失）自动降级到 `Kana.romajiLegacy`（旧的逐字空格），显示链路不中断
- 中文 / 英文 / 德语等**不含假名**的文本原样返回，不会被分词加空格

### 2.7 track 状态指示符

`mediaTrack` 最前面固定**一个**字符，**跟随该行内容类型**（不跟状态编号走）：

| 该行内容 | 指示符 | 说明 |
|---|---|---|
| 空 | 无 | 欢迎页不该出现孤立符号 |
| 歌曲信息 | `▶` 播放 / `⏸` 暂停 | |
| 导航信息 | 八方向箭头 | 见下表 |
| 计时器激活（含暂停） | `⧗` 沙漏 | 覆盖以上全部 |

动画方向箭头（用转向指令文本近似，高德不给方位角）：

| 指令 | 符号 |
|---|---|
| 掉头 / 后方 | `↓` |
| 左 / 左前 / 左后 | `←` / `↖` / `↙` |
| 右 / 右前 / 右后 | `→` / `↗` / `↘` |
| 直行 / 兜底 | `↑` |

**设计原则**：判定依据是「这一行当前装的是什么」，而不是「现在是 ABCD 哪个状态」。
以后加新布局，只要在填 track 时标明内容类型，指示符自动就对。

### 2.8 时钟格：显示什么（优先级矩阵）

位置：第 3 行右侧，由 `Show.mediaClock`（文本）或 `SetMediaClockTimer`（数值走时）渲染；
项目当前使用 `SetMediaClockTimer`。

**优先级（唯一口径）**：

| 顺序 | 显示内容 | 判据 | 指令 |
|---|---|---|---|
| 1 | 用户计时器 · 走表 | `timerActive && timerRunning` | `COUNTUP` / `COUNTDOWN`（起始 = **当前读数**） |
| 2 | 用户计时器 · 暂停定格 | `timerActive && !timerRunning` | 两步法定格 |
| 3 | 导航 ETA | 有导航数据 | 两步法借 `mm:ss` 位定格 |
| 4 | 歌曲播放时间 | 有歌且在播 | `COUNTUP(startTime=播放位置, endTime=歌曲总长)` |
| 5 | 歌曲暂停定格 | 有歌且暂停 | 两步法定格 |
| 6 | 清空 | 都没有 | `CLEAR` |

三条容易搞错的地方：

- **「计时器在运行」= 用户没有清零**，暂停中同样占屏。否则导航一开始，暂停的读数
  就被 ETA 抢走（2026-11-22 实车 bug：「导航覆盖计时器 + 再点消失」）。
- **跨失焦重投用「当前读数」而不是「起始值」**：车机那边的表已经丢了，
  用读数重投才能接上；用起始值会让读数慢一截。
- **重投倒计时必须发 `COUNTDOWN`**：以前一律发 `COUNTUP`，重投后倒计时会变成正计时。

**车机能力边界**：车机只在本 App 处于 `HMI_FULL` 时认这块表，一掉出 FULL 就会丢弃。
所以上面这张表只在「**本 App 激活期间**」成立 —— 不存在「切到收音机页面还显示计时器」
这种事（SYNC 1.1 做不到）。

### 2.8.1 小时位：两个上限（2026-11-27 台架 + 11-30 固件分析）

**上限分两层，别混：**

| 层面 | 限制 |
|---|---|
| **APIM 侧（发给车机的 `startTime`）** | 小时位单字符 `hours ∈ 0~9`，`10` 起 **ABORTED** → **起点 / 倒计时时长最大 `9:59:59`** |
| **车机内部走表** | 16 位字段 `0x0000~0xFFFF`，**正计时过了 `9:59:59` 继续往上涨**，显示到 **`18:10:35`**（65535 − 100 = 65435 秒） |

一句话：**「能设的」最大 `9:59:59`，「能显示的」最大 `18:10:35`。**（固件细节见
`docs/development.md` §8.4.1）

- 计时器不再受 `59:59` 限制，正计时超过 1 小时显示 `1:00:00`，可以一路显示到 `18:10:35`
- **参数上限实测**：`{9,59,59}` SUCCESS、`{10,5,0}` **ABORTED**（参数被拒，不是显示截断）
- 倒计时 UI 给「时 / 分 / 秒」三个滚轮：**小时 0~9**、分/秒 0~59，时长最大 `9:59:59`
- 代码约束：`ClockRpc.HOURS_MAX = 9`，`time()` 把**总秒数**夹到 35999
  （只夹小时会让 `10:00:00` 变成 `9:00:00`，分钟被吃掉）
- ⚠ **回投限制**：跨 FULL 重投一个读数 > `9:59:59` 的正计时，只能发 `9:59:59`，
  车机上会看到读数"倒退"再继续涨。APIM 层硬限制，绕不过去
- **ETA 保持不变**：仍然借 `mm:ss` 位显示到达时刻（`StartTime(0, hh, mm)` → `16:21`）

两种语义共用同一格，靠**有没有小时段**区分，预览器也照这个规则画：

| 内容 | 显示 |
|---|---|
| 计时器 / 播放时间（< 1 小时） | `mm:ss` |
| 计时器 / 播放时间（≥ 1 小时） | `h:mm:ss` |
| 导航 ETA | `hh:mm`（h=0，天然落在 `mm:ss` 那一支） |

### 2.8.2 倒计时到期不自动清除（2026-11-27 决定）

倒计时走到 `00:00` 之后：

- 时钟格**保留 `00:00`**，不清屏、不回落 ETA / 播放时间
- 底栏「计时」键**保持高亮**
- 用户清零后释放时钟格，按优先级显示 ETA、播放时间或清空。

`ClockState.takeExpiry()` 标记到期事件，`SyncPlayCore` 处理提醒。到期提醒与释放时钟格是两个独立动作。

### 2.8.3 「定格一个读数」必须两步（实车语义）

2026-11-21 用 RPC Builder 在车上验证，2026-11-27 补测（详见 `AGENTS.md` §6.6.1）：

| 指令 | `startTime` / `endTime` 是否生效 |
|---|---|
| `COUNTUP` / `COUNTDOWN` | ✅ 生效，从给定时间起表 |
| `PAUSE` / `RESUME` | ❌ **被忽略**；**带了参数会被拒** |
| `CLEAR` | ❌ 不接受时间参数 |
| `PAUSE`，当前无 timer | ❌ 返回 `REJECTED` |
| `PAUSE`，当前已是暂停态 | ❌ 返回 `IGNORE` |

所以「把那一格定在某个读数」必须：

```
① COUNTUP(startTime=目标值)     起一块表
② PAUSE                         停住它（不带任何时间参数）
```

两条**必须严格按序**，且不能被别的时钟指令插队 —— 所以所有时钟指令都走
`display/ClockDispatcher`（单 in-flight 队列）。并发发出去的话 `PAUSE` 可能先到，
就会停错表或者被拒。

> 历史教训：以前用的是 `updatePauseWithNewStartTime(定格读数)` 单条 PAUSE，
> 车机压根不看那个时间参数 —— 所以"暂停定格"其实一直是坏的，
> 表现就是那一格空着或者保持旧值。

### 2.8.4 实现结构（代码在哪）

| 文件 | 职责 |
|---|---|
| `display/ClockRpc` | `SetMediaClockTimer` 的**唯一**构造入口；守着「PAUSE/RESUME/CLEAR 不带时间」和「定格必须两步法」 |
| `display/ClockPlanner` | 纯逻辑决策：状态快照 → 指令序列 + 预览指令 + 指纹；优先级只在这里判 |
| `display/ClockDispatcher` | 所有时钟指令的**唯一**发送队列：单 in-flight、严格按序、新批次覆盖排队中的旧批次、1.5s 超时兜底 |
| `display/ClockInstruction` | 预览用的「指令」，预览器拿它自己走表（与 App 刷新频率解耦） |
| `display/ClockState` | 保存计时器、导航和播放状态，生成带时间基准的快照 |
| `display/StateRenderer` | 通过 `clockPlan()` 调用规划器，供手机预览与车机发送共用 |
| `core/SyncPlayCore` | 管理本地计时、到期提醒和每次 FULL 的时钟发送通道 |

#### 时钟管理流程

```mermaid
flowchart TD
    A["ClockState 快照"] --> T{"计时器未清零？"}
    T -->|是| R{"正在计时？"}
    R -->|是| RUN["正计时 COUNTUP 或倒计时 COUNTDOWN"]
    R -->|否| HOLD["定格读数"]
    T -->|否| E{"有可解析的 ETA？"}
    E -->|是| ETA["小时和分钟映射到分秒位"] --> HOLD
    E -->|否| M{"有歌曲？"}
    M -->|否| EMPTY["CLEAR"]
    M -->|是| P{"正在播放？"}
    P -->|是| SONG["COUNTUP 从播放位置起表"]
    P -->|否| HOLD
    HOLD --> PAIR["COUNTUP 后接 PAUSE"]
    PAIR --> PLAN["ClockPlanner.Plan"]
    RUN --> PLAN
    SONG --> PLAN
    EMPTY --> PLAN
    PLAN --> UI["手机预览 · ClockInstruction"]
    PLAN -->|FULL| SEND["ClockDispatcher 去重并按序发送"]
    classDef chosen fill:#dcfce7,stroke:#16a34a,color:#14532d
    class PLAN chosen
```

`ClockDispatcher` 用计划指纹过滤重复提交。它让当前批次走完，只保留一个可覆盖的待发批次。每条指令收到回调或等待 1.5 秒超时后推进，超时不能证明车机执行成功。

```mermaid
sequenceDiagram
    participant C as SyncPlayCore
    participant D as ClockDispatcher
    participant H as 车机
    C->>D: 提交定格批次 A
    D->>H: COUNTUP 指定读数
    C->>D: 待发计划 B
    C->>D: 新计划 C 覆盖 B
    H-->>D: COUNTUP 响应
    D->>H: PAUSE 不带时间
    H-->>D: PAUSE 响应
    D->>H: 开始执行 C
```

### 2.9 导航 ETA 显示

**直接显示「几点到达」的固定时刻，不是倒计时。**

高德数据包里本来就带 ETA 时刻，没必要换算成「还剩多少」再倒计时。

**借 mm:ss 位显示到达时刻**：把 `hh:mm` 拆成 `minutes=hh, seconds=mm`，
车机渲染成 `16:21`：

```java
// 两步法（见 §2.8.3）：
//   ① COUNTUP(StartTime(0, hh, mm))  → 车机起表
//   ② PAUSE                          → 停住
// ⚠ 单步 PAUSE + startTime 无效，车机会 REJECTED
SetMediaClockTimer[] pair = ClockRpc.freezeLiteral(hh, mm);
```

> ✅ 已实测：两步法下那一格显示的就是 `16:21`（2026-11-22 之后的上线版本）。
> 早期文档担心的「会不会显示成 `00:16`」没有发生。

**更新规则**：到达时刻变了才重发。高德的 ETA 按分钟算，同一分钟内反复推送
都是同一个值，所以不需要额外门槛。

**触发时机**：导航数据每次推送都要检查一次 ETA。只在换歌时检查的话，
一路导航下来到达时刻会永远停在第一次推送的那个值。

> ⚠️ ETA 必须**直接读 `nav.etaClockNow()`**，不要读 `buildFrame()` 算好的
> `navClockText` —— `setNavigation()` 里是先改数据、再同步推时钟，
> 那时帧还没重算，会拿到上一帧的 ETA（首次导航时甚至是 null，白等一秒）。

### 2.10 时钟格参数约束速查

见 `AGENTS.md` §6.6.1（权威表）。要点：

- 时间参数只给 `COUNTUP` / `COUNTDOWN`
- `PAUSE` / `RESUME` / `CLEAR` 一律不带参数（带 = 被拒）
- 定格读数 = 两步法，且走 `ClockDispatcher`
- 分 / 秒 ≤ 59；`hours` 有效但只有 **0~9**（单字符位）→ 参数/起点最大 `9:59:59`
- 但**车机自己的表能走到 `18:10:35`**（16 位字段），正计时不受 `9:59:59` 约束


---

## 三、数据来源

### 3.1 歌曲信息

**网易云音乐**等播放器通过 Android 媒体会话提供歌曲信息。`NotificationCatcher` 获得通知使用权后，优先通过 `MediaSessionManager.getActiveSessions()` 选择活跃的 `MediaController`，监听元数据和播放状态。通知携带的 `EXTRA_MEDIA_SESSION` 可作为备用入口。歌词由 `LyricManager` 单独匹配。

```java
String title  = m.getString(MediaMetadata.METADATA_KEY_TITLE);
String artist = m.getString(MediaMetadata.METADATA_KEY_ARTIST);
long   durMs  = m.getLong(MediaMetadata.METADATA_KEY_DURATION);
PlaybackState ps = c.getPlaybackState();   // 播放状态 + 位置
```

**只需一个权限**：通知使用权（用户在系统设置里手动开）。
不需要签名级的 `MEDIA_CONTENT_CONTROL`。

**播放位置怎么拿**：通知只在内容变化时才推，播放中的位置不会每秒主动送达。
所以 `StateRenderer` 内部有个 **900ms 心跳**，定期 `pollNowPlaying()` 拉最新位置。
用「最后更新时间 + 流逝时间」推算比直接读 `getPosition()` 准。

### 3.2 歌词

查词前，`MediaSource` 根据当前 `MediaController.getPackageName()` 选择来源。会话排序沿用同一份播放器名单。

| 会话来源 | 查词路径 |
|---|---|
| 网易云音乐（`com.netease.cloudmusic`） | 网易云直查或搜索，未命中再查 LRCLIB |
| QQ 音乐、酷狗、Spotify、YouTube Music | 仅查 LRCLIB |
| Bilibili 等其他应用、来源未知 | 清空歌词，跳过歌词缓存和所有查词请求，保留媒体信息 |

同名同歌手切换播放器也会重新判断来源。自动加载和手动重查共用入口。切换时递增请求序号，旧请求的回调不能更新当前歌词。来源按应用包名判断，音乐应用内的播客等内容也按该应用处理。

**网易云音乐接口**（实测无需登录、无需签名，带 `Referer` 即可）

```
① 搜索定位 songId
GET https://music.163.com/api/search/get/web?s=完整歌名&type=1&limit=8
② 拉歌词
GET https://music.163.com/api/song/lyric?id=xxx&lv=1&kv=1&tv=-1
```

返回的 `lrc.lyric` 是标准 `[mm:ss.xxx]` 格式，可直接解析。

**备源：lrclib.net**（免费、无 key，`duration` 必须匹配 ±2 秒）

**降级链**：

```
① 内存缓存
② 成品缓存（.sync.lrc：转写 + 折行 + 翻页都已做完，显示时零算力）
②' 原始磁盘缓存（.lrc，key = 来源包名 + 原始完整歌名 + 歌手的 MD5）
②.5 负缓存（.none 文件，6 小时过期）—— 跳过网络
③-A 仅网易云会话：MEDIA_ID 直取（优先）→ 搜歌 → 硬门槛筛候选 → 拉 lrc
③-B lrclib 三级：原名精确 → 剥括号精确 → /api/search 模糊
④ 显示「无歌词信息」
```

**手动重查**：信息页有「清空歌词缓存」按钮，删掉 `.lrc` / `.sync.lrc` / `.none`
三类缓存并重查当前这首（歌词匹配错了、或负缓存把有歌词的歌锁死时用）。


#### 3.2.1 缓存 key 用原始完整歌名

**不做任何剥括号。** 因为剥了会让不同版本撞在一起：

| 标题 A | 标题 B | 剥括号后 | 后果 |
|---|---|---|---|
| `夕阳之歌` | `夕阳之歌 (Live)` | 都是 `夕阳之歌` | Live 歌词被缓存成录音室版 |

时长**不**参与 key —— 很多播放器不给 `DURATION`（值为 0），
一旦参与就会让同名不同版本全部撞在一起。

#### 3.2.2 括号内容分两类（只影响「怎么查」）

查询时（`TitleNorm.queryTitle()`）按内容分类处理，不参与缓存身份判定：

**A 类 — 可以剥**（歌词相同）

- 译名：`君は薔薇より美しい (你比玫瑰更美丽)` → `君は薔薇より美しい`
- 出处：`梦缘 (梅艳芳"夢伴"原曲)` → `梦缘`
- 母带：`Bohemian Rhapsody (Remastered 2011)` → `Bohemian Rhapsody`

**B 类 — 必须保留**（歌词不同，剥了就查错歌）

`Live` / `现场` / `演唱会` / `Unplugged` / `Remix` / `混音` / `伴奏` /
`Instrumental` / `纯音乐` / `Karaoke` / `翻唱` / `Cover` / `片段` / `Acoustic` / `Demo`

判据一句话：**括号内容是否描述了「这首录音和原版有什么不同」**。
是 → 保留；只是译名/出处/注释 → 剥。

#### 3.2.3 网易云搜索用完整歌名

搜索时**不剥括号**。括号里往往正是区分度最高的信息（译名/出处/版本），
剥掉会搜到同名不同曲（实测：唐朝乐队《天堂》剥完搜到了另一个歌手的《天堂》）。

#### 3.2.4 MEDIA_ID 直取（首选路径）

网易云播放时，媒体会话的 `METADATA_KEY_MEDIA_ID` **就是网易云的 song id**
（实测 `276235` → `/api/song/detail?ids=[276235]` 返回的正是当前这首）。

所以第一步先拿它反查曲目信息，与通知里的歌名/歌手/时长校验通过后直接取歌词 ——
**100% 命中，绕开整个"搜索 + 猜"环节**。

校验不过就退回搜索：别的播放器 mediaId 含义各异（专辑内序号、数据库主键……），
撞号会查到毫不相干的歌。校验条件：标题档位 ≥ 主标题相同、时长差 ≤ 5 秒、
歌手不是完全不认识。

#### 3.2.5 候选筛选用「档位 + 硬门槛」，不是加权总分

打分制被一个真实 case 推翻过：放《艳舞台+烈焰红唇(Live)》（311 秒串烧），
网易云搜不到这首，返回的候选里只有 227 秒的录音室版《烈焰红唇》。
旧打分给它 `标题包含 +40 / 歌手一致 +60 / 时长差 84 秒 −40 = 60 分`，
**只要 > 0 就采纳** → 整首歌显示另一首曲子的词。

现在的规则：

| 门槛 | 规则 |
|---|---|
| 串烧必须整串覆盖 | 查询侧是 `A+B` 多段式时，候选必须覆盖**所有段**，只覆盖一段 = 另一首曲目，**直接淘汰** |
| 时长硬门槛 | 标题只是"包含"关系且时长差 > 60 秒 → 淘汰（另一首录音） |
| 歌手硬门槛 | 标题对上了但歌手完全是别人 → 淘汰（整串完全相同的情况放宽） |
| 排序 | 标题档位 > 歌手档位 > 时长差（没有加权总分，不通过就淘汰） |

段与段的比对会**忽略所有括号内容**（`TitleNorm.stripBrackets()` 是故意保留
`Live` 的，用它会让「烈焰红唇(Live)」和「烈焰红唇」算成两段）。


候选打分维度：

| 条件 | 分值 |
|---|---|
| 整串完全一致 | +140 |
| 剥括号后主标题一致 | +100 |
| 标题互相包含 | +40 |
| 完全不沾边 | −60 |
| 歌手完全一致 | +60 |
| 歌手完全不沾边 | −50 |
| 时长差 ≤2 秒 | +50 |
| 时长差 >30 秒 | −40 |

时长是排除 Live / 翻唱最有效的一招。

#### 3.2.4 成品歌词缓存（车机专用 LRC）

**为什么要有**：假名转罗马音要分词（首次 1~2 秒），长句还要折行/翻页。
每帧算一遍纯属浪费，而**同一首歌永远不需要算第二次**。
所以把「转写 + 折行 + 翻页」一次性做完存成新文件，显示时只按时间取屏。

| 项 | 内容 |
|---|---|
| 文件 | `<cacheDir>/lyrics/<md5>.v2-14x2.sync.lrc` |
| 首行 | `#syncglance sync-lyric v2; units=14; pages=2; romaji=hepburn; caps=kana-seg` |
| 行格式 | `[mm:ss.mmm]第一行␟第二行` —— 每行是**一屏**，用 U+241F 分隔，第二行可为空 |
| 失效 | 读取时逐字比对首行签名；规则版本 / 每行宽度 / 每屏行数任一变化即作废重建 |

几个刻意决定：

- **分隔符不能用 `\u0001`**：`Lrc.parse()` 会对每行 `trim()`，而 trim 会吃掉
  ≤ U+0020 的字符，第二行为空时分隔符就被无声删除，「成品」与「原始 LRC」再也分不出来。
- **0.5 秒提前量不写进文件**：那是查询时的补偿，改它不需要重建缓存。
- **每屏最多两行、每行 ≤14 半角**在生成时就固化，渲染端不再计算宽度。
- **生成时机**：网络拿到歌词后当场生成；若只有旧的 `.lrc` 而没有成品，
  先按旧路径显示（不卡首屏），再后台生成并替换。

#### 3.2.5 请求序号：丢弃过期结果

`LyricManager` 每次 `load()` 自增一个序号，所有回调前比对。因为 IO 是单线程、
请求不会取消，快速切歌（A→B→A）时旧请求的结果会晚于新请求到达，
不校验就会「放着 B、屏幕显示 A 的歌词」，且一直错到下次切歌。

### 3.3 导航信息

**来源：高德 AmapLink（穿戴设备通道）**，不是通知。

```
Intent("com.autonavi.minimap.service.NAVIGATION_SERVICE")
  → ComponentName("com.autonavi.minimap",
                  "com.amap.bundle.wearable.connect.glass.AmapLinkService")
```

流程：bindService → 授权（拿 token）→ 注册回调 → 收加密包 → AES-GCM 解密 → 解析

**关键业务字段**（bizType 113 → datas 数组）：

| type | 含义 | 关键字段 |
|---|---|---|
| 4 | 导航信息 | `curManeuverID` `segmentRemainDist` `routeRemainDist` `routeRemainTime` `nextRouteName` |
| 5 | 转向图标 | |
| 7 | 导航开始 | 需清空旧状态 |
| 14 | 车道信息 | |
| 100 | 导航结束 | 需立即降级 |
| 200 | 到达 | 同上 |

**重连策略**：官方配置 `maxReconnectAttempts = 50`、`reconnectDelay = 2s`（约 100 秒）。
超时后显示「高德地图未启动」。

**超时降级（2026-11-28 重做）**：高德的 1 秒一次是**最大刷新率，不是心跳** ——
车停着不动、或长时间匀速直行时，距离和转向都没变，它**根本不发数据**。
所以「多久没数据」不能单独用来判定导航结束（否则停个红灯屏幕就闪回空闲）。

现在的判定是 **探活 + 两段阈值**，在 `StateRenderer.staleWatchdog`（每 2 秒检查）：

```
数据停 10 秒（Navigation.STALE_MS）？
  ├─ 否 → 什么都不做
  └─ 是 → 探活 AmapLinkClient.isLinkAliveNow()
           ├─ binder 已死（高德没了）        → 立即降级
           ├─ 活着 + 已停 < 180 秒           → 保持导航画面（停车/直行）
           └─ 活着 + 已停 ≥ 180 秒           → 降级（导航结束了但高德没退）
```

- `isBinderAlive()` 是纯本地查询，不唤醒高德、不产生 IPC，每 2 秒探一次开销可忽略
- 探活日志只在**真正降级**时打一条，保持画面时不打（否则停车时每 2 秒刷屏）
- 180 秒那档兜的是「导航结束但高德进程还在」——这种探活查不出来，只能靠超时

---

### 车辆数据流

首页右上角的「车机与仪表」提供实时预览和仪表编辑入口。「设置 → 车机 RPC 权限」显示当前会话权限。车图下方的「查看车辆详情」读取本车状态。车辆详情和仪表编辑页只在当前会话明确拒绝读取相关字段时提示权限不足。未连接、车型不支持和读取超时不触发权限提示。

```mermaid
flowchart TD
    D[车辆详情] -->|单次请求| V[VehicleData]
    T[遥测页面] -->|持续需求| V
    R[手动记录器] -->|独立需求| V
    V --> S[合并字段需求并检查车型、FULL 和权限]
    S -->|有原生连续路径| N[订阅并接收通知]
    S -->|单次读取或订阅静默| G[GetVehicleData]
    S -->|已配置 DID 且转速满足条件| B[ReadDID]
    N --> C[按字段校验并分发]
    G --> C
    B --> C
    C -->|最近有效值和日期| H[本车详情缓存]
    C -->|实时值| T
    C -->|原始样本| R
```

- **请求生命周期**。读取快照不会发 RPC。持续需求共享底层订阅，等待首值 3 秒，已有值时需静默至少 5 秒且超过目标周期才补查。关闭页面只释放该页面的需求，记录器可继续接收新样本。
- **车型与授权**。正式配置限定日常路径，候选库只供主动探测。选择车型不能授予权限。探测期间普通轮询让出通道，原有通知仍可能到达。发动机运行判断要求最近 3 秒的原生 RPM 大于 200，手选状态只用于报告。
- **合并与回退**。按同 ECU、同采样周期和单读耗时预算合并已到期字段，按 didLocation 独立分发。IGNORED 作为本项无数据退避，其他有效项仍交付。超时后同名车辆请求暂停到迟到回包或重新注册。详见[车辆数据调度器](车辆数据调度器.md#日常-did-合并和超时)。
- **历史与实时值**。会话切换时隔离实时样本。详情按车辆保留最近有效值，缺少 VIN 时按会话隔离。历史值不能写成新遥测样本。

具体调用见[调度器接入指南](车辆数据调度器.md)。驾驶时锁屏由用户在设置中开启，默认关闭。

## 四、交互

### 4.1 菜单结构（More… 里）

```
More...
 ├─ 音乐 (menuID=901)
 │   ├─ 上一首 (1001) / 下一首 (1002) / 播放暂停 (1003)
 │   └─ 显示歌词 (1004) / 隐藏歌词 (1005)
 ├─ 导航 (menuID=902)
 │   └─ 开启导航模式 (2001) / 关闭导航模式 (2002)
 └─ 计时 (menuID=903)
     └─ 开始正计时 (3001) / 开始倒计时 (3002)
        暂停 (3003) / 继续 (3004) / 清零 (3005)
```

父菜单用 `AddSubMenu`，子项用 `AddCommand` 且**必须带 `menuParams.parentID`**
（否则父菜单展开是空的）。

### 4.2 软键（底栏）

**已实车验证有效**。下发与回调：

```
Show.softButtons  ← 下发
OnButtonPress { buttonName: CUSTOM_BUTTON, customButtonID: 9001 }  ← 回调
```

- **第 1 格固定播放/暂停**（`▶` / `⏸`），软键 ID 9001
- **第 2 格「导航」**（9002）：只在混合模式下出现，切换导航优先；否则是占位 `-`
- **第 3 格「计时」**（9003）：三态循环，详见 §5.10.2
- 第 4 格「更多…」由车机自带，不可定制
- 软键**不走** `OnCommand`，也不在物理键表里，需单独处理
- 车机 `softButtonCapabilities` 只声明 1 项，**能画几个待实车验证**
  （主界面「软键测试」按钮可循环发 1~6 个来探测）

### 4.2.1 语音交互

**依据**：`AppLink Android Developers Guide 1.6.0`（Ford 官方），2026-11-30 落地。

#### 应用级语音名（`RegisterAppInterface.vrSynonyms`）

只有一个值 **`sync play`**，**中间带空格**。

> 为什么带空格：车机是本地语法识别，连写成 `SyncPlay` 会被当成一个词，
> 用户按音节念很难对上。拆成两个词 `sync` + `play` 更符合语音引擎的切分习惯。

#### 帮助提示词（硬性要求 5.1.6）

> *"Your application shall send a SetGlobalProperties to establish an advanced
> help prompt **before** sending any voice commands."*

所以 `buildMenus()` 的**第一步**必须是 `SetGlobalProperties`：

```
1. SetGlobalProperties    ← 四行屏幕示例、完整语音帮助和超时提示
2. AddSubMenu             ← 4 个父菜单
3. AddCommand             ← 语音命令（见 VoiceCommandTable）
4. CreateInteractionChoiceSet  ← 倒计时时长选择集
```

不设的话车机会用默认值（把每条命令的**第一个** vrCommand 念一遍），又慢又难听。

#### 命令表：单一数据源

全部命令集中在 `voice/VoiceCommandTable.java`，`SdlService` 只负责遍历下发。

| cmdID | 菜单名 | 中文说法 | 英文说法 |
|---|---|---|---|
| 1002 | 下一首 | 下一首 / 下一曲 / 切歌 / 跳过 | next song / next track / skip |
| 1003 | 播放暂停 | 仅菜单，保留切换动作 | — |
| 1006 | 仅语音 | 播放 / 继续 / 继续播放 | play / resume |
| 1007 | 仅语音 | 暂停 / 暂停播放 | pause |
| 1008 | 仅语音 | 语音帮助 / 使用帮助 / 怎么使用 / 有哪些指令 | — |
| 1001 | 上一首 | 上一首 / 上一曲 / 前一首 | previous song / last song |
| 1004 / 1005 | 显示歌词 / 隐藏歌词 | 仅菜单 | — |
| 2001 / 2002 | 优先显示导航 / 优先显示歌曲 | 仅菜单，混合模式还可用软键切换 | — |
| 3001 | 开始正计时 | 正计时 / 开始正计时 / 开始计时 | count up / start counting |
| 3002 | 开始倒计时 | 倒计时 / 开始倒计时 / 定时 | countdown / start countdown / timer |
| 3003 | 暂停计时 | 暂停计时 / 计时暂停 | pause timer |
| 3004 | 继续计时 | 继续计时 / 计时继续 | resume timer |
| 3005 | 清零 | 清零 / 计时清零 / 停止计时 | clear timer / stop timer |

**三条铁律**：

1. **「暂停」只给音乐用**。计时器一律带「计时」二字
2. **说法必须全局唯一** —— 重复会被车机判 `DUPLICATE_NAME`，实车上只表现为
   「这条命令没反应」，极难排查。`VoiceCommandTable.findDuplicates()` 会在启动时自检并打日志
3. **避开车机全局 VR 命令**（文档 §4.1.3.1）：`Phone / Navigation / Cancel / Help /
   USB / AM / FM / Bluetooth Audio` 不能用

#### 语音帮助与能力边界（2026-12-14）

注册名保持 `SyncPlay`，发音名与帮助播报用 `sync play`。全局标题「您可以说」，按四行可见空间安排示例。斜线只用于分隔，用户说其中一个短语即可。

```text
播放/暂停/切歌
上一首/下一首
正计时/倒计时
语音帮助
```

「帮助」留给车机内置命令，通过 `helpPrompt` 提供文案。说「语音帮助」触发 1008，由应用主动发一次 `Speak`，与全局帮助共用文案，不受普通动作复述开关影响。倒计时选择期间保留独立的时长帮助。四行是界面取舍，尚未证实为所有 SYNC 1 的硬限制。

对照 [SDL RPC 规范](https://github.com/smartdevicelink/rpc_spec/blob/master/MOBILE_API.xml)、本地 SDK 5.8.0、[实车能力](车机能力说明报文.txt)及[权限](车机权限报文.txt)，以下功能尚未启用。

| 功能 | 适用范围与限制 |
|---|---|
| `TTSChunk.type=PRE_RECORDED` | 实车声明支持该类型。优先单测 `HELP_JINGLE`、`INITIAL_JINGLE`、`LISTEN_JINGLE`，逐个确认实际发声。它们不能设置方向盘语音键的默认开场白。 |
| `SILENCE`、`LHPLUS_PHONEMES` | 实车声明支持，可实验分段停顿、特殊发音。实际中文效果待测。 |
| `Alert.ttsChunks` | 可让弹窗携带语音，适合倒计时结束提醒。测试时避免叠加独立 Speak 和提示音。 |
| `PerformInteraction.VR_ONLY` | 可试纯语音选时长。日常保留 BOTH，便于按键接管。全局帮助没有 initialPrompt。 |
| `PerformAudioPassThru` | 实车上报 16 kHz、16 位 PCM，可用提示、两行文字和静音选项。需另行设计麦克风授权、识别及数据处理，本次不采集音频。 |
| 版本限制 | 实车 `syncMsgVersion=2.0.0`。交互布局及 ChangeRegistration 动态改发音名和别名从协议 3.0 起，交互 cancelID 从 6.0 起。 |

#### 「关于」菜单项不注册语音

版本号 / 作者 / 开源地址 / 协议这些是**纯展示项**，用
`doAddCommandMenuOnly()`（只设 `menuParams`、不设 `vrCommands`）。

文档 §6.5：`vrCommands` 是可选参数（"Optional only if menuParams is provided"），
没有 vrCommands 的命令语音不可达、菜单仍可点 —— 正是想要的。

#### 倒计时：ChoiceSet + PerformInteraction

```
用户说「倒计时」→ PerformInteraction(BOTH)
  → 车机念「请选择倒计时时长」
  → 用户说「五分钟」→ PerformInteractionResponse{choiceID=3}
  → doTimer(0, 5, 0, COUNTDOWN)
```

| choiceID | 显示 | 中文说法 | 英文 | 秒 |
|---|---|---|---|---|
| 1 | 30 秒 | 三十秒 / 30秒 / 半分钟 | thirty seconds | 30 |
| 2 | 3 分钟 | 三分钟 / 3分钟 | three minutes | 180 |
| 3 | 5 分钟 | 五分钟 / 5分钟 | five minutes | 300 |
| 4 | 10 分钟 | 十分钟 / 10分钟 | ten minutes | 600 |
| 5 | 15 分钟 | 十五分钟 / 15分钟 | fifteen minutes | 900 |
| 6 | 30 分钟 | 三十分钟 / 30分钟 | thirty minutes | 1800 |

**关键约束**：

- `PerformInteraction` **仅 FULL 可用** → 调用前检查 `lifecycle.canSendRpc()`
- `timeout` 范围 5000~100000ms，这里用 **10000**
- **`helpPrompt` / `timeoutPrompt` 必须在 `PerformInteraction` 里单独传** ——
  文档 §6.21.2 明确：`SetGlobalProperties` 里那两个**不被使用**
- ChoiceSet 用 `choiceSetID = 7001`（与 cmdID 段 1001+/3001+/9001+ 都不撞）
- **不用 5.x 的 `ChoiceSetManager`**：它面向触摸屏列表（分页/键盘/滚动），
  本车机 `graphicSupported=false` 且无触摸屏，走底层 RPC 更直接
- 超时 / 被打断时 `choiceID` 为 `null` → 什么都不做，**不能凭空起一个计时器**

#### 反馈：语音复述 + 屏幕提示（两个独立开关）

设置页「语音反馈」区块两个 Switch：

| 开关 | 行为 |
|---|---|
| **语音复述** | `Speak` 播报「前缀 + 动作」，前缀从池子随机抽：`好的，` `没问题，` `收到，` `明白，` `马上，` `行了，` `可以，` |
| **屏幕提示** | `Alert` 只显示**动作名**（如 `下一首`），**不带任何前缀**，`playTone=false` 不发声 |

> ⚠️ **Alert 里显示的不是用户原话**：车机 `OnCommand` 只回 `cmdID`，
> 不带识别文本。文档 §4.2.2.8：VR 是本地预定义语法识别，不支持文本转写。
> 所以显示的是「我们理解成了哪个命令」。

> **为什么复述要随机前缀**：每次同一句「好的，下一首」太机械。
> 前缀和动作之间用逗号断开，TTS 停顿更自然。

### 4.3 物理按键

车机声明 **15 个**按键（注意 `PLAY_PAUSE` 声明了两次）：

```
OK, SEEKLEFT, SEEKRIGHT, PRESET_0~9, PLAY_PAUSE ×2
```

**不支持**：`TUNEUP` / `TUNEDOWN`（返回 `UNSUPPORTED_RESOURCE`）

**默认映射**：

| 键 | 功能 |
|---|---|
| SEEKLEFT | 上一首 |
| SEEKRIGHT | 下一首 |
| PLAY_PAUSE | 播放/暂停 |

其余可在 app 内「键位设置」里自定义，存 `SharedPreferences`。

#### 4.3.1 OK 与 PLAY_PAUSE 是同一个物理键

按一次会收到**两条** `OnButtonPress`（间隔 5~11ms）：

```
OnButtonPress { OK,         SHORT }
OnButtonPress { PLAY_PAUSE, SHORT }
```

**处理**：`CommandRouter` 按「同一物理键别名」去重，200ms 窗口内后到的丢弃。

**注意不能按 cmdID 通用去抖** —— 那会把「用户快速连按同一个键」也吃掉
（快速切两首歌，第二下失效）。只针对 OK/PLAY_PAUSE 这一对合并。

结果：一次按键只触发一个动作，且快速连按不受影响。

---

## 五、生命周期

### 5.1 会话与资源

#### 连接生命周期

蓝牙连接、Router 就绪、应用注册、车机切到前台是四个不同事件。`SyncLifecycle` 记录车机报告的 HMI 等级，`RegistrationSession` 记录本代连接的状态。车机可以直接报告 FULL，无须依次经过 NONE、BACKGROUND 和 LIMITED。

```mermaid
stateDiagram-v2
    [*] --> STARTING : 创建本代连接
    STARTING --> REGISTERED : managerStarted
    STARTING --> FULL : 先收到 FULL
    REGISTERED --> FULL : 首次获得前台
    FULL --> SUSPENDED : 离开 FULL
    SUSPENDED --> FULL : 恢复前台
    REGISTERED --> UNREGISTERED : 车机注销
    FULL --> UNREGISTERED : 车机注销
    SUSPENDED --> UNREGISTERED : 车机注销
    UNREGISTERED --> CLOSED : 释放连接
    STARTING --> CLOSED : 启动失败
    REGISTERED --> CLOSED : 断连
    FULL --> CLOSED : 断连
    SUSPENDED --> CLOSED : 断连
    CLOSED --> [*]
```

| 事件 | 初始化与权限 | 画面与时钟 |
|---|---|---|
| 首次 FULL | 读取注册响应，建立能力快照和初始化计划，应用当前权限 | 按当前状态绘制，建立时钟发送通道 |
| 离开 FULL | 暂停派发，保留本会话进度 | 清除已确认帧和在途帧引用，关闭时钟通道，保留手机状态 |
| 同会话恢复 FULL | 继续符合条件的未发项 | 重算当前画面，执行 `pushClockForce()` |
| 注销或关闭 | 停止本代资源调度，新连接独立建表 | 旧会话回调不能推进新会话 |

`StateRenderer` 按播放位置选取歌词。非 FULL 时只刷新预览；FULL 时最多跟踪一条在途 `Show`，等待期间合并画面变化。响应返回后按最新状态计算差分。未确认时清除差分基准，允许一次完整重绘，等待上限为 2.5 秒。

#### 初始化请求调度

`Initialization` 为每个会话创建一个 `RpcDispatcher`。后台线程挑选请求，`SdlService` 在主线程复核会话、焦点和权限后发送，主线程不等待响应。画面、时钟和交互各有自己的发送路径，用户停留在选择界面不会占用初始化调度器。

```mermaid
flowchart TD
    A["资源组提交 · PENDING"] --> B{"运行中且有可用组、无在途请求？"}
    B -->|否| W["等待恢复、依赖变化或上一条完成"]
    W --> B
    B -->|是| C["选组并取下一项，启动 3 秒计时"]
    C --> D{"发送前复核并认领票据"}
    D -->|暂停或权限失效| W
    D -->|通过| E["IN_FLIGHT · 异步发送"]
    C -.->|等待认领时超时| T["TIMEOUT"]
    E -->|超时| T
    E -->|响应成功| S["CONFIRMED"]
    E -->|响应失败| F["FAILED"]
    F --> G{"首项失败且组内依赖首项？"}
    T --> G
    G -->|是| H["其余项 BLOCKED"]
    G -->|否| I["推进组内索引"]
    S --> I
    I -->|还有请求| J["重新排到同级队尾"] --> B
    I -->|已完成| K["汇总组结果，更新依赖"]
    H --> K
    K --> B
```

- **选组**：通常先比较优先级，同级按等待顺序轮换。每第 8 次选组优先照顾等待最久的可用组。「关于」使用 `BACKGROUND`，其余现有初始化组使用 `INITIALIZATION`。高优先级不能抢占在途请求。
- **暂停**：尚未认领的票据可撤回，已认领的请求仍可通过响应或超时结算。已完成、失败和超时的步骤不会因重新进入 FULL 自动重发。关闭时取消剩余步骤，过期票据的回调无效。

#### 功能依赖

`FeatureRegistry` 以资源组为单位检查权限和依赖。下图实线表示必须先成功的资源，虚线表示所属模块。独立资源可分别推进。

```mermaid
flowchart TD
    M["MenuFeature"] -.-> T["TIMER · 计时父菜单"]
    M -.-> A["MUSIC · NAV · VOICE · ABOUT 各自成组"]
    C["CountdownFeature"] -.-> Q["CHOICES · 倒计时选择集"]
    B["ButtonFeature"] -.-> K["BUTTONS · 按键订阅"]
    T --> R["TIMER_COMMANDS · 常规计时命令"]
    T --> E["COUNTDOWN_ENTRY · 倒计时入口"]
    Q --> E
    classDef gated fill:#fef3c7,stroke:#d97706,color:#78350f
    class E gated
```

- 注册时校验资源重复、缺少必需依赖、必需与可选依赖重叠、循环依赖。可选依赖的可用性变化会通知功能，不阻止加载。
- `OnPermissionsChange` 更新权限快照。现有功能允许尝试未知权限，明确拒绝时暂停对应资源及依赖它的入口。授权恢复后重新评估未发项。
- 选择集尚未完成时，倒计时入口等待；选择集最终失败或超时时，入口被阻断。只要计时父菜单成功，常规计时命令仍可加载。权限恢复与请求失败是两种不同情况。
- 手机性能页读取 `SessionTrace` 快照。定位延迟时先区分注册、首次 FULL 和首次 `Show` 成功响应，再看各 RPC 的耗时。

### 5.2 应用数据与前台状态恢复

现行 SDL 5.8.0 使用固定 `resumeHash` 构造注册请求的 `hashID`。它描述可恢复的应用数据，不能保证回到 FULL。

旧分支持久化 UUID 并传给 4.x Builder，尚未确认 `autoActivateID` 在注册时实际发出。
自动恢复以车机无需手动操作进入 FULL 为准。见[连接恢复问题分析第十、十一节](连接恢复问题分析.md)。

### 5.3 注册语言

`Sdl58Connection` 使用 `Language.ZH_CN`，与本车注册响应一致。注册参数、语音别名和 TTS 名称由 SDK 适配层设置。

### 5.4 蓝牙唤醒与可选预热

蓝牙 ACL 连接可以触发 Router 的准备工作。应用侧等待 SDL 通知后启动 `SdlService`。

#### 5.4.1 关键事实：Router 自己不听广播

`SdlRouterService` 是 **Service 不是 receiver**，没法监听 `ACL_CONNECTED`，只能被别人启动。
反编译 `sdl_android 5.8.0` 确认：**整个库里唯一匹配该 action 的是 `SdlBroadcastReceiver`**，
它收到后调 `wakeUpRouterService()` → `Context.startForegroundService(RouterService)`
（顺带也是那条 `SDL: 包名 / Waiting for connection...` 通知的来源）。

```
车机蓝牙连上 → 系统发 ACL_CONNECTED
  → 命中 SdlReceiver 的 intent-filter（我们继承了库的 SdlBroadcastReceiver）
  → 系统拉起应用进程 → 库的 SdlBroadcastReceiver.onReceive()
  → wakeUpRouterService() → startForegroundService(RouterService)
  → 车机连通 Router → sdl.router.startservice → SdlReceiver.onSdlEnabled()
  → startForegroundService(SdlService)
```

#### 5.4.2 本项目两个 receiver 的分工

```mermaid
sequenceDiagram
    participant B as Android 蓝牙广播
    participant R as SDL 接收器与 Router
    participant P as BootReceiver
    participant H as 车机
    participant S as SdlService
    B->>R: ACL_CONNECTED
    B->>P: ACL_CONNECTED
    opt 匹配车机且开启预热
        P->>R: RouterPreheater 检查并按需启动
    end
    H->>R: 建立蓝牙 SPP 连接
    R->>S: SdlReceiver.onSdlEnabled
    S->>R: 创建 SDL 连接并发起注册
    R->>H: RegisterAppInterface
    H-->>R: 注册响应
    R-->>S: SDK 回调
```

`BootReceiver` 维护白名单，预热默认关闭。它不直接启动 `SdlService`，也不在广播上下文调用 `queryForConnectedService`。预热只提前准备 Router，车机是否自动恢复前台以实际 HMI 事件为准。

#### 5.4.3 设备过滤（`BootReceiver` 里）

**只响应目标设备**，避免蓝牙耳机/音箱误触发。判定顺序：

| 顺序 | 条件 | 结果 | 记入 MAC 白名单 |
|---|---|---|---|
| 1a | 设备名含 `SYNC` | ✅ | ✅ |
| 1b | 设备名读得到但都不匹配 | ❌ | — |
| 2 | 设备名读不到，MAC 在白名单 | ✅ | — |
| 3 | 设备名读不到，MAC 不在白名单 | ❌ | — |

**MAC 白名单是集合，不限数量**：凡成功识别过的设备都记下来，
以后名字读不到时（权限问题、系统未缓存）还能靠 MAC 认出来。
可以同时记住车机 + 以后换的车。

**名字读得到时以名字为准，不查 MAC** —— 名字变了说明换了设备，
此时信名字比信 MAC 可靠。

### 5.5 断连与重建

连接关闭后释放本代资源和发送通道。若启动后不足 500 毫秒即关闭、尚未收到 HMI 状态且重试次数未满，服务延迟 2 秒重建，最多重试 4 次。正常断连时服务执行 `stopSelf()`，等待下一次 SDL 唤醒。

### 5.6 强制停止的后果

被 **force-stop**（系统设置「强行停止」或深度清理）后，Android 会把应用置为
**stopped state**：所有广播失效，**蓝牙自动拉起不会工作**，直到手动打开一次 App。

这是 Android 机制，代码层面绕不过去。建议把应用加进**电池优化白名单**
和**自启动白名单**（国产 ROM 尤其需要）。

### 5.7 通知栏：连接状态通知（随连接生命周期）

> ### ✅ 2026-11-22 晚：通知已**恢复**，文案换了新格式
>
> 当天白天曾整条移除，晚上查清「两条通知」是 SDL 固有设计后恢复
> （[SDL-0309 提案](https://github.com/smartdevicelink/sdl_evolution/blob/master/proposals/0309-android-notifications.md)
> 原文：router 一条 + 每个 app 一条，开发者无法影响，加开关的提案被 Rejected）。
> 来龙去脉、文案矩阵、图标规格见
> **[`docs/通知移除与存活权衡.md`](通知移除与存活权衡.md)** 第十二节。

`SdlService` 挂着一条**不可清除**的通知（`setOngoing(true)`），
标题固定为**应用名**「西改改的Sync」，
小图标用 SDL 的 `sdl_tray_icon`，**不设大图标**（对齐官方 App 那条的样式）。

正文风格对齐官方截图，**只报状态枚举**（不放歌名/导航指令，那两个每秒都可能变）：

```
Connected through SDL (FULL: IDLE)              ← HMI 等级: 车机界面内容
Connected through SDL (FULL: PLY/NAV)
Connecting through SDL (Registering)            ← 连接中，卡在哪一步
Connecting through SDL (Retrying 1/4)           ← 秒失败重试中
Waiting for connection (Router listening)       ← 未连
Connection closed                               ← 连过又断（几乎看不到，随即 stopSelf）
```

| 维度 | 取值 |
|---|---|
| HMI 等级 | `FULL` / `LIMITED` / `BACKGROUND` / `NONE` |
| 界面内容 | `IDLE` / `PLY` / `NAV` / `PLY/NAV` |

完整决策优先级（8 条）与 16 格矩阵见
[通知移除与存活权衡.md §12.3](通知移除与存活权衡.md)。

文案规则集中在 `display/ConnectionStatus.java`（纯逻辑，可单测）。

**Router 存活怎么知道的**：SDL 5.8 没有 `isRouterServiceRunning()` 这类 API，
所以 `SdlRouterService`（我们自己的子类，跑在 `com.smartdevicelink.router` 独立进程）
在 `onCreate` / `onStartCommand` / `onDestroy` 里发**应用内广播**上报，主进程被动接收。
已知盲区：Router 进程被系统直接杀掉时 `onDestroy` 不回调，`routerAlive` 会停在
「运行中」直到下次 Router 起来自愈（影响日志、秒失败判定和通知正文里的 Router 状态）。

> **生命周期跟官方一致**：通知的生命周期 = `SdlService` 的生命周期。
> 断开时刷一下「Connection closed」，紧接着 `stopSelf()` 把服务和通知一起收走。
> 所以**没连车机时通知栏没有 SyncPlay** —— 这是刻意选择
> （见 `AGENTS.md` §1.1：不为了显示去改连接生命周期）。

### 5.8 连接链路的真相：车机是主动方

手机端**从不发起** SDL 连接。完整时序：

```
① 手机与车机建立蓝牙音频连接（A2DP/HFP，跟 SDL 无关）
② Android 发 ACL_CONNECTED 广播
③ SdlReceiver 收到 → 启动 SdlRouterService
④ RouterService 注册 SDP 记录 + 监听 RFCOMM
⑤ 车机做 SDP 服务发现 → 发起 RFCOMM → 连上
⑥ RouterService 多路复用 → SdlService 建 SdlManager → RAI
```

所以 **RouterService 不需要常驻**，它只需要"在车机要连的那一刻活着"：

- 车机发现的是 **SDP 记录**，不是某个一直跑的服务
- Router 没跑时，车机能发现记录但没人 accept → 车机 UI 卡「连接中」
- 只要 `ACL_CONNECTED` 送达并成功拉起 Router，车机重试就能连上
- **唯一会彻底连不上的情况**：App 被 force-stop 或系统禁止自启 → 收不到广播
  → Router 永远起不来 → 只能手动打开一次 App（见 5.6）

> 因此本项目**不主动拉起 Router**，也不做应用层定时重试 —— Router 完全由
> `ACL_CONNECTED` / SDL 库 / `queryForConnectedService` 控制。

#### 5.8.1 补连接（官方推荐）

应用启动时调一次 `SdlBroadcastReceiver.queryForConnectedService()`，
主动问「现在有没有已连接的 RouterService」。用于「上车时 App 没起来 →
车机连不上就放弃 → 用户后来才打开 App」的场景。

- 位置：**`MainActivity.onCreate()`**（2026-12-01 起，与官方示例一致）
- 曾经也放在 `SyncGlanceApp.onCreate()` —— 已删除，因为蓝牙已连接而 Router 还没起来时，
  该调用会触发库的 `SdlDeviceListener` 在主进程开临时 RFCOMM socket，抢走车机的第一次连接
  （机制见 `连接可靠性排查.md` 第 13 节）
- **首次安装后的第一次启动会失败**（实测：第二次就成功）—— 早期问题，随 `Application` 里那次
  删除已不在这条路径上；若在 Activity 里仍遇到，`ACL_CONNECTED` 主链路会兜住
- 车机端还得重新做一次 SDP 查询才知道记录回来了，这一步不受应用控制

> 历史：这段逻辑原先挂在 `SdlService.onStartCommand()` 里，用一个**实例字段**
> 标记「只做一次」。但服务是「断开就 stopSelf、靠广播重新拉起」，每次重建都是
> 新实例 → 标记重置，实际语义变成「每个实例一次」，和注释不符。现已挪到
> Application 层。

#### 5.8.2 关于 `IntegrationValidator` 那个 ✕（不要被它误导）

debug 包首次调用 `queryForConnectedService` 时，日志会出现：

```
W/SyncGlance: [SdlReceiver] queryForConnectedService 失败: RuntimeException
  Integration Validator Results:
  ✓ Permission check passed
  ✓ SdlRouterService checks were not performed yet due to supplied flags
  ✕ This application has not specified its SDL Receiver properly.
```

`IntegrationValidator.checkBroadcastReceiver()` 的判据是：用
`queryBroadcastReceivers(Intent("sdl.router.startservice"), 0)` 查结果，
再和 `PackageInfo.receivers` 逐个比类名。

**实测结论：我们的注册是对的**，设备上查得到：

```
$ adb shell cmd package query-receivers -a sdl.router.startservice
1 receivers found:
  name=com.xigaigai.syncglance.receiver.SdlReceiver
  enabled=true exported=true       ← 与官方要求一致
```

`TransportConstants.START_ROUTER_SERVICE_ACTION` 的值也确认是
`"sdl.router.startservice"`（与 Manifest 一致）。

所以这个 ✕ 是**校验器在自己进程内查询时的判定问题**（debug 包 + 该 ROM 的
查询可见性差异），不是配置错误。判断要点：

- 只在 **debug 包**出现（`DebugTool` 由 `FLAG_DEBUGGABLE` 决定，release 不跑）
- **只影响首次调用**：2 秒后的重试就成功了（见 §5.8.1 的失败重试）
- 真实补连接不依赖这个检查（它内部找的是 RouterService，不是 receiver）

> 结论：看到这个 ✕ **不要**去改 Manifest 的 receiver 声明，先按上面三条排除。


### 5.9 与官方 Integration Basics - Java 的逐条对照

官方文档：[Integration Basics - Java](https://smartdevicelink.com/en/guides/android/getting-started/integration-basics-java/)

| 官方要求 | 本项目 | 说明 |
|---|---|---|
| 用**前台服务**承载 SDL，不能用 Activity | ✅ `SdlService` | 官方原话：Android 10 限制后台启动 Activity。（2026-11-22 曾短暂降级为普通服务，当晚已恢复） |
| Service 声明 `exported="true"`、`enabled="true"`、`foregroundServiceType="connectedDevice"` | ✅ | 应用在后台时 Router 可能拉不起服务 |
| `onCreate` 里建通知渠道 + `startForeground` | ✅ | 渠道 `syncglance` / `IMPORTANCE_LOW`；`startForeground` 放在 `onStartCommand` 第一行（见下条） |
| **`onDestroy` 里 `stopForeground`，不要留通知** | ✅ | `stopForeground(STOP_FOREGROUND_REMOVE)`，不删渠道 |
| `onStartCommand` 里建 `SdlManager`，返回 `START_STICKY` | ✅ | 官方在 `onStartCommand` 里建；我们在外面套了 `needRebuild()`（已连接就复用）。**但这只在 `onSdlEnabled` 拉起服务时才有意义** —— 从系统广播直接启动会在 Router 就绪前抢跑，见 §5.4 |
| `MultiplexTransportConfig` 作为传输 | ✅ | 2026-11-22 起**显式传 `FLAG_MULTI_SECURITY_OFF`**（跳过 `RouterServiceValidator` 信任校验，否则空队列路径会再多一刀秒退）。⚠ 它只拆掉一条附加失败路径，**不是**恢复连接失败的根因 —— 根因是车机响应延迟 2~7 秒、5.x 等不起，见 `连接可靠性排查.md` §10 |
| `setAppTypes([MEDIA])` | ✅ | 决定车机把它归到「媒体 / 音频」 |
| `setShortAppName` | ✅ | 车机列表里用短名 |
| `setAppIcon` | ⛔ 故意不做 | 本车 `graphicSupported=false`，图标用不了 |
| `SdlManagerListener` 五个方法 | ✅ 全实现 | `onStart` / `onDestroy` / `onError` / `managerShouldUpdateLifecycle` / `onSystemInfoReceived` |
| **`onSystemInfoReceived` 必须返回 `true`** | ✅ | 官方标了 "Must"：返回 false 会导致应用连不上（AS 自动生成的就是 false） |
| listener 的 `onDestroy()` 里 `stopSelf()` | ✅ | 官方示例就是 `SdlService.this.stopSelf()` |
| `SdlService.onDestroy()` 里 `sdlManager.dispose()` | ✅ | 官方标了 "Must" |
| `SdlManager` 实例不可复用，断开后必须新建 | ✅ | 用「代际号」`generation` 忽略旧对象的迟到回调 |
| `SdlReceiver extends SdlBroadcastReceiver`，`exported="true"`，监听 `ACL_CONNECTED` + `sdl.router.startservice` | ✅ | 缺 `sdl.router.startservice` 会让 `queryForConnectedService` 直接抛异常 |
| `defineLocalSdlRouterClass()` 返回自己的 Router 子类 | ✅ `SdlRouterService` | |
| **`onSdlEnabled` 按官方示例启动服务** | ✅ 逐句一致（2026-11-29） | API 31+ 发 Router 递来的 PendingIntent；API < 31 才 `startForegroundService`（库在 31 以下不生成那个 PendingIntent）。**关键在 `intent.setClass(context, SdlService.class)`** —— 库建的是 `FLAG_MUTABLE \| FILL_IN_COMPONENT` 的空 Intent，组件要由调用方填；漏了它就是「只有包名」的启动，静默失败。对照 [hello_sdl_android/SdlReceiver.java](https://github.com/smartdevicelink/sdl_java_suite/blob/master/android/hello_sdl_android/src/main/java/com/sdl/hellosdlandroid/SdlReceiver.java)，详见 [场景对照](sdl生命周期-场景对照.md) 注② |

**同一件事的两次反复（2026-11-21 → 11-29）**：

1. `SdlService` 的 `exported` 从 `false` 改 `true` —— 应用在后台时，
   Router/系统从外部启动服务需要它可以被外部访问
2. `onSdlEnabled` 补 PendingIntent 路径 —— **2026-11-29 最终修好**

> **第 2 条的完整结局（别再走一遍）**：
> 1. 11-21 照官方 Must 加了 PendingIntent 路径 → 实车上 `send()` 成功但服务没起
>    （**真实原因：漏了 `intent.setClass(...)`**，当时不知道）
> 2. 11-22 一度认为是「没有 service 声明那个 action」，给 `SdlService` 加了
>    `<intent-filter>sdl.router.startservice</intent-filter>` + 改双路
> 3. 11-24 见双路里只有 `startSelf` 那条进了服务，判为「库发出去的 Intent 连
>    action 都没有 → 结构性走不通」，**把整条路删了**
> 4. **11-29 对照官方示例源码**：`intent.setClass(...)` 就在 `onSdlEnabled` 第一行，
>    库那个空 Intent 的 component 本来就该由调用方填。补上这一行后一次成功。
>
> 同时把启动改成**单路**并删除 `wakeRouter()`——双路会掩盖单路的成败，
> 而 `wakeRouter()` 的依据是没抓到日志时的推测。详见
> [场景对照](sdl生命周期-场景对照.md) 注②。

> 我们额外做、官方 Integration Basics 里没有的：通知监听（`NotificationCatcher`）、
> 高德 AmapLink 解密、`SyncPlayCore` 把数据采集与连接层解耦。这些属于业务，不影响
> SDL 生命周期主链路。

### 5.10 职责边界：`SyncPlayCore` vs `SdlService`

`SdlService` 现在按官方语义「断开就 `stopSelf`」，**平时根本不存在**
（只在车机连接期间活着）。所以凡是「连接不在也该能用」的东西，不能挂在它上面。

| 能力 | 归属 | 服务不在时 |
|---|---|---|
| 数据采集（媒体会话 / 高德导航） | `SyncPlayCore` | ✅ 主进程存活且数据源可用时继续更新 |
| 渲染与**屏幕预览**（`StateRenderer` + `ScreenFrame` + `ScreenPreviewView`） | `SyncPlayCore` / 独立预览器 | ✅ 正常 |
| **计时器**（正/倒/暂停/清零） | `SyncPlayCore.doTimer()` | ✅ 本地状态生效、预览正确；没连接时不发，回 FULL 由 `pushClockForce()` 重投 |
| **导航模式**开关 | `SyncPlayCore` | ✅ 正常 |
| 歌词加载与缓存 | `SyncPlayCore` | ✅ 正常 |
| 读取车机权限与车辆数据 | `SdlService` | ❌ 报「服务未启动」是正确的 |

#### 5.10.1 本地计时与车机显示

`SyncPlayCore` 先更新本地计时状态和预览，有可用的 FULL 通道时再提交时钟计划。计时状态由底栏「计时」键高亮表示，`mediaTrack` 留给曲目或剩余距离。

#### 5.10.2 底栏软键：三格 + 计时键 + 导航键

```
┌────────┬────────┬────────┬──────────┐
│ 暂停   │  导航  │  计时  │  更多…   │
│ 9001   │ 9002   │ 9003   │ 车机自带 │
└────────┴────────┴────────┴──────────┘
```

- **第 1 格**：播放/暂停（`9001`），文字随播放状态变
- **第 2 格**：**「导航」（`9002`）—— 只在混合模式（D 状态）下显示**，
  按压切换「导航优先」开/关；其他状态下这格退回占位 `-`，按压直接忽略并记日志
  （那会儿没有"谁优先"的问题，摆一个点了没反应的键只会让人困惑）
- **第 3 格**：**「计时」（`9003`），文字固定不变**
- **第 4 格**：「更多…」由车机自己画，不是我们下发的

**计时键的循环**（`CommandRouter.handleTimerKey`）：

```
未激活            --点--> 正计时开始
倒计时已到 00:00   --点--> 清零          ← 到期后只有手动点才清（2026-11-27）
走秒中            --点--> 暂停（定格）
暂停中            --点--> 清零
清零后            --点--> 又开始正计时    ← 回到第一态
```

判定顺序**必须先判到期**（`isTimerExpired()`）：倒计时走到 0 之后 `timerRunning`
仍然是 true，顺序反了会把「清零」发成「暂停」。

判定依据是 `StateRenderer.isTimerActive()` / `isTimerRunning()`（+ 到期判据），
所以它同样能管住倒计时（先开 5 分钟倒计时，按这个键也是"先暂停、再清零"）。

**高亮**：用 SDL 的 `SoftButton.setIsHighlighted(true)`。

> **判据（用户 2026-11-21 明确）**：计时键的高亮**完全取决于「媒体时钟格此刻显示的是
> 不是计时器时间」** —— 由 `StateRenderer.isTimerOccupyingClock()` 单一入口表达，
> 不另外看 `timerActive` 之类的旁路标志，避免两套判据再次分叉。

> **★ 2026-11-28 起高亮是多格的**：`ScreenFrame.highlightIndex`（单个 int）已换成
> `softKeyHighlighted`（`boolean[]`，与 `softKeys` 等长）。
> 原因是「导航」键也要高亮，而一格里可能**同时**需要亮两格（导航优先 + 计时器）。
> SDL 规格里 `isHighlighted` 是 `SoftButton` 结构体**内部**的布尔字段
> （`<param name="isHighlighted" type="Boolean">`，见 rpc_spec 的 MOBILE_API.xml），
> 8 个按钮就是 8 个独立开关，**规格上没有互斥约束**。
> 但本车机能否同时渲染两个高亮，需要实车确认。
> `stamp()` 里也包含整个数组，否则高亮变了不会重发 `Show`。

> ⚠ 软键的**点击回调**只能在车机上验证（`OnButtonPress{CUSTOM_BUTTON, 9003}`），
> 手机端预览是静态 View，点不到。

#### 5.10.3 时钟跨焦点恢复

失焦时 `endClockSession()` 关闭当前调度器，丢弃待发批次。手机进程仍在时，`ClockState` 保留计时状态。首次进入和重新进入 FULL 都执行 `pushClockForce()`：

1. 检查计时器最后操作时间，超过 12 小时则清除过期状态。
2. 刷新播放位置，为当前发送通道新建 `ClockDispatcher`，不沿用上一轮的指纹。
3. 按[时钟管理流程](#时钟管理流程)重新选择内容。运行中的计时器从当前读数起表，暂停的读数通过两步法定格。正计时读数超过起表上限时只能从 `9:59:59` 重投。

---

## 六、权限

| 权限 | 用途 | 授予方式 |
|---|---|---|
| `BLUETOOTH_CONNECT` | AppLink 通信 | 运行时弹窗 |
| `BLUETOOTH_SCAN` | 蓝牙扫描 | 运行时弹窗 |
| `FOREGROUND_SERVICE` | 前台服务（`SdlService` 与 RouterService 都要） | 自动 |
| `FOREGROUND_SERVICE_CONNECTED_DEVICE` | 前台服务类型（同上） | 自动 |
| `RECEIVE_BOOT_COMPLETED` | 开机自启 | 自动 |
| `INTERNET` | 查询歌词和天气 | 自动 |
| `com.autonavi.minimap.permission.NAVIGATION_SERVICE` | AmapLink | 声明即可（prot=normal） |
| `BIND_NOTIFICATION_LISTENER_SERVICE` | 系统绑定媒体监听服务 | 用户为对应版本开启通知使用权 |

通过通知监听授权查询活跃媒体会话，无需申请签名级 `MEDIA_CONTENT_CONTROL`。

---

## 七、屏幕预览

信息页内嵌一块**车机屏幕预览**，用于不上车也能看显示效果。

- 两块独立画布（不切换，同时可见），宽 240dp 模拟 4 寸屏比例
- 蓝色 SYNC 主题（`#1B3A5C`）
- 底栏按**真实软键规则**绘制：第 1 格是我们的软键，第 2/3 格空着显示 `—`，
  第 4 格固定「更多…」

**硬性要求：预览必须与实车行为完全一致。**

因此：
- 歌词分行、指示符、软键内容全部**复用实车同一套计算函数**，不重复实现
- 预览数据必须能**独立于发送流程实时计算**，不能依赖「上次真正发出去时的快照」

> 踩过两次坑：`softKey1` 和 `trackKind` 都只在 `doShow()` 里赋值，
> 没连车机时预览就全空了。改法是把它们改成「按当前状态实时算」。

---

## 八、关键设计决策

| 决策 | 理由 |
|---|---|
| `targetSdk = 35` | 当前分支使用 SDL Android 5.8.0 |
| `Show` 节流 1 秒 | 实测这台车机能 1 秒刷一次；旧文档写的 4 秒是早期限制 |
| `mediaTrack` 单值 | SYNC 协议只有一个字段，两屏共用，无法分设 |
| 状态 D 第 1 屏给导航 | 开车时导航信息最重要，歌词次之 |
| 歌词一行 14 半角 | 实车照片实测：7 个汉字占满一行 |
| 歌词提前 0.5 秒 | 补偿车机 1 秒刷新延迟，否则总慢半拍 |
| 时长不参与缓存 key | 很多播放器不给 `DURATION`，参与会让同名不同版本全撞 |
| 网易云搜索用完整歌名 | 剥括号会搜到同名不同曲 |
| 按键去重按「别名对」 | 按 cmdID 通用去抖会误伤快速连按 |
| 导航 ETA 用定格时刻 | 数据包里就有到达时刻，没必要换算成倒计时 |
| 暂停时计时器仍占屏 | 用户要看定格读数，不是让位给播放进度 |
| 不把网易云拉到前台 | 用户要的是「兜里也能放歌」，不是「打开网易云」 |

---

## 九、不做的事

| 功能 | 原因 |
|---|---|
| 过滤歌词元信息行（作词/作曲等） | 按需求保留显示 |
| AVRCP 歌词读取 | 普通 app 拿不到 `BluetoothAvrcpController`，且只有单句无时间轴 |
| 高德广播协议 | 手机版高德不发 |
| 自动拉起高德/网易云 | 手动控制更可控 |

---

## 十、已知限制

| 限制 | 原因 | 能否绕过 |
|---|---|---|
| 部分车辆字段无值 | 授权、车型或运行条件不满足 | 查看连接权限，按车型分别验证各条路径 |
| `mediaTrack` 两屏共用 | SYNC 协议限制 | ❌ |
| 软键能画几个未验证 | `softButtonCapabilities` 只声明 1 项 | 以实车实际显示为准 |
| 高德必须先运行 | AmapLink 依赖高德进程 | ❌ |
| 日语假名显示为方块 | 车机无日文字库 | ✅ 已转罗马音 |
| 标题栏截断 | 宽度有限 | ✅ 用短名 SyncPlay |
| 罗马音过长被截断 | 假名加空格后宽度翻倍 | ⚠️ 一行 14 半角放不下 |
| `⧗` `▶` `⏸` 字形未验证 | 车机点阵字体可能缺 | ⚠️ 上车确认 |
| 网易云接口随时可能收紧 | 非公开接口 | ⚠️ lrclib 作完整后备 |
| force-stop 后蓝牙拉起失效 | Android stopped state | ❌ 需手动开一次 |

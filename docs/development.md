# SyncPlay 开发文档

> 当前实现面向 SYNC 1.1，使用 SDL Android 5.8.0。先看[开发速查](开发速查.md)、[设计文档](design.md)和[车机仪表](车机仪表.md)。实测数据只代表对应车机与配置。

---

## 一、项目概述

### 1.1 这是什么

**SyncPlay** 是一个 AppLink 应用，运行在 Android 手机上，通过蓝牙把信息推送到福特 SYNC 1.1 车机的 4 寸屏幕上。

车主想要的场景：

- 开车时在车机上看到**正在播放的歌**和**歌词**
- 导航时看到**转向指令**、**剩余距离**、**预计到达时间**
- 用车机软键计时，在菜单中选择倒计时
- 按数字键调用自定义仪表，停车后在手机查看车况和遥测记录

### 1.2 目标车型

| 项 | 值 |
|---|---|
| 车型 | 2012 款福特福克斯（中国） |
| 车机 | SYNC 1.1，MFD4 非触摸屏 |
| 车机固件 | 5.11 |
| SDL 协议版本 | 2.1 |
| 连接方式 | 蓝牙 SPP |

### 1.3 技术栈

主进程使用 Java 和 AppCompat。前台服务通过 SDL 5.8.0 与车机通信，媒体会话、高德导航、天气、计时和车辆数据各自维护状态。版本和依赖以 [app/build.gradle.kts](../app/build.gradle.kts) 为准。

## 二、需求清单

### 2.1 核心需求

| # | 需求 | 实现状态（不代表全部车型验证） |
|---|---|---|
| R1 | 车机能发现并连接 App | ✅ |
| R2 | 手机名称、车机注册名和短名均为 SyncPlay | 已实现 |
| R3 | 显示当前歌曲名/歌手 | ✅ |
| R4 | 显示歌词（带时间轴，自动跟随） | ✅ |
| R5 | 显示导航转向指令、路名、剩余距离、ETA | ✅ |
| R6 | 计时器（正计时/倒计时/暂停/清零），暂停时仍占屏 | ✅ |
| R7 | 显示设置、快捷导航、计时、仪表组、关于和语音帮助 | 按权限、依赖和配置加载 |
| R8 | 蓝牙连上名为 SYNC 的设备自动启动 | ✅ |
| R9 | 蓝牙恢复后尝试重新建立 AppLink 连接 | 受车机查找时机、系统后台限制影响，必要时手动查找 |
| R10 | 详细通信日志（可导出） | ✅ |
| R11 | 车机屏幕预览（SYNC 主题色画布） | ✅ |
| R12 | 假名自动转罗马音（车机无日文字库） | ✅ |
| R13 | 导航结束/超时自动降级到空闲/歌曲模式 | ✅ |
| R14 | 空闲模式也显示计时器 | ✅ |
| R15 | mediaTrack 按模式分别显示（歌名/剩余距离） | ✅ |
| R16 | 仅音乐时没有歌词，首屏显示歌曲与歌手，第二屏提示无歌词 | 已实现 |
| R17 | ETA 显示为「几点到达」的固定时刻，时刻变化才更新 | ✅ |
| R18 | 1 固定为智能首页，最多九组自定义仪表，支持单面、主辅交换和布局导入导出 | 已实现，需核对实车显示 |
| R19 | 车辆详情、分频采集、手动遥测记录与最近 10 段历史 | 依赖车辆授权、车型与运行状态 |
| R20 | 天气、常用地点、停车位置、主题和手机车图 | 见[手机使用指南](SyncPlay-NXT.md) |
| R21 | 可选驾驶锁屏 | 默认关闭，启用后由 SDK 在 REQUIRED 状态显示 |


### 2.2 显示规则

#### 屏幕布局

MFD4 的四个正文行分成两面，每面两行。下方共用 Track 和时钟。

| 区域 | 第 1 屏 | 第 2 屏 |
|---|---|---|
| 第 1 行 | `mainField1` | `mainField3` |
| 第 2 行 | `mainField2` | `mainField4` |
| 第 3 行 | `mediaTrack` | `mediaTrack`（共用，无法分屏） |
| 第 3 行右 | `SetMediaClockTimer` | 同左 |

#### 智能首页和仪表

智能首页按导航和音乐状态决定内容，见第 3.3 节。自定义组按组件布局渲染，支持完整两行、单列和双列数值。上下滚动由车机控制，第二软键交换两面。选择其他组会释放原组需求。

#### 歌词显示规则

- 一行 7 个汉字宽，一屏两行 = 14 汉字宽（实测）
- 一句放得下 → 只占第 1 行，第 2 行留空
- 一句超一行 → 对半折成两行，**优先从空格处断开**
- 一句超一屏 → 按时间轴切成多段轮流显示（翻页）
- 无歌词 → 第 2 屏第 1 行显示「无歌词信息」
- 歌词时间轴**提前 0.5 秒**取词（补偿车机 1 秒刷新延迟）

#### 辅助信息和软键

智能首页的 Track 随歌曲和导航变化。自定义组可按面配置名称、覆盖规则和滚动。软键显示播放或暂停、导航或换面、计时。第四格由车机提供「更多」。

### 2.3 功能边界

车辆取数要求实际授权，按车型选路。原生车辆数据和 ReadDID 已接入，故障码健康报告和 MoTeC 导出仍为规划。车机文字显示不包含地图画面。默认锁屏与自定义锁屏设计分开验收。

## 三、核心架构

### 3.1 数据流总览

[数据流图](开发速查.md#数据流) 展示媒体、导航、天气、计时和车辆快照汇入渲染层的路径。连接层只在 FULL 发送业务 RPC。车辆采集与菜单初始化使用独立的调度器，详见[车辆数据调度器设计](车辆数据调度器设计.md)。


### 3.2 屏幕布局（实车验证）

```
┌────────────────────────────────────────┐
│ SyncPlay                       📶 21:31│ ← 标题栏（app名+系统状态）
├───┬────────────────────────────────────┤
│ ▲ │ mainField1                         │
│SYNC│ mainField2                        │  ← 第 1 屏
│ ▼ │                                    │
│   │ mediaTrack            [计时器]     │ ← 第 3 行
├───┴────────────────────────────────────┤
│ [软键1] [软键2] [软键3] [More...]      │
└────────────────────────────────────────┘
              ↕ 翻页（右侧滚动条）
┌────────────────────────────────────────┐
│ SyncPlay                       📶 21:31│
├───┬────────────────────────────────────┤
│ ▲ │ mainField3                         │
│SYNC│ mainField4                        │  ← 第 2 屏
│ ▼ │                                    │
│   │ mediaTrack            [计时器]     │
├───┴────────────────────────────────────┤
│ [软键1] [软键2] [软键3] [More...]      │
└────────────────────────────────────────┘
```

### 3.3 智能首页四状态模型

状态由「有没有导航」×「有没有歌曲」决定：

| 状态 | mainField1/2 | mainField3/4 | **mediaTrack** | **计时器（右侧）** |
|---|---|---|---|---|
| **A 空闲** | 问候语 / 自定义第一行（默认 SyncPlay） | 其余两条空闲文字 | 空 | 计时器或空 |
| **B 仅导航** | 转向+距离 / 路名 | ETA文字 / 剩余距离 | **剩余距离 `23.0 km`** | **计时器** 或 ETA 时刻 |
| **C 仅歌曲** | 有歌词时显示两行歌词，否则显示歌名和歌手 | 有歌词时显示歌名和歌手，否则提示无歌词 | 歌名 | 计时器或播放进度 |
| **D 导航+歌曲** | 默认转向和路名 | 默认歌词，未匹配时为歌名和歌手 | 剩余距离 | 计时器或 ETA |

**关键规则：**

1. **计时器优先级最高**：只要用户在计时，第 3 行右侧永远显示计时器时间，ETA 和播放进度都让位
2. **mediaTrack 按模式分**：
   - 有导航（B/D）→ 显示**剩余距离**
   - 纯歌曲（C）→ 显示**歌名**
   - 空闲（A）→ 空
3. **ETA 只在到达时刻变化时才重发**：高德按分钟推 ETA，同一分钟内反复推送是同一个值，所以无需额外门槛，时刻一变就更新一次
4. 混合状态按「导航」交换导航和音乐的显示优先级。

### 3.3.1 状态切换时机

| 事件 | 触发动作 |
|---|---|
| 收到 type 4/5（导航信息） | → B 或 D |
| 收到 type 100/200（导航结束/到达） | → 立刻降级到 A 或 C |
| 导航数据静默 | 10 秒后检查高德连接，断开则降级，仍连接时保留至 180 秒 |
| 收到媒体通知 | → C 或 D |
| 歌曲停止/通知消失 | → A 或 B |

**降级必须立即生效**，不能等下一次事件（这是实测发现的关键 bug，见第八章）。

### 3.4 歌词显示规则

- 单句 **> 7 个汉字** → 拆成两行（`mainField3` + `mainField4`）
- 单句 **≤ 7 个汉字** → 当前句 + 下一句
- 每行超过 7 字**由车机自动截断**（字段宽度 40 字符，实际显示约 7 汉字）

### 3.5 假名转罗马音（2026-11 改为**词级**）

车机没有日语字库，假名会显示成方块。所有发往车机的字符串都经过 `Romaji.convert()`：

```
きみがいれば   → kimi ga ireba       ← 按词切分
私 は 学生 です → 私 wa 学生 desu
新しい         → 新shii              ← 送假名紧跟汉字，不空格
カラオケ       → KARAOKE             ← 片假名词段大写
```

- 词边界由 **kuromoji（IPADIC）** 给，规则 R1~R9 见 [design.md §2.5.1](design.md)
- 接续助词粘前词（`いれ` + `ば` → `ireba`），格助词（は・が・を）仍然空格
- 拼写用平文式；长音不用 macron（车机字库只认 ASCII），改为重复元音
- 中文 / 英文 / 德语**不含假名** → 原样返回，不会被分词加空格
- kuromoji 不可用（老设备 OOM、资源缺失）时自动降级 `Kana.romajiLegacy`
  （旧的逐字空格），显示链路不中断
- 首次初始化 1~2 秒（词典 12.7 MiB 打在 jar 内），只发生一次；
  初始化发生在 IO 线程，不阻塞首屏

---

## 四、关键技术实现

### 4.1 AppLink 连接

`SdlService` 通过 `Sdl58Connection` 建立 `SdlManager`，使用蓝牙多路复用，媒体身份无需等待音频服务。应用名与短名均为 SyncPlay，注册使用固定应用 ID。SDK 5.8.0 不设置 autoActivateID。

### 4.2 生命周期管理

1. 注册建立独立的 `RegistrationSession`，接收能力、权限和 HMI 变化。连接、注册和 FULL 是不同阶段。
2. 首次 FULL 启动初始化计划，按键订阅、选择集、菜单组各自推进。首次画面和时钟走独立路径，车辆数据按授权发起 RPM 预检。
3. 失焦暂停新业务发送。同次注册重回 FULL 时续发合格的未发送资源，重新计算画面并强制重投时钟。
4. 会话结束时关闭初始化与车辆需求，断开渲染发送通道。手机仍可使用媒体、导航预览和计时。

实现与恢复时序见[连接生命周期](design.md#连接生命周期)和[资源依赖](design.md#功能依赖)。


### 4.2.1 蓝牙设备过滤

只响应目标设备，避免蓝牙耳机/音箱误触发重建。判定顺序：

| 顺序 | 条件 | 结果 | 记入 MAC 白名单 |
|---|---|---|---|
| 1a | 设备名含 `SYNC`（不分大小写） | ✅ | ✅ |
| 1b | 设备名读得到但都不匹配 | ❌ | — |
| 2 | 设备名读不到，MAC 在白名单 | ✅ | — |
| 3 | 设备名读不到，MAC 不在白名单 | ❌ | — |

**MAC 白名单用 `StringSet`，不限数量**：

```java
// 写：getStringSet 返回的集合不可直接修改，必须先复制
Set<String> set = new HashSet<>(sp.getStringSet(KEY_KNOWN_MACS, new HashSet<>()));
if (set.add(addr)) sp.edit().putStringSet(KEY_KNOWN_MACS, set).apply();
```

凡成功识别过的设备都记下来（车机 + 以后换的车互不覆盖），
以后名字读不到时还能靠 MAC 认出。

**名字读得到时以名字为准，不查 MAC** —— 名字变了说明换了设备。
（早期版本还有「名字含 FORD 也算」和「名字读不到就无条件放行」两条，
都已移除：前者误判配件，后者会让任何蓝牙耳机都触发重建。）

### 4.3 高德导航数据（AmapLink）

**这是整个项目最难的部分。**

高德手机版内置了一条给智能眼镜/穿戴设备的导航通道：

```java
Intent("com.autonavi.minimap.service.NAVIGATION_SERVICE")
  .setComponent(ComponentName("com.autonavi.minimap",
      "com.amap.bundle.wearable.connect.glass.AmapLinkService"))
```

**AIDL 接口（手写 Parcel 调用）：**

```java
ILinkSdkControl:
  transact 1 = 授权 → 返回 {"status":"success","data":{"token":"..."}}
  transact 2 = 执行命令（cmd/requestId/token/sessionId）
  transact 3 = 注册回调（writeStrongBinder）
  transact 4 = 注销回调

ILinkSdkCallback:
  transact 1 = String（小包）
  transact 2 = (String metadata, ParcelFileDescriptor fd)（大包走共享 FD）
```

**回调是 AES-GCM 加密的，但密钥就在信封里：**

```
Base64 解码后：[int idLen][id][int keyLen][key][nonce 12][ciphertext]
AES-GCM 解密，AAD = id，密钥 = 信封里带的 key
```

**业务数据格式（bizType == 113）：**

| type | 含义 | 关键字段 |
|---|---|---|
| 4 | 导航信息 | `curManeuverID` / `segmentRemainDist` / `routeRemainDist` / `routeRemainTime` / `nextRouteName` |
| 5 | 转向图标 | `maneuverID` |
| 7 | 开始导航 | — |
| 14 | 车道线 | `laneCount` / `backLane` / `frontLane` |
| 100 | 导航结束 | — |
| 200 | 已到达 | — |

**注意 type=5 不能用。** 它比 type=4 早到约 200ms，而且两者的编号经常不同：
5 的 `maneuverID` 是「下一条路的入口图标」，4 的 `curManeuverID` 才是「当前这一段该做的动作」。
拿 5 改写指令文字会让箭头先跳到新图标、200ms 后被 4 改回来，肉眼就是闪一下。
所以 type=5 只在「一句话都还没有」时兜底，其余情况一律忽略，转向以 type=4 为准。

**转向码（ManeuverIconID）：**

依据高德导航 SDK v11.1.0 的 `AmapIconType`（与车机 `ManeuverIconID` 同源）：

| 码 | 含义 | 码 | 含义 | 码 | 含义 |
|---|---|---|---|---|---|
| 0 | 无定义 | 20 | 顺行 | 42 | 滑道 |
| 1 | 自车 | 21 | 环岛左转 | 43 | 阶梯 |
| 2 | 左转 | 22 | 环岛右转 | 44 | 斜坡 |
| 3 | 右转 | 23 | 环岛直行 | 45 | 过桥 |
| 4 | 左前方 | 24 | 环岛掉头 | 46 | 轮渡 |
| 5 | 右前方 | 25 | 环岛左转(左行) | 47 | 地铁通道 |
| 6 | 左后方 | 26 | 环岛右转(左行) | 48 | 进入建筑 |
| 7 | 右后方 | 27 | 环岛直行(左行) | 49 | 离开建筑 |
| 8 | 掉头 | 28 | 环岛掉头(左行) | 50 | 电梯换层 |
| 9 | 直行 | 29 | 人行横道 | 51 | 楼梯换层 |
| 10 | 途经点 | 30 | 过街天桥 | 52 | 扶梯换层 |
| 11 | 进环岛 | 31 | 地下通道 | 53 | 红绿灯路口 |
| 12 | 出环岛 | 32 | 广场 | 54 | 路口 |
| 13 | 服务区 | 33 | 公园 | 55 | 直行（实测：导航刚启动） |
| 14 | 收费站 | 34 | 扶梯 | 65 | 靠左 |
| 15 | 到达终点 | 35 | 直梯 | 66 | 靠右 |
| 16 | 隧道出口 | 36 | 索道 | | |
| 17 | 进环岛(左行) | 37 | 空中通道 | | |
| 18 | 出环岛(左行) | 38 | 通道 | | |
| 19 | 掉头(左行) | 39 | 行人道路 | | |
| | | 40 | 游船路线 | | |
| | | 41 | 观光路线 | | |

**65/66 是 v11 新增的「靠左/靠右」。** 实车验证：2012 Focus 跑「长青街辅路」时，
高德推送的是 66 而不是任何转向码——那是辅路分岔处的靠右行驶，语义完全吻合。
早期版本没有这两个码，之前把它显示成「未知(66)」，会把内部编号暴露给驾驶者。

**未收录编号一律显示「行驶」**，不显示「未知(N)」。

**29~54 是骑行/步行专有图标**，驾车场景基本用不到，但为了日志可读性也做了映射。

**连接策略（按官方 iOS SDK 推荐）：**

```java
MAX_ATTEMPTS = 50;        // 官方 maxReconnectAttempts
RETRY_DELAY_MS = 2000;    // 官方 reconnectDelay
// 总共约 100 秒
```

**触发时机：**
- 用户点「高德地图」按钮 → 拉起高德，5 秒后连接
- 用户点「回家」/「去公司」 → 拉起导航，6 秒后连接
- 收到高德通知 → 说明它启动了，触发连接

### 4.4 歌曲信息

用户在系统中授权通知读取后，`NotificationCatcher` 读取活跃媒体会话。显示能力与歌词查询分开判断。按 `MediaSource.fromPackage` 识别来源，网易云音乐可查询网易云和 lrclib，其他已识别的音乐播放器仅查询 lrclib，未知来源不请求歌词。下节的网易云匹配流程只适用于网易云会话。


### 4.5 歌词

**主源：网易云音乐**（实测无需登录、无需签名，只要带 `Referer`）

两步走：

```
① 搜索定位 songId
GET https://music.163.com/api/search/get/web?s=晴天&type=1&limit=8&offset=0
Header: Referer: https://music.163.com/

② 拉歌词
GET https://music.163.com/api/song/lyric?id=186016&lv=1&kv=1&tv=-1
```

返回的 `lrc.lyric` 就是标准 `[mm:ss.xxx]` 格式，可直接交给 `Lrc.parse()`。
首几行常是「作词/作曲/编曲」等人名，会被 `Lrc` 当作普通行显示，无副作用。

> ⚠️ 这是**非公开接口**，网易随时可能收紧（2025 年就收紧过登录校验）。
> 所以代码里 lrclib 是完整可用的后备，不能删。

**备源：lrclib.net**（免费、无 API Key）

```
GET https://lrclib.net/api/get?track_name=晴天&artist_name=周杰伦&duration=270
Header: User-Agent: SyncPlay v1.0
```

**注意：** `duration` 必须匹配 **±2 秒**，否则 404；限流约 45~90 次/分钟。

---

#### 4.5.1 缓存 key：原始完整歌名（重要）

**缓存身份一律用通知里拿到的原始完整标题**，不做任何剥括号：

```java
String raw = song.title.trim() + "|" + song.artist.trim();   // → MD5
```

**时长不参与 key。** 很多播放器不给 `METADATA_KEY_DURATION`（值为 0），
一旦时长参与 key，同名不同版本会全部撞在一起。

为什么不剥括号？因为剥了会把不同版本混成一谈：

| 标题 A | 标题 B | 剥括号后 | 后果 |
|---|---|---|---|
| `夕阳之歌` | `夕阳之歌 (Live)` | 都是 `夕阳之歌` | ❌ Live 歌词被缓存成录音室版 |
| 同上，时长还都 307s | | key 完全相同 | ❌ 再也查不对 |

所以：**歌名的身份交给原始字符串，查询时怎么变换是另一回事。**

---

#### 4.5.2 括号内容分两类（只影响「怎么查」）

`TitleNorm.queryTitle()` 只在发查询时调用，不参与缓存身份判定。

**A 类 — 可以剥**（歌词相同，剥掉能提高命中率）

- 译名：`君は薔薇より美しい (你比玫瑰更美丽)` → `君は薔薇より美しい`
- 出处：`梦缘 (梅艳芳"夢伴"原曲)` → `梦缘`
- 版本注释：`晴天（原唱 周杰伦）` → `晴天`
- 陌生演唱会之外的编曲：`晴天 (女声版)` → `晴天`
- 母带：`Bohemian Rhapsody (Remastered 2011)` → `Bohemian Rhapsody`

**B 类 — 必须保留**（歌词不同，剥了就查错歌）

`Live` / `现场` / `演唱会` / `Unplugged` / `Remix` / `混音` / `伴奏` /
`Instrumental` / `纯音乐` / `Karaoke` / `Off Vocal` / `翻唱` / `Cover` /
`片段` / `剪辑` / `试听` / `Acoustic` / `不插电` / `Demo`

判据只有一句话：**括号内容是否描述了「这首录音和原版有什么不同」**。
是 → 保留；只是译名/出处/注释 → 剥。

`stripBrackets` 用显式配对扫描（非正则回溯）：
- `晴天 (女声版))` → `晴天 (女声版)`（修掉多余的右括号）
- `别话 (别话 (…))` → `别话`（嵌套也能处理）

---

#### 4.5.3 歌词提前 0.5 秒

车机屏幕最快 1 秒刷一次。我们算歌词时拿到的是「此刻」的播放位置，
等 `Show` 送到车机、再画出来，已经过去几百毫秒，
所以新的一句总是慢半拍。

`StateRenderer.LYRIC_LEAD_MS = 500`，查表时把位置往后拨：

```java
Lrc.paged(lyrics, song.positionMs + LYRIC_LEAD_MS, 7, 2)
```

`ScreenPreviewView` 复用同一个常量，保证预览与实车一致。

#### 4.5.4 歌词分行与翻页（2026-11 改）

**一行 7 个汉字，一屏两行 = 14 字容量**（实车照片实测，见 §9.5）。

| 情况 | 显示 |
|---|---|
| 一句 ≤ 7 字 | 第一行显示，**第二行留空** |
| 8 ~ 14 字 | 折成两行 |
| > 14 字 | **按时长切成多段轮流显示**（翻页） |

翻页算法在 `Lrc.planPages()`（实车降级路径与 sync 成品预生成共用）：

```
总时长 span = 下一句开始时间 − 本句开始时间
段数 slices = ceil(字数 / 14)
每段时长   = span × (该段字数 / 本句总字数)   ← 按字数比例
当前段号   = 按各段起始时间查表
```

一句 35 宽、给了 8 秒，两段宽度 27 : 7，就是 6.3 秒 + 1.7 秒。
极窄的一段可能不足 1 秒（车机最快 1 秒刷一次）——已知取舍，见 §2.5。

**折行（一屏两行）** 走 `SyncLyric.splitTwo()`：① 对半但只在空格处断 →
② 填满第一行（仍在空格处断）→ ③ 完全没有空格才硬切。
旧实现 ① 是「±3 内找不到空格就硬切」，会把 `NO KONPYUUTAA NO` 折成
`NO KONPY` / `UUTAA NO`。

#### 4.5.5 播放位置和预览

`SyncPlayCore` 统一维护更新任务。车机 FULL 或信息页预览可见时需要播放进度和导航解析。手机页面通过 `MainActivity` 通知预览可见性，日志页不承担轮询。播放位置变化只推进歌词，换曲才更新歌词请求。


#### 4.5.6 完整的降级链

```
① 内存缓存
② 成品缓存（.sync.lrc：转写 + 折行 + 翻页都做完，显示时零算力）
②' 原始磁盘缓存（.lrc，key = 原始完整歌名 + 歌手 的 MD5，不含时长）
②.5 负缓存（.none 文件，6 小时过期）—— 跳过网络
③-A 网易云：搜歌（用**原始完整歌名**，不剥括号）→ 打分选候选 → 拉 lrc
③-B lrclib 三级：
      级别1  原名精确匹配
      级别2  剥括号后精确匹配
      级别3  /api/search 模糊搜索，按时长最接近挑一条
④ 显示"无歌词信息"
```

**成品歌词缓存（第 ② 层）**：

| 项 | 值 |
|---|---|
| 文件 | `<cacheDir>/lyrics/<md5>.v2-14x2.sync.lrc` |
| 首行签名 | `#syncglance sync-lyric v2; units=14; pages=2; romaji=hepburn; caps=kana-seg` |
| 行格式 | `[mm:ss.mmm]第一行␟第二行`（每行 = 一屏，U+241F 分隔，第二行可为空） |
| 失效 | 首行签名不一致 → 整份作废重建 |

- 只有 `.lrc` 而没有成品时：**先按旧路径显示**（不卡首屏），后台生成后替换。
- 0.5 秒提前量不写进文件 —— 那是查询时的补偿，改它不用重建缓存。
- 生成失败（比如 kuromoji 崩了）不影响显示：继续走旧路径，本次不写文件。

**竞态：请求序号**（`LyricManager.loadSeq`）

IO 是单线程且请求不可取消。快速切歌 A→B→A 时，A 的旧网络结果会晚于新请求返回，
以前会直接把 `current` / `renderer.lyrics` 覆盖成 A 的歌词，而车机在放 B。
现在每次 `load()` 自增序号，回调前比对，不一致就丢弃（日志：`丢弃过期歌词`）。

**网易云候选打分规则**（`NeteaseLyric.pickBest`）：

| 条件 | 分值 |
|---|---|
| 剥括号后标题完全相等 | +100 |
| 标题互相包含 | +40 |
| 标题完全不沾边 | −30 |
| 歌手完全相等 | +60 |
| 歌手互相包含 | +25 |
| 时长差 ≤2 秒 | +50 |
| 时长差 ≤5 秒 | +25 |
| 时长差 >30 秒 | −40 |

时长这一项是排除 Live / 翻唱最有效的手段。实车实测典型得分 210
（标题 100 + 歌手 60 + 时长 50）。

**负缓存的判定边界（很重要）：**

网络故障 ≠ 没有歌词。断网时若写入负缓存，这首歌会「消失」6 小时。
代码用两个标志区分：

- `NeteaseLyric.lastWasNetworkError()` —— 连接/读取异常置 true
- `LyricManager.lastHttpWasNetworkError` —— 同上，供 lrclib 各层使用

只有**所有源都正常返回、确实没找到**时才写 `.none`。

#### 4.5.7 模块结构与职责

| 类 | 职责 | 关键方法 |
|---|---|---|
| `LyricManager` | 调度、四级缓存、请求序号 | `load()` / `buildSync()` / `apply()` / `cacheKey()` |
| `SyncLyric` | 成品歌词的生成 / 读写 / 取屏 / 折行 | `build()` / `read()` / `write()` / `fileFor()` / `pageAt()` / `splitTwo()` |
| `Romaji` | 假名→罗马音（kuromoji 分词 + 平文式） | `convert()` / `convertByTokens()` / `needSpace()` |
| `Kana` | 假名罗马音底层表；旧逐字实现（降级兜底） | `romajiOfKana()` / `romajiLegacy()` |
| `Lrc` | LRC 解析、半角宽度口径、**分页唯一实现** | `parse()` / `widthOf()` / `planPages()` / `paged()` |
| `TitleNorm` | 只决定「怎么查」，不参与缓存身份 | `stripBrackets()` / `primaryArtist()` |
| `NeteaseLyric` | 主源：搜索 + 拉 lrc + 候选打分 | `fetch()` / `pickBest()` |
| `StateRenderer` | 取当前屏、0.5 秒提前量、900ms 心跳 | `computeLyricLines()` |
| `SyncPlayCore` / `SdlService` | 换歌入口、清旧歌词、「显示歌词」重载 | `onNowPlaying` / `reloadLyrics()` |

依赖是单向无环的：

```
SdlService / SyncPlayCore  →  LyricManager  →  { NeteaseLyric, SyncLyric, Romaji }  →  Lrc
StateRenderer          →  { SyncLyric, Lrc }
Romaji                 →  Kana（底层假名表）
```

> `Kana.romajiLegacy()` 只被 `Romaji` 的失败分支调用；业务代码不要直接用
> `Kana.romajiSpaced()`（已标 `@Deprecated`，内部转发到 `Romaji.convert`）。

**线程模型**：`current` / `currentKey` / `loadSeq` 只在主线程改；
网络请求与成品生成跑在 `LyricManager` 的单线程 `ExecutorService`，结果通过
`main.post` 回主线程再 `apply`。

#### 4.5.8 一次换歌的完整时序

```
NotificationCatcher（每条通知都会触发）
  → SyncPlayCore.onNowPlaying(np)
      songChanged = !np.sameSong(cur)        // 只比 title + artist，精确相等
      renderer.setSong(np)
      if (songChanged) {
          renderer.setLyrics(null)           // ★ 先清掉上一首，防「新进度切旧时间轴」
          lyricManager.load(np, cb)
      }
      pushClock()
```

`load()` 内部按顺序命中，命中即返回：

| 顺序 | 条件 | 动作 | 回调 |
|---|---|---|---|
| 1 | 内存命中（`key == currentKey && current != null`） | 直接回调 | 主线程，同步 |
| 2 | `<md5>.v2-14x2.sync.lrc` 存在且签名对 | 读成品 → `apply` | 主线程，同步 |
| 3 | `<md5>.lrc` 存在 | 先显示原始歌词，再后台生成成品替换 | 同步 + 异步各一次 |
| 4 | `<md5>.none` 未过期（6 小时） | 回调 null | 主线程，同步 |
| 5 | 以上都没有 | 网络：网易云 → lrclib 三级 | io 线程，异步 |

第 3 步会回调两次，**两次都带同一个 `seq`**：如果用户已经切歌，第二次会被序号拦掉。

#### 4.5.9 成品歌词缓存（`.sync.lrc`）

**为什么需要它**：转写要分词（kuromoji 首次 1~2 秒），折行/翻页也要算；
而同一首歌的结果永远不变，没必要每帧重算。成品把「转写 + 折行 + 翻页」一次性做完。

**文件名**：`<cacheDir>/lyrics/<md5>.v2-14x2.sync.lrc`

`v2` 是规则版本，`14x2` 是「每行 14 半角 × 每屏 2 行」。**任一变化就换名字**，
旧文件自然不再被读到，不需要写迁移代码。

**首行签名**（读取时逐字比对）：

```
#syncglance sync-lyric v2; units=14; pages=2; romaji=hepburn; caps=kana-seg
```

**行格式**：

```
[01:23.456]第一行␟第二行
```

- 每行 = **一屏**，最多两行，用 `␟`（U+241F SYMBOL FOR UNIT SEPARATOR）分隔，
  第二行可以为空，但分隔符一定在。
- **不能用 `\u0001` 这类控制字符**：`Lrc.parse()` 对每行做 `trim()`，
  trim 会吃掉 ≤U+0020 的字符——第二行为空时分隔符会被无声删除，
  之后就分不清「成品」和「原始 LRC」了（踩坑记录 §8.22）。
- 时间戳 = 这一屏**开始显示**的时刻；`planPages` 已把时间按字数比例算好。
- 0.5 秒提前量**不写进文件**：它属于查询时的补偿，改它不用重建缓存。

**生成**（`SyncLyric.build`，跑在 io 线程）：

```
Lrc.parse(原始 lrc)
for 每句:
    roma = Romaji.convert(text)
    if 宽 ≤ 28  → 一屏
    else        → Lrc.planPages(...) 逐屏
    appendPage(时间, 屏文本)  // splitTwo 折成两行 + ␟ 拼接
```

一句都生成不出来 → 返回 null，调用方退回原始歌词。

**读取**（`SyncLyric.read`）四道校验，任一不过都返回 null（触发重建）：

1. 文件不存在
2. 首行签名 ≠ 当前签名
3. `Lrc.parse` 结果为空
4. 没有任何一行含 `␟`

**已知残留**：升级到 v2 后，旧的 `v1-14x2.sync.lrc` 不会被删除（项目还没有缓存清理机制），
每首歌会多留几 KB。要清就 `rm -r cache/lyrics`。

#### 4.5.10 显示时怎么取屏

`StateRenderer.computeLyricLines(lyrics, positionMs)` 是实车与预览的**唯一入口**：

```java
long pos = positionMs + LYRIC_LEAD_MS;              // 0.5 秒提前量
String[] ready = SyncLyric.pageAt(lyrics, pos);     // 成品：直接拆两行
if (ready != null) { out[0] = ready[0]; out[1] = ready[1]; return out; }

// 降级路径（没有成品时现场算）
String[] page = Lrc.paged(lyrics, pos, 14, 2);
return SyncLyric.splitTwo(Romaji.convert(page[0]).trim());
```

成品路径**零算力**：按时间找到当前行，再 `split('\u241F')`。
降级路径只在「第一次播放、成品还没生成」的窗口里出现。

#### 4.5.11 分页与折行算法

**分页**：`Lrc.planPages(text, startMs, endMs, capacity)`（唯一实现，
`Lrc.paged()` 与 `SyncLyric.build()` 共用）

```
宽 ≤ capacity → 单屏，起始 = startMs
否则：
    按 capacity 宽度切片（takeWidth），每片 trim，空片丢弃
    每屏时长 ∝ 该屏宽度：elapsed += span × w_i / Σw
    该屏起始 = startMs + elapsed
```

按字数比例而不是平均分：宽屏字多，理应停久；平均分会让只剩两三个字的末屏
也占掉同样的时间。代价是极窄的一屏可能不足 1 秒（车机最快 1 秒刷一次）。

**折行**：`SyncLyric.splitTwo(text)`，每屏最多两行、**每行 ≤14 半角**：

```
① 对半，但只在空格处断（中点向左 3 个字符内找空格）
② 找不到空格（中点落在长单词里）→ 尽量填满第一行，仍然只在空格处断
③ 整屏一个空格都没有（纯中文 / 一个超长单词）→ 按宽度硬切
```

不变量：两行都 ≤14，且不丢字（单测 `SyncLyricTest` 覆盖）。

**已知局限**：翻页切片本身仍是「每屏 28 宽硬切」，所以长句的**翻页点**仍可能落在
词中间（`KON|PYUUTAA`）；折行已经不会切断单词了。彻底修法见 `todo.md` 的 E 项。

#### 4.5.12 转写引擎（`Romaji`）

- 词边界由 **kuromoji（IPADIC）** 给，包名 `com.atilika.kuromoji`，
  依赖 `com.atilika.kuromoji:kuromoji-ipadic:0.9.0`
- 词典打在 jar 内（原始 31.9 MB，压缩后仍占 APK **12.7 MB**），
  从 classpath 资源加载，**不联网、不需要外部文件**
- **惰性初始化**：第一次遇到含假名的文本才 `new Tokenizer()`（约 1~2 秒），
  发生在 io 线程（成品生成时），不阻塞首屏
- 失败（老设备 OOM、资源缺失）→ 置 `sInitFailed`，本进程内降级
  `Kana.romajiLegacy()`（旧的逐字空格），不再重试；显示链路不中断
- **线程安全**：`Tokenizer` 不是线程安全的，`tokenize` 包在 `synchronized (tk)` 里
- 结果进 **512 条 LRU**：`Show` 每几秒会重算歌名/导航，避免重复分词
- **不含假名就原样返回**：中文、英文、德文不会被分词、也不会被加空格
- 转写规则 R1~R9、平文式依据见 [design.md §2.5.1](design.md)

词间距的判断（`Romaji.needSpace`，按优先级）：

1. 标点紧贴前文；标点后空一格
2. **接续助词**（词性 `助詞` + 二级 `接続助詞`）粘前一个词：
   `いれ` + `ば` → `ireba`；`食べ` + `て` → `食べte`
3. **送假名**：纯假名 token 紧跟汉字、且不是助词/助动词/接续词/感动词/记号 → 不空格：
   `新` + `しい` → `新shii`
4. 其余：词与词之间一个空格

大小写按**词段**整体判定（片假名字符数 > 平假名 → 大写），不逐字符，
避免 `KAr` 这种混排。

#### 4.5.13 失败与降级矩阵

| 失败点 | 处理 | 影响 |
|---|---|---|
| 网易云 HTTP 非 200 | 返回 null，**不算网络错误** | 继续 lrclib |
| 网易云连接异常 | `lastWasNetworkError=true` | 继续 lrclib，**不写**负缓存 |
| lrclib 404 | null，不算网络错误 | 三级全失败 → 写负缓存 |
| lrclib 429 限流 | null，**置网络错误标志** | 不写负缓存（否则一次限流消失 6 小时） |
| 拿到 lrc 但解析为空 | 视为「确实没有」 | 写负缓存 |
| kuromoji 初始化失败 | `catch (Throwable)` 后降级 | 罗马音变逐字空格，仍能显示 |
| 成品生成失败 | `build` 返回 null | 继续用原始歌词，本次不写成品 |
| 成品损坏 / 签名不符 | `read` 返回 null | 重建 |
| 旧请求迟到 | `seq != loadSeq` → 丢弃 | 不会覆盖当前歌曲 |
| 断网且无缓存 | 回调 null | 显示「无歌词信息」，下次切歌重试 |

#### 4.5.14 日志关键字速查（TAG = `Lyric` / `Romaji`）

| 日志 | 含义 |
|---|---|
| `歌词就绪(内存 / 磁盘缓存 / 成品缓存 / 网易云 / lrclib)` | 正常，括号里是命中的那一层 |
| `成品歌词就绪: <歌名> 共 N 屏` | 后台生成完成，下次直接读 |
| `负缓存命中，跳过网络查询` | 6 小时内不再查；清 `cache/lyrics/*.none` 可强制重试 |
| `网络异常导致无歌词，不写负缓存` | 断网，未污染缓存 |
| `无歌词: 歌名 - 歌手` | 所有源都正常返回但确实没找到 |
| `丢弃过期歌词(源)` | 快速切歌，旧结果被序号拦下 |
| `kuromoji 就绪，耗时 Nms` | 分词器首次加载完成 |
| `kuromoji 初始化失败，本进程内降级为逐字转换` | 词典加载失败，罗马音会变成逐字空格 |
| `lrclib 命中(原名 / 剥括号 / 搜索)` | 命中哪一级 |
| `网易云选中 id=... score=...` | 候选打分结果 |
| `lrclib 搜索结果时长偏差 Ns，可能是错误版本` | 模糊搜索挑到的版本存疑 |

### 4.6 画面调度

`StateRenderer` 根据最新状态生成 `ScreenFrame`。在途画面完成后按最新状态重新计算。`ShowBuilder` 对照确认帧，仅发送变化字段。自定义仪表限制发送间隔为 500 毫秒。采样间隔由字段和消费者决定，不能从 Show 次数反推。

### 4.7 导航过期

明确结束或到达时立即退出导航。无新数据时检查高德连接状态，见第 8.28 节。

### 4.8 按需更新

手机预览离开前台后释放预览需求。车机未进入 FULL 时不发送画面，仪表也不维持车辆采样。手机遥测页退出时释放自己的需求，手动记录器独立持有订阅。


## 五、主要依赖

### 5.1 构建和权限

Android API 24 起，compileSdk 37、targetSdk 35、Java 11。SDL Android 5.8.0 处理车机通信，kuromoji-ipadic 0.9.0 用于日语转写。详见[模块构建配置](../app/build.gradle.kts)及[权限用途](design.md#六权限)。

### 5.2 外部服务

高德导航使用 AmapLink。天气通过 Open-Meteo 查询。歌词服务按第 4.4 节分流。邮件反馈由用户在邮件应用中确认，生成附件不会自动发信。

## 六、代码结构

按[源码入口](开发速查.md#从哪里读代码)定位各模块。硬件访问集中于连接和车辆层，页面通过快照、订阅或按需调用消费数据。


## 七、菜单与交互

> 界面视觉规范见 **第九章**。

### 7.1 车机菜单结构

| 菜单 | 入口与行为 |
| --- | --- |
| 仪表组（905） | 仅在有自定义组时注册。子项显示数字和名称，命令 ID 为 5100 加数字键。按 1 返回智能首页。 |
| 显示设置（901） | 显示或隐藏歌词、优先显示导航或歌曲。 |
| 快捷导航（902） | 导航回家、导航去公司。需在手机保存相应地点。 |
| 计时（903） | 正计时、暂停、继续、清零。倒计时入口另需选择集成功。 |
| 语音帮助 | 顶层命令 1008。 |
| 关于（904） | 版本、作者、源码、许可、编译时间与提交号。 |

父菜单使用 `AddSubMenu`，可见子项的 `AddCommand` 带 `menuParams.parentID`。播放、暂停和上下首通过语音或按键操作。

### 7.2 按键映射

车机支持 15 个按键：

```
OK, SEEKLEFT, SEEKRIGHT, PRESET_0~9, PLAY_PAUSE (×2)
```

**不支持**：TUNEUP、TUNEDOWN（返回 `UNSUPPORTED_RESOURCE`）

**默认映射：**

| 键 | 功能 |
|---|---|
| SEEKLEFT | 上一首 |
| SEEKRIGHT | 下一首 |
| PLAY_PAUSE | 播放/暂停 |

数字键 1 固定回首页。已配置仪表的数字键优先选组，其余键按 `KeyMap` 处理。OK 和 PLAY_PAUSE 可能对应同一个物理键，`CommandRouter` 在 200 毫秒内仅对别名事件去重，不吞同一个键的连续短按。

### 7.3 软键

**已实车验证有效。** 按压回调走单独通道：

```
Show.softButtons  ← 下发
OnButtonPress { buttonName: CUSTOM_BUTTON, customButtonID: 9001 }  ← 回调
```

不走 `OnCommand`，也不在物理键表里，`CommandRouter.handleSoftButton()` 单独处理。

底栏共 4 格：

| 位置 | 内容 |
| --- | --- |
| 第 1 格 | 播放或暂停，9001 |
| 第 2 格 | 智能首页混合状态切换导航优先，双面仪表交换主辅面，其余显示短横线，9002 |
| 第 3 格 | 计时，9003 |
| 第 4 格 | 车机「更多」 |


## 八、踩过的坑

### 8.1 车机发现不了 App

**原因**：缺 `MultiplexTransportConfig`。

```java
builder.setTransportType(new MultiplexTransportConfig(ctx, APP_ID));
```

### 8.2 启动时出现两个相同图标

先核对当前用户与应用分身，再按第 8.21 节处理。若进程实际崩溃，查看 `FATAL EXCEPTION`。

### 8.3 画面差分

未发送的文本字段可能保留旧值。清空已有内容必须发送空串，限频与在途处理见第 4.6 节。

### 8.4 媒体时钟格：`Show.mediaClock` 与 `SetMediaClockTimer`

第 3 行右侧的媒体时钟格有两种驱动方式，二者互斥：

- **文本模式**：`Show.mediaClock` 传入按 `CLOCKTEXT4` 格式化的文本（格式见 `docs/车机能力说明.md` §3.3）。设置该字段后，此前由 `SetMediaClockTimer` 设置的自动更新会停止。本项目尚未在实车验证文本模式。
- **数值走时模式**：`SetMediaClockTimer` 的 `COUNTUP`/`COUNTDOWN`/`PAUSE`/`RESUME`/`CLEAR`，格式 `CLOCK3`（`h:mm:ss`）；项目所有时钟指令走这一条。

顶部 `SyncPlay 20:18` 是状态栏系统时钟（`statusBar` 区域），与媒体时钟格不是同一个字段。

### 8.4.1 媒体时钟格：**有**小时位，而且有**两个上限**（2026-11-27 实测 / 2026-11-30 固件分析）

`startTime.hours` 生效，车机能渲染 `1:23:45`（2026-11-27 实测）。

#### 两个上限，别混

| 层面 | 限制 | 依据 |
|---|---|---|
| **APIM 侧（`startTime` 参数）** | `hours ∈ 0~9`，`10` 起 **ABORTED** → 起点 / 倒计时时长最大 **`9:59:59`** | 2026-11-27 台架实测 |
| **车机内部走表** | 16 位字段 `0x0000~0xFFFF`，**正计时过了 `9:59:59` 还能继续走**，显示到 **`18:10:35`** | 2026-11-30 屏幕固件分析 |

固件分析给出的完整结论：

| 项目 | 值 |
|---|---|
| 字段范围 | `0x0000 ~ 0xFFFF`（16 位） |
| 显示范围 | `0:00:00 ~ 18:10:35` |
| 最大值来源 | 65535 − 100 = 65435 秒（那 100 是固件留的余量） |
| 显示格式 | **`H:MM:SS`** —— 支持小时，不是只有 `MM:SS` |
| 正计时行为 | 到 `9:59:59` 不停、不回绕，继续往上涨 |
| 倒计时行为 | 受起点限制，最长 `9:59:59` |

一句话：**「能设的」最大 `9:59:59`，「能显示的」最大 `18:10:35`。**

#### 参数层实测（2026-11-27 台架，六条 `COUNTDOWN`）

| 实测输入 | 结果 |
|---|---|
| `hours=0, minutes≤59` | SUCCESS（`mm:ss`） |
| `hours=1..9` | SUCCESS，渲染成 `h:mm:ss`（`1:23:45`） |
| **`hours=10` 及以上** | **ABORTED**（参数被拒，不是显示截断） |
| `minutes=99` / `seconds=99` | **INVALID_DATA** |
| `COUNTUP` / `COUNTDOWN` 带 `startTime` | 生效，从给定时间起表 |
| `PAUSE` / `RESUME` / `CLEAR` **带** `startTime`/`endTime` | **被拒**（这是真正必须守住的约束） |

```
{59,5,0} → ABORTED    {1,5,0} → SUCCESS    {2,0,0} → SUCCESS
{10,5,0} → ABORTED    {5,5,0} → SUCCESS    {9,59,59} → SUCCESS  ← 参数天花板
```

测量参数范围须用 `COUNTUP`/`COUNTDOWN` 带 `startTime`；`PAUSE` 带 `startTime` 会被拒，与 `hours` 取值无关。

#### 对实现的影响

1. **ETA 仍借 mm:ss 位**：这是**保留的**设计（`StartTime(0,16,21)` → 渲染 `16:21`），
   与"有没有小时位"无关 —— ETA 要的是"到达时刻"，不是"时长"。
   代价是同一格有两种语义，靠「有没有小时段」区分。
2. **倒计时上限 = `9:59:59`**：界面「时 / 分 / 秒」三个滚轮，小时压到 0~9。
3. **正计时可以一直走到 `18:10:35`**：车机那侧会继续涨。
   本地预览目前夹在 `99:59:59`（`ClockInstruction.MAX_SECONDS`），**比车机宽** ——
   建议改成 65435 与实车对齐（未改，见 `docs/todo.md` §5.4）。
4. **跨 FULL 重投一个 > `9:59:59` 的正计时会"倒退"**：`ClockRpc.time()` 参数层只能发到
   35999，所以车机上会看到读数跳回 `9:59:59` 再继续涨。这是 APIM 层的硬限制，绕不过去。

**所有 `StartTime` 的唯一出口仍是 `display/ClockRpc.time(h,m,s)`**：
分 / 秒归一到 0~59，**总秒数夹到 35999（`9:59:59`）** —— 注意这是**参数层**的夹取，
不要因为"显示能到 18:10:35"就把它改成 65435，那样 `hours=18` 会被车机 ABORTED。
`ClockRpc.freezeLiteral(hh,mm)` 是 ETA 借位的专用入口，不走时长换算。

### 8.5 `mediaTrack` 两屏共用

只有一个值，不能给两屏设不同的。这是硬限制。

### 8.6 高德广播协议手机版不发

`AUTONAVI_STANDARD_BROADCAST_SEND` 是**车机版**的接口。手机版即使收到握手也不发。

**必须走 AmapLink（AIDL）这条路。**

### 8.7 高德进程不在时 bindService 返回 false

`AmapLinkService` 必须先让高德运行起来才能绑上。前几次失败是正常的，需要重试。

### 8.8 断连后车机搜不到 App

**根因**：`ACL_CONNECTED` 时 `SdlService` 里 `if (proxy == null)` 短路，因为 proxy 对象还在（只是失连）。

**修法**：蓝牙重连时带 `EXTRA_FORCE_RESET` 标记，强制 `resetProxy()`。

### 8.9 PowerShell 修改文件会加 BOM

会导致 Java 编译报错 `非法字符: '\ufeff'`。

**修法**：
```powershell
[System.IO.File]::WriteAllText($f, $c, (New-Object System.Text.UTF8Encoding $false))
```

### 8.10 导航结束信号被节流丢弃（重要）

**现象**：导航结束后，车机界面卡在最后一条导航指令，必须等下一次音乐通知才刷新。

**根因**：`AmapLinkClient.dispatch()` 有 2 秒节流：

```java
if (now - lastDispatchAt < 2000) return;   // 直接丢弃
```

导航刚结束时，如果距上次推送不到 2 秒，**「清空」信号被直接扔掉**。

**修法**：关键事件强制推送。

```java
case 100:
case 200:
    nav.clear();
    criticalEvent = true;    // 标记
    return true;

// 推送时
if (changed) {
    dispatch(criticalEvent);   // 关键事件绕过节流
    criticalEvent = false;
}
```

### 8.11 导航静默

停车时可能没有新推送，探活和长超时分别处理。见第 8.28 节。

### 8.12 进度与换曲

轮询进度时保持当前曲目的歌词任务，重复加载会导致旧请求结果失效。见第 4.5.5 节。

### 8.13 中文混排的字符画对不齐

**问题**：用 `+---+---+` 画边框时，中文占 2 格、英文占 1 格，但等宽字体下渲染宽度不精确，右边界永远参差。

**尝试过但失败的方案**：
- 按「中文=2、英文=1」计算填充 → 字体渲染不精确
- 用 `\t` 制表符 → 不可控

**最终方案**：**放弃字符画，改用真实 Android 布局。**

用 `FrameLayout` + 固定宽高的蓝色画布，每个文字元素用 `TextView` 绝对定位。这样：

- 不受字符宽度影响
- 可以精确控制字体、字号、颜色
- 沉浸感更好

### 8.14 预览依赖 `doShow()` 的副作用（重要）

**两次踩同一个坑。**

**第一次**：`softKey1`（软键文字）只在 `doShow()` 里赋值。
`doShow()` 需要 proxy 存在且 HMI 是 FULL 才执行，没连车机时它不跑，
字段一直是 `null`，预览里那一格就显示成 `—`。

**第二次**：`trackKind`（track 装的是歌曲还是导航）同样只在 `doShow()` 里赋值。
没连车机时一直是初始值 `NONE`，于是 `statusPrefix()` 返回空串，
**预览里 track 行完全没有状态指示符**。

**根因**：预览读的状态是「上次真正发出去时的快照」，而不是「如果现在发会是什么」。

**规则**：凡是预览要用的数据，必须能**独立于发送流程实时计算**。

```java
// ✅ 正确：实时算
public String getSoftKey1() { return playingNow() ? "⏸" : "▶"; }

public TrackKind getTrackKind() {
    switch (currentState()) { ... }     // 按当前状态推导
}

// ❌ 错误：读 doShow 的副作用
private String softKey1;                // 只在 doShow 里赋值
private TrackKind trackKind;            // 同上
```

### 8.15 纯 ASCII 歌词永远不换行（重要）

**症状**：德语/英语/罗马音歌词只显示一行，第二行永远空着。

**根因**：`splitAt()` 原本按「第 n 个**汉字**」找切点：

```java
for (int i = 0; i < s.length(); i++) {
    if (isWideChar(s.charAt(i))) {
        count++;
        if (count > n) { target = i; break; }
    }
}
if (target < 0) return s;      // ← 纯 ASCII 文本永远走这里
```

纯 ASCII 文本一个汉字都没有，`count` 从不增加，`target` 保持 `-1`，
直接返回整串。调用方拿到 `out[0] = 整串`、`out[1] = substring(整串长度)` = 空串。

中文歌词不会暴露这个问题，因为汉字能被正确计数。

**修复**：宽度统一改成**半角单位**（汉字 2、ASCII 1），
切点按「半角宽度 n」定位，一行容量 14 半角。

```java
// Lrc.widthOf()  —— 汉字 2、ASCII 1
// Lrc.paged()    —— 按半角宽度切段
// StateRenderer.splitAt() —— 按半角宽度找切点，优先空格处断开
```

排版按 14 个半角格计算，汉字占两格。

### 8.16 OK 键与 PLAY_PAUSE 是同一个物理键

本车按一次 OK，会收到**两条**通知：

```
OnButtonPress { OK, SHORT }
OnButtonPress { PLAY_PAUSE, SHORT }
```

`CommandRouter` 只合并 200 毫秒内来自同一物理键的不同别名（`OK` 与 `PLAY_PAUSE`）。未绑定的按键不参与判断，快速连按同一个键仍会逐次处理。

### 8.17 网易云搜歌词不能用截断后的歌名

**症状**：搜唐朝乐队的《天堂》，拿到了另一个歌手《天堂》的歌词。

**根因**：为了处理「歌名（中文名）」这类括号，曾把括号剥掉再搜。
但括号里往往正是区分度最高的信息（译名/出处/版本），剥掉等于自废武功。
剥完的 `天堂` 和无数同名歌撞车，时长又接近，打分选了错的。

**修复**：

- 缓存身份用**原始完整标题**（不做任何剥离）
- 网易云搜索也用**完整标题**
- 剥括号只在 lrclib 精确匹配那一级使用（那边是精确匹配，剥了才有意义）
- 打分加严：整串完全一致 +140，歌手对不上 −50，完全不沾边 −60

### 8.18 车机字库不认任何指示符（重要）

**症状**：`⧗` / `▶` / `⏸` / 八方向箭头，在车机上全部渲染成一个「·」。

**结论**：SYNC 1.1 / MFD4 的点阵字库极小，装饰性符号基本没有。

**处理**：所有指示符集中到 `Glyphs` 类，用 `ENABLED` 一个开关整体控制。
关掉时退回汉字兜底：

| 位置 | 开着 | 关掉 |
|---|---|---|
| mediaTrack 前缀（计时器） | `⧗` | 空 |
| mediaTrack 前缀（歌曲） | `▶` / `⏸` | 空 |
| mediaTrack 前缀（导航） | `↖` 等箭头 | 空 |
| 软键第 1 格 | `▶` / `⏸` | **`播放` / `暂停`** |
| 空软键占位 | `—` | 空格 |

软键第 1 格必须留文字，否则按钮变空白，人都不知道该点哪。

**下一步**：用主界面的「字符测试」按钮逐组探测，找出车机真正有字形的字符，
再决定 `Glyphs.ENABLED` 要不要打开、具体保留哪些。

> ⚠ 2026-11-22 备注：**「字符测试」按钮和 `CharProbe` 已在 `130d078` 移除**
> （调试功能清理）。下面的结论是当时实测得到的，仍然有效；
> 若哪天还要复测，得先把 `CharProbe` 加回来。

#### 8.18.1 关于「另一套编码」——日语字符的几种可能

Unicode 把所有文字统一到一个码位空间，但**车机字库是按某套旧编码的子集做的**。
所以「同一个字」在 Unicode 里可能有多个码位，落在不同编码区，字形有无也不一样。
能试的方向：

| 方向 | 码位区间 | 说明 |
|---|---|---|
| **平假名 / 片假名** | U+3040–30FF | 来自 JIS X 0208。**GB2312 第 4、5 区就有这些字**，若车机字库按 GB2312 建，理论上应该有字形 —— 这是最可能意外成功的一组 |
| **半角片假名** | U+FF61–FF9F | 来自 JIS X 0201，**GB2312 里没有**，GBK 才补。若车机只做到 GB2312，这组会全灭而全角假名正常，能反推字库范围 |
| **全角 ASCII** | U+FF01–FF5E | 同样来自 JIS X 0208，与半角 ASCII 是两套独立码位 |
| **CJK 兼容表意文字** | U+F900–FAFF | 是「同一个汉字的另一个码位」。老字库按 Big5 / KS X 1001 建表时，某些汉字只存在于兼容区 |
| **日文汉字** | U+4E00+ | 与中文共享码位。只要中文能显示，日文汉字通常也能 —— 不需要另找编码 |
| **罗马字** | ASCII | 最终兜底。`TitleNorm` 已对日文歌名做罗马音转换 |

`CharProbe` 里第 4~9 组就是照这个思路排的：先试全角假名，再试半角假名，
再试兼容表意文字，最后用统一的 CJK 汉字对照。

### 8.19 车机卡在「连接中」且再也连不上（重要）

**症状**：上车后车机主动连 SyncPlay，此时手机 App 没起来 → 车机停在「连接中」。
之后再把 App 打开也连不上，只能到车机上删掉应用重新添加。

**根因**（来自 SDL 官方文档 *Establishing a Transport*）：

车机只有在蓝牙 A2DP + HFP 连上后的**一个很短窗口**内才会去连 SDL 的 RFCOMM 通道：

| 场景 | RouterService 前台保持 |
|---|---|
| 从没见过这台车机 | 约 10 秒 |
| 见过但从未连通 | 立即退后台 |
| 成功连过 | 约 20 秒 |

窗口内没连上，RouterService 退到后台等系统回收，**而车机不会再回头连**。
手机侧 proxy 却一直在等车机发起连接 —— 双方互相等，谁都不动。

**修法（按官方链路重做，不是自己造轮子）**：

1. **`SdlRouterService`** —— 继承库的 `SdlRouterService`（类名必须与基类同名，见 §8.21），
   Manifest 里声明
   action `com.smartdevicelink.router.service`。
   它才是负责监听 RFCOMM、注册 SDP 记录、让车机「发现本应用」的那一层。
   没有它，车机端根本不知道手机上有 SDL 应用。
2. **`SdlReceiver`** —— 继承库的 `SdlBroadcastReceiver`，实现
   `defineLocalSdlRouterClass()` 和 `onSdlEnabled()`。
   官方 receiver 监听三个事件，我们自写的 BootReceiver 只监听了第一个：

   | 事件 | 作用 |
   |---|---|
   | `ACL_CONNECTED` | 唤起 RouterService 开始监听 |
   | `sdl.router.startservice` | **RouterService 反过来唤醒应用进程** ← 这条之前完全没有 |
   | `USB_ACCESSORY_ATTACHED` | USB 传输（本车用不到） |

3. **`queryForConnectedService()`** —— 官方给的「应用后启动」补连接手段。
   现在**只在 `MainActivity.onCreate` 调一次**（2026-12-01 起，与官方示例位置一致）。
   上车时应用不在 → 车机放弃 → 用户后来才打开应用，这一问能让 RouterService
   重新挂起来。官方也注明：**车机端还得重新做一次 SDP 查询**才感知得到，这一步不受应用控制。

   > 曾经在 `SyncGlanceApp.onCreate` 里也调一次（想覆盖「应用因广播被拉起、界面没开」的场景），
   > 2026-12-01 已删除：蓝牙已连接而 Router 还没起来时，这个调用会让库的 `SdlDeviceListener`
   > 在主进程开临时 RFCOMM socket 抢走车机的第一次连接。见
   > [连接可靠性排查.md](连接可靠性排查.md) 第 13 节。

   > ⚠ **不要放回 `BootReceiver` 里**（曾经放过）。广播的 context 是
   > `ReceiverRestrictedContext`，库会拿它 `bindService` → `ReceiverCallNotAllowedException`
   > → 进程闪退（2026-11-21 实车崩过两次）。只有 Application / Activity 的 context 才安全。

4. **`BootReceiver` 不直接启动 `SdlService`**。车机连通 Router 后，由 `SdlReceiver.onSdlEnabled` 启动服务。过早创建 `SdlManager` 可能导致注册失败，见[连接可靠性排查](连接可靠性排查.md)。

5. **两个接收器的分工**

   | receiver | 声明 `ACL_CONNECTED` | 收到后做什么 |
   |---|---|---|
   | `SdlReceiver`（继承库的 `SdlBroadcastReceiver`） | ✅ | **由库代码拉起 Router**（`wakeUpRouterService()` → `startForegroundService(RouterService)`）；车机连通后再回调 `onSdlEnabled` → 拉起 `SdlService`（API 31+ 发 Router 递来的 PendingIntent，见本节第 6 条） |
   | `BootReceiver` | ✅ | 记录唤醒来源，维护蓝牙设备白名单，按设置执行 Router 预热及停车位置记录。 |

6. **`onSdlEnabled` 逐句照抄官方示例（2026-11-29）**

   现在这个方法和官方
   [`hello_sdl_android/SdlReceiver.java`](https://github.com/smartdevicelink/sdl_java_suite/blob/master/android/hello_sdl_android/src/main/java/com/sdl/hellosdlandroid/SdlReceiver.java)
   的 `onSdlEnabled` 一字不差（只把 `printStackTrace` 换成 `Log2`）：

   ```java
   intent.setClass(context, SdlService.class);        // ← 官方示例的第一行

   if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
       PendingIntent pi = (PendingIntent) intent
               .getParcelableExtra(TransportConstants.PENDING_INTENT_EXTRA);
       if (pi != null) {
           if (SDK >= 34 && !AndroidTools.hasForegroundServiceTypePermission(context)) return;
           pi.send(context, 0, intent);
       }
   } else {
       SDK >= O ? startForegroundService(intent) : startService(intent);
   }
   ```

   **★ `setClass` 不能漏。** 库建 PendingIntent 时用的是空的 `new Intent()` +
   `FLAG_MUTABLE | Intent.FILL_IN_COMPONENT`（`0x02000008`），它故意什么都不带，
   等着 `send()` 的 fillIn 从调用方取 component。漏了它就是「只有包名」的服务启动
   → system_server 报 `not found`，而且**这个失败不回传给发送方**，
   `send()` 照样正常返回 —— 2026-11-21 ~ 11-24 的三次误判全出在这里。

   **注意官方 31+ 分支里 `pi == null` 时什么都不做**，没有兜底启动。
   以前的「先发 PI 再 `startSelf()`」双路会掩盖 PI 自己的失败，
   这就是 11-24 误判的直接原因。完整复盘见
   [sdl生命周期-场景对照.md](sdl生命周期-场景对照.md) 注②。

   **同一轮删掉的 `wakeRouter()`**：它原本在 `onSdlEnabled` 开头调一次，
   想让 Router"重新进前台窗口"。加它的依据是没有同步 adb 日志时的实车推测；
   删掉之后台架（SYNC 模块 + adb 同时连）实测一次到 FULL、零秒失败，说明它是多余的
   —— `onSdlEnabled` 触发时 Router 必然已在前台，那条广播就是它自己发的。

### 8.20 应用名

手机显示名、车机注册名和短名均为 SyncPlay。注册名参与策略匹配，不随界面调整改名。

### 8.21 应用分身抢启动（本机特有，非代码问题）

**症状**：点图标弹「选择要使用的应用程序」，两个一模一样的图标；
或者主界面看着正常但 `SdlService` 根本没起来。

部分手机会在安装时自动生成分身，导致 `am start` 落到 `ResolverActivity`。安装后核实用户空间和副本用途，只在确认可以删除该空间的数据后清理。见[装机指南](device-connection.md)。

---

### 8.22 成品歌词的分隔符不能用控制字符

**现象**：`SyncLyric` 最初用 `\u0001` 做「一屏两行」的分隔符，单测直接失败
（`每屏必须是两行 expected:<2> but was:<1>`）。

**原因**：`Lrc.parse()` 对每行文本做了 `trim()`，而 `String.trim()`
会删掉所有 **≤ U+0020** 的字符 —— 第二行为空时，行尾的 `\u0001` 被无声吃掉，
「成品」与「原始 LRC」再也分不出来。

**解决**：分隔符改成 **U+241F（␟ SYMBOL FOR UNIT SEPARATOR）**：
码位远高于空白、不会被 trim、肉眼可辨、不会出现在歌词里。

> 教训：凡是「写进文本文件再解析回来」的标记，都要考虑解析端会不会 `trim()`。

### 8.23 两个 kuromoji jar 带的许可文件重名，AGP 8 直接构建失败

**现象**：

```
2 files found with path 'META-INF/CONTRIBUTORS.md' from inputs:
  kuromoji-ipadic-0.9.0.jar
  kuromoji-core-0.9.0.jar
```

**原因**：`kuromoji-ipadic` 传递依赖 `kuromoji-core`，两个 jar 各带一份
`META-INF/CONTRIBUTORS.md` 和 `META-INF/LICENSE.md`。AGP 8 遇到重名资源
不再「后者覆盖」，而是直接失败。

**解决**：`app/build.gradle.kts` 里加 `packaging.resources.pickFirsts`，
只保留第一份。两个文件**哈希完全一致**，取哪份都一样；
许可文件仍留在 APK 里，不破坏 Apache-2.0 的声明要求
（`NOTICE.md` 只有 ipadic 带，不冲突，会自动保留）。

### 8.24 串烧歌词取成了其中一首单曲

**现象**：放《艳舞台+烈焰红唇(Live)》（311 秒串烧），车机上显示的是 227 秒录音室版
《烈焰红唇》的歌词。日志：

```
[Lyric] 网易云选中 id=120869 《烈焰红唇》 梅艳芳 score=60
```

**根因**（三条，都在电脑上复现验证过）：

1. **串烧名被当成"标题包含"而加分**：`wantMain.contains(cMain)` 给 +40，
   它分不清「同一首歌的另一种写法」和「串烧里的一个片段」。
2. **时长差 84 秒只扣 40 分**：`40 + 60 − 40 = 60`，还是正分。
3. **采纳门槛是 `score > 0`**：没有及格线。而网易云搜索结果里**根本没有这首串烧**
   （单独搜「艳舞台」也搜不到），lrclib 也无结果，没有第二道校验能纠正。

**解决**（三管齐下，详见 `docs/design.md` §3.2.4 / §3.2.5）：

- 用 `METADATA_KEY_MEDIA_ID` 直取 —— 网易云给的 mediaId 就是 song id，反查校验通过后 100% 命中
- 串烧必须整串覆盖，只覆盖一段直接淘汰
- 改成档位 + 硬门槛（时长、歌手），不再算加权总分
- 新增 `NeteaseLyricTest` 锁住 4 组串烧判定用例

### 8.25 车机会自己从第 2 屏跳回第 1 屏

**现象**：把歌词放在第 2 屏（`mainField3/4`）后，歌词显示几秒就消失，
画面回到第 1 屏的歌名/歌手。

**原因**：不是我们发的 `Show`（`Show` 是覆盖式写入），是**车机自己的行为** ——
停在第 2 屏一段时间后自动跳回第 1 屏。

**解决**：把"需要持续看"的内容放第 1 屏。仅歌曲模式：
有歌词时第 1 屏给歌词、第 2 屏给歌名/歌手；没歌词时反过来（没有要一直看的东西）。
导航+歌曲模式保持导航在第 1 屏（开车时导航比歌词更不能丢）。

### 8.26 RouterService 不启动是正常的，不要为了状态显示去拉起它

**背景**：通知栏要显示 Router 状态（正文里的 `Router listening` 等），需要知道 Router 活不活。

> 2026-11-22 通知曾短暂移除、当晚恢复。`routerAlive` 现在有三处用途：
> 通知正文（`Router listening` / `Registering` / `Waiting for Router`）、
> 日志，以及**秒失败判定**（`RouterAlive=false` 基本等于「Router 还没就绪」）。
> 见 `docs/连接可靠性排查.md` §11.3。

**踩过的误区**：以为 Router 会一直常驻、或者需要主动拉起它。
实测（手动 `am startservice` 后观察）：

```
* ServiceRecord{... .receiver.SyncRouterService
    createTime=-6m19s812ms  startRequested=true}
进程：com.smartdevicelink.router  还在跑
```

无车机连接时 Router **并没有主动关闭**，只是退到后台等系统回收（至少活 6 分钟）。

**真相**：车机是主动方，手机端从不发起连接。

```
① 蓝牙音频连接建立（A2DP/HFP，跟 SDL 无关）
② Android 发 ACL_CONNECTED → ③ 拉起 RouterService
④ Router 注册 SDP + 监听 RFCOMM → ⑤ 车机 SDP 发现 + RFCOMM 连接
⑥ 多路复用给 SdlService → SdlManager → RAI
```

Router 进程存活不能证明 AppLink 已连接。界面是否可交互由本次会话的 HMI 状态决定。

「预热 Router」默认关闭。开启后可在蓝牙连接时提前准备 Router，不直接发起应用注册。服务启动后快速失败的有限重试详见[系统设计](design.md)。

### 8.27 高德连接恢复

`AmapLinkClient` 每轮最多尝试 8 次，失败后逐步延长间隔，单次间隔最多 15 秒。连续失败合并记录。排查时先确认高德已运行，再从手机端手动重连，避免反复切换前后台。

### 8.28 导航数据过期判断

高德按导航状态变化推送。停车或匀速直行期间可能长时间没有新数据。收到明确的到达或结束信号时立即退出导航，其余情况按下图判断。

```text
数据停 10 秒（Navigation.STALE_MS）？
  ├─ 否 → 什么都不做
  └─ 是 → 探活 AmapLinkClient.isLinkAliveNow()
           ├─ binder 已死（高德没了）        → 立即降级
           ├─ 活着 + 已停 < 180 秒           → 保持导航画面（停车/直行）
           └─ 活着 + 已停 ≥ 180 秒           → 降级（导航结束了但高德没退）
```

**为什么这么分**：

| 情况 | 高德进程 | 判据 |
|---|---|---|
| 停车 / 匀速直行（**还在导航**） | 活着 | 探活通过 → 保持 |
| 高德闪退 / 被划掉 | **死了** | binder 死 → 立即降级，不用等 |
| 导航结束但高德没退出 | 活着 | 探活查不出来 → 只能靠 180 秒超时兜底 |

**为什么 180 秒不能省**：`isBinderAlive()` 只能回答「高德进程还在吗」，
回答不了「它还在导航吗」。用户点了"退出导航"但高德进程没死时，
binder 一直是活的 —— 没有超时兜底，屏幕会永远停在最后一条转向指令上。

**开销**：`isBinderAlive()` 是 binder 驱动层的**本地**状态查询，不唤醒高德、
不产生 IPC；且只在数据已超时之后才调，不是每轮都探。所以每 2 秒一次的检查里，
绝大多数时候连探活都不会执行。日志也只在**真正降级**时打一条，
保持画面时完全静默（否则停车时每 2 秒刷屏）。

**验证方法**：导航中停在原地 >10 秒 → 屏幕应保持不动；
退出高德 → 应立即降级；停满 3 分钟 → 应降级。

## 九、界面规范

### 9.1 页面与入口

首页点车图或「查看车辆详情」打开车辆详情。右上角「信息」进入预览、仪表编辑、性能面板和通讯日志，右上角再进入设置。首页遥测卡独立进入实时参数与记录。手机路径见[使用指南](SyncPlay-NXT.md)。

### 9.2 预览和样式

`MfdPreviewView` 按 16∶9 自绘。信息页显示实时状态，按内容显示第二屏。编辑器使用示例值，可点按组件编辑。信息页的仪表入口、固定首页和可编辑组共用 `home_tile`。固定首页右侧标「固定」，无点击动作。应用主题支持浅色、深色和跟随系统。


### 9.5 屏宽实测（实车照片测量，2026-11）

> 依据：一张实车 MFD4 屏照片（`P_20260812_211327.jpg`），屏上显示
> `这是第一行文字` / `这是第二行文字` / `这是轨…` / `更多…`

**结论：正文一行 = 7 个汉字。**

| 实测项 | 结果 |
|---|---|
| 正文行能放的汉字数 | **7 个**（`这是第一行文字` 正好 7 字占满） |
| 正文行放 8 字时 | 截断成 6 字 + `…`（`这是轨…` = 3 字 + 省略号，说明余量不足 2 字时更早截） |
| 居中区可用宽度 | 约等于 7 个全角汉字 |
| 左右两侧 | 左侧有 SYNC 图标条（约 1 个汉字宽），右侧有滚动条（约半个汉字宽） |
| 标题栏 | 可见宽度比正文小，使用短名 SyncPlay |
| 底栏软键 | `更多…` 占一格，说明**软键槽位是固定几格均分**，不是按内容自适应 |

**对代码的直接影响：**

- `StateRenderer.LINE_CHARS` / `ScreenPreviewView.LINE_CHARS` 取 **7** 是对的
- 罗马音一旦展开成 `shi a wa se na`（11 字符），**必然溢出**，会被截成 `...`
- 底栏那几个「音乐 / 导航 / 计时 / 更多」是**车机自己的固定菜单**，
  不是我们 `Show.softButtons` 画出来的 —— 我们的软键是另一格

**软键实测（同批验证）：**

```
18:45:08.428 OnButtonPress {buttonName: CUSTOM_BUTTON, customButtonID: 9001}
```

- `Show.softButtons` 在 SYNC 1.1 / MFD4 上**有效**，按压回调正常
- 之前文档标的「⚠️ 尚未实测」可以划掉了
- 回调走 `OnButtonPress{CUSTOM_BUTTON, customButtonID}`，不进 `OnCommand`

---

## 十、实测数据

### 9.1 车机能力清单

```json
{
  "displayType": "MFD4",
  "sdlVersion": "2.1",
  "systemSoftwareVersion": "5.11",
  "syncMsgVersion": "2.0.0",
  "vehicleType": { "make": "Ford", "modelYear": "2015", "model": "C346A FOCUS CHINA" },
  "language": "ZH-CN",
  "hmiDisplayLanguage": "ZH-CN",
  "graphicSupported": false,
  "mediaClockFormats": ["CLOCK3", "CLOCKTEXT4"],
  "textFields": "16 个，width 全是 40（scrollableMessageBody 是 200）",
  "buttonCapabilities": "15 个（OK/SEEKLEFT/SEEKRIGHT/PRESET_0~9/PLAY_PAUSE×2）",
  "softButtonCapabilities": "1 个（只支持短按，imageSupported=true）",
  "presetBankCapabilities": { "onScreenPresetsAvailable": false },
  "speechCapabilities": ["TEXT", "PRE_RECORDED", "SILENCE", "LHPLUS_PHONEMES"],
  "hmiZoneCapabilities": ["FRONT"]
}
```

> ⚠️ 早期文档记的 `language: EN-GB` 是错的，实测是 **ZH-CN**。
> 因为车机语言是中文，`SetGlobalProperties` 的 helpPrompt 之类也应该用中文。

### 9.2 策略表放行情况

| RPC | 允许的 HMI 等级 |
|---|---|
| Show / AddCommand / SubscribeButton | BACKGROUND, LIMITED, FULL |
| SetMediaClockTimer | BACKGROUND, LIMITED, FULL |
| **ScrollableMessage / Slider** | **仅 FULL** |
| Speak / Alert / PerformInteraction | LIMITED, FULL |
| 车辆读取与诊断 | 此表仅为一次授权样本。当前会话以权限通知为准，逐参数校验。 |

### 9.3 验证过的功能

| 功能 | 结果 |
|---|---|
| 车机发现 App | ✅ |
| 双屏四行显示 | ✅ |
| 菜单、语音和按键 | 可用项按会话授权、仪表配置及注册结果确定 |
| 计时器正/倒计时 | ✅ |
| 高德导航数据（转向/距离/路名/ETA） | ✅ |
| 歌词显示 | ✅ |
| 假名转罗马音 | ✅ |
| **`Show.softButtons` 软键 + 回调** | ✅ 实车验证（`CUSTOM_BUTTON` id=9001） |
| **`OnLockScreenStatus` 通知** | ✅ 收到（`showLockScreen: OFF/OPTIONAL/REQUIRED`） |
| **`OnDriverDistraction` 通知** | ✅ 收到（`DD_ON` / `DD_OFF`） |
| 车辆数据与 ReadDID | 按车型、权限和运行条件验证，详见[车辆数据接口](车辆数据接口.md) |
| GetDTCs | 健康报告处于设计阶段 |

---

## 十一、参考资料

### 10.1 官方文档

- Ford《AppLink Android Developers Guide 1.6.0》
- [AmapLinkClient API](https://lbs.amap.com/api/aiot-sdk/guide/strong-ties/amaplinkclient-api)
- [iOS AMap IPC Link Kit](https://lbs.amap.com/api/aiot-sdk/guide/strong-ties/amap-ipc-link-kit)
- [IPC Link ErrorCode](https://lbs.amap.com/api/aiot-sdk/guide/strong-ties/ipcLlink-errorcode)
- [lrclib API 文档](https://lrclib.net/docs)

### 10.2 开源参考

- [hypercar](https://github.com/fw867/hypercar) —— AmapLink 逆向实现，本文档的导航部分主要参考
- [Navi-Link](https://github.com/shuhao1022/Navi-Link) —— 高德广播方案（车机版可用）
- [sdl_android](https://github.com/smartdevicelink/sdl_android) —— SDL 官方 SDK

### 10.3 本地存档

| 路径 | 内容 |
|---|---|
| `<资料目录>\syncdev\knowledge\` | 协议参考、构建指南、踩坑记录 |
| `<资料目录>\SyncFirmware\03-策略表与车辆数据.md` | 车辆数据封锁的完整证据链 |
| `<资料目录>\syncdev\references\hypercar\` | AmapLink 参考实现 |
| `<资料目录>\syncdev\SyncGlance-待办总表.md` | 完整待办清单 |
| `<工程目录>\` | 项目源码 |

> 原文档里写的是本机绝对路径，已换成占位符。

---

## 十二、构建与部署

### 构建与安装

见[开发速查](开发速查.md#构建与版本核对)、[设备连接](device-connection.md)和[发布签名](签名.md)。仅当目标设备确实产生额外应用副本时，才需要处理对应用户空间。卸载会移除该空间的应用数据。

## 十三、已知限制

- 车机可见宽度和字符集有限。上下滚动可能自动返回主面，应用没有滚动通知。
- 车辆读取受权限、RPM 预检、车型配置与诊断时延影响。支持 AppLink 不保证能读所有字段。驾驶锁屏使用 SDK 默认页，开关默认关闭。
- 歌词依赖来源、曲目版本和服务可用性。无匹配时保留曲目信息。长时间暂停会退出歌曲状态。
- 蓝牙重连不保证 AppLink 自动恢复。检查车机查找、Router 和 HMI 日志。


## 十四、上车测试清单

### 14.1 基础连接

- [ ] 蓝牙连上 SYNC，App 自动启动
- [ ] 车机应用列表显示 SyncPlay
- [ ] 标题栏显示 **SyncPlay**（不截断）
- [ ] 车机选中 App 后，手机端状态变成 `已连接(FULL)`
- [ ] **通知栏状态是否跟着变**：`Waiting for connection (…)` → `Connecting through SDL (…)`
      → `Connected through SDL (FULL: PLY)`，格式见 `docs/通知移除与存活权衡.md` §12.3
- [ ] **断开后通知是否随服务一起消失**（官方语义：通知寿命 = 服务寿命）
- [ ] 日志里能看到 `【进程被拉起】` 或 `【进程已运行】收到` + 广播名，
      确认是被什么拉起的（2026-11-22 起替代旧的「启动来源」措辞）

### 14.2 断连重连（重点）

- [ ] 蓝牙断开 → 再连上 → 车机能重新搜到 App（**不用手动点重置**）
- [ ] 连蓝牙耳机（非 SYNC 设备）不会误触发服务启动

> 这是 §8.8 修复的核心问题，必须验证。

### 14.3 导航

- [ ] 高德导航开始后检查指令。必要时在「设置」使用「重新连接高德」。
- [ ] 点「回家」→ 高德开始导航 → 车机显示导航
- [ ] 车机第 1 屏显示 `右转 145 m` / `动力二街`
- [ ] 车机第 2 屏显示 `预计22:13到达` / `23.0 km`
- [ ] mediaTrack 显示剩余距离
- [ ] **第 3 行右侧显示**ETA 时刻 `22:13` **并停住不走秒**
- [ ] **ETA 用 mm:ss 位承载**：到达 `16:21` 发的是 `StartTime(0,16,21)`，不是 `(16,21,0)`
- [ ] 正常结束导航时回到空闲或音乐状态
- [ ] 结束导航 → **10 秒内**车机自动回到空闲模式

### 14.4 音乐

- [ ] 播放有歌词的网易云歌曲，第一屏歌词自动折行，第二屏显示歌名与歌手。
- [ ] **纯英文/德语歌词也能折行**（不能只有一行）
- [ ] mediaTrack 显示歌名，第一软键随播放状态切换文字
- [ ] 第 3 行右侧显示播放进度在**走动**
- [ ] **不打开信息页（预览页）时，歌词也会自动滚动**（§8 心跳修复）
- [ ] 无歌词的歌 → 第 2 屏显示「无歌词信息」
- [ ] 日文歌名/歌词 → 显示成**词级**罗马音（如 `kimi ga ireba`，不是 `ki mi ga i re ba`）
- [ ] 独立助词处理正确：`私 は 学生 です` → `私 wa 学生 desu`
- [ ] 送假名不空格：`新しい` → `新shii`
- [ ] 片假名歌名整段大写：`カラオケ` → `KARAOKE`
- [ ] 第一屏歌词按可见宽度折行翻页
- [ ] **折行不切断单词**：长词（如片假名外来语）不会被劈成两半
- [ ] **翻页时每屏停留时间与字数成正比**：宽屏停得久、窄屏停得短
- [ ] 极窄的一屏（剩两三个字）是否来得及显示（≤1 秒会一闪而过，属已知取舍）
- [ ] 暂停超过 60 秒 → 自动回到欢迎页
- [ ] 从下拉栏划掉网易云媒体控件 → 自动回到欢迎页

### 14.5 导航 + 歌曲

- [ ] 状态显示 `导航 + 歌曲`
- [ ] 第 1 屏：导航指令 + 路名
- [ ] 第 2 屏：歌词两行
- [ ] mediaTrack 显示剩余距离
- [ ] 第 3 行右侧：ETA 时刻

### 14.6 计时器

- [x] ~~正计时：走过 `59:59` 后是否继续显示 `1:00:00`~~ → 已确认有小时位
- [ ] **正计时走过 `9:59:59` 后是否继续涨到 `18:10:35`**（固件说 16 位字段，见 §8.4.1）；
      到顶后是停格还是回绕
- [x] ~~倒计时上限 `59:59:59`~~ → **参数上限是 `9:59:59`**：`hours=9` SUCCESS、`hours=10` ABORTED
      （2026-11-27 台架，见 §8.4.1）；但**运行上限**是 `18:10:35`（11-30 固件）
- [ ] 倒计时滚轮选 `5:00:00` 车机是否正常走表（小时位实车渲染确认）
- [ ] **暂停时那一格仍然显示计时值**（不能被清空）
- [ ] **倒计时到 `00:00` 后停在屏上**，点底栏「计时」键才清掉
- [ ] 暂停时读数保持不动，计时键保持高亮
- [ ] 继续 / 清零都正常
- [ ] **计时器激活时，ETA 和播放进度都让位**
- [ ] 空闲状态启动计时，右侧显示计时读数
- [ ] 失焦再回来，计时器还在走

### 14.7 菜单与按键

- [ ] 按第 7 节检查菜单。对照数字键切组、重复按键、单面和双面，确认按 1 返回。
- [ ] 检查左右切歌、同一物理键的别名去重以及自定义绑定。

### 14.8 软键

- [ ] 分别检查三格文字、按下动作、高亮与车机「更多」。单面仪表的第二软键应显示短横线。

### 14.9 日志

- [ ] 「信息」页在未连车时可预览，进入「通讯日志」检查暂停刷新、复制和清空。
- [ ] 在设置切换原始 JSON 记录，对比「上传日志」生成的附件范围，检查后取消邮件。


## 十五、快速排障

| 现象 | 检查 |
|---|---|
| 车机搜不到 App | 蓝牙配对了吗？`MultiplexTransportConfig` 加了吗？ |
| 启动时出现应用选择器 | 核对是否存在多个用户空间的安装副本 |
| 显示"等待车机选中"很久 | 车机上手动选一下 SyncPlay |
| 导航一直显示"高德地图未启动" | 高德在运行吗？有没有给"关联启动"权限 |
| 歌词一直不出来 | 日志搜 `[Lyric]`：看是「网易云选中」还是「无歌词」。前者是解析问题，后者是匹配问题 |
| 日志出现「负缓存命中，跳过网络查询」 | 之前判定过没歌词，6 小时内不再查。清 `cache/lyrics/*.none` 可强制重试 |
| 日志出现「网络异常导致无歌词，不写负缓存」 | 断网了，不会污染缓存，联网后切歌即可重试 |
| 界面卡在旧内容 | 比较手机预览、HMI 状态和 Show 响应，见[连接排查](连接可靠性排查.md) |
| 时间不显示 | 车机是否真的在 FULL 状态（看日志 `OnHMIStatus`） |
| 日文歌词还是逐字空格 | 搜 `kuromoji 初始化失败`：词库加载失败已降级；或旧缓存作祟，清 `cache/lyrics/*.sync.lrc` |
| 日志出现「成品歌词就绪」 | 正常：转写+折行已落盘，下次直接读，不用再算 |
| 日志出现「丢弃过期歌词」 | 正常：快速切歌时旧请求的结果被序号拦下 |
| 换歌瞬间第 2 屏闪一下「无歌词信息」 | 预期行为：新歌词未到前先清空，避免拿新歌进度切旧歌时间轴 |

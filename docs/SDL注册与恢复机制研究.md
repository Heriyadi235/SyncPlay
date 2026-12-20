# SDL 注册与恢复机制研究

## 当前身份与责任

保持 SyncPlay 名称和应用 ID、MEDIA、ZH_CN、现有 TTS 和语音别名。5.8.0 在传输配置中显式关闭音频输出前置要求，注册与音频检查分别验证。正式注册由 SDK 发起，不能再从业务队列补发一次。

| 事件 | 需要观察的内容 | 不应推断 |
|---|---|---|
| 创建管理器 | 期望语言、应用类型、是否配置哈希 | Builder 配置等于线上完整请求 |
| 注册响应 | 结果、实际语言、协议和屏幕 | SUCCESS 就会进 FULL |
| OnPermissionsChange | 按会话更新授权 | 有某项 RPC 就支持所有参数 |
| OnHashChange | 只记录事件和是否有值 | 收到哈希就能恢复前台 |
| OnLanguageChange | 记录语言变化 | 立即改名或重复注册 |
| OnAppInterfaceUnregistered | 注销原因 | 没收到就必定是蓝牙故障 |

## 注册变更

[5.8.0 BaseSdlManager](https://github.com/smartdevicelink/sdl_java_suite/blob/v5.8.0/base/src/main/java/com/smartdevicelink/managers/BaseSdlManager.java#L192-L237) 在语言不一致时调用 managerShouldUpdateLifecycle。返回 null 时这条路径不会发送 ChangeRegistration。保持当前策略，先记录差异。将来按车机支持语言构造更新，核实成功响应后再切换本地文案。不得同时由 SDK 和业务代码重复发送。

FordPass 的本地化名称变更不能直接套用。当前固定名称受车机策略约束。RPC 2.0 上应分别核实语言、短名称、语音别名和 TTS 的字段支持，不能仅凭有 ChangeRegistration 权限判定。

## 恢复

本车的 [RAI 响应](车机能力说明报文.txt)给出 syncMsgVersion 2.0.0、sdlVersion 2.1、resultCode SUCCESS 和 iconResumed=false。前两项分别描述 RPC 消息版本和车机软件接口版本。后两项只能确认本次注册结果和图标状态。报文没有列出已恢复的命令、子菜单、选择集或按键。

[SDL 通用 RPC 规范](https://github.com/smartdevicelink/rpc_spec/blob/master/MOBILE_API.xml)把 hashID 和 OnHashChange 标为 since 3.0。福特 RAPI 2.1B 的[注册请求](https://github.com/babynewton/smartdevicelink/blob/b39f343d99669dc27324d32919f5965310beef66/src/components/interfaces/MOBILE_API.xml#L2288-L2294)明确允许用 hashID 恢复命令、子菜单和选择集，省略时不恢复。按键订阅需单独验证。该协议定义不能证明量产车机实现了所有字段。

[OnHashChange](https://github.com/babynewton/smartdevicelink/blob/b39f343d99669dc27324d32919f5965310beef66/src/components/interfaces/MOBILE_API.xml#L4515-L4523)用于下发持久化数据的状态标识。[权限表](车机权限报文.txt)允许四个 HMI 等级接收它。确认恢复需要同一车机连续两次连接的证据，包含实际通知、下次 RAI 请求是否回传匹配值、注册结果，以及在应用重新发送前资源是否有效。RESUME_FAILED 表示哈希不匹配或数据恢复失败。仅观察到 SUCCESS、自动进入 FULL 或权限表中的通知名称均不足以确认资源恢复。

[历史代码与实测](连接恢复问题分析.md)已区分数据恢复与前台激活。固定 resumeHash 尚未建立与车机下发值之间的对应。当前阶段不改变它。后续先明确是否有真实哈希通知，验证恢复失败和资源残留，再考虑按车机及资源版本保存。服务注销、失焦、手机断开需分开记录。评估自动恢复时同时保留关机方式、人工操作时刻和 SDL Enabled 到 FULL 的间隔。

报告核对中，前缀 42baba60 的标识用于 Trace 和编解码内部标识，前缀 936DA01F 对应报告中蓝牙服务监听。不要把日志标识当成 SDP 记录。

## 注册会话状态

每次创建管理器生成独立的 RegistrationSession。STARTING 收到管理器启动确认后进入 REGISTERED。收到 FULL 可直接进入 FULL，后到的注册回复只补充档案。离开 FULL 进入 SUSPENDED，重入时沿用同一份初始化进度。

OnAppInterfaceUnregistered 使会话进入 UNREGISTERED，保留首次注销原因，关闭初始化队列并停止处理该会话的业务事件。管理器销毁时完成 CLOSED 收尾。没有注销通知也可以直接关闭。新管理器重新建立资源，权限和请求进度均不跨会话继承。

这里的资源恢复仅覆盖应用内初始化队列。车机是否自动激活应用、是否凭 resumeHash 恢复资源，需分别核对实车事件和响应。

## SDK 配置

注册配置已集中到 Sdl58Connection。保留 MEDIA、ZH_CN、原有短名称、固定恢复哈希、Multiplex 和 requiresAudioSupport=false。语音别名与 TTS 使用同一份带空格的名称。沿用项目已有的 SECURITY_OFF 自用配置，未增加 Router 信任校验。

语言不一致时 Sdl58Lifecycle 仅通知服务记录差异并返回 null。另有 SdlService.doChangeName 可显式构造 ChangeRegistration，本次查找 app/src 未发现调用方。保留该公共入口，不在自动恢复中调用。排查时分别看语言通知、SDK 回调和实际发出的 RPC。

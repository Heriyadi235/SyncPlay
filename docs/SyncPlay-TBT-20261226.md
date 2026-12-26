# SyncPlay 逐向导航 RPC 实测 · 2026-12-26

SyncPlay 2.2.1 Release（925e6af），MEDIA / ZH_CN。注册返回 displayType 为 MFD3，syncMsgVersion 为 2.0.0。均为车机自报。

13:24:16.866 收到 52 项权限。三个导航 RPC 均允许 BACKGROUND、LIMITED、FULL，用户拒绝列表为空。13:24:20.758 进入 FULL / MAIN，测试期间没有记录到降级或 OnTBTClientState。

现场观察：八步均无画面变化、无语音。以下时间为手机本地时间，耗时为两条日志的时间差。JSON 原样取自 SyncPlay 的 SDL SDK 序列化日志，未抓取蓝牙线帧。

| ID | 测试 | RPC | 请求时间 | 间隔 ms | resultCode |
|---:|---|---|---|---:|---|
| 4 | 两行文字 | ShowConstantTBT | 13:24:50.967 | 44 | UNSUPPORTED_REQUEST |
| 5 | 增加 ETA 与总距离 | ShowConstantTBT | 13:25:19.818 | 45 | UNSUPPORTED_REQUEST |
| 6 | 距离 800 / 1000 | ShowConstantTBT | 13:25:50.032 | 78 | INVALID_DATA |
| 7 | 距离 200 / 1000 | ShowConstantTBT | 13:25:54.091 | 49 | INVALID_DATA |
| 8 | 距离 200 / 1000 加测试软键 | ShowConstantTBT | 13:26:20.693 | 118 | INVALID_DATA |
| 9 | 两条转向列表 | UpdateTurnList | 13:26:24.578 | 46 | UNSUPPORTED_REQUEST |
| 10 | 转向语音 | AlertManeuver | 13:26:44.245 | 95 | UNSUPPORTED_REQUEST |
| 11 | 仅标记完成 | ShowConstantTBT | 13:27:00.959 | 183 | UNSUPPORTED_REQUEST |

## 固件排查线索

- 4、5、9、10、11 涉及三个不同 RPC，均返回 Unsupported RPC Request。可对照这些请求检查参数校验之后的分发和能力判断。仅凭响应无法确认触发条件。
- 6、7、8 均指向 .distanceToManeuver。对照 5 与 6，新增的只有距离和比例尺。检查旧版解析器对字段类型的要求，以及报错中的 name 是否来自通用校验器。不要据此认定需要补 name。
- 8 仍带距离字段，不能单独判定软键是否支持。11 没有成功的前序提醒，不能用来验证清除效果。

## #4 · 两行文字

13:24:50.967 →

```json
{"request":{"name":"ShowConstantTBT","parameters":{"navigationText2":"测试路","navigationText1":"前方右转"},"correlationID":4}}
```

13:24:51.011 ←

```json
{"response":{"name":"ShowConstantTBT","parameters":{"resultCode":"UNSUPPORTED_REQUEST","info":"Unsupported RPC Request","success":false},"correlationID":4}}
```

## #5 · 增加 ETA 与总距离

13:25:19.818 →

```json
{"request":{"name":"ShowConstantTBT","parameters":{"totalDistance":"5 km","eta":"16:25","navigationText2":"测试路","navigationText1":"前方右转"},"correlationID":5}}
```

13:25:19.863 ←

```json
{"response":{"name":"ShowConstantTBT","parameters":{"resultCode":"UNSUPPORTED_REQUEST","info":"Unsupported RPC Request","success":false},"correlationID":5}}
```

## #6 · 距离 800 / 1000

13:25:50.032 →

```json
{"request":{"name":"ShowConstantTBT","parameters":{"distanceToManeuverScale":1000,"totalDistance":"5 km","eta":"16:25","distanceToManeuver":800,"navigationText2":"测试路","navigationText1":"前方右转"},"correlationID":6}}
```

13:25:50.110 ←

```json
{"response":{"name":"ShowConstantTBT","parameters":{"resultCode":"INVALID_DATA","info":"One of the parameters in the json message is of wrong type: .distanceToManeuver: The mandatory 'name' parameter is empty.","success":false},"correlationID":6}}
```

## #7 · 距离 200 / 1000

13:25:54.091 →

```json
{"request":{"name":"ShowConstantTBT","parameters":{"distanceToManeuverScale":1000,"totalDistance":"5 km","eta":"16:25","distanceToManeuver":200,"navigationText2":"测试路","navigationText1":"前方右转"},"correlationID":7}}
```

13:25:54.140 ←

```json
{"response":{"name":"ShowConstantTBT","parameters":{"resultCode":"INVALID_DATA","info":"One of the parameters in the json message is of wrong type: .distanceToManeuver: The mandatory 'name' parameter is empty.","success":false},"correlationID":7}}
```

## #8 · 距离 200 / 1000 加测试软键

13:26:20.693 →

```json
{"request":{"name":"ShowConstantTBT","parameters":{"distanceToManeuverScale":1000,"totalDistance":"5 km","eta":"16:25","distanceToManeuver":200,"navigationText2":"测试路","navigationText1":"前方右转","softButtons":[{"systemAction":"DEFAULT_ACTION","softButtonID":13001,"type":"TEXT","text":"测试"}]},"correlationID":8}}
```

13:26:20.811 ←

```json
{"response":{"name":"ShowConstantTBT","parameters":{"resultCode":"INVALID_DATA","info":"One of the parameters in the json message is of wrong type: .distanceToManeuver: The mandatory 'name' parameter is empty.","success":false},"correlationID":8}}
```

## #9 · 两条转向列表

13:26:24.578 →

```json
{"request":{"name":"UpdateTurnList","parameters":{"turnList":[{"navigationText":"测试·前方右转"},{"navigationText":"测试·直行两公里"}]},"correlationID":9}}
```

13:26:24.624 ←

```json
{"response":{"name":"UpdateTurnList","parameters":{"resultCode":"UNSUPPORTED_REQUEST","info":"Unsupported RPC Request","success":false},"correlationID":9}}
```

## #10 · 转向语音

13:26:44.245 →

```json
{"request":{"name":"AlertManeuver","parameters":{"ttsChunks":[{"type":"TEXT","text":"测试，前方右转"}]},"correlationID":10}}
```

13:26:44.340 ←

```json
{"response":{"name":"AlertManeuver","parameters":{"resultCode":"UNSUPPORTED_REQUEST","info":"Unsupported RPC Request","success":false},"correlationID":10}}
```

## #11 · 仅标记完成

13:27:00.959 →

```json
{"request":{"name":"ShowConstantTBT","parameters":{"maneuverComplete":true},"correlationID":11}}
```

13:27:01.142 ←

```json
{"response":{"name":"ShowConstantTBT","parameters":{"resultCode":"UNSUPPORTED_REQUEST","info":"Unsupported RPC Request","success":false},"correlationID":11}}
```

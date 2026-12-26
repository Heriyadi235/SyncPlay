# MFD3 逐向导航小数对照 · 2026-12-26

SyncPlay 2.2.1 Release（8d3125b），MEDIA / ZH_CN。车机自报 MFD3、syncMsgVersion 2.0.0。13:37:39.587 进入 FULL / MAIN，权限页显示 52/52 项允许。

现场确认三次均无屏幕变化，测试页未收到 OnTBTClientState 或测试键回调。下列报文来自 SDK 序列化日志，未抓取蓝牙线帧。时间为手机本地时间，耗时按收发时间戳之差计算。

[上一轮整数测试](SyncPlay-TBT-20261226.md) 的 #6、#7、#8 均报 INVALID_DATA，指向 distanceToManeuver。本轮依次对应 #5、#6、#7，结果全部变为 UNSUPPORTED_REQUEST。两个数值同时增加 0.5，无法单独确定哪个字段的校验或数值表示造成差异。建议对照固件数字类型检查及后续分发分支。

## 步骤 3 · #5 · 77 ms

13:38:01.965 →

```json
{"request":{"name":"ShowConstantTBT","parameters":{"distanceToManeuverScale":1000.5,"totalDistance":"5 km","eta":"16:25","distanceToManeuver":800.5,"navigationText2":"测试路","navigationText1":"前方右转"},"correlationID":5}}
```

13:38:02.042 ←

```json
{"response":{"name":"ShowConstantTBT","parameters":{"resultCode":"UNSUPPORTED_REQUEST","info":"Unsupported RPC Request","success":false},"correlationID":5}}
```

## 步骤 4 · #6 · 69 ms

13:38:18.096 →

```json
{"request":{"name":"ShowConstantTBT","parameters":{"distanceToManeuverScale":1000.5,"totalDistance":"5 km","eta":"16:25","distanceToManeuver":200.5,"navigationText2":"测试路","navigationText1":"前方右转"},"correlationID":6}}
```

13:38:18.165 ←

```json
{"response":{"name":"ShowConstantTBT","parameters":{"resultCode":"UNSUPPORTED_REQUEST","info":"Unsupported RPC Request","success":false},"correlationID":6}}
```

## 步骤 5 · #7 · 58 ms

13:38:22.093 →

```json
{"request":{"name":"ShowConstantTBT","parameters":{"distanceToManeuverScale":1000.5,"totalDistance":"5 km","eta":"16:25","distanceToManeuver":200.5,"navigationText2":"测试路","navigationText1":"前方右转","softButtons":[{"systemAction":"DEFAULT_ACTION","softButtonID":13001,"type":"TEXT","text":"测试"}]},"correlationID":7}}
```

13:38:22.151 ←

```json
{"response":{"name":"ShowConstantTBT","parameters":{"resultCode":"UNSUPPORTED_REQUEST","info":"Unsupported RPC Request","success":false},"correlationID":7}}
```

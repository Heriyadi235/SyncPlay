# SyncPlay NXT 使用与验收

手机包名为 `com.xigaigai.syncglance.nxt`，车机名称为 SyncPlay NXT，SDL ID 为 `1397139054`，语音读作 sync play next。与稳定版各自保存设置和授权，SDL Router 可能共享。车机可能需要重新查找应用。

- 点车辆图可选本地图片或恢复默认涂装。图片仅在手机显示。
- 查看详情可进入 RPC 性能面板和设置。检查导航、AppLink、音乐气泡与详情页状态一致。
- 点天气卡片选择大致位置或手填城市。首页进入前台时复用 30 分钟内的结果。定位只申请前台粗略权限，经纬度保留一位小数。城市名查询取首个匹配结果。数据由 [Open-Meteo](https://open-meteo.com/) 提供。选择关闭天气可清除城市和天气缓存。
- 测试回家、去公司、音乐播放暂停。短按计时卡切换状态，长按设置倒计时。
- 停车时检查稳定版与 NXT 能否分别打开，核对语音、菜单、车机权限及点火恢复。用关于页提交号对应测试包。

启动组件为 `com.xigaigai.syncglance.nxt/com.xigaigai.syncglance.activity.MainActivity`。装机和重启操作仅针对 NXT。

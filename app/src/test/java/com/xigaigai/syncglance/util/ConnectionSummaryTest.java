package com.xigaigai.syncglance.util;

import org.junit.Test;
import static org.junit.Assert.*;

public class ConnectionSummaryTest {
    @Test public void keepsLatestPerCategory() {
        ConnectionSummary summary = new ConnectionSummary();
        summary.add("SyncPlay", "RAI 成功", "注册");
        summary.add("SyncPlay", "OnHMIStatus: FULL", "前台");
        summary.add("AmapLink", "⚠ 高德导航服务暂不可用", "失败");
        summary.add("AmapLink", "高德导航服务已连接", "成功");
        summary.add("AmapLink", "高德绑定尝试 3/8", "过程");
        assertEquals("注册\n前台\n成功", summary.text());
        summary.add("Vehicle", "✗ 采集失败", "异常\n堆栈");
        assertEquals("前台\n成功\n异常", summary.text());
        summary.clear();
        assertEquals("暂无连接事件", summary.text());
    }
}

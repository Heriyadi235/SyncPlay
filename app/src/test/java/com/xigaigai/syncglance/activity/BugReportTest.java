package com.xigaigai.syncglance.activity;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class BugReportTest {
    @Test public void onlyWhitelistedFieldsLeaveDevice() {
        String time = "12:34:56.789  ";
        String log = time + "[SyncPlay] ⚠ Show ← DISALLOWED 此处含路名\n"
                + time + "← {\"name\":\"Show\",\"mainField1\":\"曲目\"}\n"
                + time + "[Crash] ✗ 未捕获异常，线程=私人信息\n"
                + "Caused by: android.content.ActivityNotFoundException: 私人路径\n"
                + time + "[Render] 歌词与导航\n";
        String rpc = time + "→ {\"command\":\"Show\"}\n" + time + "←RAI {\"ok\":true}\n";
        String mixed = rpc + time + "←auth {\"other\":true}\n" + time + "← {截断";
        assertEquals("", BugReport.attachment(mixed, false));
        assertEquals("\n近期原始 RPC JSON\n" + rpc, BugReport.attachment(mixed, true));
        assertEquals("12:34:56.789 Show ← DISALLOWED\n12:34:56.789 未捕获异常\n"
                + "  ActivityNotFoundException\n", BugReport.events(log));
    }
}

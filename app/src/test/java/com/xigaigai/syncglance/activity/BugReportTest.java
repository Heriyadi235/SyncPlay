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
        assertEquals("12:34:56.789 Show ← DISALLOWED\n12:34:56.789 未捕获异常\n"
                + "  ActivityNotFoundException\n", BugReport.events(log));
    }
}

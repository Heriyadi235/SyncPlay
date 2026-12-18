package com.xigaigai.syncglance.sdl;

import org.junit.Test;
import static org.junit.Assert.*;

public class SessionTraceTest {
    @Test public void firstEventsAndLateCallbacks() {
        SessionTrace t = new SessionTrace(3, 100);
        t.full(103);
        t.registered(110);
        t.full(200);
        SessionTrace.Request a = t.begin("Show", 201);
        assertTrue(a.complete(false, 204));
        assertFalse(a.complete(true, 206));
        assertTrue(t.begin("Show", 210).complete(true, 225));
        SessionTrace.Request b = t.begin("Show", 230);
        String report = t.close(240);
        assertTrue(report.contains("RAI=10 FULL=3 首次Show确认=125"));
        assertTrue(report.contains("发送=3 成功=1 失败=1 未确认=1 平均ms=9 最大ms=15"));
        assertFalse(b.complete(true, 250));
        assertNull(t.begin("Show", 270));
        assertNull(t.close(300));
    }

    @Test public void earlyFailureIsNotZeroLatency() {
        assertTrue(new SessionTrace(1, 0).close(4).contains("RAI=-1 FULL=-1"));
    }
}

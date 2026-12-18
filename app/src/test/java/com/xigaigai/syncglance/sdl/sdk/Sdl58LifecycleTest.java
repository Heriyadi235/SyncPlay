package com.xigaigai.syncglance.sdl.sdk;

import com.smartdevicelink.proxy.rpc.enums.Language;
import org.junit.Test;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.Assert.*;

public class Sdl58LifecycleTest implements ConnectionListener {
    private final List<String> events = new ArrayList<>();
    public void registered() { events.add("注册"); }
    public void closed() { events.add("断开"); }
    public void error(String info, Exception e) { events.add("错误"); }
    public void languageMismatch(String voice, String screen) { events.add("语言"); }

    @Test public void reconnectAndLateDisposal() {
        AtomicBoolean active = new AtomicBoolean(true);
        Sdl58Lifecycle old = new Sdl58Lifecycle(active::get, this);
        old.onStart();
        active.set(false);
        Sdl58Lifecycle next = new Sdl58Lifecycle(() -> true, this);
        next.onStart();
        old.onDestroy();
        old.onError("过期", null);
        assertTrue(next.onSystemInfoReceived(null));
        assertNull(next.managerShouldUpdateLifecycle(Language.ZH_CN, Language.EN_US));
        next.onDestroy();
        next.onDestroy();
        next.onStart();
        assertEquals(Arrays.asList("注册", "注册", "语言", "断开"), events);
    }
}

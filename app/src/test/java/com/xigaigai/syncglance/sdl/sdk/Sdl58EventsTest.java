package com.xigaigai.syncglance.sdl.sdk;

import com.smartdevicelink.protocol.enums.FunctionID;
import com.smartdevicelink.proxy.rpc.OnHMIStatus;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;
import static org.junit.Assert.*;

public class Sdl58EventsTest {
    @Test public void disposedSessionIgnoresNotification() {
        AtomicBoolean active = new AtomicBoolean(true);
        AtomicInteger count = new AtomicInteger();
        Sdl58Events events = new Sdl58Events(active::get);
        events.on(FunctionID.ON_HMI_STATUS, event -> count.incrementAndGet());
        events.snapshot().get(FunctionID.ON_HMI_STATUS).onNotified(new OnHMIStatus());
        active.set(false);
        events.snapshot().get(FunctionID.ON_HMI_STATUS).onNotified(new OnHMIStatus());
        assertEquals(1, count.get());
    }
}

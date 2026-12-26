package com.xigaigai.syncglance.activity;

import com.xigaigai.syncglance.vehicle.api.VehicleDataProvider;
import java.util.*;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import org.junit.Test;
import static org.junit.Assert.*;

public class VehicleReadCacheTest implements VehicleDataProvider {
    private final VehicleReadCache cache = new VehicleReadCache();
    private int calls;
    private Consumer<Map<String, FieldState>> reply;
    public Snapshot snapshot() { throw new AssertionError(); }
    public Subscription subscribe(Demand d, Listener l) { throw new AssertionError(); }
    public Request readOnce(Collection<String> ids, long timeout, Executor executor,
                            Consumer<Map<String,FieldState>> callback) {
        calls++;
        reply = callback;
        return () -> {};
    }

    private void read(String session, boolean manual, long now) {
        cache.read(this, session, Collections.singleton("fuelLevel"), manual, now, Runnable::run);
    }

    @Test public void sharedDeadlineAndInFlight() {
        read("a", false, 0);
        read("a", true, 1000);
        assertEquals(1, calls);
        reply.accept(Collections.emptyMap());
        read("a", true, 59999);
        assertEquals(1, calls);
        read("a", true, 60000);
        reply.accept(Collections.emptyMap());
        read("a", false, 239999);
        assertEquals(2, calls);
        read("a", false, 240000);
        assertEquals(3, calls);
        Consumer<Map<String, FieldState>> late = reply;
        read("b", false, 240001);
        late.accept(Collections.emptyMap());
        assertTrue(cache.loading());
        assertEquals(4, calls);
    }
}

package com.xigaigai.syncglance.vehicle;

import com.xigaigai.syncglance.vehicle.api.VehicleDataProvider.*;
import org.junit.Test;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.Assert.*;

public class VehicleStreamTest {
    @Test public void spacingIsPassiveAndScopedToSourceDemandAndSession() {
        VehicleStream stream = new VehicleStream(System::nanoTime, () -> {});
        stream.connect(ready("A"),0);
        try (Subscription sub = stream.subscribe(demand("rpm"),new Sink())) {
            stream.sample("rpm",800d,100,Source.QUERY);
            Sample first = stream.field("rpm").last;
            assertEquals(-1,stream.spacingNanos(first));
            stream.sample("rpm",801d,180,Source.QUERY);
            assertEquals(80,stream.spacingNanos(stream.field("rpm").last));
            assertEquals(-1,stream.spacingNanos(first));
            stream.sample("rpm",805d,220,Source.NOTIFICATION);
            assertEquals(-1,stream.spacingNanos(stream.field("rpm").last));
            stream.sample("rpm",810d,250,Source.NOTIFICATION);
            assertEquals(30,stream.spacingNanos(stream.field("rpm").last));
        }
        assertEquals(-1,stream.spacingNanos(stream.field("rpm").last));
        assertTrue(stream.wanted().isEmpty());
        try (Subscription sub = stream.subscribe(demand("rpm"),new Sink())) {
            stream.sample("rpm",800d,300,Source.NOTIFICATION);
            assertEquals(-1,stream.spacingNanos(stream.field("rpm").last));
            stream.connect(ready("B"),310);
            stream.sample("rpm",800d,350,Source.NOTIFICATION);
            assertEquals(-1,stream.spacingNanos(stream.field("rpm").last));
        }
    }

    static Demand demand(String... fields) { return new Demand(Arrays.asList(fields), Mode.ALL_SAMPLES); }
    static Session ready(String id) { return new Session(id, null, "FULL", Connection.READY, Reason.OK, 1, 10); }
    static class Sink implements Listener {
        final BlockingQueue<Event> events = new LinkedBlockingQueue<>();
        final BlockingQueue<Snapshot> snapshots = new LinkedBlockingQueue<>();
        public void onSnapshot(Snapshot s) { snapshots.add(s); }
        public void onBatch(EventBatch b) { events.addAll(b.events); }
    }

    @Test public void latestCoalescesPendingSamples() throws Exception {
        VehicleStream s = new VehicleStream(System::nanoTime, () -> {});
        s.connect(ready("A"),0);
        Sink sink = new Sink();
        try (Subscription view = s.subscribe(new Demand(Collections.singleton("speed"),Mode.LATEST),sink)) {
            synchronized (s) {
                s.sample("speed",1d,10,Source.QUERY);
                s.sample("speed",2d,20,Source.QUERY);
            }
            assertEquals(Kind.CATALOG,sink.events.poll(2,TimeUnit.SECONDS).kind);
            assertEquals(2d,sink.events.poll(2,TimeUnit.SECONDS).state.last.value);
        }
    }

    @Test public void reportReplay() throws Exception {
        VehicleStream s = new VehicleStream(System::nanoTime, () -> {});
        Sink recorder = new Sink();
        s.connect(ready("A"), 0);
        try (Subscription record = s.subscribe(demand("speed","rpm"), recorder)) {
            assertEquals(s.snapshot().watermark, recorder.snapshots.poll(2, TimeUnit.SECONDS).watermark);
            s.sample("speed",36d,100,Source.NOTIFICATION);
            s.sample("rpm",1800d,140,Source.NOTIFICATION);
            s.sample("speed",36d,260,Source.NOTIFICATION);
            try (Subscription view = s.subscribe(demand("speed"), new Sink())) {
                view.update(demand("externalTemperature"));
                assertEquals(3, s.wanted().size());
            }
            assertEquals(2, s.wanted().size());
            s.sample("speed",0d,400,Source.NOTIFICATION);
            s.sample("externalTemperature",-8.5d,400,Source.QUERY);
            s.state("rpm", Capability.DENIED, Quality.UNAVAILABLE, Reason.PERMISSION, 500);
            s.connect(new Session("A",null,"NONE",Connection.DISCONNECTED,Reason.OFFLINE,0,0),600);
            assertEquals(0d, s.field("speed").last.value);
            s.connect(ready("B"),30000);
            assertNull(s.field("speed").last);
            s.sample("speed",40d,30000,Source.NOTIFICATION);
            s.connect(ready("C"),40000);
            List<Object> values = new ArrayList<>();
            int gaps = 0;
            while (true) {
                Event e = recorder.events.poll(2,TimeUnit.SECONDS);
                assertNotNull(e);
                if ("C".equals(e.session.sessionId)) break;
                if (e.kind == Kind.SAMPLE) values.add(e.state.last.value);
                if (e.kind == Kind.GAP) gaps++;
            }
            assertEquals(Arrays.asList(36d,1800d,36d,0d,40d), values);
            assertTrue(gaps >= 2);
            assertNull(s.field("speed").last);
        }
        assertTrue(s.wanted().isEmpty());
    }

    @Test public void slowClientReportsGapAndCannotBlockOthers() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        VehicleStream s = new VehicleStream(System::nanoTime, () -> {});
        s.connect(ready("A"),0);
        Sink slow = new Sink() {
            @Override public void onSnapshot(Snapshot snapshot) {
                try { release.await(3, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
            }
        };
        Sink fast = new Sink();
        try (Subscription a = s.subscribe(demand("rpm"),slow);
             Subscription b = s.subscribe(demand("speed"),fast)) {
            for (int i=0;i<300;i++) s.sample("rpm",0d,i,Source.QUERY);
            s.sample("speed",1d,400,Source.QUERY);
            assertNotNull(fast.events.poll(2,TimeUnit.SECONDS));
            release.countDown();
            Event e = slow.events.poll(2,TimeUnit.SECONDS);
            assertNotNull(e);
            assertEquals(Reason.OVERFLOW,e.gap.reason);
            assertTrue(e.gap.dropped > 0);
        } finally { release.countDown(); }
    }
    @Test public void incrementalResultsPrecedeCompletion() throws Exception {
        VehicleStream stream = new VehicleStream(System::nanoTime,() -> {});
        stream.connect(ready("A"),0);
        java.util.concurrent.BlockingQueue<String> result = new java.util.concurrent.LinkedBlockingQueue<>();
        stream.readOnce(Arrays.asList("rpm","speed"),5000,Runnable::run,
                (id,f) -> result.add(id),map -> result.add("all"+map.size()));
        stream.sample("rpm",860d,10,Source.NOTIFICATION);
        assertEquals("rpm",result.poll(2,TimeUnit.SECONDS));
        assertTrue(stream.wanted().contains("speed"));
        stream.sample("speed",0d,20,Source.NOTIFICATION);
        assertEquals("speed",result.poll(2,TimeUnit.SECONDS));
        assertEquals("all2",result.poll(2,TimeUnit.SECONDS));
    }

    @Test public void recordingRetainsFasterNotifications() throws Exception {
        VehicleStream stream = new VehicleStream(System::nanoTime,() -> {});
        stream.connect(ready("A"),0);
        Sink sink = new Sink();
        try (Subscription sub = stream.subscribe(Demand.record(Collections.singleton("rpm"),500),sink)) {
            stream.sample("rpm",810d,10,Source.NOTIFICATION);
            stream.sample("rpm",820d,20,Source.NOTIFICATION);
            assertEquals(Kind.CATALOG,sink.events.poll(2,TimeUnit.SECONDS).kind);
            assertEquals(10,sink.events.poll(2,TimeUnit.SECONDS).state.last.elapsedNanos);
            assertEquals(20,sink.events.poll(2,TimeUnit.SECONDS).state.last.elapsedNanos);
        }
    }
}

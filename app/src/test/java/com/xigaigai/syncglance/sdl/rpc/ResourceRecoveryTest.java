package com.xigaigai.syncglance.sdl.rpc;

import java.util.*;
import java.util.concurrent.*;
import org.junit.Test;
import static org.junit.Assert.*;
import static com.xigaigai.syncglance.sdl.rpc.RpcDispatcher.Step.*;
import static com.xigaigai.syncglance.sdl.rpc.RpcDispatcher.Priority.INITIALIZATION;

public class ResourceRecoveryTest {
    private final BlockingQueue<RpcDispatcher.Ticket> posted = new LinkedBlockingQueue<>();
    private final List<String> sends = new CopyOnWriteArrayList<>();
    private RpcDispatcher<String> dispatcher(long timeout) {
        return new RpcDispatcher<>(timeout, (item, ticket) -> {
            sends.add(item);
            posted.add(ticket);
        });
    }

    private RpcDispatcher.Ticket claim() throws Exception {
        RpcDispatcher.Ticket ticket = posted.poll(2, TimeUnit.SECONDS);
        assertNotNull(ticket);
        assertTrue(ticket.claim());
        return ticket;
    }

    @Test public void resumeAtUnsentChildThenClose() throws Exception {
        RpcDispatcher.Progress p;
        try (RpcDispatcher<String> d = dispatcher(3000)) {
            p = d.submit(INITIALIZATION, Arrays.asList("父","甲","乙"), true, r -> {});
            d.resume();
            RpcDispatcher.Ticket parent = claim();
            d.pause();
            parent.finish(true);
            assertEquals(Arrays.asList(CONFIRMED, PENDING, PENDING), p.snapshot());
            d.resume();
            claim().finish(false);
            claim();
            assertEquals(Arrays.asList(CONFIRMED, FAILED, IN_FLIGHT), p.snapshot());
        }
        assertEquals(Arrays.asList(CONFIRMED, FAILED, CANCELLED), p.snapshot());
        assertEquals(Arrays.asList("父","甲","乙"), sends);
    }

    @Test public void timedOutParentBlocksChildrenUntilNewSession() throws Exception {
        List<String> group = Arrays.asList("父","子");
        CountDownLatch done = new CountDownLatch(1);
        try (RpcDispatcher<String> d = dispatcher(500)) {
            RpcDispatcher.Progress p = d.submit(INITIALIZATION, group, true, r -> done.countDown());
            d.resume();
            RpcDispatcher.Ticket late = claim();
            assertTrue(done.await(2, TimeUnit.SECONDS));
            late.finish(true);
            d.pause();
            d.resume();
            assertEquals(Arrays.asList(TIMEOUT, BLOCKED), p.snapshot());
        }
        try (RpcDispatcher<String> d = dispatcher(3000)) {
            RpcDispatcher.Progress p = d.submit(INITIALIZATION, group, true, r -> {});
            d.resume();
            claim().finish(true);
            claim().finish(true);
            assertEquals(Arrays.asList(CONFIRMED, CONFIRMED), p.snapshot());
        }
        assertEquals(Arrays.asList("父","父","子"), sends);
    }
}

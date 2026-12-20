package com.xigaigai.syncglance.sdl.rpc;

import org.junit.Test;
import java.util.Arrays;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import static org.junit.Assert.*;
import static com.xigaigai.syncglance.sdl.rpc.RpcDispatcher.Priority.*;
import static com.xigaigai.syncglance.sdl.rpc.RpcDispatcher.Result.*;

public class RpcDispatcherTest {
    private final LinkedBlockingQueue<String> sent = new LinkedBlockingQueue<>();
    private final LinkedBlockingQueue<RpcDispatcher.Ticket> tickets = new LinkedBlockingQueue<>();
    private final LinkedBlockingQueue<RpcDispatcher.Result> results = new LinkedBlockingQueue<>();

    private RpcDispatcher<String> create(long timeout) {
        return new RpcDispatcher<>(timeout, (name, ticket) -> {
            sent.add(name);
            tickets.add(ticket);
        });
    }

    private RpcDispatcher.Ticket next(String name) throws Exception {
        assertEquals(name, sent.poll(2, TimeUnit.SECONDS));
        RpcDispatcher.Ticket ticket = tickets.poll(2, TimeUnit.SECONDS);
        assertTrue(ticket.claim());
        return ticket;
    }

    @Test public void priorityAndParentFailure() throws Exception {
        try (RpcDispatcher<String> d = create(3000)) {
            d.submit(BACKGROUND, Arrays.asList("a","b"), false, results::add);
            d.resume();
            RpcDispatcher.Ticket first = next("a");
            d.submit(INITIALIZATION, Arrays.asList("parent","child"), true, results::add);
            first.finish(true);
            first.finish(false);
            next("parent").finish(false);
            next("b").finish(true);
            assertEquals(FAILED, results.poll(2, TimeUnit.SECONDS));
            assertEquals(SUCCESS, results.poll(2, TimeUnit.SECONDS));
        }
    }

    @Test public void timeoutDoesNotReplayOrAcceptLateReply() throws Exception {
        try (RpcDispatcher<String> d = create(300)) {
            d.submit(INITIALIZATION, Arrays.asList("a","b"), false, results::add);
            d.resume();
            RpcDispatcher.Ticket first = next("a");
            RpcDispatcher.Ticket second = next("b");
            first.finish(true);
            second.finish(true);
            assertEquals(TIMEOUT, results.poll(2, TimeUnit.SECONDS));
        }
    }

    @Test public void pauseBeforeClaimAndDisconnectDuringFlight() throws Exception {
        RpcDispatcher.Ticket live;
        try (RpcDispatcher<String> d = create(3000)) {
            d.submit(INITIALIZATION, Arrays.asList("a","b"), false, results::add);
            d.resume();
            assertEquals("a", sent.poll(2, TimeUnit.SECONDS));
            d.pause();
            assertFalse(tickets.take().claim());
            d.resume();
            live = next("a");
            d.pause();
            d.resume();
        }
        live.finish(true);
        assertEquals(CANCELLED, results.poll(2, TimeUnit.SECONDS));
        assertTrue(sent.isEmpty());
    }

    @Test public void backgroundGetsATurnDuringLongInitialization() throws Exception {
        try (RpcDispatcher<String> d = create(3000)) {
            d.submit(INITIALIZATION, java.util.Collections.nCopies(9, "core"), false, results::add);
            d.submit(BACKGROUND, Arrays.asList("about"), false, results::add);
            d.resume();
            for (int i = 0; i < 7; i++) next("core").finish(true);
            next("about").finish(true);
            next("core").finish(true);
            next("core").finish(true);
            assertEquals(SUCCESS, results.poll(2, TimeUnit.SECONDS));
            assertEquals(SUCCESS, results.poll(2, TimeUnit.SECONDS));
        }
    }

    @Test public void staleSessionCannotAdvanceNewSession() throws Exception {
        RpcDispatcher.Ticket stale;
        try (RpcDispatcher<String> old = create(3000)) {
            old.submit(INITIALIZATION, Arrays.asList("parent", "child"), true, results::add);
            old.resume();
            stale = next("parent");
        }
        assertEquals(CANCELLED, results.poll(2, TimeUnit.SECONDS));
        try (RpcDispatcher<String> fresh = create(3000)) {
            fresh.submit(INITIALIZATION, Arrays.asList("parent", "child"), true, results::add);
            fresh.resume();
            RpcDispatcher.Ticket current = next("parent");
            stale.finish(true);
            current.finish(false);
            assertEquals(FAILED, results.poll(2, TimeUnit.SECONDS));
            assertTrue(sent.isEmpty());
        }
    }

    @Test public void roundRobinAndPartialFailure() throws Exception {
        try (RpcDispatcher<String> d = create(3000)) {
            d.submit(INITIALIZATION, Arrays.asList("a","b"), false, results::add);
            d.submit(INITIALIZATION, Arrays.asList("c","d"), false, results::add);
            d.resume();
            next("a").finish(false);
            next("c").finish(true);
            next("b").finish(true);
            next("d").finish(true);
            assertEquals(FAILED, results.poll(2, TimeUnit.SECONDS));
            assertEquals(SUCCESS, results.poll(2, TimeUnit.SECONDS));
        }
    }
}

package com.xigaigai.syncglance.sdl.feature;

import com.smartdevicelink.proxy.RPCRequest;
import com.smartdevicelink.proxy.rpc.Show;
import com.smartdevicelink.proxy.rpc.SubscribeButton;
import com.xigaigai.syncglance.sdl.PermissionProfile;
import com.xigaigai.syncglance.sdl.rpc.RpcDispatcher;
import org.junit.Test;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.Assert.*;
import static com.xigaigai.syncglance.sdl.feature.Feature.Resource.*;
import static com.xigaigai.syncglance.sdl.rpc.RpcDispatcher.Priority.INITIALIZATION;

public class PermissionGateTest {
    private PermissionProfile snapshot(String rpc, boolean allowed) {
        return new PermissionProfile(Collections.singletonMap(rpc, new PermissionProfile.Rule(
                allowed ? Collections.singleton("FULL") : Collections.emptySet(), null, null, null)));
    }

    @Test public void revokeBeforeClaimAndRestoreWithoutReplaying() throws Exception {
        BlockingQueue<RpcDispatcher.Ticket> tickets = new LinkedBlockingQueue<>();
        BlockingQueue<String> completed = new LinkedBlockingQueue<>();
        List<Boolean> changes = new ArrayList<>();
        Feature feature = new Feature() {
            public void register(Plan plan) {
                plan.add(VOICE, INITIALIZATION, Collections.singletonList(new Show()), false);
            }
            public void onAvailabilityChanged(Resource key, boolean enabled) { changes.add(enabled); }
        };
        try (RpcDispatcher<RPCRequest> d = new RpcDispatcher<>(3000, (r,t) -> tickets.add(t))) {
            FeatureRegistry registry = new FeatureRegistry(d, (k,v) -> completed.add(k), feature);
            registry.resume();
            assertEquals(Collections.singletonList(false), changes);
            registry.permissionsChanged(snapshot("Show", true));
            RpcDispatcher.Ticket old = tickets.poll(2, TimeUnit.SECONDS);
            assertNotNull(old);
            registry.permissionsChanged(snapshot("Show", false));
            assertFalse(old.claim());
            registry.pause();
            registry.permissionsChanged(snapshot("Show", true));
            registry.resume();
            RpcDispatcher.Ticket next = tickets.poll(2, TimeUnit.SECONDS);
            assertTrue(next.claim());
            next.finish(true);
            assertNotNull(completed.poll(2, TimeUnit.SECONDS));
            assertTrue(registry.ready(VOICE));
            registry.permissionsChanged(PermissionProfile.UNKNOWN);
            assertFalse(registry.ready(VOICE));
            registry.permissionsChanged(snapshot("Show", true));
            assertTrue(registry.ready(VOICE));
            assertEquals(Arrays.asList(false,true,false,true,false,true), changes);
            registry.close();
            assertTrue(tickets.isEmpty());
        }
    }

    @Test public void deniedInteractionDoesNotBlockButtons() throws Exception {
        BlockingQueue<String> done = new LinkedBlockingQueue<>();
        Feature buttons = new Feature() {
            public boolean acceptUnknownPermissions() { return true; }
            public void register(Plan plan) {
                plan.add(BUTTONS, INITIALIZATION, Collections.singletonList(new SubscribeButton()), false);
            }
        };
        try (RpcDispatcher<RPCRequest> d = new RpcDispatcher<>(3000, (r,t) -> {
            if (t.claim()) t.finish(true);
        })) {
            FeatureRegistry registry = new FeatureRegistry(d, (k,v) -> done.add(k), new CountdownFeature(), buttons);
            registry.permissionsChanged(snapshot("PerformInteraction", false));
            registry.resume();
            assertEquals(BUTTONS.label, done.poll(2, TimeUnit.SECONDS));
            assertFalse(registry.ready(CHOICES));
            registry.permissionsChanged(snapshot("PerformInteraction", true));
            assertEquals(CHOICES.label, done.poll(2, TimeUnit.SECONDS));
            assertTrue(registry.ready(CHOICES));
            registry.close();
        }
    }
}

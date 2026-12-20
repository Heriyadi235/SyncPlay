package com.xigaigai.syncglance.sdl.feature;

import com.smartdevicelink.proxy.RPCRequest;
import com.smartdevicelink.proxy.rpc.Show;
import com.smartdevicelink.proxy.rpc.SubscribeButton;
import com.xigaigai.syncglance.sdl.PermissionProfile;
import com.xigaigai.syncglance.sdl.rpc.RpcDispatcher;
import org.junit.Test;
import java.util.*;
import java.util.concurrent.*;
import static com.xigaigai.syncglance.sdl.feature.Feature.Resource.*;
import static com.xigaigai.syncglance.sdl.rpc.RpcDispatcher.Priority.INITIALIZATION;
import static org.junit.Assert.*;

public class DependencyTest {
    private final List<Boolean> changes = new CopyOnWriteArrayList<>();
    private final List<String> sent = new CopyOnWriteArrayList<>();
    private final BlockingQueue<String> done = new LinkedBlockingQueue<>();

    private RpcDispatcher<RPCRequest> create() {
        return new RpcDispatcher<>(2000, (rpc, ticket) -> {
            if (ticket.claim()) {
                sent.add(rpc.getFunctionName());
                ticket.finish(true);
            }
        });
    }

    private Feature node(Feature.Resource id, Feature.Resource dependency, boolean optional) {
        return new Feature() {
            public void register(Plan plan) {
                RPCRequest rpc = id == BUTTONS ? new SubscribeButton() : new Show();
                plan.add(id, INITIALIZATION, Collections.singletonList(rpc), false);
            }
            public boolean acceptUnknownPermissions() { return true; }
            public Set<Resource> required(Resource key) {
                return !optional && dependency != null ? EnumSet.of(dependency) : Collections.emptySet();
            }
            public Set<Resource> optional(Resource key) {
                return optional ? EnumSet.of(dependency) : Collections.emptySet();
            }
            public void onOptionalChanged(Resource key, Resource dep, boolean ready) { changes.add(ready); }
        };
    }

    private PermissionProfile denied() {
        return new PermissionProfile(Collections.singletonMap("SubscribeButton",
                new PermissionProfile.Rule(Collections.emptySet(), null, null, null)));
    }

    @Test public void requiredDependencyRestoresWithoutDuplicateCommands() throws Exception {
        try (RpcDispatcher<RPCRequest> d = create()) {
            FeatureRegistry registry = new FeatureRegistry(d, (name,result) -> done.add(name),
                    node(VOICE, BUTTONS, false), node(BUTTONS, null, false));
            registry.permissionsChanged(denied());
            registry.resume();
            assertTrue(registry.summary().contains("依赖未就绪=[纯语音]"));
            registry.permissionsChanged(PermissionProfile.UNKNOWN);
            assertEquals(BUTTONS.label, done.poll(2, TimeUnit.SECONDS));
            assertEquals(VOICE.label, done.poll(2, TimeUnit.SECONDS));
            assertTrue(registry.ready(VOICE));
            registry.permissionsChanged(denied());
            assertFalse(registry.ready(VOICE));
            registry.permissionsChanged(PermissionProfile.UNKNOWN);
            assertTrue(registry.ready(VOICE));
            registry.close();
            assertEquals(Arrays.asList("SubscribeButton", "Show"), sent);
        }
    }

    @Test public void optionalChangesDoNotDelayConsumer() throws Exception {
        try (RpcDispatcher<RPCRequest> d = create()) {
            FeatureRegistry registry = new FeatureRegistry(d, (name,result) -> done.add(name),
                    node(VOICE, BUTTONS, true), node(BUTTONS, null, false));
            registry.permissionsChanged(denied());
            registry.resume();
            assertEquals(VOICE.label, done.poll(2, TimeUnit.SECONDS));
            registry.permissionsChanged(PermissionProfile.UNKNOWN);
            assertEquals(BUTTONS.label, done.poll(2, TimeUnit.SECONDS));
            registry.permissionsChanged(denied());
            assertTrue(registry.ready(VOICE));
            assertEquals(Arrays.asList(false, true, false), changes);
            registry.close();
        }
    }

    @Test public void absentOptionalResourceIsAllowed() throws Exception {
        try (RpcDispatcher<RPCRequest> d = create()) {
            FeatureRegistry registry = new FeatureRegistry(d, (name,result) -> done.add(name),
                    node(VOICE, BUTTONS, true));
            registry.resume();
            assertEquals(VOICE.label, done.poll(2, TimeUnit.SECONDS));
            assertEquals(Collections.singletonList(false), changes);
            registry.close();
        }
    }

    @Test public void invalidGraphRejectedBeforeSending() {
        try (RpcDispatcher<RPCRequest> d = create()) {
            try {
                new FeatureRegistry(d, (k,r) -> fail(), node(VOICE, BUTTONS, false));
                fail();
            } catch (IllegalArgumentException e) { assertTrue(e.getMessage().contains("缺少")); }
            try {
                new FeatureRegistry(d, (k,r) -> fail(), node(VOICE, BUTTONS, false), node(BUTTONS, VOICE, true));
                fail();
            } catch (IllegalArgumentException e) { assertTrue(e.getMessage().contains("循环")); }
            assertTrue(sent.isEmpty());
        }
    }
}

package com.xigaigai.syncglance.sdl.feature;

import com.smartdevicelink.proxy.RPCRequest;
import com.xigaigai.syncglance.sdl.rpc.RpcDispatcher;
import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;

public class FeatureLifecycleTest {
    private final List<String> events = new ArrayList<>();
    private Feature feature(String name) {
        return new Feature() {
            public void register(Plan p) { events.add(name + "注册"); }
            public void onActivate() { events.add(name + "激活"); }
            public void onPause() { events.add(name + "暂停"); }
            public void onResume() { events.add(name + "恢复"); }
            public void onRelease() { events.add(name + "释放"); }
        };
    }

    @Test public void repeatedFocusAndCloseAreIdempotent() {
        RpcDispatcher<RPCRequest> d = new RpcDispatcher<>(1000, (r,t) -> fail());
        FeatureRegistry registry = new FeatureRegistry(d, (k,v) -> fail(), feature("A"), feature("B"));
        registry.pause();
        registry.resume();
        registry.resume();
        registry.pause();
        registry.pause();
        registry.resume();
        registry.close();
        registry.close();
        registry.resume();
        assertEquals(FeatureRegistry.Stage.CLOSED, registry.stage());
        assertEquals(Arrays.asList("A注册","B注册","A激活","B激活","A暂停","B暂停",
                "A恢复","B恢复","A暂停","B暂停","B释放","A释放"), events);
    }

    @Test public void closeBeforeActivationOnlyReleases() {
        RpcDispatcher<RPCRequest> d = new RpcDispatcher<>(1000, (r,t) -> fail());
        new FeatureRegistry(d, (k,v) -> fail(), feature("A")).close();
        assertEquals(Arrays.asList("A注册","A释放"), events);
    }
}

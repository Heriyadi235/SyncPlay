package com.xigaigai.syncglance.sdl.feature;

import com.smartdevicelink.proxy.RPCRequest;
import com.smartdevicelink.proxy.rpc.Show;
import com.xigaigai.syncglance.sdl.rpc.RpcDispatcher;
import java.util.Collections;
import org.junit.Test;
import static org.junit.Assert.*;

public class FeatureRegistryTest {
    @Test public void duplicateResourceRejectedBeforeSubmission() {
        try (RpcDispatcher<RPCRequest> dispatcher = new RpcDispatcher<>(1000, (r,t) -> fail())) {
            Feature feature = plan -> plan.add(Feature.Resource.VOICE, RpcDispatcher.Priority.INITIALIZATION,
                    Collections.singletonList(new Show()), false);
            try {
                new FeatureRegistry(dispatcher, (key, result) -> fail(), feature, feature);
                fail();
            } catch (IllegalArgumentException expected) {
                assertTrue(expected.getMessage().contains("VOICE"));
            }
        }
    }
}

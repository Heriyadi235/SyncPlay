package com.xigaigai.syncglance.sdl.feature;

import com.smartdevicelink.proxy.RPCRequest;
import com.xigaigai.syncglance.sdl.rpc.RpcDispatcher;
import java.util.*;
import java.util.function.BiConsumer;

/** 每个会话一份，先收集并校验全部声明，再提交给暂停中的调度器。 */
public final class FeatureRegistry {
    private final Map<Feature.Resource, RpcDispatcher.Result> completed = new EnumMap<>(Feature.Resource.class);

    FeatureRegistry(RpcDispatcher<RPCRequest> dispatcher, BiConsumer<String, RpcDispatcher.Result> report,
                    Feature... features) {
        List<Runnable> submissions = new ArrayList<>();
        Set<Feature.Resource> registered = EnumSet.noneOf(Feature.Resource.class);
        Feature.Plan plan = (key, priority, requests, requiresFirst) -> {
            if (!registered.add(key)) throw new IllegalArgumentException("重复资源 " + key);
            if (requests.isEmpty()) return;
            List<RPCRequest> snapshot = new ArrayList<>(requests);
            submissions.add(() -> dispatcher.submit(priority, snapshot, requiresFirst, result -> {
                synchronized (completed) { completed.put(key, result); }
                report.accept(key.label, result);
            }));
        };
        for (Feature feature : features) feature.register(plan);
        for (Runnable submit : submissions) submit.run();
    }

    public boolean ready(Feature.Resource key) {
        synchronized (completed) { return completed.get(key) == RpcDispatcher.Result.SUCCESS; }
    }
}

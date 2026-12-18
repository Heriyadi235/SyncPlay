package com.xigaigai.syncglance.sdl.feature;

import com.smartdevicelink.proxy.RPCRequest;
import com.xigaigai.syncglance.sdl.rpc.RpcDispatcher;
import java.util.*;
import java.util.function.BiConsumer;

/** 每个会话一份，先收集并校验全部声明，再提交给暂停中的调度器。 */
public final class FeatureRegistry {
    public enum Stage { PREPARED, ACTIVE, PAUSED, CLOSED }

    private final List<Feature> features;
    private final RpcDispatcher<RPCRequest> dispatcher;
    private volatile Stage stage = Stage.PREPARED;
    private final Map<Feature.Resource, RpcDispatcher.Result> completed = new EnumMap<>(Feature.Resource.class);

    FeatureRegistry(RpcDispatcher<RPCRequest> dispatcher, BiConsumer<String, RpcDispatcher.Result> report,
                    Feature... features) {
        this.features = Arrays.asList(features.clone());
        this.dispatcher = dispatcher;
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

    public Stage stage() { return stage; }

    public synchronized void resume() {
        if (stage == Stage.CLOSED || stage == Stage.ACTIVE) return;
        boolean first = stage == Stage.PREPARED;
        stage = Stage.ACTIVE;
        for (Feature feature : features) {
            if (first) feature.onActivate();
            else feature.onResume();
        }
        dispatcher.resume();
    }

    public synchronized void pause() {
        if (stage != Stage.ACTIVE) return;
        dispatcher.pause();
        stage = Stage.PAUSED;
        for (Feature feature : features) feature.onPause();
    }

    public synchronized void close() {
        if (stage == Stage.CLOSED) return;
        pause();
        stage = Stage.CLOSED;
        dispatcher.close();
        for (int i = features.size() - 1; i >= 0; i--) features.get(i).onRelease();
    }

    public boolean ready(Feature.Resource key) {
        if (stage != Stage.ACTIVE) return false;
        synchronized (completed) { return completed.get(key) == RpcDispatcher.Result.SUCCESS; }
    }
}

package com.xigaigai.syncglance.sdl.feature;

import com.smartdevicelink.proxy.RPCRequest;
import com.xigaigai.syncglance.sdl.PermissionProfile;
import com.xigaigai.syncglance.sdl.rpc.RpcDispatcher;
import java.util.*;
import java.util.function.BiConsumer;

/** 每个会话一份，先收集并校验全部声明，再提交给暂停中的调度器。 */
public final class FeatureRegistry {
    public enum Stage { PREPARED, ACTIVE, PAUSED, CLOSED }

    private static final class Gate {
        final Feature owner;
        final Set<String> functions = new HashSet<>();
        RpcDispatcher.Progress progress;
        volatile boolean enabled;
        Boolean announced;

        Gate(Feature owner, List<RPCRequest> requests) {
            this.owner = owner;
            for (RPCRequest request : requests) functions.add(request.getFunctionName());
        }

        boolean allowed(Feature.Resource key, PermissionProfile profile) {
            for (String rpc : functions) {
                if (!profile.permits(rpc, owner.acceptUnknownPermissions())) return false;
            }
            return owner.dependenciesAllowed(key, profile);
        }
    }

    private final Map<Feature.Resource, Gate> gates = new EnumMap<>(Feature.Resource.class);
    private final List<Feature> features;
    private final RpcDispatcher<RPCRequest> dispatcher;
    private volatile Stage stage = Stage.PREPARED;
    private final Map<Feature.Resource, RpcDispatcher.Result> completed = new EnumMap<>(Feature.Resource.class);

    FeatureRegistry(RpcDispatcher<RPCRequest> dispatcher, BiConsumer<String, RpcDispatcher.Result> report,
                    Feature... features) {
        this.features = Arrays.asList(features.clone());
        this.dispatcher = dispatcher;
        List<Runnable> submissions = new ArrayList<>();
        for (Feature feature : features) feature.register((key, priority, requests, requiresFirst) -> {
            if (gates.containsKey(key)) throw new IllegalArgumentException("重复资源 " + key);
            Gate gate = new Gate(feature, requests);
            gates.put(key, gate);
            if (requests.isEmpty()) return;
            List<RPCRequest> snapshot = new ArrayList<>(requests);
            submissions.add(() -> gate.progress = dispatcher.submit(priority, snapshot, requiresFirst, () -> gate.enabled, result -> {
                synchronized (completed) { completed.put(key, result); }
                report.accept(key.label, result);
            }));
        });
        permissionsChanged(PermissionProfile.UNKNOWN);
        for (Runnable submit : submissions) submit.run();
    }

    public synchronized void permissionsChanged(PermissionProfile profile) {
        if (stage == Stage.CLOSED) return;
        for (Map.Entry<Feature.Resource, Gate> entry : gates.entrySet()) {
            Gate gate = entry.getValue();
            gate.enabled = gate.allowed(entry.getKey(), profile);
        }
        dispatcher.refresh();
        if (stage == Stage.ACTIVE) announce();
    }

    private void announce() {
        for (Map.Entry<Feature.Resource, Gate> entry : gates.entrySet()) {
            Gate gate = entry.getValue();
            if (!Boolean.valueOf(gate.enabled).equals(gate.announced)) {
                gate.announced = gate.enabled;
                gate.owner.onAvailabilityChanged(entry.getKey(), gate.enabled);
            }
        }
    }

    public List<RpcDispatcher.Step> progress(Feature.Resource key) {
        Gate gate = gates.get(key);
        return gate == null || gate.progress == null ? Collections.emptyList() : gate.progress.snapshot();
    }

    public synchronized String summary() {
        Map<RpcDispatcher.Step, Integer> counts = new EnumMap<>(RpcDispatcher.Step.class);
        List<String> denied = new ArrayList<>();
        for (Map.Entry<Feature.Resource, Gate> entry : gates.entrySet()) {
            if (!entry.getValue().enabled) denied.add(entry.getKey().label);
            for (RpcDispatcher.Step step : progress(entry.getKey())) {
                counts.put(step, counts.getOrDefault(step, 0) + 1);
            }
        }
        return stage + " " + counts + " 权限受限=" + denied;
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
        announce();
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
        Gate gate = gates.get(key);
        if (stage != Stage.ACTIVE || gate == null || !gate.enabled) return false;
        synchronized (completed) { return completed.get(key) == RpcDispatcher.Result.SUCCESS; }
    }
}

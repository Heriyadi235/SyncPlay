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
        final Set<Feature.Resource> required = EnumSet.noneOf(Feature.Resource.class);
        final Set<Feature.Resource> optional = EnumSet.noneOf(Feature.Resource.class);
        final Map<Feature.Resource, Boolean> optionalState = new EnumMap<>(Feature.Resource.class);
        boolean permitted;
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
    private final List<Feature.Resource> order = new ArrayList<>();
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
            gate.required.addAll(feature.required(key));
            gate.optional.addAll(feature.optional(key));
            if (!Collections.disjoint(gate.required, gate.optional))
                throw new IllegalArgumentException("依赖类型冲突 " + key);
            gates.put(key, gate);
            if (requests.isEmpty()) return;
            List<RPCRequest> snapshot = new ArrayList<>(requests);
            submissions.add(() -> gate.progress = dispatcher.submit(priority, snapshot, requiresFirst, () -> gate.enabled, result -> {
                finish(key, result);
                report.accept(key.label, result);
            }));
        });
        for (Feature.Resource key : gates.keySet()) visit(key, EnumSet.noneOf(Feature.Resource.class));
        for (Runnable submit : submissions) submit.run();
        permissionsChanged(PermissionProfile.UNKNOWN);
    }

    private void visit(Feature.Resource key, Set<Feature.Resource> path) {
        if (order.contains(key)) return;
        if (!path.add(key)) throw new IllegalArgumentException("循环依赖 " + path + " → " + key);
        Gate gate = gates.get(key);
        if (gate == null) throw new IllegalArgumentException("缺少必需资源 " + key);
        for (Feature.Resource dep : gate.required) visit(dep, path);
        for (Feature.Resource dep : gate.optional) if (gates.containsKey(dep)) visit(dep, path);
        path.remove(key);
        order.add(key);
    }

    private synchronized void finish(Feature.Resource key, RpcDispatcher.Result result) {
        if (stage == Stage.CLOSED) return;
        completed.put(key, result);
        refreshDependencies();
    }

    private boolean available(Feature.Resource key) {
        Gate gate = gates.get(key);
        return gate != null && gate.enabled && completed.get(key) == RpcDispatcher.Result.SUCCESS;
    }

    private void refreshDependencies() {
        for (Feature.Resource key : order) {
            Gate gate = gates.get(key);
            boolean enabled = gate.permitted;
            for (Feature.Resource dep : gate.required) {
                enabled &= available(dep);
                RpcDispatcher.Result result = completed.get(dep);
                if (gates.get(dep).progress == null || (result != null && result != RpcDispatcher.Result.SUCCESS)) {
                    dispatcher.block(gate.progress);
                }
            }
            gate.enabled = enabled;
        }
        dispatcher.refresh();
        if (stage == Stage.ACTIVE) announce();
    }

    public synchronized void permissionsChanged(PermissionProfile profile) {
        if (stage == Stage.CLOSED) return;
        for (Map.Entry<Feature.Resource, Gate> entry : gates.entrySet()) {
            Gate gate = entry.getValue();
            gate.permitted = gate.allowed(entry.getKey(), profile);
        }
        refreshDependencies();
    }

    private void announce() {
        for (Map.Entry<Feature.Resource, Gate> entry : gates.entrySet()) {
            Gate gate = entry.getValue();
            for (Feature.Resource dep : gate.optional) {
                boolean value = available(dep);
                if (!Boolean.valueOf(value).equals(gate.optionalState.put(dep, value))) {
                    gate.owner.onOptionalChanged(entry.getKey(), dep, value);
                }
            }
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
        List<String> waiting = new ArrayList<>();
        for (Map.Entry<Feature.Resource, Gate> entry : gates.entrySet()) {
            if (!entry.getValue().permitted) denied.add(entry.getKey().label);
            else if (!entry.getValue().enabled) waiting.add(entry.getKey().label);
            for (RpcDispatcher.Step step : progress(entry.getKey())) {
                counts.put(step, counts.getOrDefault(step, 0) + 1);
            }
        }
        return stage + " " + counts + " 权限受限=" + denied + " 依赖未就绪=" + waiting;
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

    public synchronized boolean ready(Feature.Resource key) {
        return stage == Stage.ACTIVE && available(key);
    }
}

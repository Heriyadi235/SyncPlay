package com.xigaigai.syncglance.activity;

import com.xigaigai.syncglance.R;
import com.xigaigai.syncglance.vehicle.VehicleData;
import com.xigaigai.syncglance.vehicle.api.VehicleDataProvider.*;
import com.xigaigai.syncglance.vehicle.api.Catalog;
import java.util.*;

/** 每个采样周期一组订阅，避免低频字段跟随车速轮询。 */
final class TelemetryFields implements AutoCloseable {
    static final List<String> DEFAULTS = Arrays.asList("speed", "rpm");
    static final List<FieldSpec> OPTIONS = options();
    private final Map<Long, Subscription> groups = new HashMap<>();
    private final Mode mode;
    private final Listener listener;

    private static List<FieldSpec> options() {
        List<FieldSpec> result = new ArrayList<>();
        for (Group g : new Group[]{Group.TELEMETRY, Group.STATUS, Group.INFO})
            for (FieldSpec spec : Catalog.FIELDS.values())
                if (spec.group == g && spec.recordable && !spec.sensitive && spec.periodMs > 0)
                    result.add(spec);
        return Collections.unmodifiableList(result);
    }

    static Set<String> select(Collection<String> requested) {
        Set<String> ids = new LinkedHashSet<>();
        for (FieldSpec spec : OPTIONS)
            if (requested.contains(spec.id)) ids.add(spec.id);
        if (ids.isEmpty()) ids.addAll(DEFAULTS);
        return Collections.unmodifiableSet(ids);
    }

    static Set<String> supported(Collection<String> selected, Set<String> enabled) {
        Set<String> result = new LinkedHashSet<>(select(selected));
        result.retainAll(enabled);
        if (result.isEmpty()) for (String id : DEFAULTS) if (enabled.contains(id)) result.add(id);
        return Collections.unmodifiableSet(result);
    }

    static Map<Long,List<String>> periods(Collection<String> ids) {
        Map<Long,List<String>> map = new LinkedHashMap<>();
        for (FieldSpec spec : OPTIONS)
            if (ids.contains(spec.id)) map.computeIfAbsent(spec.periodMs, k -> new ArrayList<>()).add(spec.id);
        return map;
    }

    TelemetryFields(Collection<String> ids, Mode mode, Listener listener) {
        this.mode = mode;
        this.listener = listener;
        update(ids);
    }

    void update(Collection<String> ids) {
        Map<Long,List<String>> wanted = periods(ids);
        for (Long period : new ArrayList<>(groups.keySet()))
            if (!wanted.containsKey(period)) groups.remove(period).close();
        wanted.forEach((period, fields) -> {
            Demand demand = mode == Mode.ALL_SAMPLES ? Demand.record(fields,period) : Demand.every(fields, period, mode);
            Subscription old = groups.get(period);
            if (old == null) groups.put(period, VehicleData.get().subscribe(demand, listener));
            else old.update(demand);
        });
    }

    @Override public void close() {
        for (Subscription sub : groups.values()) sub.close();
        groups.clear();
    }
}

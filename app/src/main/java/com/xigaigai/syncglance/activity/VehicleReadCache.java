package com.xigaigai.syncglance.activity;

import com.xigaigai.syncglance.vehicle.api.VehicleDataProvider;
import com.xigaigai.syncglance.vehicle.api.VehicleDataProvider.*;
import java.util.*;
import java.util.concurrent.Executor;

/** 主线程持有，离开页面后仅保留会话数据，不持有界面。 */
final class VehicleReadCache {
    private String session;
    private long started;
    private Request pending;
    private Map<String, FieldState> results = Collections.emptyMap();
    private long completed;

    boolean loading() { return pending != null; }
    long completed() { return completed; }
    FieldState get(String id) { return results.get(id); }

    void read(VehicleDataProvider provider, String id, Collection<String> fields,
              boolean manual, long now, Executor main) {
        if (!Objects.equals(id, session)) {
            clear();
            session = id;
        } else if (loading() || now - started < (manual ? 60000L : 180000L)) {
            return;
        }
        started = now;
        results = new LinkedHashMap<>();
        pending = provider.readOnce(fields, 15000, main, (field,value) -> {
            if (Objects.equals(id,session) && pending != null) results.put(field,value);
        }, values -> {
            if (!Objects.equals(id, session)) return;
            pending = null;
            results = values;
            completed = System.currentTimeMillis();
        });
    }

    void clear() {
        if (pending != null) pending.close();
        pending = null;
        session = null;
        completed = 0;
        results = Collections.emptyMap();
    }
}

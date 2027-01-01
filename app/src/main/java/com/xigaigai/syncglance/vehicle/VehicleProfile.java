package com.xigaigai.syncglance.vehicle;

import android.content.res.AssetManager;
import com.google.gson.*;
import com.xigaigai.syncglance.vehicle.api.Catalog;
import com.xigaigai.syncglance.util.Log2;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class VehicleProfile {
    enum Path { SUBSCRIBE, GET, DID, UNSUBSCRIBE }
    static final class Route {
        final List<Path> sources;
        final DidProfile did;
        final long period;
        String describe(String id) {
            StringBuilder steps = new StringBuilder();
            for (Path source : sources) {
                if (steps.length() > 0) steps.append('\n');
                switch (source) {
                    case SUBSCRIBE: steps.append("SubscribeVehicleData · " + VehicleSignals.parameter(id)); break;
                    case GET: steps.append("GetVehicleData · " + VehicleSignals.parameter(id)); break;
                    case DID: steps.append(String.format(Locale.ROOT,"ReadDID · ECU %03X / DID %04X",did.ecu,did.did)); break;
                    default: break;
                }
            }
            return steps.toString();
        }

        Route(Route existing, DidProfile fallback) {
            List<Path> paths = new ArrayList<>(existing.sources);
            if (!paths.contains(Path.DID)) paths.add(Path.DID);
            sources = Collections.unmodifiableList(paths);
            period = existing.period;
            did = fallback;
        }
        Route(String id, JsonObject row) {
            List<Path> paths = new ArrayList<>();
            for (JsonElement value : row.getAsJsonArray("sources")) {
                Path p = Path.valueOf(value.getAsString().toUpperCase(Locale.ROOT));
                if (paths.contains(p) || paths.contains(Path.DID) || p == Path.UNSUBSCRIBE ||
                        (p != Path.DID && VehicleSignals.parameter(id) == null) ||
                        (p == Path.SUBSCRIBE && !paths.isEmpty()) ||
                        (id.equals("vin") && p != Path.GET))
                    throw new IllegalArgumentException(id);
                paths.add(p);
            }
            sources = Collections.unmodifiableList(paths);
            did = paths.contains(Path.DID) ? new DidProfile(row) : null;
            if (did != null && Catalog.FIELDS.get(id).type != Double.class) throw new IllegalArgumentException(id);
            period = row.has("intervalMs") ? Math.max(500,row.get("intervalMs").getAsLong())
                    : Catalog.FIELDS.get(id).periodMs;
        }
    }
    final String name, make, model, year;
    final Map<String,Route> routes;
    final long didInterval;
    final int maxDidBatch;
    final boolean requireRunning;

    private VehicleProfile(VehicleProfile base, VehicleProfile candidates, Map<String,Route> effective) {
        name = base.name;
        make = base.make;
        model = base.model;
        year = base.year;
        VehicleProfile policy = base.make.isEmpty() ? candidates : base;
        didInterval = policy.didInterval;
        maxDidBatch = policy.maxDidBatch;
        requireRunning = true;
        routes = Collections.unmodifiableMap(effective);
    }

    VehicleProfile apply(VehicleProfile candidates, Set<String> accepted) {
        Map<String,Route> result = new HashMap<>(routes);
        for (String id : accepted) {
            Route route = candidates.routes.get(id);
            if (route == null || route.did == null || id.startsWith("pid")) continue;
            Route existing = routes.get(id);
            if (existing != null && existing.sources.contains(Path.GET)) {
                // 保留原生路径；显式验证的 DID 只做回退。转速必须独立于 DID。
                if (!id.equals("rpm")) result.put(id,new Route(existing,route.did));
            } else result.put(id,route);
        }
        return new VehicleProfile(this,candidates,result);
    }
    VehicleProfile(Reader reader, VehicleProfile base) {
        JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
        if (root.get("version").getAsInt() != 1) throw new IllegalArgumentException("version");
        name = root.get("name").getAsString();
        JsonObject match = root.getAsJsonObject("match");
        make = base == null ? "" : match.get("make").getAsString().trim();
        model = base == null ? "" : match.get("model").getAsString().trim();
        year = match != null && match.has("year") ? match.get("year").getAsString().trim() : "";
        if (base != null && (make.isEmpty() || model.isEmpty())) throw new IllegalArgumentException(name);
        requireRunning = root.has("requireRunning") && root.get("requireRunning").getAsBoolean();
        boolean batch = root.has("allowDIDBatch") ? root.get("allowDIDBatch").getAsBoolean()
                : "Ford".equalsIgnoreCase(make);
        maxDidBatch = !batch ? 1 : root.has("maxDIDBatchSize")
                ? Math.max(1,Math.min(5,root.get("maxDIDBatchSize").getAsInt())) : 5;
        didInterval = root.has("minDIDIntervalMs") ? Math.max(100,root.get("minDIDIntervalMs").getAsLong()) : 500;
        Map<String,Route> map = base == null || (root.has("inherit") && !root.get("inherit").getAsBoolean())
                ? new HashMap<>() : new HashMap<>(base.routes);
        for (Map.Entry<String,JsonElement> entry : root.getAsJsonObject("fields").entrySet()) {
            String id = entry.getKey();
            if (!Catalog.FIELDS.containsKey(id)) throw new IllegalArgumentException(id);
            Route route = new Route(id, entry.getValue().getAsJsonObject());
            if (base == null && route.did != null) throw new IllegalArgumentException(id);
            map.put(id, route);
        }
        routes = Collections.unmodifiableMap(map);
    }

    static VehicleProfile select(List<VehicleProfile> profiles, String make, String model, String year) {
        VehicleProfile generic = profiles.get(0), best = generic;
        int rank = 0;
        for (VehicleProfile profile : profiles) {
            if (profile == generic || make == null || model == null || !profile.make.equalsIgnoreCase(make.trim())
                    || !profile.model.equalsIgnoreCase(model.trim())) continue;
            if (!profile.year.isEmpty() && (year == null || !profile.year.equals(year.trim()))) continue;
            int score = profile.year.isEmpty() ? 1 : 2;
            if (score >= rank) {
                best = score == rank ? generic : profile;
                rank = score;
            }
        }
        return best;
    }

    static List<VehicleProfile> load(AssetManager assets) {
        List<VehicleProfile> result = new ArrayList<>();
        try {
            result.add(read(assets,"default.json",null));
            String[] files = assets.list("vehicles");
            if (files != null) for (String file : files) {
                if (!file.endsWith(".json") || file.equals("default.json")) continue;
                try { result.add(read(assets,file,result.get(0))); }
                catch (IOException | RuntimeException invalid) { Log2.w("Vehicle","忽略配置 " + file); }
            }
        } catch (IOException | RuntimeException invalid) { Log2.w("Vehicle","通用车辆配置读取失败"); }
        return result;
    }
    static VehicleProfile read(AssetManager assets,String file,VehicleProfile base) throws IOException {
        try (Reader reader = new InputStreamReader(assets.open("vehicles/" + file), StandardCharsets.UTF_8)) {
            return new VehicleProfile(reader,base);
        }
    }
}

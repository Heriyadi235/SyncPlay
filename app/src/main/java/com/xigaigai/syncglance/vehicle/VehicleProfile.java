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
    VehicleProfile(Reader reader, VehicleProfile base) {
        JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
        if (root.get("version").getAsInt() != 1) throw new IllegalArgumentException("version");
        name = root.get("name").getAsString();
        JsonObject match = root.getAsJsonObject("match");
        make = base == null ? "" : match.get("make").getAsString().trim();
        model = base == null ? "" : match.get("model").getAsString().trim();
        year = match != null && match.has("year") ? match.get("year").getAsString().trim() : "";
        if (base != null && (make.isEmpty() || model.isEmpty())) throw new IllegalArgumentException(name);
        didInterval = root.has("didIntervalMs") ? Math.max(500,root.get("didIntervalMs").getAsLong()) : 500;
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
    private static VehicleProfile read(AssetManager assets,String file,VehicleProfile base) throws IOException {
        try (Reader reader = new InputStreamReader(assets.open("vehicles/" + file), StandardCharsets.UTF_8)) {
            return new VehicleProfile(reader,base);
        }
    }
}

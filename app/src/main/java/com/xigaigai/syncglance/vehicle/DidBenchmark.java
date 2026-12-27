package com.xigaigai.syncglance.vehicle;

import com.google.gson.*;
import com.smartdevicelink.proxy.rpc.*;
import java.util.*;

/** 仅调试探测。每一轮先逐项建立基线，再逐步增加同 ECU 的组宽。 */
final class DidBenchmark {
    final List<List<String>> plan = new ArrayList<>();
    final VehicleProfile profile;
    final int ecu, rounds, width;
    private final Map<Integer,Stats> stats = new TreeMap<>();

    DidBenchmark(VehicleProfile profile,List<String> ids,int rounds) {
        if (ids.size() < 2 || ids.size() > 5 || rounds < 1 || rounds > 10)
            throw new IllegalArgumentException("请选择同一 ECU 的 2～5 项，1～10 轮");
        this.profile = profile;
        this.rounds = rounds;
        width = ids.size();
        Set<Integer> unique = new HashSet<>();
        int module = -1;
        for (String id : ids) {
            VehicleProfile.Route route = profile.routes.get(id);
            if (route == null || route.did == null || !unique.add(route.did.did)
                    || module != -1 && module != route.did.ecu)
                throw new IllegalArgumentException("请重新选择同一 ECU 的不同 DID");
            module = route.did.ecu;
        }
        ecu = module;
        for (int round=0; round<rounds; round++) {
            for (String id : ids) plan.add(Collections.singletonList(id));
            for (int n=2;n<=ids.size();n++) plan.add(new ArrayList<>(ids.subList(0,n)));
        }
    }
    ReadDID request(int index, JsonObject row) {
        List<Integer> locations = new ArrayList<>();
        for (String id : plan.get(index)) locations.add(profile.routes.get(id).did.did);
        row.addProperty("round",1 + index/(2*width-1));
        row.addProperty("size",locations.size());
        row.addProperty("ecu",Integer.toHexString(ecu));
        return new ReadDID().setEcuName(ecu).setDidLocation(locations);
    }
    String result(int index, ReadDIDResponse reply, JsonObject row, long start, long end) {
        List<String> group = plan.get(index);
        List<DIDResult> values = reply == null ? null : reply.getDidResult();
        if (values == null) values = Collections.emptyList();
        JsonObject details = new JsonObject();
        int valid = 0;
        for (String id : group) {
            DidProfile def = profile.routes.get(id).did;
            JsonObject field = new JsonObject();
            field.addProperty("did",String.format(Locale.ROOT,"%04X",def.did));
            int count = 0;
            Double value = null;
            for (DIDResult item : values) {
                if (item == null || !Objects.equals(item.getDidLocation(),def.did)) continue;
                count++;
                field.addProperty("code",String.valueOf(item.getResultCode()));
                field.addProperty("hex",item.getData());
                value = def.decode(item);
            }
            boolean good = count == 1 && VehicleSignals.valid(id,value);
            field.addProperty("status",count == 0 ? "MISSING" : count > 1 ? "DUPLICATE" : good ? "VALID" : "INVALID");
            if (good) { field.addProperty("value",value); valid++; }
            details.add(id,field);
        }
        row.add("fields",details);
        row.addProperty("validItems",valid);
        Stats s = stats.computeIfAbsent(group.size(),k -> new Stats());
        s.times.add((end-start)/1000000L);
        s.valid += valid;
        s.duration += Math.max(end-start,profile.didInterval*1000000L);
        boolean ok = reply != null && Boolean.TRUE.equals(reply.getSuccess())
                && valid == group.size() && values.size() == group.size();
        if (ok) {
            s.complete++;
            if (group.size() > 1 && s.complete == rounds) verified.add(new ArrayList<>(group));
        } else verified.remove(group);
        return (ok ? "完整" : reply == null ? "超时" : "未完整") + " " + valid + "/" + group.size();
    }

    final Set<List<String>> verified = new LinkedHashSet<>();
    JsonObject summary() {
        JsonObject out = new JsonObject();
        stats.forEach((n,s) -> out.add(n.toString(),s.json(n)));
        return out;
    }
    String display() {
        StringBuilder text = new StringBuilder();
        stats.forEach((n,s) -> {
            JsonObject j = s.json(n);
            text.append(String.format(Locale.ROOT,
                    "\n%d 项 · 完整 %d/%d · 有效 %d/%d\n均值 %.0f / 中位 %.0f / P95 %d / 最大 %d ms · %.2f 项/s\n",
                    n,s.complete,s.times.size(),s.valid,n*s.times.size(),j.get("meanMs").getAsDouble(),
                    j.get("medianMs").getAsDouble(),j.get("p95Ms").getAsLong(),j.get("maxMs").getAsLong(),
                    j.get("estimatedValuesPerSecond").getAsDouble()));
        });
        return text.toString();
    }
    private static final class Stats {
        final List<Long> times = new ArrayList<>();
        long duration;
        int complete,valid;
        JsonObject json(int n) {
            Collections.sort(times);
            int count = times.size();
            long sum = 0;
            for (long t : times) sum += t;
            JsonObject j = new JsonObject();
            j.addProperty("requests",count);
            j.addProperty("complete",complete);
            j.addProperty("validItems",valid);
            j.addProperty("expectedItems",count*n);
            j.addProperty("meanMs",sum/(double)count);
            j.addProperty("medianMs",(times.get((count-1)/2)+times.get(count/2))/2d);
            j.addProperty("p95Ms",times.get((int)Math.ceil(count*0.95)-1));
            j.addProperty("maxMs",times.get(count-1));
            j.addProperty("estimatedValuesPerSecond",valid*1e9/duration);
            return j;
        }
    }
}

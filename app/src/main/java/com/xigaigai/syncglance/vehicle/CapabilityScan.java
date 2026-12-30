package com.xigaigai.syncglance.vehicle;

import com.google.gson.*;
import com.smartdevicelink.proxy.*;
import com.smartdevicelink.proxy.rpc.*;
import com.xigaigai.syncglance.sdl.PermissionProfile;
import com.xigaigai.syncglance.vehicle.api.Catalog;
import java.util.*;
import static com.xigaigai.syncglance.vehicle.VehicleScheduler.MS;

/** 仅在 VehicleData 工作线程推进。单请求、单字段，订阅尝试结束后先清理再继续。 */
final class CapabilityScan {
    static final List<String> KEYS = Collections.unmodifiableList(Arrays.asList(
        "rpm","speed","vin","externalTemperature","odometer","fuelLevel","fuelLevel_State",
        "gps","instantFuelConsumption","fuelRange","prndl","tirePressure","beltStatus","bodyInformation",
        "deviceStatus","driverBraking","wiperStatus","headLampStatus","engineTorque","engineOilLife",
        "accPedalPosition","steeringWheelAngle","eCallInfo","airbagStatus","emergencyEvent",
        "clusterModeStatus","myKey","turnSignal","electronicParkBrakeStatus","cloudAppVehicleID",
        "windowStatus","handsOffSteering","gearStatus","stabilityControlsStatus","climateData","seatOccupancy"));
    final VehicleData.ScanMode mode;
    final VehicleProfile profile;
    final List<String> keys = new ArrayList<>();
    final JsonObject report = new JsonObject();
    final JsonArray rows = new JsonArray();
    final StringBuilder lines = new StringBuilder();
    DidBenchmark benchmark;
    Set<String> validKeys() {
        Set<String> valid = new LinkedHashSet<>();
        for (JsonElement element : rows) {
            JsonObject item = element.getAsJsonObject();
            String id = item.get("parameter").getAsString();
            if (!id.startsWith("pid") && ("VALID".equals(item.get("result").getAsString())
                    || ("NOTIFIED".equals(item.get("result").getAsString())
                    && item.has("notification") && "VALID".equals(item.get("notification").getAsString()))))
                valid.add(id);
        }
        return valid;
    }
    void benchmark(DidBenchmark batch) {
        benchmark = batch;
        keys.clear();
        for (List<String> group : batch.plan) keys.add(groupLabel(group));
        report.addProperty("rounds",batch.rounds);
        report.addProperty("minIntervalMs",profile.didInterval);
    }
    private static String groupLabel(List<String> ids) {
        StringBuilder text = new StringBuilder();
        for (String id : ids) {
            if (text.length() > 0) text.append(" + ");
            text.append(id);
        }
        return text.toString();
    }
    RPCRequest expirePending(long now) {
        if (pending == null || now - sent < 5000 * MS) return null;
        RPCRequest expired = pending;
        cancelled = true;
        finish(expired,null,now);
        return expired;
    }
    boolean needsEngine() {
        return !cancelled && pending == null && rows.size() < keys.size()
                && (mode == VehicleData.ScanMode.DID || benchmark != null);
    }
    private RPCRequest pending;
    private long sent, due, waitUntil;
    private String key;
    String parameter() { return key; }
    private JsonObject row;
    private boolean cleanup, notified;
    boolean cancelled, done;

    CapabilityScan(VehicleData.ScanMode mode, VehicleProfile profile, PowerState manual, PowerState observed) {
        this.mode = mode;
        this.profile = profile;
        if (mode == VehicleData.ScanMode.DID) {
            for (String id : Catalog.FIELDS.keySet()) {
                VehicleProfile.Route r = profile.routes.get(id);
                if (r != null && r.did != null) keys.add(id);
            }
        } else keys.addAll(KEYS);
        report.addProperty("mode",mode.name());
        report.addProperty("profile",profile.name);
        report.addProperty("testState",manual.name());
        report.addProperty("observedState",observed.name());
        report.addProperty("startedUtcMs",System.currentTimeMillis());
        report.add("results",rows);
    }

    private static void capture(JsonObject target, String name, RPCMessage message) {
        if (message == null) return;
        try {
            target.add(name,JsonParser.parseString(message.serializeJSON().toString()));
        } catch (Exception failure) {
            target.addProperty(name + "Error",failure.getClass().getSimpleName());
        }
    }

    String export(PowerState endState) {
        report.addProperty("schema",1);
        report.addProperty("cancelled",cancelled);
        report.addProperty("observedEndState",endState.name());
        report.addProperty("endedUtcMs",System.currentTimeMillis());
        int attempts = 0, valid = 0, accepted = 0, notifications = 0;
        for (JsonElement element : rows) {
            JsonObject item = element.getAsJsonObject();
            if (item.has("sentUtcMs")) attempts++;
            if ("VALID".equals(item.get("result").getAsString())) valid++;
            if (item.has("accepted")) accepted++;
            if (item.has("notification")) notifications++;
        }
        if (benchmark != null) report.add("batchStatistics",benchmark.summary());
        report.addProperty("attempts",attempts);
        report.addProperty("validValues",valid);
        report.addProperty("acceptedSubscriptions",accepted);
        report.addProperty("notificationsObserved",notifications);
        return new GsonBuilder().setPrettyPrinting().create().toJson(report);
    }

    String status() {
        return (done ? cancelled ? "已中止" : "已完成" : cancelled ? "正在结束" : "探测中")
                + "  " + rows.size() + " / " + keys.size() + (row == null ? "" : "  " + key)
                + (benchmark == null ? "" : benchmark.display())
                + (keys.isEmpty() ? "\n该车型没有 DID 配置" : "\n" + lines);
    }
    void abort() {
        cancelled = true;
        if (row != null) record("INTERRUPTED");
        done = true;
    }
    private void record(String result) {
        row.addProperty("result",result);
        rows.add(row);
        lines.append(key).append("  ·  ").append(result);
        if (row.has("value")) lines.append("  ").append(row.get("value").getAsString());
        if (row.has("latencyMs")) lines.append("  ").append(row.get("latencyMs")).append(" ms");
        lines.append('\n');
        row = null;
        cleanup = notified = false;
        waitUntil = 0;
    }
    RPCRequest next(long now, PermissionProfile grants, VehicleScheduler scheduler) {
        if (done) return null;
        if (pending != null) {
            if (now - sent < 5000 * MS) return null;
            scheduler.expired(expirePending(now));
        }
        if (now < due) return null;
        if (cleanup) {
            if (!notified && !cancelled && now < waitUntil) return null;
            if (scheduler.blocked(VehicleProfile.Path.UNSUBSCRIBE,key) ||
                    !grants.permits("UnsubscribeVehicleData",false,key)) {
                record("CLEANUP_NOT_ALLOWED");
                cancelled = true;
            } else return send(new UnsubscribeVehicleData(),now);
        }
        while (!cancelled && rows.size() < keys.size()) {
            key = keys.get(rows.size());
            row = new JsonObject();
            row.addProperty("parameter",key);
            boolean did = mode == VehicleData.ScanMode.DID || benchmark != null;
            boolean sub = mode == VehicleData.ScanMode.SUBSCRIBE;
            if (scheduler.blocked(did ? VehicleProfile.Path.DID : sub ? VehicleProfile.Path.SUBSCRIBE
                    : VehicleProfile.Path.GET,key)) {
                cancelled = true;
                record("WAITING_FOR_LATE_RESPONSE");
                break;
            }
            String rpc = did ? "ReadDID" : sub ? "SubscribeVehicleData" : "GetVehicleData";
            PermissionProfile.Decision decision = grants.check(rpc,"FULL",did ? new String[0] : new String[]{key});
            row.addProperty("permission",decision.name());
            if (decision != PermissionProfile.Decision.ALLOWED) { record(decision.name()); continue; }
            if (benchmark != null) {
                boolean denied = false;
                for (String id : benchmark.plan.get(rows.size()))
                    if (scheduler.userDenied(VehicleSignals.parameter(id))) denied = true;
                if (denied) { record("USER_DISALLOWED"); continue; }
                return send(benchmark.request(rows.size(),row),now);
            }
            if (did) {
                String param = VehicleSignals.parameter(key);
                if (param != null && scheduler.userDenied(param)) { record("USER_DISALLOWED"); continue; }
                DidProfile def = profile.routes.get(key).did;
                row.addProperty("address",String.format(Locale.ROOT,"%03X/%04X",def.ecu,def.did));
                return send(def.request(),now);
            }
            if (scheduler.userDenied(key)) { record("USER_DISALLOWED"); continue; }
            if (sub) {
                if (!grants.permits("OnVehicleData",false,key) || !grants.permits("UnsubscribeVehicleData",false,key)) {
                    record("NO_NOTIFICATION_OR_RELEASE_PERMISSION"); continue;
                }
                if (scheduler.subscribed.stream().anyMatch(id -> key.equals(VehicleSignals.parameter(id)))) {
                    record("IN_USE"); continue;
                }
            }
            return send(sub ? new SubscribeVehicleData() : new GetVehicleData(),now);
        }
        done = true;
        return null;
    }

    private RPCRequest send(RPCRequest request, long now) {
        sent = now;
        pending = request;
        if (!(request instanceof UnsubscribeVehicleData)) row.addProperty("sentUtcMs",System.currentTimeMillis());
        if (!(request instanceof ReadDID)) request.setParameters(key,true);
        due = now + (request instanceof ReadDID ? profile.didInterval : 250) * MS;
        capture(row,request instanceof UnsubscribeVehicleData ? "unsubscribeRequest" : "request",request);
        return request;
    }

    void notification(OnVehicleData message) {
        if (row == null || mode != VehicleData.ScanMode.SUBSCRIBE || notified ||
                (!(pending instanceof SubscribeVehicleData) && !cleanup)) return;
        Object value = message.getParameters(key);
        if (value != null) {
            notified = true;
            capture(row,"onVehicleData",message);
            row.addProperty("notification",classify(key,value));
        }
    }

    static String classify(String key, Object value) {
        if (value == null) return "MISSING";
        if (Catalog.FIELDS.containsKey(key)) {
            Object normalized = value instanceof Number ? ((Number)value).doubleValue() : value.toString().trim();
            return VehicleSignals.valid(key,normalized) ? "VALID" : "INVALID";
        }
        if (value instanceof Map && ((Map<?,?>)value).isEmpty() ||
                value instanceof Collection && ((Collection<?>)value).isEmpty()) return "MISSING";
        String text = value.toString().trim();
        if (text.isEmpty() || text.equals("UNKNOWN") || text.contains("NOT_AVAILABLE") ||
                text.equals("INVALID") || text.equals("NOT_SUPPORTED")) return "UNAVAILABLE";
        return value instanceof Number && Double.isFinite(((Number)value).doubleValue())
                || value instanceof Boolean ? "VALID" : "PRESENT_UNVERIFIED";
    }

    void finish(RPCRequest request, RPCResponse reply, long now) {
        if (done || request != pending || request == null) return;
        pending = null;
        boolean release = request instanceof UnsubscribeVehicleData;
        capture(row,release ? "unsubscribeRequest" : "request",request);
        capture(row,release ? "unsubscribeResponse" : "response",reply);
        boolean sub = request instanceof SubscribeVehicleData;
        try {
            String code = reply == null ? "TIMEOUT" : String.valueOf(reply.getResultCode());
            boolean ok = reply != null && Boolean.TRUE.equals(reply.getSuccess());
            row.addProperty(release ? "releaseMs" : "latencyMs",(now-sent)/MS);
            row.addProperty(release ? "releaseCode" : "responseCode",code);
            if (sub || release) {
                VehicleDataResult item = reply == null ? null :
                        (VehicleDataResult)reply.getObject(VehicleDataResult.class,key);
                String fieldCode = item == null ? code : String.valueOf(item.getResultCode());
                row.addProperty(release ? "releaseItem" : "subscribeItem",fieldCode);
                boolean accepted = ok && item != null && "SUCCESS".equals(fieldCode);
                if (release) {
                    if (!accepted && !"DATA_NOT_SUBSCRIBED".equals(fieldCode)) {
                        cancelled = true;
                        record("RELEASE_FAILED");
                    } else record(!row.has("accepted") ? "SUB_UNCONFIRMED" :
                            notified ? "NOTIFIED" : "ACCEPTED_NO_NOTIFICATION");
                } else if (accepted || reply == null || (ok && item == null)) {
                    if (accepted) row.addProperty("accepted",true);
                    cleanup = true;
                    waitUntil = now + (accepted ? 3000 : 0) * MS;
                } else record(fieldCode);
                return;
            }
            if (benchmark != null) {
                record(benchmark.result(rows.size(),(ReadDIDResponse)reply,row,sent,now));
                if ("DISALLOWED".equals(code) || "USER_DISALLOWED".equals(code)) cancelled = true;
                return;
            }
            if (!ok && (!(request instanceof ReadDID) || !"INVALID_DATA".equals(code))) {
                record(code);
                return;
            }
            if (request instanceof ReadDID) {
                DidProfile def = profile.routes.get(key).did;
                List<DIDResult> list = ((ReadDIDResponse)reply).getDidResult();
                if (list != null && list.size() > 1) { record("UNEXPECTED_RESULTS"); return; }
                if (list != null) for (DIDResult result : list) {
                    if (result == null || !Objects.equals(result.getDidLocation(),def.did)) continue;
                    row.addProperty("rawHex",result.getData());
                    row.addProperty("itemCode",String.valueOf(result.getResultCode()));
                    if ("IGNORED".equals(String.valueOf(result.getResultCode()))) {
                        record("IGNORED（无数据）");
                        return;
                    }
                    Double decoded = def.decode(result);
                    if (decoded != null) row.addProperty("value",decoded);
                    record(VehicleSignals.valid(key,decoded) ? "VALID" : "INVALID_OR_UNAVAILABLE");
                    return;
                }
                record("MISSING");
            } else {
                Object value = reply.getParameters(key);
                if (value != null) row.addProperty("value",value.toString());
                record(classify(key,value));
            }
        } catch (RuntimeException malformed) {
            if (sub) {
                cleanup = true;
                waitUntil = now;
            } else {
                if (release) cancelled = true;
                record("MALFORMED");
            }
        }
    }
}

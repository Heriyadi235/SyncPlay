package com.xigaigai.syncglance.vehicle;

import com.smartdevicelink.proxy.*;
import com.smartdevicelink.proxy.rpc.*;

import com.xigaigai.syncglance.sdl.PermissionProfile;
import com.xigaigai.syncglance.vehicle.api.Catalog;
import java.util.*;
import java.util.function.Function;
import static com.xigaigai.syncglance.vehicle.VehicleProfile.Path.*;
import static com.xigaigai.syncglance.vehicle.api.VehicleDataProvider.*;
import static com.xigaigai.syncglance.sdl.PermissionProfile.Decision.USER_DISALLOWED;

/** 单线程驱动。每次只领取当前到期的一个操作，没有历史请求队列。 */
final class VehicleScheduler {
    static final long MS = 1_000_000L;
    static final class Op {
        final String id, param;
        final VehicleProfile.Path path;
        final long sent;
        final RPCRequest request;
        final Channel channel;
        List<Op> group;
        String stats = "";
        Op(String id, VehicleProfile.Path path, long now, Channel channel) {
            this.id = id; this.path = path; this.sent = now; this.channel = channel;
            param = VehicleSignals.parameter(id);
            if (path == DID) request = channel.route.did.request();
            else {
                request = path == SUBSCRIBE ? new SubscribeVehicleData()
                        : path == UNSUBSCRIBE ? new UnsubscribeVehicleData() : new GetVehicleData();
                request.setParameters(param, true);
            }
        }
    }
    private static final class Channel {
        final VehicleProfile.Route route;
        final Set<VehicleProfile.Path> failed = EnumSet.noneOf(VehicleProfile.Path.class);
        long due, lastAttempt;
        boolean probed, denied;
        int errors;
        String fallback = "";
        Channel(VehicleProfile.Route route) { this.route = route; }
    }
    final VehicleStream stream;
    final Function<String,String> identity;
    final Map<String,Channel> channels = new LinkedHashMap<>();
    final Set<String> subscribed = new LinkedHashSet<>();
    private final Map<String,Long> unsubscribeAfter = new HashMap<>();
    private PermissionProfile permissions = PermissionProfile.UNKNOWN;
    private VehicleProfile profile;
    private Op pending;
    final DidTiming timing = new DidTiming();
    private long nextDid;
    private long rpmUntil, retryRpm;
    // 预检结果属于注册会话，不随焦点、车型或订阅需求重置。
    private GetVehicleData initialRequest;
    private Reason initialResult = Reason.WAITING;

    private boolean simulated;
    boolean simulated() { return simulated; }
    void simulate(boolean enabled, long now) {
        if (simulated == enabled) return;
        simulated = enabled;
        if (profile != null) configure(profile,permissions,false,now);
        if (enabled) power = PowerState.UNKNOWN;
    }

    boolean readyForData() { return initialResult == Reason.OK; }

    GetVehicleData startPreflight() {
        if (simulated || initialResult != Reason.WAITING || initialRequest != null ||
                stream.session().connection != Connection.READY ||
                !permitted("GetVehicleData","rpm") || userDenied("rpm")) return null;
        return initialRequest = new GetVehicleData().setRpm(true);
    }

    boolean finishPreflight(GetVehicleData request, RPCResponse reply, long now) {
        if (initialRequest == null || initialRequest != request) return false;
        initialRequest = null;
        initialResult = Reason.INVALID_VALUE;
        Object value;
        try {
            if (reply == null) { initialResult = Reason.TIMEOUT; return true; }
            if (!Boolean.TRUE.equals(reply.getSuccess())) { initialResult = Reason.REJECTED; return true; }
            value = VehicleSignals.read(reply,"rpm");
        } catch (RuntimeException malformed) { return true; }
        if (value == null) { initialResult = Reason.MISSING; return true; }
        if (!VehicleSignals.valid("rpm",value)) return true;
        initialResult = Reason.OK;
        if (!simulated && stream.session().connection == Connection.READY && permitted("GetVehicleData","rpm")
                && !userDenied("rpm")) {
            Channel rpm = channels.get("rpm");
            rpm.probed = true;
            rpm.lastAttempt = now;
            if (rpm.route != null && choose("rpm",rpm) == GET) rpm.due = now + period("rpm",rpm) * MS;
            accept("rpm",value,now,Source.QUERY);
        }
        return true;
    }

    String preflightStatus() {
        if (readyForData()) return "转速预检通过";
        if (initialRequest != null) return "正在预检转速";
        if (initialResult == Reason.WAITING) return "等待车机授权转速查询";
        return "转速预检失败（" + initialResult + "），本次连接暂停车辆取数，请重新连接";
    }

    void resolveBlocked(long now) {
        if (initialResult == Reason.WAITING || readyForData()) return;
        for (String id : stream.wanted()) {
            stream.state(id,Capability.UNVERIFIED,Quality.UNAVAILABLE,initialResult,now);
            stream.resolve(id,stream.field(id));
        }
    }
    private boolean running;
    private final Set<List<String>> groups = new LinkedHashSet<>();
    private final Set<List<String>> rejected = new HashSet<>();

    void revoke(List<String> group) { groups.remove(group); rejected.remove(group); }

    void verified(List<String> ids) {
        if (ids.size() < 2 || ids.size() > 5) return;
        int ecu = -1;
        Set<Integer> unique = new HashSet<>();
        for (String id : ids) {
            VehicleProfile.Route route = profile.routes.get(id);
            if (route == null || route.did == null || !unique.add(route.did.did)
                    || (ecu >= 0 && route.did.ecu != ecu)) return;
            ecu = route.did.ecu;
        }
        groups.add(new ArrayList<>(ids));
    }

    boolean engineReady(long now) { return now < rpmUntil && running; }

    Op checkRpm(long now) {
        Channel rpm = channels.get("rpm");
        if (simulated || pending != null || now < rpmUntil || now < retryRpm || rpm == null || rpm.denied
                || userDenied("rpm") || !permitted("GetVehicleData","rpm")) return null;
        rpm.lastAttempt = now;
        retryRpm = now + 3000 * MS;
        return pending = new Op("rpm",GET,now,rpm);
    }

    private void mergeDue(Op first, Set<String> due) {
        List<String> best = null;
        for (List<String> ids : groups)
            if (!rejected.contains(ids) && ids.contains(first.id) && due.containsAll(ids) && (best == null || ids.size() > best.size()))
                best = ids;
        if (best == null) return;
        List<Integer> addresses = new ArrayList<>();
        first.group = new ArrayList<>();
        for (String id : best) {
            Channel c = channels.get(id);
            c.lastAttempt = first.sent;
            addresses.add(c.route.did.did);
            first.group.add(id.equals(first.id) ? first : new Op(id,DID,first.sent,c));
        }
        ((ReadDID)first.request).setDidLocation(addresses);
    }
    volatile PowerState power = PowerState.UNKNOWN;

    private void observe(String id, Object value, long now) {
        PowerState next = power.observe(id,value);
        if (next == power) return;
        power = next;
        for (String field : stream.wanted()) {
            Channel channel = channels.get(field);
            if (field.equals(id) || channel == null || channel.denied ||
                    (channel.failed.isEmpty() && channel.errors == 0)) continue;
            Channel fresh = new Channel(channel.route);
            channels.put(field,fresh);
            diagnostics.remove(field);
            availability(field,fresh,now);
        }
    }
    private final Map<String,String> diagnostics = new HashMap<>();

    VehicleScheduler(VehicleStream stream, Function<String,String> identity) {
        this.stream = stream;
        this.identity = identity;
    }
    Map<String,String> diagnostics() { return new HashMap<>(diagnostics); }

    void configure(VehicleProfile next, PermissionProfile grants, boolean newSession, long now) {
        if (newSession || stream.session().connection != Connection.READY) power = PowerState.UNKNOWN;
        if (newSession) {
            initialRequest = null;
            initialResult = Reason.WAITING;
            pending = null;
            nextDid = 0;
            subscribed.clear();
            unsubscribeAfter.clear();
        }
        if (newSession || profile != next) { timing.clear(); groups.clear(); rejected.clear(); }
        rpmUntil = retryRpm = 0;
        diagnostics.clear();
        profile = next;
        permissions = grants;
        channels.clear();
        for (String id : Catalog.FIELDS.keySet()) {
            VehicleProfile.Route route = profile.routes.get(id);
            Channel c = new Channel(route);
            channels.put(id,c);
            availability(id,c,now);
        }
    }

    void reprobe(Set<String> ids, long now) {
        for (String id : ids) {
            if (!stream.wanted().contains(id) || !channels.containsKey(id)) continue;
            Channel c = new Channel(channels.get(id).route);
            channels.put(id,c);
            diagnostics.remove(id);
            availability(id,c,now);
        }
    }

    boolean busy(long now) {
        if (timedOut(now)) finish(pending,null,now);
        return pending != null || now < nextDid;
    }
    void reserveDid(long now) { nextDid = now + profile.didInterval * MS; }

    boolean timedOut(long now) { return pending != null && now - pending.sent >= 5000 * MS; }

    Map<String,String> routes() {
        Map<String,String> result = new HashMap<>();
        for (Map.Entry<String,Channel> entry : channels.entrySet()) {
            String id = entry.getKey(), param = VehicleSignals.parameter(id);
            Channel c = entry.getValue();
            if (c.route == null || userDenied(param) || c.denied) continue;
            List<String> options = new ArrayList<>();
            for (VehicleProfile.Path path : c.route.sources) {
                if (path == SUBSCRIBE && canSubscribe(param)) options.add("订阅");
                if (path == GET && permitted("GetVehicleData",param)) options.add("查询");
                if (path == DID && permissions.permits("ReadDID",false))
                    options.add(String.format(Locale.ROOT,"DID %03X/%04X",c.route.did.ecu,c.route.did.did));
            }
            if (!options.isEmpty()) result.put(id,options.toString().replace("[","").replace("]",""));
        }
        return result;
    }

    private boolean permitted(String rpc, String param) {
        return param != null && permissions.permits(rpc,false,param);
    }
    boolean userDenied(String param) {
        if (param == null) return false;
        for (String rpc : new String[]{"GetVehicleData","SubscribeVehicleData","OnVehicleData"})
            if (permissions.check(rpc,"FULL",param) == USER_DISALLOWED) return true;
        return false;
    }
    private boolean canSubscribe(String param) {
        return permitted("SubscribeVehicleData",param) && permitted("OnVehicleData",param)
                && permitted("UnsubscribeVehicleData",param);
    }

    private VehicleProfile.Path choose(String id, Channel c) {
        String param = VehicleSignals.parameter(id);
        if (c.route == null || c.denied || userDenied(param)) return null;
        boolean get = permitted("GetVehicleData",param) && !c.failed.contains(GET) && c.route.sources.contains(GET);
        for (VehicleProfile.Path path : c.route.sources) {
            if (c.failed.contains(path)) continue;
            if (path == SUBSCRIBE && canSubscribe(param)) {
                if (!c.probed && get && !subscribed.contains(id)
                        && (stream.interval(id) == 0 || stream.immediate(id))) return GET;
                return SUBSCRIBE;
            }
            if (path == GET && get) return GET;
            if (path == DID && permissions.permits("ReadDID",false)) return DID;
        }
        return null;
    }

    private void availability(String id, Channel c, long now) {
        if (stream.session().connection != Connection.READY) return;
        if (simulated) {
            stream.state(id,Capability.UNVERIFIED,Quality.UNAVAILABLE,Reason.RELEASED,now);
        } else if (permissions == PermissionProfile.UNKNOWN) {
            stream.state(id,Capability.UNKNOWN,Quality.UNAVAILABLE,Reason.WAITING,now);
        } else if (c.route == null || c.route.sources.isEmpty()) {
            stream.state(id,Capability.UNSUPPORTED,Quality.UNAVAILABLE,Reason.NO_ROUTE,now);
        } else if (choose(id,c) == null) {
            stream.state(id,Capability.DENIED,Quality.UNAVAILABLE,Reason.PERMISSION,now);
        } else if (stream.field(id).quality != Quality.VALID) {
            stream.state(id,Capability.UNVERIFIED,Quality.UNAVAILABLE,Reason.WAITING,now);
        }
    }

    void demandChanged(long now) {
        for (String id : channels.keySet()) {
            if (!stream.wanted().contains(id)) {
                Channel old = channels.get(id);
                if (old.lastAttempt != 0 || old.probed || subscribed.contains(id)) {
                    channels.put(id,new Channel(old.route));
                    FieldState state = stream.field(id);
                    if (state.last != null && old.route != null && old.route.period != 0 && state.quality == Quality.VALID)
                        stream.state(id,state.capability,Quality.STALE,Reason.RELEASED,now);
                }
            }
        }
    }

    private long period(String id, Channel c) {
        long requested = stream.interval(id);
        return requested > 0 ? requested : c.route.period;
    }
    private void expire(long now) {
        for (String id : stream.wanted()) {
            FieldState state = stream.field(id);
            FieldSpec spec = Catalog.FIELDS.get(id);
            if (state.quality == Quality.VALID && state.last != null && spec.expiresMs > 0
                    && !subscribed.contains(id) && now - state.last.elapsedNanos >= Math.max(spec.expiresMs,3 * stream.interval(id)) * MS)
                stream.state(id,state.capability,Quality.STALE,Reason.EXPIRED,now);
        }
    }

    Op next(long now) {
        if (stream.session().connection == Connection.READY) expire(now);
        if (pending != null) {
            if (!timedOut(now)) return null;
            finish(pending,null,now);
        }
        if (stream.session().connection != Connection.READY || profile == null) return null;
        // 模拟中仍处理在途订阅的响应，只允许发退订。
        Set<String> wanted = simulated ? Collections.emptySet() : stream.wanted();
        for (String id : subscribed) {
            Channel c = channels.get(id);
            if (wanted.contains(id) && !c.probed && choose(id,c) == SUBSCRIBE
                    && (c.failed.contains(GET) || !c.route.sources.contains(GET)
                        || !permitted("GetVehicleData",VehicleSignals.parameter(id)))) {
                if (c.due == 0) c.due = now + 3000 * MS;
                if (now >= c.due && c.route.did != null && permissions.permits("ReadDID",false)) {
                    c.failed.add(SUBSCRIBE);
                    c.fallback = "SUBSCRIBE TIMEOUT → ";
                    diagnostics.put(id,c.fallback + DID);
                    stream.state(id,Capability.UNVERIFIED,Quality.UNAVAILABLE,Reason.TIMEOUT,now);
                }
            }
            if ((!wanted.contains(id) || choose(id,c) != SUBSCRIBE)
                    && permitted("UnsubscribeVehicleData",VehicleSignals.parameter(id))
                    && now >= unsubscribeAfter.getOrDefault(id,0L))
                return pending = new Op(id,UNSUBSCRIBE,now,c);
        }
        String selected = null;
        VehicleProfile.Path path = null;
        long earliest = Long.MAX_VALUE;
        Set<String> dueDids = new LinkedHashSet<>();
        for (String id : wanted) {
            Channel c = channels.get(id);
            if (c == null) continue;
            boolean once = stream.immediate(id);
            VehicleProfile.Path candidate = choose(id,c);
            if (candidate == null && once && permissions != PermissionProfile.UNKNOWN) {
                availability(id,c,now);
                stream.resolve(id,stream.field(id));
                continue;
            }
            long rate = stream.interval(id);
            boolean subscribedNow = subscribed.contains(id);
            boolean refresh = candidate == SUBSCRIBE && subscribedNow && !c.failed.contains(GET)
                    && c.route.sources.contains(GET) && permitted("GetVehicleData",VehicleSignals.parameter(id));
            long due = c.due;
            if (c.probed && c.errors == 0 && rate > 0 && (candidate != SUBSCRIBE || refresh))
                due = c.lastAttempt + rate * MS;
            if (once) due = 0;
            if (due > now) continue;
            if (candidate == null || (candidate == DID && now < nextDid)) continue;
            if (candidate == SUBSCRIBE && subscribed.contains(id)) {
                if (refresh && (once || !c.probed ||
                        (rate > 0 && now - c.lastAttempt >= Math.max(5000L,rate) * MS))) candidate = GET;
                else continue;
            }
            if (!once && rate == 0 && c.route.period == 0 && stream.field(id).quality == Quality.VALID) continue;
            if (candidate == DID) dueDids.add(id);
            if (candidate == DID && profile.requireRunning && !engineReady(now)) continue;
            if (id.equals("vin") && once) due = -1;
            if (due >= earliest) continue;
            earliest = due;
            selected = id;
            path = candidate;
        }
        if (!"vin".equals(selected) && !dueDids.isEmpty() && profile.requireRunning && !engineReady(now)) {
            Op check = checkRpm(now);
            if (check != null) return check;
            for (String id : dueDids) {
                stream.state(id,Capability.UNVERIFIED,Quality.UNAVAILABLE,Reason.WAITING,now);
                if (stream.immediate(id)) stream.resolve(id,stream.field(id));
            }
        }
        if (selected == null) return null;
        Channel c = channels.get(selected);
        c.lastAttempt = now;
        if (path == DID) nextDid = now + profile.didInterval * MS;
        pending = new Op(selected,path,now,c);
        if (path == DID) mergeDue(pending,dueDids);
        return pending;
    }

    boolean active() {
        return pending != null || (stream.session().connection == Connection.READY
                && ((!simulated && !stream.wanted().isEmpty()) || !subscribed.isEmpty()));
    }

    private boolean accept(String id, Object value, long now, Source source) {
        if (!VehicleSignals.valid(id,value)) return false;
        if (id.equals("vin")) {
            String key = identity.apply((String)value);
            Session s = stream.session();
            if (s.vehicleKey != null && !s.vehicleKey.equals(key)) return false;
            if (s.vehicleKey == null) stream.connect(new Session(s.sessionId,key,s.hmi,s.connection,
                    Reason.IDENTITY,s.anchorElapsedNanos,s.anchorUtcMillis),now);
            value = key;
        }
        if (id.equals("rpm") && source != Source.DIAGNOSTIC) {
            running = (Double)value > 200;
            rpmUntil = now + 3000 * MS;
        }
        stream.sample(id,value,now,source);
        observe(id,value,now);
        return true;
    }

    void notification(OnVehicleData message, long now) {
        if (simulated) return;
        if (stream.session().connection != Connection.READY) return;
        for (String id : stream.wanted()) {
            Channel c = channels.get(id);
            if (c == null || choose(id,c) != SUBSCRIBE ||
                    (!subscribed.contains(id) && !(pending != null && pending.path == SUBSCRIBE && pending.id.equals(id)))) continue;
            try {
                Object value = VehicleSignals.read(message,id);
                if (value == null) continue;
                if (accept(id,value,now,Source.NOTIFICATION)) {
                    c.probed = true;
                    c.lastAttempt = now;
                    c.errors = 0;
                } else invalidNotification(id,c,now);
            } catch (RuntimeException invalid) {
                invalidNotification(id,c,now);
            }
        }
    }

    private void invalidNotification(String id, Channel c, long now) {
        stream.state(id,stream.field(id).capability,Quality.INVALID,Reason.INVALID_VALUE,now);
        c.probed = false;
        c.due = now;
    }

    void finish(Op op, RPCResponse response, long now) {
        if (op == null || pending != op) return;
        pending = null;
        if (op.group == null) {
            finishOne(op,response,now,null);
            return;
        }
        List<DIDResult> values = null;
        if (response instanceof ReadDIDResponse) {
            try { values = ((ReadDIDResponse)response).getDidResult(); }
            catch (RuntimeException malformed) { /* 无法解析的数组按缺项处理 */ }
        }
        List<String> ids = new ArrayList<>();
        for (Op part : op.group) ids.add(part.id);
        String stats = response == null ? "" : timing.record(ids,(now-op.sent)/MS);
        boolean complete = values != null && values.size() == op.group.size();
        for (Op part : op.group) {
            part.stats = stats;
            DidProfile.Item item = part.channel.route.did.match(part.id,values);
            complete &= item.value != null;
            finishOne(part,response,now,item);
        }
        // 组合失效只影响后续组包，已交付的样本不回滚。
        if (!complete || !Boolean.TRUE.equals(response.getSuccess())) {
            groups.remove(ids);
            rejected.add(ids);
        }
    }

    boolean rejected(List<String> ids) { return rejected.contains(ids); }

    private void finishOne(Op op, RPCResponse response, long now, DidProfile.Item itemResult) {
        Channel c = channels.get(op.id);
        boolean success = response != null && Boolean.TRUE.equals(response.getSuccess());
        String code = response == null ? "TIMEOUT" : String.valueOf(response.getResultCode());
        Object value = null;
        try {
            if (op.path == SUBSCRIBE || op.path == UNSUBSCRIBE) {
                VehicleDataResult item = response == null ? null :
                        (VehicleDataResult) response.getObject(VehicleDataResult.class,op.param);
                if (item != null) {
                    code = String.valueOf(item.getResultCode());
                    success = (success && "SUCCESS".equals(code)) ||
                            (op.path == SUBSCRIBE ? "DATA_ALREADY_SUBSCRIBED" : "DATA_NOT_SUBSCRIBED").equals(code);
                } else success = false;
            } else if (success && op.path == GET) {
                value = VehicleSignals.read(response,op.id);
            } else if (response != null && op.path == DID) {
                if (itemResult == null) itemResult = op.channel.route.did.match(op.id,
                        ((ReadDIDResponse)response).getDidResult());
                if (!"DISALLOWED".equals(code) && !"USER_DISALLOWED".equals(code)
                        && (success || !"MISSING".equals(itemResult.status))) {
                    value = itemResult.value;
                    code = value == null ? itemResult.status : "SUCCESS";
                    success = value != null || "MISSING".equals(code);
                }
            }
        } catch (RuntimeException invalid) { success = false; code = "INVALID_DATA"; }

        if (op.path == UNSUBSCRIBE) {
            if (success || "DATA_NOT_SUBSCRIBED".equals(code)) subscribed.remove(op.id);
            else unsubscribeAfter.put(op.id,now + 30000 * MS);
            return;
        }
        if (op.path == SUBSCRIBE && (success || response == null)) {
            subscribed.add(op.id);
            unsubscribeAfter.remove(op.id);
        }
        if (op.channel == c && op.path == GET && op.id.equals("rpm") && !stream.wanted().contains("rpm")) {
            if (success) accept("rpm",value,now,Source.QUERY);
            return;
        }
        if (op.channel != c || !stream.wanted().contains(op.id) || stream.session().connection != Connection.READY) return;
        String id = op.id;
        String detail = op.path + " · " + code + " · " + (now-op.sent)/MS + " ms";
        if (op.path == DID && op.stats.isEmpty() && success && value != null)
            op.stats = timing.record(Collections.singletonList(id),(now-op.sent)/MS);
        diagnostics.put(id,c.fallback + detail + (op.stats.isEmpty() ? "" : " · " + op.stats));
        if (op.path == SUBSCRIBE && success) {
            c.due = now + 3000 * MS;
            return;
        }
        if (success && value != null && accept(id,value,now,op.path == DID ? Source.DIAGNOSTIC : Source.QUERY)) {
            c.probed = true;
            c.errors = 0;
            c.due = choose(id,c) == SUBSCRIBE ? now : op.sent + period(id,c) * MS;
            if (op.path == GET && op.param.equals("tirePressure")) {
                for (String sibling : stream.wanted()) {
                    if (id.equals(sibling) || !sibling.startsWith("tireStatus.")) continue;
                    Channel other = channels.get(sibling);
                    if (other != null && choose(sibling,other) == GET &&
                            accept(sibling,VehicleSignals.read(response,sibling),now,Source.QUERY))
                        other.due = op.sent + period(sibling,other) * MS;
                }
            }
            return;
        }
        boolean denied = "USER_DISALLOWED".equals(code) || "DISALLOWED".equals(code);
        Reason reason = denied ? Reason.PERMISSION : response == null ? Reason.TIMEOUT :
                !success ? Reason.REJECTED : value == null ? Reason.MISSING : Reason.INVALID_VALUE;
        if (op.path == DID && "IGNORED".equals(code)) {
            c.due = op.sent + period(id,c) * MS;
            stream.state(id,stream.field(id).capability,Quality.UNAVAILABLE,Reason.REJECTED,now);
            stream.resolve(id,stream.field(id));
            return;
        }
        if ("INVALID".equals(code) || "DUPLICATE".equals(code)) reason = Reason.INVALID_VALUE;
        if (denied) c.denied = true;
        if (op.path == GET) {
            c.failed.add(GET);
            if (c.route.did != null && permissions.permits("ReadDID",false)) c.failed.add(SUBSCRIBE);
        }
        if (op.path == SUBSCRIBE) c.failed.add(SUBSCRIBE);
        VehicleProfile.Path fallback = choose(id,c);
        if (fallback != null && fallback != op.path) {
            c.fallback = op.path + " " + ("SUCCESS".equals(code) ? reason : code) + " → ";
            diagnostics.put(id,c.fallback + fallback);
            c.due = now;
        } else {
            c.due = now + Math.max(period(id,c), Math.min(60000L,2000L << Math.min(5,c.errors++))) * MS;
            if (!denied && op.path == GET) c.failed.remove(GET);
            if (!denied && op.path == DID && c.errors >= 3) {
                // 未请求转速时也能恢复。冷却后至多每分钟重试一次。
                c.due = now + Math.max(60000L,period(id,c)) * MS;
                stream.resolve(id,new FieldState(Capability.UNVERIFIED,Quality.UNAVAILABLE,reason,null));
                stream.state(id,Capability.UNVERIFIED,Quality.UNAVAILABLE,reason,now);
                return;
            }
        }
        stream.state(id,denied ? Capability.DENIED : Capability.UNVERIFIED,
                reason == Reason.INVALID_VALUE ? Quality.INVALID : Quality.UNAVAILABLE,reason,now);
        if (fallback == null || fallback == op.path) stream.resolve(id,stream.field(id));
    }
}

package com.xigaigai.syncglance.vehicle;

import com.smartdevicelink.proxy.*;
import com.smartdevicelink.proxy.rpc.*;

import com.xigaigai.syncglance.sdl.PermissionProfile;
import com.xigaigai.syncglance.vehicle.api.Catalog;
import java.util.*;
import java.util.function.Function;
import static com.xigaigai.syncglance.vehicle.VehicleProfile.Path.*;
import static com.xigaigai.syncglance.vehicle.api.VehicleDataProvider.*;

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
        boolean knownDidEmpty;
        long budgetMs;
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
        boolean probed, denied, didWorked;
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
    // 手机等待结束不会取消车机的 FIFO。每类 RPC 至多保留一个未确认请求。
    private final Map<Class<?>,RPCRequest> overdue = new HashMap<>();
    void expired(RPCRequest request) {
        if (request != null) overdue.put(request.getClass(),request);
    }
    boolean late(RPCRequest request) {
        if (overdue.get(request.getClass()) != request) return false;
        overdue.remove(request.getClass());
        return true;
    }
    boolean blocked(VehicleProfile.Path path, String id) {
        if (path == SUBSCRIBE) return overdue.containsKey(SubscribeVehicleData.class);
        if (path == UNSUBSCRIBE) return overdue.containsKey(UnsubscribeVehicleData.class);
        if (path == GET && overdue.containsKey(GetVehicleData.class)) return true;
        if (path != DID && !"vin".equals(id) && !"odometer".equals(id)) return false;
        RPCRequest get = overdue.get(GetVehicleData.class);
        return overdue.containsKey(ReadDID.class) || (get != null &&
                (get.getParameters("vin") != null || get.getParameters("odometer") != null));
    }
    private void expireOp(long now) {
        expired(pending.request);
        finish(pending,null,now);
    }
    private long rpmUntil, retryRpm, lastRunningRpm;
    private static final long SHORT_RPM = 3000 * MS, STABLE_RPM = 10000 * MS;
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

    // 发送前 HMI 或授权代次变化，未上链的请求不产生超时或预检失败。
    void unsentPreflight(GetVehicleData request) {
        if (initialRequest == request) initialRequest = null;
    }
    void unsent(Op op) {
        if (op == pending) pending = null;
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
            String code = String.valueOf(reply.getResultCode());
            if (!Boolean.TRUE.equals(reply.getSuccess())) {
                switch (code) {
                    case "VEHICLE_DATA_NOT_AVAILABLE": initialResult = Reason.DATA_UNAVAILABLE; break;
                    case "DISALLOWED": case "USER_DISALLOWED": initialResult = Reason.PERMISSION; break;
                    case "TIMED_OUT": initialResult = Reason.TIMEOUT; break;
                    default: initialResult = Reason.REJECTED;
                }
                return true;
            }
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

    Reason preflightReason() {
        return initialRequest == null ? initialResult : Reason.PREFLIGHT_RUNNING;
    }
    Reason acquisitionReason() {
        if (preflightReason() != Reason.WAITING && !readyForData()) return preflightReason();
        if (simulated) return Reason.RELEASED;
        if (permissions == PermissionProfile.UNKNOWN) return Reason.WAITING;
        if (!readyForData()) {
            if (userDenied("rpm")) return Reason.PERMISSION;
            PermissionProfile.Decision decision = permissions.vehicle("GetVehicleData",level(),"rpm");
            if (decision == PermissionProfile.Decision.HMI_RESTRICTED) return Reason.FOCUS;
            return decision == PermissionProfile.Decision.ALLOWED ? Reason.WAITING : Reason.PERMISSION;
        }
        if (!routes().isEmpty()) return Reason.OK;
        for (Map.Entry<String,Channel> entry : channels.entrySet())
            if (restricted(entry.getKey(),entry.getValue())) return Reason.FOCUS;
        return Reason.PERMISSION;
    }
    void publishStatus(long now) {
        if (stream.session().connection == Connection.READY)
            stream.acquisition(acquisitionReason(),preflightReason(),now);
    }
    String preflightStatus() {
        if (readyForData()) return "转速预检通过";
        if (initialRequest != null) return "正在预检转速";
        if (initialResult == Reason.DATA_UNAVAILABLE) return "车辆数据不可用，本次连接暂停取数";
        if (initialResult == Reason.WAITING) {
            if (acquisitionReason() == Reason.FOCUS) return "当前 HMI 等级不允许转速查询";
            if (acquisitionReason() == Reason.PERMISSION) return "未获转速查询权限";
            return "等待车机授权转速查询";
        }
        return "转速预检失败（" + initialResult + "），本次连接暂停车辆取数，请重新连接";
    }

    void resolveBlocked(long now) {
        Reason reason = acquisitionReason();
        if (reason == Reason.WAITING || reason == Reason.PREFLIGHT_RUNNING || readyForData()) return;
        for (String id : stream.wanted()) {
            stream.state(id,reason == Reason.PERMISSION ? Capability.DENIED : Capability.UNVERIFIED,Quality.UNAVAILABLE,reason,now);
            stream.resolve(id,stream.field(id));
        }
    }
    private boolean running;
    boolean engineReady(long now) { return now < rpmUntil && running; }

    Op checkRpm(long now) {
        Channel rpm = channels.get("rpm");
        if (simulated || blocked(GET,"rpm") || pending != null || now < rpmUntil || now < retryRpm || rpm == null || rpm.denied
                || userDenied("rpm") || !permitted("GetVehicleData","rpm")) return null;
        rpm.lastAttempt = now;
        retryRpm = now + SHORT_RPM;
        return pending = new Op("rpm",GET,now,rpm);
    }

    private long cadence(String id) {
        return stream.continuous(id) ? period(id,channels.get(id)) : 0;
    }
    private static long budget(long rate) {
        if (rate == 0 || rate >= 5000) return 2000;
        return Math.min(1500,rate * 4 / 5);
    }
    private void mergeDue(Op first, Set<String> due) {
        long rate = cadence(first.id);
        int limit = Math.min(profile.maxDidBatch,rate == 0 || rate >= 5000 ? 5 :
                rate >= 2000 ? 4 : rate >= 1000 ? 3 : 2);
        long remaining = budget(rate) - timing.cost(first.id);
        if (limit < 2 || remaining <= 0) return;
        DidProfile seed = first.channel.route.did;
        List<Integer> addresses = new ArrayList<>();
        addresses.add(seed.did);
        for (String id : due) {
            if (addresses.size() >= limit) break;
            Channel c = channels.get(id);
            DidProfile item = c.route.did;
            if (item.ecu != seed.ecu || addresses.contains(item.did) || cadence(id) != rate
                    || timing.cost(id) > remaining) continue;
            if (first.group == null) {
                first.group = new ArrayList<>();
                first.group.add(first);
                first.budgetMs = budget(rate);
            }
            remaining -= timing.cost(id);
            addresses.add(item.did);
            c.lastAttempt = first.sent;
            first.group.add(new Op(id,DID,first.sent,c));
        }
        if (first.group != null) ((ReadDID)first.request).setDidLocation(addresses);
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
            overdue.clear();
            nextDid = 0;
            subscribed.clear();
            unsubscribeAfter.clear();
        }
        if (newSession || profile != next) { timing.clear(); }
        rpmUntil = retryRpm = lastRunningRpm = 0;
        running = false;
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
        if (timedOut(now)) expireOp(now);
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
                if (path == SUBSCRIBE && canSubscribe(id,param)) options.add("订阅");
                if (path == GET && permitted("GetVehicleData",param)) options.add("查询");
                if (path == DID && permitted("ReadDID",null))
                    options.add(String.format(Locale.ROOT,"DID %03X/%04X",c.route.did.ecu,c.route.did.did));
            }
            if (!options.isEmpty()) result.put(id,options.toString().replace("[","").replace("]",""));
        }
        return result;
    }

    String level() { return stream.session().hmi; }
    boolean permitted(String rpc, String param) {
        return permissions.vehicle(rpc,level(),param) == PermissionProfile.Decision.ALLOWED;
    }
    private boolean restricted(String id, Channel c) {
        String param = VehicleSignals.parameter(id);
        if (c.route == null || c.denied || userDenied(param)) return false;
        for (VehicleProfile.Path path : c.route.sources) {
            String rpc = path == DID ? "ReadDID" : path == GET ? "GetVehicleData" : "SubscribeVehicleData";
            if (permissions.vehicle(rpc,level(),param) != PermissionProfile.Decision.HMI_RESTRICTED) continue;
            for (String other : new String[]{"FULL","LIMITED","BACKGROUND"})
                if (permissions.vehicle(rpc,other,param) == PermissionProfile.Decision.ALLOWED) return true;
        }
        return false;
    }
    void levelChanged(long now) {
        for (Map.Entry<String,Channel> entry : channels.entrySet())
            availability(entry.getKey(),entry.getValue(),now);
        publishStatus(now);
        if (stream.session().connection == Connection.READY && !readyForData()) resolveBlocked(now);
    }
    boolean userDenied(String param) {
        if (param == null) return false;
        for (String rpc : new String[]{"GetVehicleData","SubscribeVehicleData","OnVehicleData"}) {
            PermissionProfile.Rule rule = permissions.rules().get(rpc);
            if (rule != null && rule.deniedParameters().contains(param)) return true;
        }
        return false;
    }
    private boolean canSubscribe(String id, String param) {
        // 新建需完整生命周期权限；已订阅时仅接收当前等级获准的通知。
        return subscribed.contains(id) ? permitted("OnVehicleData",param)
                : permitted("SubscribeVehicleData",param);
    }

    private VehicleProfile.Path choose(String id, Channel c) {
        String param = VehicleSignals.parameter(id);
        if (c.route == null || c.denied || userDenied(param)) return null;
        boolean get = permitted("GetVehicleData",param) && !c.failed.contains(GET) && c.route.sources.contains(GET);
        for (VehicleProfile.Path path : c.route.sources) {
            if (c.failed.contains(path)) continue;
            if (path == SUBSCRIBE && canSubscribe(id,param)) {
                if (!c.probed && get && !subscribed.contains(id)
                        && (stream.interval(id) == 0 || stream.immediate(id))) return GET;
                return SUBSCRIBE;
            }
            if (path == GET && get) return GET;
            if (path == DID && permitted("ReadDID",null)) return DID;
        }
        return null;
    }

    private void availability(String id, Channel c, long now) {
        if (stream.session().connection != Connection.READY) return;
        if (!readyForData() && initialResult != Reason.WAITING) {
            stream.state(id,initialResult == Reason.PERMISSION ? Capability.DENIED : Capability.UNVERIFIED,
                    Quality.UNAVAILABLE,initialResult,now);
        } else if (simulated) {
            stream.state(id,Capability.UNVERIFIED,Quality.UNAVAILABLE,Reason.RELEASED,now);
        } else if (permissions == PermissionProfile.UNKNOWN) {
            stream.state(id,Capability.UNKNOWN,Quality.UNAVAILABLE,Reason.WAITING,now);
        } else if (c.route == null || c.route.sources.isEmpty()) {
            stream.state(id,Capability.UNSUPPORTED,Quality.UNAVAILABLE,Reason.NO_ROUTE,now);
        } else if (choose(id,c) == null) {
            boolean focus = restricted(id,c);
            stream.state(id,focus ? Capability.UNVERIFIED : Capability.DENIED,Quality.UNAVAILABLE,
                    focus ? Reason.FOCUS : Reason.PERMISSION,now);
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
            expireOp(now);
        }
        if (stream.session().connection != Connection.READY || profile == null) return null;
        if (!simulated && initialResult != Reason.WAITING && !readyForData()) {
            resolveBlocked(now);
            return null;
        }
        // 模拟中仍处理在途订阅的响应，只允许发退订。
        Set<String> wanted = simulated ? Collections.emptySet() : stream.wanted();
        for (String id : subscribed) {
            Channel c = channels.get(id);
            if (wanted.contains(id) && !c.probed && choose(id,c) == SUBSCRIBE
                    && (c.failed.contains(GET) || !c.route.sources.contains(GET)
                        || !permitted("GetVehicleData",VehicleSignals.parameter(id)))) {
                if (c.due == 0) c.due = now + 3000 * MS;
                if (now >= c.due && c.route.did != null && permitted("ReadDID",null)) {
                    c.failed.add(SUBSCRIBE);
                    c.fallback = "SUBSCRIBE TIMEOUT → ";
                    diagnostics.put(id,c.fallback + DID);
                    stream.state(id,Capability.UNVERIFIED,Quality.UNAVAILABLE,Reason.TIMEOUT,now);
                }
            }
            if ((!wanted.contains(id) || choose(id,c) != SUBSCRIBE)
                    && permitted("UnsubscribeVehicleData",VehicleSignals.parameter(id))
                    && !blocked(UNSUBSCRIBE,id) && now >= unsubscribeAfter.getOrDefault(id,0L))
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
            if (once && candidate == DID && c.errors > 0 && due > now) {
                stream.resolve(id,stream.field(id));
                continue;
            }
            if (once) due = 0;
            if (due > now) continue;
            if (candidate == null || (candidate == DID && now < nextDid)) continue;
            if (candidate == SUBSCRIBE && subscribed.contains(id)) {
                if (refresh && (once || !c.probed ||
                        (rate > 0 && now - c.lastAttempt >= Math.max(5000L,rate) * MS))) candidate = GET;
                else continue;
            }
            if (blocked(candidate,id)) {
                if (once) {
                    stream.state(id,Capability.UNVERIFIED,Quality.UNAVAILABLE,Reason.TIMEOUT,now);
                    stream.resolve(id,stream.field(id));
                }
                continue;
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
            Reason wait = Reason.WAITING;
            if (blocked(GET,"rpm")) wait = Reason.TIMEOUT;
            else if (now >= rpmUntil && (userDenied("rpm") || !permitted("GetVehicleData","rpm"))) {
                wait = permissions.vehicle("GetVehicleData",level(),"rpm") == PermissionProfile.Decision.HMI_RESTRICTED
                        ? Reason.FOCUS : Reason.PERMISSION;
            }
            for (String id : dueDids) {
                stream.state(id,wait == Reason.PERMISSION ? Capability.DENIED : Capability.UNVERIFIED,
                        Quality.UNAVAILABLE,wait,now);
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
                    s.reason,s.anchorElapsedNanos,s.anchorUtcMillis,s.preflight),now);
            value = key;
        }
        if (id.equals("rpm") && source != Source.DIAGNOSTIC) {
            // 连续两次运行读数才延长有效期，长时间无需求后重新确认。
            boolean stable = running && now - lastRunningRpm <= STABLE_RPM + SHORT_RPM;
            running = (Double)value > 200;
            lastRunningRpm = running ? now : 0;
            rpmUntil = now + (running && stable ? STABLE_RPM : SHORT_RPM);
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
        if (op == null) return;
        if (pending != op) {
            if (response != null) late(op.request);
            return;
        }
        pending = null;
        if (op.group == null) {
            finishOne(op,response,now,null);
            if (op.knownDidEmpty) invalidateRunning(op.sent);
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
        boolean allEmpty = true;
        for (Op part : op.group) {
            part.stats = stats;
            DidProfile.Item item = part.channel.route.did.match(part.id,values);
            if (item.value == null || (now-op.sent)/MS > op.budgetMs) timing.invalidate(part.id);
            finishOne(part,response,now,item);
            allEmpty &= part.knownDidEmpty;
        }
        if (allEmpty) invalidateRunning(op.sent);
    }

    private void invalidateRunning(long sent) {
        // 保留补查冷却，不覆盖请求途中收到的更新转速。下次有需求时才检查。
        if (!running || lastRunningRpm > sent) return;
        running = false;
        rpmUntil = 0;
    }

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
        if (op.path != SUBSCRIBE && !permitted(op.request.getFunctionName(),op.param)) return;
        if (op.path == SUBSCRIBE && !permitted("OnVehicleData",op.param)) return;
        if (userDenied(op.param)) return;
        if (op.channel == c && op.path == GET && op.id.equals("rpm") && !stream.wanted().contains("rpm")) {
            if (success) accept("rpm",value,now,Source.QUERY);
            return;
        }
        if (op.channel != c || !stream.wanted().contains(op.id) || stream.session().connection != Connection.READY) return;
        op.knownDidEmpty = op.path == DID && c.didWorked &&
                ("IGNORED".equals(code) || "VEHICLE_DATA_NOT_AVAILABLE".equals(code));
        String id = op.id;
        String detail = op.path + " · " + ("IGNORED".equals(code) && op.path == DID ? "IGNORED（无数据）" : code) + " · " + (now-op.sent)/MS + " ms";
        if (op.path == DID && op.stats.isEmpty() && success && VehicleSignals.valid(id,value))
            op.stats = timing.record(Collections.singletonList(id),(now-op.sent)/MS);
        diagnostics.put(id,c.fallback + detail + (op.stats.isEmpty() ? "" : " · " + op.stats));
        if (op.path == SUBSCRIBE && success) {
            c.due = now + 3000 * MS;
            return;
        }
        if (success && value != null && accept(id,value,now,op.path == DID ? Source.DIAGNOSTIC : Source.QUERY)) {
            if (op.path == DID) c.didWorked = true;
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
        if (op.path == DID) {
            timing.invalidate(id);
            if ("IGNORED".equals(code)) reason = Reason.MISSING;
        }
        if ("INVALID".equals(code) || "DUPLICATE".equals(code)) reason = Reason.INVALID_VALUE;
        if (denied) c.denied = true;
        if (op.path == GET) {
            c.failed.add(GET);
            if (c.route.did != null && permitted("ReadDID",null)) c.failed.add(SUBSCRIBE);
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

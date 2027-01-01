package com.xigaigai.syncglance.vehicle;

import android.content.Context;
import android.os.SystemClock;
import com.smartdevicelink.proxy.*;
import com.smartdevicelink.proxy.rpc.*;
import com.xigaigai.syncglance.sdl.*;
import com.xigaigai.syncglance.util.Log2;
import com.xigaigai.syncglance.vehicle.api.VehicleDataProvider;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import static com.xigaigai.syncglance.vehicle.api.VehicleDataProvider.*;

/** 主进程唯一入口。SDL 只投递事件，采集与路由由独立单线程处理。 */
public final class VehicleData {
    public interface Link {
        boolean send(RegistrationSession owner, PermissionProfile grants, String level, String param, RPCRequest request, Consumer<RPCResponse> result);
    }
    private static final VehicleData INSTANCE = new VehicleData();
    public static VehicleData instance() { return INSTANCE; }
    private static volatile VehicleDataProvider override;
    public static VehicleDataProvider get() {
        VehicleDataProvider replacement = override;
        return replacement == null ? INSTANCE.stream : replacement;
    }
    public static void setForTests(VehicleDataProvider provider) { override = provider; }

    private final ScheduledThreadPoolExecutor worker = new ScheduledThreadPoolExecutor(1,
            r -> new Thread(r,"vehicle-data"));
    private final VehicleStream stream = new VehicleStream(SystemClock::elapsedRealtimeNanos,this::demand);
    private final VehicleScheduler scheduler = new VehicleScheduler(stream,this::vehicleKey);
    private List<VehicleProfile> profiles = Collections.emptyList();
    private volatile VehicleProfile profile;
    private volatile Map<String,String> routes = Collections.emptyMap();
    private volatile Map<String,String> debug = Collections.emptyMap();
    private RegistrationSession owner;
    private PermissionProfile permissions = PermissionProfile.UNKNOWN;
    private Link link;
    private ScheduledFuture<?> timer;
    private String salt;
    private volatile boolean simulation;

    public boolean simulated() { return simulation; }

    public void setSimulation(boolean enabled) {
        simulation = enabled;
        worker.execute(() -> {
            scheduler.simulate(enabled,SystemClock.elapsedRealtimeNanos());
            if (enabled) {
                if (scanning) scan.cancelled = true;
                applicable = Collections.emptySet();
                identityAttempt = null;
            } else identify(false);
            tick();
        });
    }

    // 仅在收到详情字段时保存。没有 VIN 时用会话隔离，避免串车。
    private void archive(VehicleScheduler.Op op, long received) {
        if (op.path != VehicleProfile.Path.DID && !op.id.equals("odometer") && !op.id.equals("fuelLevel")) return;
        Snapshot snapshot = stream.snapshot();
        Session session = snapshot.session;
        String key = session.vehicleKey == null ? session.sessionId : session.vehicleKey;
        android.content.SharedPreferences.Editor editor = null;
        List<VehicleScheduler.Op> parts = op.group == null ? Collections.singletonList(op) : op.group;
        for (VehicleScheduler.Op part : parts) {
            String id = part.id;
            if (!(id.equals("fuelLevel") || id.equals("odometer") || id.startsWith("tirePressure."))) continue;
            FieldState f = snapshot.fields.get(id);
            if (f == null || f.quality != Quality.VALID || f.last == null || f.last.elapsedNanos != received
                    || !(f.last.value instanceof Number)) continue;
            if (editor == null) {
                String title = registrationLabel.isEmpty() ? modelName() : registrationLabel;
                editor = prefs.edit().putString("lastVehicle",key).putString(key+".name",title)
                        .putString(key+".model",database);
            }
            editor.putFloat(key+"."+id,((Number)f.last.value).floatValue())
                    .putLong(key+".time."+id,System.currentTimeMillis());
        }
        if (editor != null) editor.apply();
    }
    private android.content.SharedPreferences prefs;
    private volatile Map<String,VehicleProfile> databases = Collections.emptyMap();
    private volatile String manualModel = "";
    private volatile String database = "";
    private volatile Set<String> applicable = Collections.emptySet();
    private String appliedSession;
    private String identityAttempt;

    public String manualModel() { return manualModel; }
    public String database() { return database; }
    public String modelName() {
        VehicleProfile probe = databases.get(database);
        return probe == null ? "未匹配" : probe.name;
    }
    public Set<String> supported() {
        VehicleProfile current = profile;
        return current == null ? Collections.emptySet() : current.routes.keySet();
    }
    public Set<String> applicable() { return applicable; }

    // 离线配置仅供展示和编辑，不写入采集器。
    private volatile VehicleProfile offlineProfile;

    public static final class Parameter {
        public final String path;
        public final long periodMs;
        Parameter(String id, VehicleProfile.Route route) {
            path = route.describe(id);
            periodMs = route.period;
        }
    }

    private VehicleProfile described;
    private Map<String,Parameter> description;
    public synchronized Map<String,Parameter> parameters(boolean offline) {
        VehicleProfile current = offline ? offlineProfile : profile;
        if (current == null) return Collections.emptyMap();
        if (current == described) return description;
        Map<String,Parameter> result = new LinkedHashMap<>();
        current.routes.forEach((id,route) -> result.put(id,new Parameter(id,route)));
        described = current;
        description = Collections.unmodifiableMap(result);
        return description;
    }

    public long spacingNanos(Sample sample) { return stream.spacingNanos(sample); }
    public long requestedMs(String id) { return stream.interval(id); }

    public Set<String> offlineTelemetryOptions() {
        VehicleProfile current = offlineProfile;
        return current == null ? Collections.emptySet() : current.routes.keySet();
    }

    static final class OfflineOptions {
        static VehicleProfile resolve(String manual, String archived, VehicleProfile fallback,
                                  VehicleProfile base, VehicleProfile probe, Set<String> saved) {
            if (probe == null || (!manual.isEmpty() && !manual.equals(archived)))
                return fallback;
            return saved.isEmpty() ? base : base.apply(probe,saved);
        }
    }

    private void refreshOfflineFields() {
        String key = prefs.getString("telemetryVehicle",prefs.getString("lastVehicle",""));
        String modelId = prefs.getString("telemetryModel",prefs.getString(key+".model",""));
        VehicleProfile probe = databases.get(modelId);
        VehicleProfile fallback = modelBase(manualModel);
        if (!manualModel.isEmpty()) {
            Set<String> manual = prefs.getStringSet("enabled."+manualModel+".manual",Collections.emptySet());
            if (!manual.isEmpty() && databases.containsKey(manualModel)) fallback = fallback.apply(databases.get(manualModel),manual);
        }
        Set<String> saved = prefs.getStringSet("enabled."+modelId+"."+key,Collections.emptySet());
        offlineProfile = OfflineOptions.resolve(manualModel,modelId,fallback,modelBase(modelId),probe,saved);
    }

    private VehicleProfile modelBase(String id) {
        if (id.equals("focus")) {
            for (VehicleProfile item : profiles)
                if (item.model.equalsIgnoreCase("C346A FOCUS CHINA")) return item;
        }
        return profiles.get(0);
    }

    private VehicleProfile baseProfile() {
        return manualModel.isEmpty() ? VehicleProfile.select(profiles,make,model,year) : modelBase(manualModel);
    }

    private String profileKey() {
        String key = stream.session().vehicleKey;
        return "enabled." + database + "." + (key == null ? "manual" : key);
    }

    private void selectProfile() {
        VehicleProfile base = baseProfile();
        String auto = Objects.toString(model,"").toLowerCase(Locale.ROOT);
        database = manualModel;
        if (database.isEmpty()) for (String id : databases.keySet())
            if (auto.contains(id)) { database = id; break; }
        VehicleProfile probe = databases.get(database);
        String key = profileKey();
        Set<String> saved = stream.session().vehicleKey != null || !manualModel.isEmpty()
                ? prefs.getStringSet(key,Collections.emptySet()) : Collections.emptySet();
        profile = probe == null || saved.isEmpty() ? base : base.apply(probe,saved);
        if (owner != null && stream.session().vehicleKey != null) {
            String vehicle = stream.session().vehicleKey;
            prefs.edit().putString("telemetryVehicle",vehicle).putString("telemetryModel",database).apply();
        }
        if (owner == null) refreshOfflineFields();
        appliedSession = key;
        applicable = Collections.emptySet();
        if (owner != null && owner.live()) reset();
    }

    public void selectModel(String id) {
        worker.execute(() -> {
            if (scanning || profiles.isEmpty() || (!id.isEmpty() && !databases.containsKey(id))) return;
            manualModel = id;
            prefs.edit().putString("manualModel",id).apply();
            selectProfile();
            scanText = "已切换车型配置";
        });
    }

    public void applyScan(boolean restore) {
        worker.execute(() -> {
            if (scanning || owner == null || database.isEmpty()) return;
            if (stream.session().vehicleKey == null && manualModel.isEmpty()) {
                scanText = "未取得 VIN，请先手动选择车型后重新探测";
                return;
            }
            String key = profileKey();
            if (restore) {
                prefs.edit().remove(key).remove("enabled." + database + ".manual").apply();
            } else {
                if (applicable.isEmpty() || !key.equals(appliedSession)) return;
                Set<String> ids = new LinkedHashSet<>(prefs.getStringSet(key,Collections.emptySet()));
                ids.addAll(applicable);
                prefs.edit().putStringSet(key,ids).putBoolean("hasProfiles",true).apply();
            }
            selectProfile();
            scanText = restore ? "已恢复内置配置" : "已应用有效 DID，原生数据优先";
        });
    }

    public void prepareScan() { worker.execute(() -> identify(true)); }

    private void identify(boolean explicit) {
        if (simulation || owner == null || !scheduler.readyForData() || stream.session().connection != Connection.READY
                || (!explicit && stream.wanted().isEmpty())
                || !scheduler.permitted("GetVehicleData","vin")
                || Objects.equals(identityAttempt,stream.session().sessionId)) return;
        if (stream.session().vehicleKey != null) return;
        identityAttempt = stream.session().sessionId;
        RegistrationSession from = owner;
        stream.readOnce(Collections.singleton("vin"),5000,worker,unused -> {
            if (owner == from && !scanning && !profileKey().equals(appliedSession)) selectProfile();
        });
    }
    public enum ScanMode { GET, SUBSCRIBE, DID, BATCH }
    private CapabilityScan scan;
    private String make, model, year;
    private volatile String registrationLabel = "";

    public String registrationLabel() { return registrationLabel; }
    private volatile String lastReport;
    public String lastReport() { return lastReport; }
    private volatile String scanText = "请停车后选择车辆状态和探测方式。";
    private volatile boolean scanning;
    public boolean scanning() { return scanning; }
    public String scanText() { return simulation ? "虚拟模式下暂停车辆探测，请先关闭虚拟数据模式" : scanText; }
    public Map<String,String> didOptions() {
        Map<String,String> options = new LinkedHashMap<>();
        VehicleProfile current = databases.get(database);
        if (current != null) for (FieldSpec spec : stream.snapshot().catalog.values()) {
            VehicleProfile.Route route = current.routes.get(spec.id);
            if (route != null && route.did != null) options.put(spec.id,String.format(Locale.ROOT,
                    "%03X / %04X  %s",route.did.ecu,route.did.did,spec.name));
        }
        return options;
    }
    public void startScan(ScanMode mode, PowerState manual) {
        startScan(mode,manual,Collections.emptyList(),1);
    }
    public void startScan(ScanMode mode, PowerState manual, Collection<String> ids, int rounds) {
        List<String> selection = new ArrayList<>(ids);
        worker.execute(() -> {
            if (simulation || scanning) return;
            if (owner == null || !owner.vehiclesReady() ||
                    stream.session().connection != Connection.READY || permissions == PermissionProfile.UNKNOWN) {
                scanText = "等待车机注册并下发车辆权限";
                return;
            }
            if (!scheduler.readyForData()) {
                scanText = scheduler.preflightStatus();
                return;
            }
            boolean diagnostic = mode == ScanMode.DID || mode == ScanMode.BATCH;
            if (diagnostic && stream.wanted().contains("vin") && stream.session().vehicleKey == null) {
                scanText = "正在读取车辆信息，请稍后再试";
                return;
            }
            VehicleProfile source = diagnostic ? databases.get(database) : profile;
            if (source == null) { scanText = "请先手动选择探测车型"; return; }
            applicable = Collections.emptySet();
            scan = new CapabilityScan(mode,source,manual,power());
            if (mode == ScanMode.DID && !selection.isEmpty()) scan.keys.retainAll(selection);
            if (mode == ScanMode.BATCH) {
                try { scan.benchmark(new DidBenchmark(source,selection,rounds)); }
                catch (IllegalArgumentException e) { scanText = e.getMessage(); return; }
            }
            scan.report.addProperty("hmi",scheduler.level());
            scan.report.addProperty("make",make);
            scan.report.addProperty("model",model);
            scan.report.addProperty("modelYear",year);
            scan.report.addProperty("protocol",owner.headUnit().protocol);
            scan.report.addProperty("display",owner.headUnit().display);
            scan.report.addProperty("permissions",permissions.describeRules());
            scan.report.addProperty("build",com.xigaigai.syncglance.util.AppInfo.GIT_REVISION);
            lastReport = null;
            scanning = true;
            scanText = scan.status();
            tick();
        });
    }
    public void cancelScan() {
        worker.execute(() -> {
            if (!scanning) return;
            scan.cancelled = true;
            tick();
        });
    }
    private void stopScan() {
        if (!scanning) return;
        scan.abort();
        publishScan();
    }
    private void publishScan() {
        scanText = scan.status();
        if (scan.done) {
            lastReport = scan.export(power());
            if (!scan.cancelled && scan.mode == ScanMode.DID) {
                Set<String> ids = scan.validKeys();
                ids.remove("rpm");
                applicable = Collections.unmodifiableSet(ids);
                appliedSession = profileKey();
            }
        }
        scanning = !scan.done;
    }
    private boolean scanTick(long now) {
        if (!scanning) return false;
        if (scheduler.busy(now)) return true;
        CapabilityScan active = scan;
        scheduler.expired(active.expirePending(now));
        if (active.needsEngine() && (!scheduler.permitted("ReadDID",null)
                || (!scheduler.engineReady(now) && !scheduler.permitted("GetVehicleData","rpm")))) {
            active.abort();
            publishScan();
            scanText = "当前 " + scheduler.level() + " 未授权诊断或转速查询";
            return false;
        }
        if (active.needsEngine() && (scheduler.blocked(VehicleProfile.Path.DID,"")
                || (!scheduler.engineReady(now) && scheduler.blocked(VehicleProfile.Path.GET,"rpm")))) {
            active.abort();
            publishScan();
            scanText = "采集超时，等待迟到回包或重新连接";
            return false;
        }
        if (active.needsEngine() && !scheduler.engineReady(now)) {
            VehicleScheduler.Op rpm = scheduler.checkRpm(now);
            scanText = !scheduler.permitted("GetVehicleData","rpm") || scheduler.userDenied("rpm")
                    ? "缺少转速读取权限，请授权或停止探测"
                    : "等待发动机运行（需原生 RPM > 200），请保持停车";
            if (rpm != null) dispatch(owner,rpm);
            return true;
        }
        RPCRequest request = active.next(now,permissions,scheduler);
        publishScan();
        if (request != null) {
            if (request instanceof ReadDID) scheduler.reserveDid(now);
            if (!link.send(owner,permissions,stream.session().hmi,active.parameter(),request,reply -> {
                long received = SystemClock.elapsedRealtimeNanos();
                worker.execute(() -> {
                    if (reply != null && scheduler.late(request)) { tick(); return; }
                    if (!scanning || active != scan) return;
                    if (!scheduler.permitted(request.getFunctionName(),active.parameter())
                            && !(request instanceof SubscribeVehicleData)) {
                        active.abort();
                    } else active.finish(request,reply,received);
                    publishScan();
                    tick();
                });
            })) {
                active.abort();
                publishScan();
            }
        }
        return scanning;
    }
    private VehicleData() { worker.setRemoveOnCancelPolicy(true); }

    public void init(Context app) {
        simulation = app.getSharedPreferences(com.xigaigai.syncglance.dashboard.Dashboards.STORE,0)
                .getBoolean(com.xigaigai.syncglance.dashboard.Dashboards.SIMULATE,false);
        worker.execute(() -> {
            scheduler.simulate(simulation,SystemClock.elapsedRealtimeNanos());
            profiles = VehicleProfile.load(app.getAssets());
            prefs = app.getSharedPreferences("vehicle-local",0);
            Map<String,VehicleProfile> files = new LinkedHashMap<>();
            if (profiles.isEmpty()) return;
            for (String id : Arrays.asList("focus","mondeo","kuga")) {
                try { files.put(id,VehicleProfile.read(app.getAssets(),"probes/"+id+".json",profiles.get(0))); }
                catch (Exception bad) { Log2.w("Vehicle","候选库读取失败 " + id); }
            }
            databases = Collections.unmodifiableMap(files);
            manualModel = prefs.getString("manualModel","");
            selectProfile();
            salt = prefs.getString("salt",null);
            if (salt == null) {
                salt = UUID.randomUUID().toString();
                prefs.edit().putString("salt",salt).apply();
            }
        });
    }

    private String vehicleKey(String vin) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest((salt + vin).getBytes(StandardCharsets.UTF_8));
            return android.util.Base64.encodeToString(hash,android.util.Base64.NO_WRAP | android.util.Base64.URL_SAFE);
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    public void begin(RegistrationSession session, Link next) {
        long now = SystemClock.elapsedRealtimeNanos(), utc = System.currentTimeMillis();
        worker.execute(() -> {
            if (profiles.isEmpty() || !session.live()) return;
            stopScan();
            registrationLabel = "";
            make = model = year = null;
            owner = session;
            scanText = "请停车后选择车辆状态和探测方式。";
            link = next;
            profile = baseProfile();
            permissions = PermissionProfile.UNKNOWN;
            stream.connect(new Session(UUID.randomUUID().toString(),null,"CONNECTING",Connection.CONNECTING,
                    Reason.WAITING,now,utc),now);
            scheduler.configure(profile,permissions,true,now);
            selectProfile();
            routes = Collections.emptyMap();
            debug = Collections.emptyMap();
        });
    }
    public void vehicle(RegistrationSession session, VehicleType type) {
        if (type == null) return;
        worker.execute(() -> {
            if (owner != session) return;
            make = type.getMake();
            model = type.getModel();
            year = type.getModelYear();
            registrationLabel = ((year == null ? "" : year.trim()) + " "
                    + (model == null ? "" : model.trim())).trim();
            if (scanning) scan.cancelled = true;
            selectProfile();
        });
    }
    public void permissions(RegistrationSession session, PermissionProfile grants) {
        worker.execute(() -> {
            if (owner != session) return;
            if (scanning && grants != permissions) scan.cancelled = true;
            permissions = grants;
            reset();
        });
    }

    public void focus(RegistrationSession session, String hmi) {
        long now = SystemClock.elapsedRealtimeNanos();
        worker.execute(() -> {
            if (owner != session || !session.live() || !session.hmi().equals(hmi)) return;
            Session old = stream.session();
            Connection connection = session.vehiclesReady() ? Connection.READY :
                    session.state() == RegistrationSession.State.STARTING ? Connection.CONNECTING : Connection.SUSPENDED;
            if (old.hmi.equals(hmi) && old.connection == connection) return;
            if (connection != Connection.READY && scanning) scan.cancelled = true;
            Reason reason = connection == Connection.READY ? old.reason :
                    connection == Connection.CONNECTING ? Reason.WAITING : Reason.FOCUS;
            stream.connect(new Session(old.sessionId,old.vehicleKey,hmi,connection,reason,
                    old.anchorElapsedNanos,old.anchorUtcMillis,scheduler.preflightReason()),now);
            scheduler.levelChanged(now);
            routes = scheduler.routes();
            identify(false);
            tick();
        });
    }

    public void end(RegistrationSession session) {
        long now = SystemClock.elapsedRealtimeNanos();
        worker.execute(() -> {
            if (owner != session) return;
            Session old = stream.session();
            refreshOfflineFields();
            stream.connect(new Session(old.sessionId,old.vehicleKey,"NONE",Connection.DISCONNECTED,
                    Reason.OFFLINE,old.anchorElapsedNanos,old.anchorUtcMillis),now);
            stopScan();
            registrationLabel = "";
            owner = null;
            link = null;
            debug = Collections.emptyMap();
            routes = Collections.emptyMap();
            applicable = Collections.emptySet();
            if (timer != null) timer.cancel(false);
        });
    }

    public void notification(RegistrationSession session, OnVehicleData message) {
        long now = SystemClock.elapsedRealtimeNanos();
        worker.execute(() -> {
            if (simulation || session != owner || !session.live() || session.permissions() != permissions
                    || !scheduler.readyForData()) return;
            Log2.rawMsg("←",message);
            if (!session.vehiclesReady() || !session.hmi().equals(scheduler.level())) return;
            if (scanning && scheduler.permitted("OnVehicleData",scan.parameter())) scan.notification(message);
            scheduler.notification(message,now);
            debug = scheduler.diagnostics();
        });
    }

    public PowerState power() { return scheduler.power; }
    public String profileName() {
        VehicleProfile p = profile;
        return p == null ? "未匹配" : p.name;
    }
    public String diagnostic(String id) { return debug.get(id); }
    public String routes(String id) { return routes.get(id); }
    public void reprobe(Set<String> ids) {
        Set<String> selection = new HashSet<>(ids);
        worker.execute(() -> {
            if (owner == null) return;
            scheduler.reprobe(selection,SystemClock.elapsedRealtimeNanos());
            debug = scheduler.diagnostics();
            tick();
        });
    }
    private void reset() {
        if (owner == null) return;
        long now = SystemClock.elapsedRealtimeNanos();
        scheduler.configure(profile,permissions,false,now);
        scheduler.publishStatus(now);
        identify(false);
        routes = scheduler.routes();
        debug = Collections.emptyMap();
        tick();
    }

    private void demand() {
        worker.execute(() -> {
            identify(false);
            scheduler.demandChanged(SystemClock.elapsedRealtimeNanos());
            tick();
        });
    }

    private void dispatch(RegistrationSession current, VehicleScheduler.Op op) {
        Log2.i("Vehicle",profile.name + " " + op.id + " " + op.path);
        if (!link.send(current,permissions,stream.session().hmi,op.param,op.request,reply -> {
            long received = SystemClock.elapsedRealtimeNanos();
            worker.execute(() -> {
                if (owner != current || !current.live()) return;
                scheduler.finish(op,reply,received);
                archive(op,received);
                debug = scheduler.diagnostics();
                tick();
            });
        })) scheduler.unsent(op);
    }

    private void preflight(RegistrationSession current, long now) {
        GetVehicleData request = scheduler.startPreflight();
        scheduler.publishStatus(now);
        if (request == null) {
            scheduler.resolveBlocked(now);
            return;
        }
        Log2.i("Vehicle","本次连接首次转速预检");
        Consumer<RPCResponse> finish = reply -> {
            if (owner != current || !current.live() ||
                    !scheduler.finishPreflight(request,reply,SystemClock.elapsedRealtimeNanos())) return;
            scheduler.levelChanged(SystemClock.elapsedRealtimeNanos());
            scanText = scheduler.preflightStatus();
            Log2.i("Vehicle",scanText);
            if (scheduler.readyForData()) identify(false);
            else debug = Collections.singletonMap("rpm",scanText);
            tick();
        };
        // 独立于车辆轮询计时器，失焦期间也要收敛，迟到的回包由请求身份过滤。
        ScheduledFuture<?> timeout = worker.schedule(() -> finish.accept(null),5,TimeUnit.SECONDS);
        if (!link.send(current,permissions,stream.session().hmi,"rpm",request,reply -> worker.execute(() -> {
            timeout.cancel(false);
            finish.accept(reply);
        }))) {
            timeout.cancel(false);
            scheduler.unsentPreflight(request);
            scheduler.publishStatus(now);
        }
    }

    private void tick() {
        if (timer != null) timer.cancel(false);
        RegistrationSession current = owner;
        if (current == null || !current.live()) return;
        try {
            if (current.permissions() != permissions || !current.vehiclesReady() || !current.hmi().equals(scheduler.level())) return;
            long now = SystemClock.elapsedRealtimeNanos();
            // 模式变更已排队时等待工作线程完成切换，不能按旧模式发起请求。
            if (simulation != scheduler.simulated()) return;
            if (simulation) {
                if (scanning) scan.cancelled = true;
                for (String id : stream.wanted()) {
                    stream.state(id,Capability.UNVERIFIED,Quality.UNAVAILABLE,Reason.RELEASED,now);
                    stream.resolve(id,stream.field(id));
                }
                if (scanTick(now)) return;
                VehicleScheduler.Op cleanup = scheduler.next(now);
                if (cleanup != null) dispatch(current,cleanup);
                return;
            }
            if (!scheduler.readyForData()) {
                preflight(current,now);
                return;
            }
            if (scanTick(now)) return;
            if (stream.session().vehicleKey != null && !profileKey().equals(appliedSession)) {
                selectProfile();
                return;
            }
            boolean timeout = scheduler.timedOut(now);
            VehicleScheduler.Op op = scheduler.next(now);
            if (timeout) debug = scheduler.diagnostics();
            if (op == null) return;
            dispatch(current,op);
        } catch (RuntimeException error) {
            Log2.e("Vehicle","采集失败",error);
        } finally {
            if (scheduler.readyForData() && (scanning || scheduler.active()) && current.vehiclesReady())
                timer = worker.schedule(this::tick,100,TimeUnit.MILLISECONDS);
        }
    }
}

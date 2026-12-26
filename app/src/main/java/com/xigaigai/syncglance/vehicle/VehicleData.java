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
        void send(RegistrationSession owner, PermissionProfile grants, RPCRequest request, Consumer<RPCResponse> result);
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
    public String scanText() { return scanText; }
    public Map<String,String> didOptions() {
        Map<String,String> options = new LinkedHashMap<>();
        VehicleProfile current = profile;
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
            if (scanning) return;
            if (owner == null || owner.state() != RegistrationSession.State.FULL ||
                    stream.session().connection != Connection.READY || permissions == PermissionProfile.UNKNOWN) {
                scanText = "等待车机进入 FULL 并下发权限";
                return;
            }
            scan = new CapabilityScan(mode,profile,manual,power());
            if (mode == ScanMode.BATCH) {
                try { scan.benchmark(new DidBenchmark(profile,selection,rounds)); }
                catch (IllegalArgumentException e) { scanText = e.getMessage(); return; }
            }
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
        if (scan.done) lastReport = scan.export(power());
        scanning = !scan.done;
    }
    private boolean scanTick(long now) {
        if (!scanning) return false;
        if (scheduler.busy(now)) return true;
        CapabilityScan active = scan;
        RPCRequest request = active.next(now,permissions,scheduler);
        publishScan();
        if (request != null) {
            if (request instanceof ReadDID) scheduler.reserveDid(now);
            link.send(owner,permissions,request,reply -> {
                long received = SystemClock.elapsedRealtimeNanos();
                worker.execute(() -> {
                    if (!scanning || active != scan) return;
                    active.finish(request,reply,received);
                    publishScan();
                    tick();
                });
            });
        }
        return scanning;
    }
    private VehicleData() { worker.setRemoveOnCancelPolicy(true); }

    public void init(Context app) {
        worker.execute(() -> {
            profiles = VehicleProfile.load(app.getAssets());
            android.content.SharedPreferences prefs = app.getSharedPreferences("vehicle-local",0);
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
            link = next;
            profile = profiles.get(0);
            permissions = PermissionProfile.UNKNOWN;
            stream.connect(new Session(UUID.randomUUID().toString(),null,"CONNECTING",Connection.CONNECTING,
                    Reason.WAITING,now,utc),now);
            scheduler.configure(profile,permissions,true,now);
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
            VehicleProfile selected = VehicleProfile.select(profiles,make,model,year);
            if (profile != selected) {
                if (scanning) scan.cancelled = true;
                profile = selected;
                reset();
            }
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
            if (owner != session || hmi.equals(stream.session().hmi)) return;
            boolean full = "FULL".equals(hmi);
            if (!full && scanning) {
                scan.cancelled = true;
                scanText = "已暂停，回到 FULL 后结束探测并清理订阅";
            }
            Session old = stream.session();
            stream.connect(new Session(old.sessionId,old.vehicleKey,hmi,full ? Connection.READY : Connection.SUSPENDED,
                    full ? Reason.OK : Reason.FOCUS,old.anchorElapsedNanos,old.anchorUtcMillis),now);
            reset();
        });
    }

    public void end(RegistrationSession session) {
        long now = SystemClock.elapsedRealtimeNanos();
        worker.execute(() -> {
            if (owner != session) return;
            Session old = stream.session();
            stream.connect(new Session(old.sessionId,old.vehicleKey,"NONE",Connection.DISCONNECTED,
                    Reason.OFFLINE,old.anchorElapsedNanos,old.anchorUtcMillis),now);
            stopScan();
            registrationLabel = "";
            owner = null;
            link = null;
            debug = Collections.emptyMap();
            routes = Collections.emptyMap();
            profile = null;
            if (timer != null) timer.cancel(false);
        });
    }

    public void notification(RegistrationSession session, OnVehicleData message) {
        long now = SystemClock.elapsedRealtimeNanos();
        worker.execute(() -> {
            if (session != owner || !session.live() || session.permissions() != permissions) return;
            Log2.rawMsg("←",message);
            if (scanning) scan.notification(message);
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
        scheduler.configure(profile,permissions,false,SystemClock.elapsedRealtimeNanos());
        routes = scheduler.routes();
        debug = Collections.emptyMap();
        tick();
    }

    private void demand() {
        worker.execute(() -> {
            scheduler.demandChanged(SystemClock.elapsedRealtimeNanos());
            tick();
        });
    }

    private void tick() {
        if (timer != null) timer.cancel(false);
        RegistrationSession current = owner;
        if (current == null || !current.live()) return;
        try {
            if (current.permissions() != permissions || current.state() != RegistrationSession.State.FULL) return;
            long now = SystemClock.elapsedRealtimeNanos();
            if (scanTick(now)) return;
            boolean timeout = scheduler.timedOut(now);
            VehicleScheduler.Op op = scheduler.next(now);
            if (timeout) debug = scheduler.diagnostics();
            if (op == null) return;
            Log2.i("Vehicle",profile.name + " " + op.id + " " + op.path);
            link.send(current,permissions,op.request,reply -> {
                long received = SystemClock.elapsedRealtimeNanos();
                worker.execute(() -> {
                    if (owner != current || !current.live()) return;
                    scheduler.finish(op,reply,received);
                    debug = scheduler.diagnostics();
                    tick();
                });
            });
        } catch (RuntimeException error) {
            Log2.e("Vehicle","采集失败",error);
        } finally {
            if ((scanning || scheduler.active()) && current.state() == RegistrationSession.State.FULL)
                timer = worker.schedule(this::tick,100,TimeUnit.MILLISECONDS);
        }
    }
}

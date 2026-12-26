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
            VehicleProfile selected = VehicleProfile.select(profiles,type.getMake(),type.getModel(),type.getModelYear());
            if (profile != selected) {
                profile = selected;
                reset();
            }
        });
    }
    public void permissions(RegistrationSession session, PermissionProfile grants) {
        worker.execute(() -> {
            if (owner != session) return;
            permissions = grants;
            reset();
        });
    }

    public void focus(RegistrationSession session, String hmi) {
        long now = SystemClock.elapsedRealtimeNanos();
        worker.execute(() -> {
            if (owner != session || hmi.equals(stream.session().hmi)) return;
            boolean full = "FULL".equals(hmi);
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
            scheduler.notification(message,now);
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
            if (scheduler.active() && current.state() == RegistrationSession.State.FULL)
                timer = worker.schedule(this::tick,100,TimeUnit.MILLISECONDS);
        }
    }
}

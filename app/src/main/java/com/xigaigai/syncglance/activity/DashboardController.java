package com.xigaigai.syncglance.activity;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import com.xigaigai.syncglance.dashboard.Dashboards;
import com.xigaigai.syncglance.dashboard.Dashboards.*;
import com.xigaigai.syncglance.dashboard.DashboardRenderer;
import com.xigaigai.syncglance.vehicle.VehicleData;
import com.xigaigai.syncglance.vehicle.api.VehicleDataProvider;
import com.xigaigai.syncglance.vehicle.api.VehicleDataProvider.*;
import java.util.*;

/** 与进程级渲染器同寿命。原生滚动不会更改当前面。 */
public final class DashboardController implements SharedPreferences.OnSharedPreferenceChangeListener {
    static final String SIMULATE=Dashboards.SIMULATE;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final SharedPreferences layouts, weather;
    private final Context app;
    private final Runnable changed, redraw;
    private Dashboards config;
    private volatile Dashboards.Group active;
    private volatile boolean flipped;
    private boolean full;
    private TelemetryFields stream;
    private Set<String> subscribed=Collections.emptySet();
    public final DashboardRenderer data=new DashboardRenderer();

    public DashboardController(Context context,Runnable changed,Runnable redraw) {
        app=context.getApplicationContext();
        layouts=context.getSharedPreferences(Dashboards.STORE,0);
        weather=context.getSharedPreferences("weather",0);
        this.changed=changed;
        this.redraw=redraw;
        com.xigaigai.syncglance.dashboard.DashboardFields.init(app);
        data.simulated=layouts.getBoolean(SIMULATE,false);
        config=load();
        layouts.registerOnSharedPreferenceChangeListener(this);
    }
    private Dashboards load() {
        String raw=layouts.getString(Dashboards.KEY,null);
        return Dashboards.stored(raw);
    }
    @Override public void onSharedPreferenceChanged(SharedPreferences prefs,String key) {
        if (SIMULATE.equals(key)) {
            data.simulated=layouts.getBoolean(SIMULATE,false);
            sync();
            if (active!=null) changed.run();
            return;
        }
        config=load();
        if (active!=null) select(config.find(active.key));
    }
    public Face face() {
        Dashboards.Group g=active;
        return g==null?null:flipped?g.b:g.a;
    }
    public Face other() { return flipped?active.a:active.b; }
    public String name() { return (data.simulated?"模拟 · ":"")+active.name; }
    public boolean selectKey(int key,boolean toggle) {
        if (key==1 || key==-1) { select(null); return true; }
        Dashboards.Group g=config.find(key);
        if (g==null) return false;
        select(toggle && g==active?null:g);
        return true;
    }
    private void select(Dashboards.Group g) {
        active=g;
        flipped=false;
        sync();
        changed.run();
    }
    public void swap() {
        flipped=!flipped;
        changed.run();
    }
    public void focus(boolean full,boolean disconnect) {
        if (Looper.myLooper()!=main.getLooper()) {
            main.post(()->focus(full,disconnect));
            return;
        }
        this.full=full;
        if (disconnect) { active=null; flipped=false; }
        sync();
    }
    private void sync() {
        main.removeCallbacks(tick);
        if (stream!=null) stream.close();
        stream=null;
        subscribed=Collections.emptySet();
        data.values.clear();
        if (full && active!=null) tick.run();
    }
    // 调度器维护最新快照。以固定节奏读快照，避免逐个样本触发 Show。
    private final Runnable tick=new Runnable() {
        @Override public void run() {
            if (!full || active==null) return;
            Set<String> ids=active.demand();
            if (data.simulated) {
                data.simulate(ids,android.os.SystemClock.elapsedRealtime()/1000);
            } else {
                ids.retainAll(VehicleData.instance().supported());
                if (!ids.equals(subscribed)) {
                    if (stream==null) stream=new TelemetryFields(ids,Mode.LATEST,new VehicleDataProvider.Listener() {
                        public void onSnapshot(Snapshot snapshot) {}
                        public void onBatch(EventBatch batch) {}
                    });
                    else stream.update(ids);
                    subscribed=ids;
                }
                data.values.clear();
                if (!ids.isEmpty()) {
                    Snapshot snapshot=VehicleData.get().snapshot();
                    for (String id:ids) {
                        FieldState f=snapshot.fields.get(id);
                        if (f!=null && f.quality==Quality.VALID && f.last!=null &&
                                Objects.equals(f.last.sessionId,snapshot.session.sessionId) && f.last.value instanceof Number)
                            data.values.put(id,((Number)f.last.value).doubleValue());
                    }
                }
            }
            String city=weather.getString("city","");
            boolean allowed=!city.isEmpty() || app.checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION)
                    ==android.content.pm.PackageManager.PERMISSION_GRANTED;
            boolean cached=allowed && weather.contains("time");
            data.place=cached ? weather.getString("place",city) : "";
            data.temp=cached ? weather.getString("temp","").replace("°"," C") : "";
            redraw.run();
            main.postDelayed(this,500);
        }
    };
}

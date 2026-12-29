package com.xigaigai.syncglance.activity;

import com.xigaigai.syncglance.R;
import com.xigaigai.syncglance.vehicle.VehicleData;
import com.xigaigai.syncglance.vehicle.api.VehicleDataProvider.*;

import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;
import java.util.*;

final class VehiclePanel {
    private static final List<String> IDS = Arrays.asList("fuelLevel", "odometer",
            "tirePressure.fl", "tirePressure.fr", "tirePressure.rl", "tirePressure.rr");
    private static final int[] VIEWS = {R.id.fuelReading, R.id.distanceReading, R.id.fl, R.id.fr, R.id.rl, R.id.rr};
    private final MainActivity host;
    private final android.content.SharedPreferences archive;
    private final TextView status;
    private static final VehicleReadCache CACHE = new VehicleReadCache();
    private String session;

    VehiclePanel(MainActivity host) {
        this.host = host;
        archive = host.getSharedPreferences("vehicle-local",0);
        status = host.findViewById(R.id.readStatus);
        status.setOnClickListener(v -> render(true));
    }

    static String title(String label) {
        return label == null || label.trim().isEmpty() ? "我的车辆" : label.trim();
    }

    void leave() { session = null; }

    void tick() { render(false); }

    private void render(boolean manual) {
        Snapshot s = VehicleData.get().snapshot();
        boolean simulated = VehicleData.instance().simulated();
        updateAccessNotice(host.findViewById(R.id.vehicleAccessNotice), s, IDS);
        boolean ready = !simulated && s.session.connection == Connection.READY;
        VehicleData data = VehicleData.instance();
        boolean offline = s.session.connection == Connection.DISCONNECTED;
        String key = offline ? archive.getString("lastVehicle","") :
                (s.session.vehicleKey == null ? s.session.sessionId : s.session.vehicleKey);
        if (offline && !data.manualModel().isEmpty()
                && !data.manualModel().equals(archive.getString(key+".model",""))) key = "";
        String name = offline ? archive.getString(key+".name","") : data.registrationLabel();
        if (name.isEmpty() && !data.database().isEmpty()) name = data.modelName();
        ((TextView)host.findViewById(R.id.vehicleTitle)).setText(title(name));
        if (!ready) {
            leave();
            if (offline) CACHE.clear();
        } else if (manual || !Objects.equals(session, s.session.sessionId)) {
            session = s.session.sessionId;
            CACHE.read(VehicleData.get(), session, IDS, manual, android.os.SystemClock.elapsedRealtime(),
                    new Handler(Looper.getMainLooper())::post);
        }
        status.setText(simulated ? "虚拟模式，真实采集已暂停" : !ready ? (s.session.connection == Connection.DISCONNECTED ?
                "等待连接车辆" : "请在车机上打开 SyncPlay") :
                CACHE.loading() ? "正在读取车辆数据…" : "查询于 " + android.text.format.DateFormat.format("HH:mm:ss", CACHE.completed()) + "    ·    点击刷新");
        long oldest = Long.MAX_VALUE, latest = 0;
        for (int i = 0; i < IDS.size(); i++) {
            String id = IDS.get(i);
            FieldState f = ready ? CACHE.get(id) : null;
            if (f == null) f = s.fields.get(id);
            Number n = ready ? value(f) : null;
            if (n == null && key != null && !key.isEmpty() && archive.contains(key+"."+id)) {
                n = archive.getFloat(key+"."+id,0);
                long when = archive.getLong(key+".time."+id,0);
                oldest = Math.min(oldest,when);
                latest = Math.max(latest,when);
            }
            String label = i < 2 ? "" : new String[]{"左前","右前","左后","右后"}[i-2] + "\n";
            String reading = n == null ? (ready ? missing(f) : "—") :
                    Math.round(n.doubleValue()) + (i == 0 ? " %" : i == 1 ? " km" : "");
            ((TextView) host.findViewById(VIEWS[i])).setText(label + reading);
            if (i == 0) {
                ProgressBar bar = host.findViewById(R.id.fuelBar);
                bar.setVisibility(n == null ? View.INVISIBLE : View.VISIBLE);
                bar.setProgress(n == null ? 0 : Math.round(n.floatValue()));
            }
            ((TextView)host.findViewById(VIEWS[i])).setAlpha(value(f) == null && n != null || !ready ? 0.72f : 1f);
        }
        if (latest > 0) {
            String date = android.text.format.DateFormat.format("MM-dd HH:mm",oldest).toString();
            if (latest - oldest >= 60000)
                date += " 至 " + android.text.format.DateFormat.format("MM-dd HH:mm",latest);
            status.setText((offline ? "已断开 · 上次读数 " : ready ? "浅色为历史读数 " : "采集暂停 · 历史读数 ")
                    + date + (ready ? CACHE.loading() ? " · 更新中" : " · 点击刷新" : ""));
        }
    }

    // 只看当前会话的明确拒绝。历史读数、车型无此字段、超时均不能推断权限。
    static void updateAccessNotice(TextView notice, Snapshot snapshot, Collection<String> ids) {
        int denied = 0;
        String first = "";
        if (snapshot.session.connection == Connection.READY && !VehicleData.instance().simulated()) {
            for (String id : ids) {
                FieldState state = snapshot.fields.get(id);
                if (state == null || (state.reason != Reason.PERMISSION && state.capability != Capability.DENIED)) continue;
                FieldSpec field = snapshot.catalog.get(id);
                if (denied++ == 0) first = field == null ? id : field.name;
            }
        }
        if (denied == 0) {
            notice.setVisibility(View.GONE);
            return;
        }
        String message = "车机未授权读取" + first + (denied > 1 ? "等 " + denied + " 项数据" : "")
                + "。请在「设置 → 车机 RPC 权限」查看。";
        if (!message.contentEquals(notice.getText())) notice.setText(message);
        notice.setVisibility(View.VISIBLE);
    }

    static Number value(FieldState f) {
        return f != null && f.quality == Quality.VALID && f.last != null &&
                f.last.value instanceof Number ? (Number) f.last.value : null;
    }

    static String missing(FieldState f) {
        if (f == null) return "—";
        switch (f.reason) {
            case PERMISSION: return "未授权";
            case NO_ROUTE: return "暂不支持";
            case TIMEOUT: return "读取超时";
            case EXPIRED: return "已过期";
            case INVALID_VALUE: return "读数无效";
            default: return "—";
        }
    }
}

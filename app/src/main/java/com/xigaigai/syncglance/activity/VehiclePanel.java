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
    private final TextView status;
    private boolean tools;
    private Request request;
    private String session;
    private Map<String, FieldState> results = Collections.emptyMap();

    VehiclePanel(MainActivity host) {
        this.host = host;
        status = host.findViewById(R.id.readStatus);
        status.setOnClickListener(v -> {
            if (request == null) { cancel(); tick(); }
        });
        host.findViewById(R.id.myTab).setOnClickListener(v -> select(false));
        host.findViewById(R.id.toolsTab).setOnClickListener(v -> select(true));
        select(host.getIntent().getBooleanExtra("connectionTab", false));
    }

    private void select(boolean tools) {
        this.tools = tools;
        host.getIntent().putExtra("connectionTab", tools);
        host.findViewById(R.id.carPanel).setVisibility(tools ? View.GONE : View.VISIBLE);
        host.findViewById(R.id.connectionPanel).setVisibility(tools ? View.VISIBLE : View.GONE);
        host.findViewById(R.id.myTab).setBackgroundResource(tools ? 0 : R.drawable.home_chip);
        host.findViewById(R.id.toolsTab).setBackgroundResource(tools ? R.drawable.home_chip : 0);
        if (tools) cancel();
        else tick();
    }

    void cancel() {
        if (request != null) request.close();
        request = null;
        session = null;
        results = Collections.emptyMap();
    }

    void tick() {
        if (tools) return;
        Snapshot s = VehicleData.get().snapshot();
        boolean ready = s.session.connection == Connection.READY;
        if (!ready) cancel();
        else if (session == null || !session.equals(s.session.sessionId)) {
            cancel();
            session = s.session.sessionId;
            request = VehicleData.get().readOnce(IDS, 15000, new Handler(Looper.getMainLooper())::post, values -> {
                request = null;
                status.setTag(android.text.format.DateFormat.format("HH:mm:ss", System.currentTimeMillis()));
                results = values;
                tick();
            });
        }
        status.setText(!ready ? (s.session.connection == Connection.DISCONNECTED ?
                "等待连接车辆" : "请在车机上打开 SyncPlay") :
                request != null ? "正在读取车辆数据…" : "查询于 " + status.getTag() + "    ·    点击刷新");
        for (int i = 0; i < IDS.size(); i++) {
            String id = IDS.get(i);
            FieldState f = results.get(id);
            if (f == null) f = s.fields.get(id);
            Number n = ready ? value(f) : null;
            String label = i < 2 ? "" : new String[]{"左前","右前","左后","右后"}[i-2] + "\n";
            String reading = n == null ? (ready ? missing(f) : "—") :
                    Math.round(n.doubleValue()) + (i == 0 ? " %" : i == 1 ? " km" : "");
            ((TextView) host.findViewById(VIEWS[i])).setText(label + reading);
            if (i == 0) {
                ProgressBar bar = host.findViewById(R.id.fuelBar);
                bar.setVisibility(n == null ? View.INVISIBLE : View.VISIBLE);
                bar.setProgress(n == null ? 0 : Math.round(n.floatValue()));
            }
        }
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

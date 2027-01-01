package com.xigaigai.syncglance.activity;

import com.xigaigai.syncglance.R;
import com.xigaigai.syncglance.vehicle.VehicleData;
import com.xigaigai.syncglance.vehicle.api.VehicleDataProvider.*;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.*;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import java.io.*;
import java.util.*;
import android.view.View;
import com.xigaigai.syncglance.vehicle.api.Catalog;

public final class TelemetryActivity extends AppCompatActivity {
    private final Handler main = new Handler(Looper.getMainLooper());
    private TelemetryFields live;
    private Set<String> selected = Collections.emptySet();
    private boolean offline;
    private AlertDialog picker;

    private Set<String> liveFields() {
        return offline ? Collections.emptySet() : selected;
    }
    private Set<String> enabled = Collections.emptySet();

    private void filterFields(Session session) {
        VehicleData data = VehicleData.instance();
        boolean disconnected = session.connection == Connection.DISCONNECTED;
        Set<String> current = disconnected ? data.offlineTelemetryOptions() : data.supported();
        if (offline == disconnected && enabled.equals(current)) return;
        if (picker != null && picker.isShowing() && !enabled.equals(current)) {
            picker.dismiss();
            Toast.makeText(this, "车辆配置已变化，请重新选择参数", Toast.LENGTH_SHORT).show();
        }
        offline = disconnected;
        enabled = current;
        selected = TelemetryFields.supported(getSharedPreferences("telemetry", MODE_PRIVATE)
                .getStringSet("fields", Collections.emptySet()),enabled);
        buildGrid();
        if (live != null) live.update(liveFields());
        if (!offline && !selected.isEmpty()) TelemetryRecorder.update(selected);
    }
    private final Map<String, TextView> readings = new LinkedHashMap<>();
    private File dir;
    private Button toggle;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_telemetry);
        dir = new File(getNoBackupFilesDir(), "telemetry");
        findViewById(R.id.telemetryBack).setOnClickListener(v -> finish());
        filterFields(VehicleData.get().snapshot().session);
        findViewById(R.id.addFields).setOnClickListener(v -> chooseFields());
        toggle = findViewById(R.id.toggleRecording);
        toggle.setOnClickListener(v -> {
            toggle.setEnabled(false);
            TelemetryRecorder.toggle(dir, selected);
        });
        findViewById(R.id.history).setOnClickListener(v -> history(null));
    }

    @Override protected void onStart() {
        super.onStart();
        live = new TelemetryFields(liveFields(), Mode.LATEST, new Listener() {
            @Override public void onSnapshot(Snapshot initial) {}
            @Override public void onBatch(EventBatch events) {}
        });
        render();
    }

    @Override protected void onStop() {
        main.removeCallbacksAndMessages(null);
        live.close();
        live = null;
        super.onStop();
    }

    private void render() {
        Snapshot s = VehicleData.get().snapshot();
        filterFields(s.session);
        boolean simulated = VehicleData.instance().simulated();
        String problem = VehicleStatus.problem(s.session, simulated);
        boolean ready = problem.isEmpty();
        String detail = ready ? VehicleStatus.fields(s, selected) : "";
        text(R.id.liveState, !ready ? problem : detail.isEmpty() ? "实时查看" : detail);
        readings.forEach((id, view) -> {
            FieldState f = s.fields.get(id);
            String value = ready ? VehicleStatus.missing(f) : "—";
            if (ready && f != null && f.quality == Quality.VALID && f.last != null) {
                Object raw = f.last.value;
                if (raw instanceof Number) {
                    double n = ((Number) raw).doubleValue();
                    String format = id.equals("batteryVoltage") ? "%.2f" :
                            id.equals("speed") || n != Math.rint(n) ? "%.1f" : "%.0f";
                    value = String.format(Locale.ROOT, format, n);
                } else if (raw != null) value = raw.toString();
            }
            if (!value.contentEquals(view.getText())) view.setText(value);
        });
        text(R.id.recordState, TelemetryRecorder.status);
        toggle.setText(TelemetryRecorder.active ? "停止记录" : "开始记录");
        toggle.setEnabled((ready && !selected.isEmpty()) || TelemetryRecorder.active);
        main.postDelayed(this::render, 500);
    }

    private void text(int id, String value) {
        ((TextView) findViewById(id)).setText(value);
    }

    private int dp(int n) {
        return Math.round(n * getResources().getDisplayMetrics().density);
    }

    private void buildGrid() {
        LinearLayout grid = findViewById(R.id.telemetryGrid);
        grid.removeAllViews();
        readings.clear();
        LinearLayout row = null;
        for (String id : selected) {
            boolean left = readings.size() % 2 == 0;
            if (left) {
                row = new LinearLayout(this);
                row.setPadding(0, 0, 0, dp(12));
                grid.addView(row, -1, -2);
            }
            View tile = getLayoutInflater().inflate(R.layout.telemetry_tile, row, false);
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) tile.getLayoutParams();
            if (left) lp.setMarginEnd(dp(6));
            else lp.setMarginStart(dp(6));
            FieldSpec spec = Catalog.FIELDS.get(id);
            ((TextView) tile.findViewById(R.id.metricName)).setText(spec.name);
            ((TextView) tile.findViewById(R.id.metricUnit)).setText(spec.unit);
            readings.put(id, tile.findViewById(R.id.metricValue));
            row.addView(tile);
        }
        if (row != null && readings.size() % 2 == 1) {
            // 占位与卡片同样跟随行高，避免最后一行按占位高度测量。
            LinearLayout.LayoutParams spacer = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1);
            spacer.setMarginStart(dp(6));
            row.addView(new Space(this), spacer);
        }
    }

    private void chooseFields() {
        filterFields(VehicleData.get().snapshot().session);
        ScrollView scroll = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(20), dp(8), dp(20), dp(8));
        scroll.addView(list);
        Set<String> draft = new LinkedHashSet<>(selected);
        Group previous = null;
        for (FieldSpec spec : TelemetryFields.OPTIONS) {
            if (!enabled.contains(spec.id)) continue;
            if (previous != spec.group) {
                previous = spec.group;
                TextView heading = new TextView(this);
                heading.setText(previous == Group.TELEMETRY ? "动力与行驶" :
                        previous == Group.STATUS ? "车辆状态" : "车辆信息");
                heading.setTextColor(getColor(R.color.accent));
                heading.setPadding(0, dp(16), 0, dp(6));
                list.addView(heading);
            }
            CheckBox box = new CheckBox(this);
            box.setText(spec.name + (spec.unit.isEmpty() ? "" : "   ·   " + spec.unit));
            box.setMinHeight(dp(48));
            box.setChecked(selected.contains(spec.id));
            box.setOnCheckedChangeListener((button, checked) -> {
                if (checked) draft.add(spec.id);
                else draft.remove(spec.id);
            });
            list.addView(box, -1, -2);
        }
        AlertDialog dialog = picker = new AlertDialog.Builder(this).setTitle("显示与记录参数")
                .setView(scroll).setNegativeButton("取消", null).setPositiveButton("确定", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            filterFields(VehicleData.get().snapshot().session);
            if (!dialog.isShowing()) return;
            if (draft.isEmpty()) {
                Toast.makeText(this, "请至少选择一项", Toast.LENGTH_SHORT).show();
                return;
            }
            if (!selected.equals(draft)) {
                selected = TelemetryFields.select(draft);
                android.content.SharedPreferences prefs = getSharedPreferences("telemetry", MODE_PRIVATE);
                Set<String> saved = new LinkedHashSet<>(prefs.getStringSet("fields", Collections.emptySet()));
                saved.removeAll(enabled);
                saved.addAll(selected);
                prefs.edit().putStringSet("fields", saved).apply();
                buildGrid();
                if (live != null) live.update(liveFields());
                if (!offline) TelemetryRecorder.update(selected);
            }
            dialog.dismiss();
        });
    }

    private void history(File selected) {
        TelemetryRecorder.IO.execute(() -> {
            try {
                if (selected != null) {
                    String rows = TelemetryLog.read(selected, false);
                    main.post(() -> {
                        if (live != null) new AlertDialog.Builder(this).setTitle("最近 100 行 · 相对时间")
                                .setMessage(rows).setPositiveButton("关闭", null).show();
                    });
                    return;
                }
                File[] files = TelemetryLog.list(dir);
                String[] titles = new String[files.length];
                for (int i = 0; i < files.length; i++) titles[i] = TelemetryLog.read(files[i], true);
                main.post(() -> {
                    if (live == null) return;
                    new AlertDialog.Builder(this).setTitle(files.length == 0 ? "暂无记录" : "本机记录")
                            .setItems(titles, (dialog, i) -> history(files[i])).setNegativeButton("关闭", null).show();
                });
            } catch (IOException ex) {
                main.post(() -> Toast.makeText(getApplicationContext(), "无法读取记录", Toast.LENGTH_SHORT).show());
            }
        });
    }
}

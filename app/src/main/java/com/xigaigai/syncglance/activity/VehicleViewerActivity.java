package com.xigaigai.syncglance.activity;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.*;
import androidx.appcompat.app.AppCompatActivity;
import com.xigaigai.syncglance.R;
import com.xigaigai.syncglance.vehicle.VehicleData;
import com.xigaigai.syncglance.vehicle.api.Catalog;
import java.util.*;
import static com.xigaigai.syncglance.vehicle.api.VehicleDataProvider.*;

public final class VehicleViewerActivity extends AppCompatActivity {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Set<String> selected = new LinkedHashSet<>();
    private final Map<String,CheckBox> checks = new LinkedHashMap<>();
    private final Map<String,TextView> rows = new LinkedHashMap<>();
    private Subscription subscription;
    private Stats stats;
    private TextView status;

    private static final class Stats implements Listener {
        final Map<String,Long> previous = new HashMap<>(), intervals = new HashMap<>();
        public synchronized void onSnapshot(Snapshot snapshot) {
            previous.clear();
            intervals.clear();
        }
        synchronized void clear(String id) {
            previous.remove(id);
            intervals.remove(id);
        }
        public synchronized void onBatch(EventBatch batch) {
            for (Event e : batch.events) {
                if (e.kind == Kind.SESSION) {
                    previous.clear();
                    intervals.clear();
                } else if (e.kind == Kind.GAP) {
                    for (String id : e.gap.fields) clear(id);
                } else if (e.kind == Kind.SAMPLE) {
                    long time = e.state.last.elapsedNanos;
                    Long last = previous.put(e.fieldId,time);
                    if (last != null) intervals.put(e.fieldId,(time-last)/1000000);
                }
            }
        }
        synchronized Long interval(String id) { return intervals.get(id); }
    }

    private long interval;
    private Request request;
    private String result = "";
    private Demand demand() {
        return interval == 0 ? new Demand(Collections.emptyList(),Mode.LATEST)
                : Demand.every(selected,interval,Mode.ALL_SAMPLES);
    }
    private void selectionChanged() {
        if (request != null) request.close();
        request = null;
        result = "";
        lastRead = Collections.emptyMap();
        if (subscription != null) subscription.update(demand());
        render();
    }
    private void fetch() {
        if (interval > 0) {
            VehicleData.instance().reprobe(selected);
            return;
        }
        request = VehicleData.get().readOnce(selected,30000,ui::post,values -> {
            int valid = 0;
            for (FieldState value : values.values()) if (value.quality == Quality.VALID) valid++;
            result = "本次有效 " + valid + " / " + values.size();
            lastRead = values;
            request = null;
            render();
        });
        lastRead = Collections.emptyMap();
        render();
    }
    private Map<String,FieldState> lastRead = Collections.emptyMap();

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        setContentView(R.layout.activity_vehicle_viewer);
        status = findViewById(R.id.viewerStatus);
        findViewById(R.id.viewerBack).setOnClickListener(v -> finish());
        Spinner rate = findViewById(R.id.viewerRate);
        long[] periods = {0,500,1000,2000,5000,10000,30000,60000};
        rate.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,
                new String[]{"单次查询","持续 · 500 ms","持续 · 1 秒","持续 · 2 秒","持续 · 5 秒",
                        "持续 · 10 秒","持续 · 30 秒","持续 · 60 秒"}));
        rate.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> parent, android.view.View v, int index, long id) {
                if (interval != periods[index]) {
                    interval = periods[index];
                    selectionChanged();
                }
            }
            public void onNothingSelected(AdapterView<?> parent) {}
        });
        findViewById(R.id.viewerProbe).setOnClickListener(v -> fetch());
        findViewById(R.id.viewerClear).setOnClickListener(v -> {
            selected.clear();
            for (CheckBox check : checks.values()) check.setChecked(false);
            selectionChanged();
        });
        if (saved != null && saved.getStringArrayList("ids") != null)
            selected.addAll(saved.getStringArrayList("ids"));
        LinearLayout list = findViewById(R.id.viewerFields);
        int pad = Math.round(12 * getResources().getDisplayMetrics().density);
        Group group = null;
        for (FieldSpec field : Catalog.FIELDS.values()) {
            if (field.group != group) {
                group = field.group;
                TextView heading = new TextView(this);
                heading.setText(group == Group.INFO ? "车辆信息" : group == Group.STATUS ? "车辆状态" : "驾驶遥测");
                heading.setTextColor(getColor(R.color.accent));
                heading.setTextSize(17);
                heading.setPadding(0,pad*2,0,pad);
                list.addView(heading);
            }
            CheckBox check = new CheckBox(this);
            check.setText(field.name + "   ·   " + field.id);
            check.setTextColor(getColor(R.color.text_primary));
            check.setChecked(selected.contains(field.id));
            checks.put(field.id,check);
            list.addView(check);
            TextView row = new TextView(this);
            row.setPadding(pad,0,0,pad);
            row.setTextColor(getColor(R.color.text_secondary));
            row.setTextSize(14);
            list.addView(row);
            rows.put(field.id,row);
            check.setOnCheckedChangeListener((button,on) -> {
                if (stats != null) stats.clear(field.id);
                if (!(on ? selected.add(field.id) : selected.remove(field.id))) return;
                selectionChanged();
            });
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putStringArrayList("ids",new ArrayList<>(selected));
        super.onSaveInstanceState(state);
    }
    @Override protected void onStart() {
        super.onStart();
        stats = new Stats();
        subscription = VehicleData.get().subscribe(demand(),stats);
        refresh.run();
    }
    @Override protected void onStop() {
        ui.removeCallbacks(refresh);
        if (request != null) request.close();
        request = null;
        subscription.close();
        subscription = null;
        super.onStop();
    }
    private final Runnable refresh = new Runnable() {
        public void run() {
            render();
            ui.postDelayed(this,500);
        }
    };
    private void render() {
        Snapshot s = VehicleData.get().snapshot();
        VehicleData data = VehicleData.instance();
        boolean ready = s.session.connection == Connection.READY;
        status.setText(data.profileName() + "  ·  " + s.session.hmi + "  ·  " + data.power().label + "  ·  已选 " + selected.size()
                + (ready ? "" : "\n等待车机进入 SyncPlay 主画面"));
        Button button = findViewById(R.id.viewerProbe);
        button.setText(interval > 0 ? "重新探测已选" : request != null ? "正在查询…" : "查询一次");
        button.setEnabled(ready && !selected.isEmpty() && request == null);
        if (!result.isEmpty()) status.append("\n" + result);
        findViewById(R.id.viewerClear).setEnabled(!selected.isEmpty());
        long now = SystemClock.elapsedRealtimeNanos();
        for (FieldSpec f : s.catalog.values()) {
            FieldState state = s.fields.get(f.id);
            if (interval == 0 && lastRead.containsKey(f.id)) state = lastRead.get(f.id);
            String route = data.routes(f.id);
            String text = route == null ? "无已授权路径" : "候选  " + route;
            text += "  ·  " + state.capability + " / " + state.reason;
            Sample sample = state.last;
            if (sample != null) {
                String value = f.sensitive ? "车辆标识 " + sample.value.toString().substring(0,8)
                        : sample.value instanceof Double ? String.format(Locale.ROOT,"%.2f %s",sample.value,f.unit)
                        : sample.value.toString();
                Long interval = stats == null ? null : stats.interval(f.id);
                text += "\n" + value + "  ·  " + state.quality + "  ·  " + sample.source
                        + "\n" + Math.max(0,(now-sample.elapsedNanos)/1000000000L) + " 秒前"
                        + (interval == null ? "" : "  ·  间隔 " + interval + " ms");
            }
            String detail = data.diagnostic(f.id);
            if (detail != null) text += "\n" + detail;
            TextView row = rows.get(f.id);
            if (!text.contentEquals(row.getText())) row.setText(text);
        }
    }
}

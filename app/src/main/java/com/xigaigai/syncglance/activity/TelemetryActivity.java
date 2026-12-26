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
import java.util.Locale;

public final class TelemetryActivity extends AppCompatActivity {
    private final Handler main = new Handler(Looper.getMainLooper());
    private Subscription live;
    private File dir;
    private Button toggle;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_telemetry);
        dir = new File(getNoBackupFilesDir(), "telemetry");
        findViewById(R.id.telemetryBack).setOnClickListener(v -> finish());
        toggle = findViewById(R.id.toggleRecording);
        toggle.setOnClickListener(v -> {
            toggle.setEnabled(false);
            TelemetryRecorder.toggle(dir);
        });
        findViewById(R.id.history).setOnClickListener(v -> history(null));
    }

    @Override protected void onStart() {
        super.onStart();
        live = VehicleData.get().subscribe(Demand.every(TelemetryRecorder.IDS, 500, Mode.LATEST), new Listener() {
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
        boolean ready = s.session.connection == Connection.READY;
        text(R.id.liveState, ready ? "实时查看" : s.session.connection == Connection.DISCONNECTED ?
                "车辆未连接" : "采集暂停，请在车机上打开 SyncPlay");
        for (String id : TelemetryRecorder.IDS) {
            FieldState f = s.fields.get(id);
            Number n = ready ? VehiclePanel.value(f) : null;
            boolean speed = id.equals("speed");
            text(speed ? R.id.speedReading : R.id.rpmReading, n == null ?
                    (ready ? VehiclePanel.missing(f) : "—") :
                    String.format(Locale.ROOT, speed ? "%.1f" : "%.0f", n.doubleValue()));
        }
        text(R.id.recordState, TelemetryRecorder.status);
        toggle.setText(TelemetryRecorder.active ? "停止记录" : "开始记录");
        toggle.setEnabled(ready || TelemetryRecorder.active);
        main.postDelayed(this::render, 500);
    }

    private void text(int id, String value) {
        ((TextView) findViewById(id)).setText(value);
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

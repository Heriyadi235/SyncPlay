package com.xigaigai.syncglance.activity;

import com.xigaigai.syncglance.R;
import com.xigaigai.syncglance.vehicle.VehicleData;
import com.xigaigai.syncglance.vehicle.api.VehicleDataProvider.*;

import android.os.SystemClock;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

final class TelemetryRecorder {
    static final ExecutorService IO = Executors.newSingleThreadExecutor();
    static final List<String> IDS = Arrays.asList("speed", "rpm");
    static volatile boolean active;
    static volatile String status = "未记录";
    private static Subscription subscription;
    private static TelemetryLog log;

    static void toggle(File dir) {
        IO.execute(() -> {
            if (active) { stop("已停止"); return; }
            Session current = VehicleData.get().snapshot().session;
            if (current.connection != Connection.READY) {
                status = "请先在车机上打开 SyncPlay";
                return;
            }
            TelemetryLog segment = new TelemetryLog(dir, current.sessionId, SystemClock.elapsedRealtimeNanos());
            log = segment;
            status = "等待首条样本";
            active = true;
            subscription = VehicleData.get().subscribe(Demand.every(IDS, 500, Mode.ALL_SAMPLES), new Listener() {
                @Override public void onSnapshot(Snapshot s) {
                    IO.execute(() -> {
                        if (log == segment && !log.accepts(s.session)) stop("连接已结束");
                    });
                }
                @Override public void onBatch(EventBatch batch) {
                    IO.execute(() -> {
                        for (Event e : batch.events) {
                            if (log != segment) return;
                            if (!log.accepts(e.session)) { stop("连接已结束"); return; }
                            try {
                                log.append(e);
                                status = "记录中  ·  " + log.count + " 条样本";
                            } catch (IOException ex) {
                                stop("写入失败，请检查存储空间");
                                return;
                            }
                        }
                    });
                }
            });
        });
    }

    private static void stop(String reason) {
        subscription.close();
        try { log.close(); } catch (IOException ex) { reason = "保存失败"; }
        status = reason + "  ·  " + log.count + " 条样本";
        log = null;
        subscription = null;
        active = false;
    }
}

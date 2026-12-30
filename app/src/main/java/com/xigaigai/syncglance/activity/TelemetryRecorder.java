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

    static volatile boolean active;
    static volatile String status = "未记录";
    private static TelemetryFields subscription;
    private static TelemetryLog log;

    static void update(Set<String> selected) {
        IO.execute(() -> {
            if (!active) return;
            log.select(selected);
            subscription.update(selected);
        });
    }

    static void stopForSimulation() {
        IO.execute(() -> { if (active) stop("虚拟模式，已结束记录"); });
    }

    static void toggle(File dir, Set<String> selected) {
        IO.execute(() -> {
            if (active) { stop("已停止"); return; }
            if (VehicleData.instance().simulated()) { status = "虚拟模式下不记录"; return; }
            Session current = VehicleData.get().snapshot().session;
            String problem = VehicleStatus.problem(current, false);
            if (!problem.isEmpty()) {
                status = problem;
                return;
            }
            TelemetryLog segment = new TelemetryLog(dir, current.sessionId, SystemClock.elapsedRealtimeNanos());
            segment.select(selected);
            log = segment;
            status = "等待首条样本";
            active = true;
            subscription = new TelemetryFields(selected, Mode.ALL_SAMPLES, new Listener() {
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

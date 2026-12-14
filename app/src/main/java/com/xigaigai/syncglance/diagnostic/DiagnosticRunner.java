package com.xigaigai.syncglance.diagnostic;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import com.smartdevicelink.proxy.RPCRequest;
import com.smartdevicelink.proxy.rpc.Alert;
import com.smartdevicelink.proxy.rpc.SetMediaClockTimer;
import com.smartdevicelink.proxy.rpc.Show;
import com.xigaigai.syncglance.core.SyncPlayCore;
import com.xigaigai.syncglance.display.ClockDispatcher;
import com.xigaigai.syncglance.service.SdlService;
import java.util.function.Consumer;

/** 每次测试独立一个实例。所有状态迁移在主线程执行，迟到响应只追加日志。 */
public final class DiagnosticRunner {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final SyncPlayCore core = SyncPlayCore.get();
    private final SdlService service;
    private final DiagnosticReport report;
    private final ClockDispatcher clocks;
    private DiagnosticCase current;
    private boolean accepting, pulseBusy;
    private int pulseCount;
    private volatile boolean active = true;
    private volatile String status = "正在准备";

    public DiagnosticRunner(SdlService service, ClockDispatcher clocks) {
        this.service = service;
        this.clocks = clocks;
        report = new DiagnosticReport(service);
    }

    public boolean active() { return active; }
    public String status() { return status; }
    public int progress() { return current == null ? 0 : current.ordinal() + 1; }
    private String label() { return current == null ? "全程" : current.name(); }

    public void start(String screen, String capabilities) {
        report.record("全程", "开始", "实际屏幕=" + screen + " SDK=5.8.0 " + capabilities);
        hmi();
        waitIdle(50);
    }

    private void waitIdle(int retries) {
        if (!active) return;
        if (report.failed) { stop("报告保存失败"); return; }
        if (!clocks.isBusy() && !core.renderer().hasPendingShow()) next();
        else if (retries == 0) stop("原有指令未完成");
        else main.postDelayed(() -> waitIdle(retries - 1), 100);
    }

    public void hmi() {
        if (!active) return;
        report.record(label(), "HMI", service.getLifecycle().getState() + " / "
                + service.getLifecycle().getContext() + " / " + service.getLifecycle().getAudioState());
    }

    private void next() {
        int index = current == null ? 0 : current.ordinal() + 1;
        if (index == DiagnosticCase.values().length) { stop("全部完成"); return; }
        current = DiagnosticCase.values()[index];
        pulseCount = 0;
        pulseBusy = false;
        status = label() + "/17 " + current.title + " · " + current.expected;
        report.record(label(), "开始", current.title + "，预期 " + current.expected);
        send(current.screen(false), null, ok -> {
            if (!ok) { stop("测试画面未确认"); return; }
            step(0);
        });
    }

    private void step(int index) {
        RPCRequest rpc = current.request(index);
        Consumer<Boolean> done = ok -> {
            if (!ok) { finishCase("指令失败或超时"); return; }
            if (index + 1 < current.size()) {
                main.postDelayed(() -> step(index + 1), 350);
            } else if (rpc instanceof Alert) {
                main.removeCallbacks(pulse);
                send(current.screen(true), null, shown -> {
                    if (shown) observe();
                    else stop("反馈画面未确认");
                });
            } else {
                if (current == DiagnosticCase.T12) main.postDelayed(pulse, 900);
                observe();
            }
        };
        if (rpc instanceof SetMediaClockTimer) {
            boolean queued = clocks.submitProbe((SetMediaClockTimer) rpc, (msg, release) -> {
                long start = SystemClock.elapsedRealtime();
                send(rpc, release, ok -> {
                    if (current == DiagnosticCase.T17 && ok && index == 1) {
                        long remaining = 10000 - (SystemClock.elapsedRealtime() - start);
                        main.postDelayed(() -> step(index + 1), Math.max(0, remaining));
                    } else done.accept(ok);
                });
            });
            if (!queued) stop("时钟队列不可用");
        } else {
            send(rpc, null, done);
            if (current == DiagnosticCase.T16) main.postDelayed(pulse, 900);
        }
    }

    private final Runnable pulse = new Runnable() {
        @Override public void run() {
            if (!active) return;
            main.postDelayed(this, 900);
            if (pulseBusy) return;
            pulseBusy = true;
            DiagnosticCase owner = current;
            Show update = new Show();
            update.setMediaTrack("T" + (owner.ordinal() + 1) + "-" + (++pulseCount));
            send(update, null, ok -> {
                if (current != owner) return;
                pulseBusy = false;
            });
        }
    };

    private final Runnable autoAdvance = () -> finishCase("未确认");

    private void observe() {
        accepting = true;
        status = label() + "/17 " + current.expected + " · 请按车机软键";
        main.postDelayed(autoAdvance, 6000);
    }

    public void key(int id) {
        if (!active || current == null) return;
        int k = id - current.firstKey();
        if (k < 0 || k > 2) return;
        if (!accepting) {
            report.record(label(), "准备中按键", "尚未进入反馈阶段");
            return;
        }
        finishCase(new String[]{"正常", "异常", "跳过"}[k]);
    }

    private void finishCase(String result) {
        accepting = false;
        main.removeCallbacks(autoAdvance);
        main.removeCallbacks(pulse);
        report.record(label(), "结束", result);
        if (report.failed) stop("报告保存失败");
        else main.postDelayed(this::next, 300);
    }

    private void send(RPCRequest rpc, Runnable release, Consumer<Boolean> done) {
        if (!active || !core.canSend()) {
            if (release != null) release.run();
            stop("连接中断");
            return;
        }
        String item = label();
        long start = SystemClock.elapsedRealtime();
        // 独立于步骤定时器，手动停止后仍需释放已发出的时钟指令。
        Handler replies = new Handler(Looper.getMainLooper());
        boolean[] settled = {false};
        Runnable timeout = () -> {
            settled[0] = true;
            report.record(item, "超时", rpc.getFunctionName() + " #" + rpc.getCorrelationID());
            if (release != null) release.run();
            if (active) main.post(() -> done.accept(false));
        };
        replies.postDelayed(timeout, rpc instanceof Alert ? 12000 : 8000);
        service.sendDiagnostic(rpc, response -> replies.post(() -> {
            long ms = SystemClock.elapsedRealtime() - start;
            boolean success = response != null && Boolean.TRUE.equals(response.getSuccess());
            report.record(item, settled[0] || !active ? "迟到响应" : "响应",
                    rpc.getFunctionName() + " #" + rpc.getCorrelationID() + " "
                    + (response == null ? "未发送" : response.getResultCode()) + " " + ms + "ms"
                    + (rpc instanceof SetMediaClockTimer && ms > 1500 ? " 超过常规阈值" : ""));
            if (settled[0]) return;
            settled[0] = true;
            replies.removeCallbacks(timeout);
            if (release != null) release.run();
            if (active) main.post(() -> done.accept(success));
        }));
        try {
            report.record(item, "请求", rpc.serializeJSON().toString());
        } catch (Exception e) {
            report.record(item, "请求序列化失败", rpc.getFunctionName());
        }
    }

    public void stop(String reason) {
        if (!active) return;
        active = false;
        main.removeCallbacksAndMessages(null);
        report.record(label(), "诊断结束", reason);
        status = report.failed ? "报告保存失败" : reason + " · 报告已保存";
        core.endTest();
    }
}

package com.xigaigai.syncglance;

import android.app.Application;
import android.os.Build;

import com.xigaigai.syncglance.core.SyncPlayCore;
import com.xigaigai.syncglance.receiver.SdlReceiver;
import com.xigaigai.syncglance.util.Log2;

/**
 * 应用入口。
 *
 * <h3>两件事</h3>
 * <ol>
 *   <li>把 {@link SyncPlayCore} 尽早初始化 —— 这样即使 SDL 服务还没起来
 *       （甚至因为没连车机而退出），数据采集与车机屏幕预览也能独立工作。
 *       这是把预览器从连接层解耦的前提。</li>
 *   <li><b>官方推荐的「补连接」</b>：启动时主动问一句「现在有没有已连接的
 *       RouterService」。场景是「上车时应用没起来 → 车机连不上放弃 →
 *       用户后来才打开应用」，这一问能让 Router 重新挂起来监听 RFCOMM，
 *       把错过的连接补上。</li>
 * </ol>
 *
 * <h3>为什么补连接放在这里而不是 SdlService 里</h3>
 * 之前挂在 {@code SdlService.onStartCommand()} 里，靠一个实例字段标记
 * 「只做一次」。但服务现在是「断开就 stopSelf、靠广播重新拉起」，
 * 每次重建都是新实例 → 标记重置 → 实际语义变成「每个实例一次」，
 * 和注释写的「每个进程一次」不符。
 *
 * 官方推荐的位置本来就是**应用启动时**，所以挪到 Application 里，
 * 用进程级的 {@code static} 保证每个进程真的只做一次。
 *
 * <h3>⚠ 必须限定主进程</h3>
 * {@code SdlRouterService} 跑在独立进程
 * （{@code com.smartdevicelink.router}），它<b>也会</b>触发本 Application 的
 * {@code onCreate}。在那个进程里调 {@code queryForConnectedService}
 * 等于「Router 问自己有没有连上」，没有意义还可能干扰时序。
 * 所以这里用进程名过滤，只在主进程做补连接。
 *
 * 将来把预览器抽成独立库时，宿主 App 只要在自己的 Application 里调一次
 * {@code SyncPlayCore.get().init(this)} 即可。
 */
public class SyncGlanceApp extends Application {

    private static final String TAG = "Boot";

    /**
     * 本进程启动时刻（{@link android.os.SystemClock#elapsedRealtime()}）。
     *
     * <p>用途：{@code BootReceiver} 判断「这条广播是不是**把进程从零拉起**的那条」，
     * 从而把日志区分为「进程被拉起」和「进程已运行，收到广播」。</p>
     *
     * <p>不要写成 {@code System.currentTimeMillis()} —— 那个会被系统对时改掉。</p>
     */
    private static long processStartAtMs = 0;

    /** 本进程启动时刻；0 = 还没记录（理论上不会发生） */
    public static long processStartAtMs() { return processStartAtMs; }

    @Override
    public void onCreate() {
        super.onCreate();

        // 第一件事：记下进程启动时刻，越早越准
        processStartAtMs = android.os.SystemClock.elapsedRealtime();

        /*
         * ★ 日志能力两个进程都要（Router 进程也要打日志），
         *   但数据采集层只要主进程要。
         *
         *   RouterService 跑在独立进程（com.smartdevicelink.router），
         *   它如果也 init SyncPlayCore，会连带做这些完全没用的事：
         *     - 初始化 StateRenderer / LyricManager（主进程才需要）
         *     - 绑定高德 NaviService（两个进程抢同一个绑定）
         *     - 注册音乐通知监听回调
         *   既浪费内存，也可能干扰主进程的数据采集。
         */
        Log2.init(this);

        /*
         * ★ 打开 SDL 库内部的调试日志（仅 debuggable 包，与官方 hello_sdl 一致）。
         *
         * <h3>为什么要放在 Application 而不是 SdlService.startProxy()</h3>
         * 以前放在 `startProxy()` 里 —— 但**连接失败（Router 没起来 / 秒退）时
         * startProxy 根本没机会跑**，而那恰恰是最需要库日志的场景。
         * 2026-11-29 现场：整段失败流程（车机连上 → Router 起晚 → 20 秒超时）
         * 库里一条日志都没有，只能靠 `BluetoothSocket` 的 accept/close 硬猜。
         *
         * <h3>库日志的 tag 不是统一的 "SDL"（旧注释写错了）</h3>
         * 5.8.0 里各组件各用各的 tag，实测出现过的：
         * <pre>
         *   RpcConverter  Lifecycle Manager  BaseSdlManager  BaseMenuManager
         *   BaseAlertManager  BaseSoftButtonManager  BaseVoiceCommandManager
         *   TextAndGraphicManager  ScreenManager  MediaStreamingStatus
         *   RSVP  ServiceFinder  SdlRouterStateProvider  SdlSession
         * </pre>
         * 所以别再 `adb logcat -s SDL`（会抓到空）。正确抓法：
         * <pre>
         *   adb logcat --uid=&lt;本应用 uid&gt;        # 最省事：我们的 + 库的全都有
         *   adb logcat -s RpcConverter -s "Lifecycle Manager" -s BaseSdlManager -s RSVP ...
         * </pre>
         *
         * <p>放在 {@code isMainProcess()} 之前 —— Router 进程也要开，
         * 它的内部流程（RFCOMM 监听、transport 握手）同样需要看。</p>
         */
        boolean sdlDebug = (getApplicationInfo().flags
                & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        if (sdlDebug) {
            try {
                com.smartdevicelink.util.DebugTool.enableDebugTool();
            } catch (Throwable t) {
                Log2.w(TAG, "打开 SDL 库日志失败: " + t.getClass().getSimpleName());
            }
        }
        Log2.i(TAG, "SDL 库内部日志: " + (sdlDebug ? "已开启（抓法见本类注释）" : "关闭（release 包）"));

        /*
         * ★ 崩溃兜底：把「最后几条日志 + 完整堆栈」刷进 syncplay.log，然后照常崩。
         *
         *   为什么要这个：2026-11-21 18:31 / 18:33 两次闪退，
         *   落盘日志里只剩一行不带堆栈的 getMessage()（还是 null），
         *   最后是靠电脑旁的 `adb logcat -b crash` 才看到
         *   ReceiverCallNotAllowedException。
         *   **而车里没有 adb** —— 那就是说，下次闪退大概率连证据都拿不到。
         *
         *   注意：这里<b>不吞异常</b>，处理完照常交给系统原来的 handler，
         *   进程该崩还是崩。我们只要证据，不用它掩盖 bug。
         */
        installCrashLogger();

        if (!isMainProcess()) return;

        SyncPlayCore.get().init(this);
        // 语音反馈开关（SharedPreferences）—— 车机侧处理命令时要读
        com.xigaigai.syncglance.voice.VoiceFeedback.init(this);

        Log2.i(TAG, "应用启动，补一次「现在有没有已连接的车机」探测");
        if (SdlReceiver.pokeIfBluetoothConnected(this)) return;

        /*
         * ★ 首次安装后的第一次启动会失败（实测：第二次启动就成功）。
         *
         *   Application.onCreate 跑得极早，此时蓝牙权限 / 库内部初始化可能还没就绪，
         *   queryForConnectedService 会抛异常（message 往往为空）。
         *   所以失败时延迟 2 秒再补一次 —— 那时进程已经完全起来了。
         *
         *   仍然失败也没关系：ACL_CONNECTED 广播那条主链路会兜住。
         */
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            Log2.i(TAG, "补连接首次失败，2 秒后重试一次");
            SdlReceiver.pokeIfBluetoothConnected(this);
        }, 2000);
    }

    /*
     * 2026-11-22 曾有 removeLegacyNotificationChannel()（清掉旧的 syncglance 渠道）。
     * 当晚通知恢复，渠道要重新使用，遂删除该方法 —— 留着会在每次启动时把
     * 刚建好的渠道删掉。变更史见 docs/通知移除与存活权衡.md。
     */

    /**
     * 记录未捕获异常，但不改变"崩溃"这个结果。
     *
     * <p>顺序很关键：先写日志（带堆栈）→ `flushNow()` 强制落盘 → 交回原来的 handler。
     * 任何一步抛异常都必须吞掉，否则兜底代码自己变成新的崩溃源。</p>
     */
    private void installCrashLogger() {
        final Thread.UncaughtExceptionHandler prev =
                Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                Log2.e("Crash", "未捕获异常，线程=" + (t == null ? "?" : t.getName()), e);
                Log2.flushNow();
            } catch (Throwable ignored) {
                // 兜底失败也不能影响真正的崩溃流程
            }
            if (prev != null) prev.uncaughtException(t, e);
        });
    }

    /**
     * 当前进程名是否就是包名（即主进程）。
     *
     * {@code Application.getProcessName()} 是 API 28 才有的，
     * 低版本退回读 {@code /proc/self/cmdline}。
     */
    private boolean isMainProcess() {
        String proc = currentProcessName();
        // 拿不到进程名时按主进程处理：补连接本身是安全的，多问一次无害
        return proc.isEmpty() || getPackageName().equals(proc);
    }

    private static String currentProcessName() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                return Application.getProcessName();
            } catch (Exception ignored) {
                // 落到下面读 /proc
            }
        }
        try {
            byte[] buf = new byte[128];
            try (java.io.FileInputStream in =
                         new java.io.FileInputStream("/proc/self/cmdline")) {
                int n = in.read(buf);
                if (n <= 0) return "";
                int end = 0;
                while (end < n && buf[end] != 0) end++;   // cmdline 用 \0 分隔
                return new String(buf, 0, end, "UTF-8").trim();
            }
        } catch (Exception e) {
            return "";
        }
    }
}

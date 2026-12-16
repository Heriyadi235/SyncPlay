package com.xigaigai.syncglance.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import com.xigaigai.syncglance.diagnostic.DiagnosticRunner;
import android.os.IBinder;
import android.os.Looper;

import com.smartdevicelink.managers.SdlManager;
import com.smartdevicelink.managers.SdlManagerListener;
import com.smartdevicelink.managers.lifecycle.LifecycleConfigurationUpdate;
import com.smartdevicelink.protocol.enums.FunctionID;
import com.smartdevicelink.proxy.RPCNotification;
import com.smartdevicelink.proxy.RPCRequest;
import com.smartdevicelink.proxy.RPCResponse;
import com.smartdevicelink.proxy.rpc.*;
import com.smartdevicelink.proxy.rpc.enums.*;
import com.smartdevicelink.proxy.rpc.listeners.OnRPCNotificationListener;
import com.smartdevicelink.proxy.rpc.listeners.OnRPCResponseListener;
import com.smartdevicelink.transport.MultiplexTransportConfig;
import com.smartdevicelink.util.SystemInfo;
import com.xigaigai.syncglance.display.StateRenderer;
import com.xigaigai.syncglance.voice.VoiceCommandTable;
import com.xigaigai.syncglance.display.SyncLifecycle;
import com.xigaigai.syncglance.lyric.LyricManager;import com.xigaigai.syncglance.model.Navigation;
import com.xigaigai.syncglance.model.NowPlaying;
import com.xigaigai.syncglance.receiver.SdlRouterService;
import com.xigaigai.syncglance.util.Log2;

import java.util.Vector;

/**
 * SyncGlance 的 SDL 服务。
 *
 * <b>底座：sdl_android 5.8.0</b>（4.12.2 的旧实现完整保留在 `legacy/sdl4` 分支）。
 * 5.x 已经把 proxy 层（SdlProxyALM / SdlProxyBuilder / IProxyListenerALM）整体移除，
 * 所以连接入口换成 {@link SdlManager} + {@link SdlManagerListener}；
 * RPC 回调改成按 FunctionID 注册的 OnRPCNotificationListener。
 *
 * **屏幕渲染（Show）仍然全部由 StateRenderer 手搓**，没有交给 ScreenManager：
 * 这台车的显示规则（一行 14 半角、mediaTrack 单值共用、ETA 借 mm:ss 位…）
 * 都是实车倒推出来的，需要字节级控制权和「看到发出去的原始载荷」的能力。
 */
public class SdlService extends Service {

    /*
     * 日志 TAG。
     *
     * ★ 2026-11-21 从 "SYNC" 改成 "SyncPlay"：SYNC 是车机的设备名
     *   （蓝牙里就叫「SYNC 」），日志里同时出现 `[SYNC] 服务创建` 和
     *   `[Boot] SYNC 车机已断开` 时很容易看混 —— 前者指本应用，后者指车机。
     *   改成 SyncPlay 之后语义唯一。
     */
    private static final String TAG = "SyncPlay";
    private static final String CHANNEL_ID = "syncglance";
    private static final int NOTIF_ID = 1;

    /**
     * 车机上显示的应用名 —— 也是车机策略表里认应用的<b>唯一标识</b>。
     *
     * ★ 一旦定下就永不改：改了等于换了个 App，车机 AppTable 里会多出一条新记录。
     *
     * 迁移期曾临时叫过 SyncPlay5（为了和 4.12.2 版并存做 A/B 对比）；
     * 现在 SDL5 转正、旧版退回 legacy/sdl4 分支，名字已改回 SyncPlay。
     *
     * 手机桌面的图标名由 AndroidManifest 的 android:label 控制（西改改的Sync），与这里无关。
     */
    public static final String APP_NAME = "SyncPlay";

    /** 与 APP_NAME 一致；保留这个常量是因为 Builder 仍要显式传一次 */
    public static final String SHORT_APP_NAME = "SyncPlay";

    /**
     * 10 位数字 appID（原 SHAID 格式）。
     *
     * 它<b>不是</b>车机侧的身份（车机认 {@link #APP_NAME}），
     * 只用于 MultiplexTransportConfig 给广播通道去重。
     *
     * 迁移并存期从 1397139052 换成了 1397139053，转正后沿用 1397139053 —— 
     * 旧版已不在设备上，改回历史值没有收益，反而多一次通道状态变化。
     */
    public static final String APP_ID = "1397139053";

    /**
     * RPC 会话恢复标识（{@code SdlManager.Builder.setResumeHash}）。
     *
     * <p>5.8.0 删掉了 4.x 的 {@code autoActivateID} 整套能力，官方在 5.x 给的
     * 对应机制就是它：同一个 hash 的会话在断连后可以**恢复**，而不是从零重新注册。</p>
     *
     * <p>需要车机支持 resumption（SDL 4.0+）。本车机是 SDL 2.1，
     * 大概率会忽略这个字段 —— 忽略不影响连接，所以设上没有风险。</p>
     */
    public static final String RESUME_HASH = "syncplay-session";

    private static SdlService instance;
    /** 5.x 的连接入口（4.x 的 SdlProxyALM 已被上游移除） */
    private volatile SdlManager sdlManager;
    /** 我们自己主动 dispose 时为 true，避免 onDestroy 回调里重复收尾 */
    private volatile boolean disposing = false;
    /** 连接代际：每次 startProxy 自增，用来忽略旧连接对象迟到的回调 */
    private volatile long generation = 0;
    private int corrId = 1;

    private final Handler main = new Handler(Looper.getMainLooper());
    /** 渲染器与生命周期都来自 SyncPlayCore（应用级），这里只是引用 */
    private StateRenderer renderer;
    private SyncLifecycle lifecycle = new SyncLifecycle();
    private boolean menusBuilt = false;

    public static SdlService getInstance() { return instance; }

    private volatile DiagnosticRunner diagnostic;

    public boolean testing() { return diagnostic != null && diagnostic.active(); }
    public int diagnosticProgress() { return diagnostic == null ? 0 : diagnostic.progress(); }

    public String diagnosticStatus() {
        return diagnostic == null ? "仅限停车测试，约 3 分钟" : diagnostic.status();
    }

    public String startDiagnostic(String screen) {
        if (testing()) return "测试正在运行";
        if (sdlManager == null || !lifecycle.canSendRpc()
                || lifecycle.getContext() != SystemContext.SYSCTXT_MAIN) return "请先进入车机应用主画面";
        RegisterAppInterfaceResponse rai = sdlManager.getRegisterAppInterfaceResponse();
        String info = "注册信息不可用";
        if (rai != null) {
            DisplayCapabilities dc = rai.getDisplayCapabilities();
            info = "SDL=" + rai.getSdlVersion() + " APIM=" + rai.getSystemSoftwareVersion()
                    + " 上报屏幕=" + (dc == null ? "未知" : dc.getDisplayType());
        }
        com.xigaigai.syncglance.display.ClockDispatcher queue =
                com.xigaigai.syncglance.core.SyncPlayCore.get().beginTest();
        if (queue == null) return "请先清零计时器，等待车机初始化完成";
        diagnostic = new DiagnosticRunner(this, queue);
        diagnostic.start(screen, info);
        return diagnostic.status();
    }

    public void stopDiagnostic(String reason) {
        DiagnosticRunner run = diagnostic;
        if (run != null && run.active()) run.stop(reason);
    }

    public void sendDiagnostic(RPCRequest req, java.util.function.Consumer<RPCResponse> result) {
        if (!testing()) { result.accept(null); return; }
        req.setCorrelationID(nextCorr());
        sendRpcInternal(req, null, result, true);
    }
    public SdlManager getProxy() { return sdlManager; }
    public SyncLifecycle getLifecycle() { return lifecycle; }
    public StateRenderer getRenderer() { return renderer; }

    /** 当前歌词（给屏幕预览用）—— 数据源在 SyncPlayCore */
    public java.util.List<com.xigaigai.syncglance.lyric.Lrc.Line> getLyrics() {
        return com.xigaigai.syncglance.core.SyncPlayCore.get().lyrics();
    }

    /**
     * 「显示歌词」菜单：重新加载当前歌曲的歌词。
     *
     * 之前这里只做 markDirty，但「隐藏歌词」已经把 renderer 的歌词清成 null 了，
     * 于是「隐藏 → 显示」永远回不来。重新走一遍 load 即可：
     * 内存缓存命中会立刻同步回调，不会重新联网。
     */
    public void reloadLyrics() {
        com.xigaigai.syncglance.core.SyncPlayCore.get().reloadLyrics();
    }

    /**
     * 当前歌曲的显示文字，没有就返回 null。
     *
     * ★ 只给日志/调试用 —— 历史上曾用来拼通知副标题，那条通知
     *   已于 2026-11-22 移除（见 docs/通知移除与存活权衡.md）。
     */
    public String nowPlayingText() {
        if (renderer == null) return null;
        com.xigaigai.syncglance.model.NowPlaying np = renderer.getSong();
        if (np == null || !np.hasData()) return null;
        return np.toString();
    }
    public int nextCorr() { return corrId++; }

    /** 兼容旧调用：是否 FULL */
    public boolean isHmiFull() { return lifecycle.canSendRpc(); }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        Log2.init(this);

        /*
         * ★ 数据采集与渲染状态都归 SyncPlayCore 管（应用级单例，由 SyncGlanceApp 初始化）。
         *
         *   SdlService 只负责「连接 + 发送」：
         *     连上  → attachSender()，渲染器的出站 RPC 就能送出去
         *     断开  → detachSender()，渲染与预览照常工作
         *
         *   这样即使服务因为「没连车机」而退出（SDL 5.x 的正常语义），
         *   界面上的车机预览也不会变成空画布。
         */
        com.xigaigai.syncglance.core.SyncPlayCore core =
                com.xigaigai.syncglance.core.SyncPlayCore.get();
        core.init(this);
        core.setOnDataChanged(this::updateNotification);
        renderer = core.renderer();
        lifecycle = core.lifecycle();

        createChannel();
        registerRouterWatcher();

        Log2.i(TAG, "服务创建");
    }

    // ---------------- RouterService 存活探测 ----------------
    private String routerDiagnostic() {
        Boolean alive = routerAlive;
        return alive == null ? "未知" : alive.toString();
    }

    /** RouterService 是否在跑（由 {@link SdlRouterService} 在 onCreate/onDestroy 时广播上报） */
    private volatile Boolean routerAlive; // 未收到广播前状态未知，可能错过了启动广播

    /**
     * 本次建连的起始时刻（{@code SystemClock.elapsedRealtime()}），0 = 还没建。
     *
     * 用途：2026-11-21 实车出现过「onSdlEnabled → 服务创建 → 58~115ms 就自毁」，
     * 但当时手上没有足够信息判断是 Router 没就绪、Router 中途重启，还是车机踢线。
     * 在 {@link #handleConnectionClosed()} 里把这个差值打出来，下次就能区分。
     */
    private long proxyStartedAt = 0;

    /** 本次连接是否收到过任何 OnHMIStatus（用于判断"秒失败时是否真的没对上话"） */
    private volatile boolean everGotHmiStatus = false;

    /** 秒失败重试计数（只在「建连 <500ms 且零 HMI 报文」时递增） */
    private int fastFailRetryCount = 0;

    /**
     * 是否正在等「秒失败」的延迟重试。
     *
     * <p>为什么要单独一个标记：秒失败时 {@code handleConnectionClosed()} 已经调用
     * {@code lifecycle.onProxyClosed()}，此刻状态是 {@code DISCONNECTED}。
     * 单看状态会错显示成「Waiting for connection」，实际上我们正在主动重连。</p>
     */
    private volatile boolean retryPending = false;

    /**
     * RAI 是否注册成功（{@code SdlManagerListener.onStart} 已回调）。
     *
     * 用途：{@code CONNECTING} 期间区分「还没注册完」和「注册完了等车机下发 HMI 等级」。
     */
    private volatile boolean managerStarted = false;

    private final Handler retryHandler = new Handler(Looper.getMainLooper());
    private AudioWait pendingAudioWait;
    private boolean audioMissingAtStart;

    private static boolean hasA2dp(AudioDeviceInfo[] devices) {
        for (AudioDeviceInfo device : devices) {
            if (device.isSink() && device.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) return true;
        }
        return false;
    }

    private boolean missingA2dp() {
        try {
            return !hasA2dp(getSystemService(AudioManager.class).getDevices(AudioManager.GET_DEVICES_OUTPUTS));
        } catch (RuntimeException e) {
            Log2.w(TAG, "无法读取蓝牙音频状态，保留定时重试");
            return false;
        }
    }

    // 回调和兜底共用主线程，同一轮只有第一个到达者能启动连接。
    private final class AudioWait extends AudioDeviceCallback implements Runnable {
        private final long gen = generation;
        private AudioManager audio;
        private final boolean initial;
        private final long since = android.os.SystemClock.elapsedRealtime();

        AudioWait(boolean initial) {
            this.initial = initial;
        }

        void schedule() {
            if (disposing || gen != generation || (!initial && !retryPending) || pendingAudioWait != null) return;
            pendingAudioWait = this;
            retryHandler.postDelayed(this, FAST_FAIL_RETRY_DELAY_MS);
            // 注册时会补发当前设备列表。只在启动前缺少 A2DP 时监听，避免已有设备耗尽重试。
            if (!initial && !audioMissingAtStart) return;
            try {
                audio = getSystemService(AudioManager.class);
                audio.registerAudioDeviceCallback(this, retryHandler);
            } catch (RuntimeException e) {
                Log2.w(TAG, "蓝牙音频监听失败，保留定时重试");
            }
        }

        @Override public void onAudioDevicesAdded(AudioDeviceInfo[] devices) {
            if (hasA2dp(devices)) launch("蓝牙 A2DP 输出就绪");
        }

        @Override public void run() {
            launch("定时兜底");
        }

        private void launch(String reason) {
            if (pendingAudioWait != this) return;
            cancelAudioWait();
            if (disposing || gen != generation || sdlManager != null || (!initial && everGotHmiStatus)) return;
            if (initial) {
                Log2.i(TAG, reason + "，首次启动 SdlManager，等待 "
                        + (android.os.SystemClock.elapsedRealtime() - since) + "ms");
            } else {
                Log2.i(TAG, reason + "，触发重试 " + fastFailRetryCount + "/" + FAST_FAIL_MAX_RETRY);
            }
            startProxy();
        }
    }

    private void cancelAudioWait() {
        retryPending = false;
        AudioWait old = pendingAudioWait;
        pendingAudioWait = null;
        if (old == null) return;
        retryHandler.removeCallbacks(old);
        if (old.audio != null) {
            try {
                old.audio.unregisterAudioDeviceCallback(old);
            } catch (RuntimeException e) {
                Log2.w(TAG, "注销蓝牙音频监听失败");
            }
        }
    }

    /** 秒失败判定阈值：建连后这么短时间内就断，视为「传输根本没建立」 */
    private static final long FAST_FAIL_MS = 500;

    /**
     * 秒失败重试延迟。
     *
     * <h3>为什么需要重试</h3>
     * 5.x 的 TransportManager 不像 4.x 的 TransportBroker 会自己开 RFCOMM 等车机，
     * 它只 consumeQueuedRouterService()，Router 队列空就 5~9ms 秒退
     * （根因详见 docs/连接可靠性排查.md 第十节）。
     *
     * <h3>为什么是 2000ms × 4 次 = 8 秒窗口</h3>
     * 2026-11-22 实测（受控重试上线后）：
     *   - 4 次恢复连接里只发生 1 次秒失败，且重试 1 次（2.5 秒后）就成功
     *   - SdlManager 启动后到车机回话（OnPermissionsChange）的延迟是 2~3 秒
     *   - 之前 SDL4 对照组看到的 6~7 秒，是 4.x「proxy 建立→车机回话」的全段；
     *     而 5.x 把它拆成了「等 onSdlEnabled 约 4 秒」+「SdlManager 后 2~3 秒」两段，
     *     5.x 真正需要重试覆盖的只有后者
     *
     * 结论（福特 SYNC 1.1 / 2012 福克斯 MFD4 车机的响应速度）：
     * 这台车机蓝牙栈冷启动 / 车机回话偏慢，取 2s 间隔 × 4 次 = 8 秒窗口，
     * 既比实测单次 2~3 秒留足余量，又密集采样（每 2 秒一个点），保守覆盖冷启动时序抖动。
     */
    private static final long FAST_FAIL_RETRY_DELAY_MS = 2000;

    /** 秒失败最多重试次数（2s × 4 = 8 秒窗口，按福特 SYNC 1.1 车机响应速度留余量） */
    private static final int FAST_FAIL_MAX_RETRY = 4;

    /**
     * 这次进程起来之后，是否"连上过又断开了"。
     *
     * 用途：区分 {@code 未连接（连接关闭）} 和 {@code 未连接（等待车机）}——
     * 前者说明车机本来是通的、刚掉线（多半熄火/蓝牙断）；后者说明压根没连上过。
     *
     * ★ 2026-11-22 起本字段**暂时只写不读**：唯一的读者是通知正文
     *   （{@code ConnectionStatus.text(...)}），而通知已移除。
     *   刻意保留，恢复通知时可直接接回去（见 docs/通知移除与存活权衡.md）。
     */
    private volatile boolean closedOnce = false;

    private android.content.BroadcastReceiver routerWatcher;

    /**
     * 监听 RouterService 的生死。
     *
     * 为什么要自己上报：SDL 5.8 的 {@code SdlBroadcastReceiver} 里没有
     * {@code isRouterServiceRunning()} 这类 API，库内部状态又不可靠；
     * 而 RouterService 是我们自己的子类，加两行广播最准。
     *
     * 注意 RouterService 跑在独立进程（{@code com.smartdevicelink.router}），
     * 所以这里必须用**跨进程广播**，不能指望共享内存。
     */
    private void registerRouterWatcher() {
        if (routerWatcher != null) return;
        routerWatcher = new android.content.BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String action = intent == null ? null : intent.getAction();
                boolean alive = SdlRouterService.ACTION_ROUTER_ALIVE.equals(action);
                if (Boolean.valueOf(alive).equals(routerAlive)) return;
                routerAlive = alive;
                Log2.i(TAG, "RouterService " + (alive ? "已启动" : "已退出"));
                updateNotification();      // 通知正文里的 Router 状态跟着变
            }
        };
        android.content.IntentFilter f = new android.content.IntentFilter();
        f.addAction(SdlRouterService.ACTION_ROUTER_ALIVE);
        f.addAction(SdlRouterService.ACTION_ROUTER_DEAD);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(routerWatcher, f, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(routerWatcher, f);
            }
        } catch (Exception e) {
            Log2.w(TAG, "注册 Router 状态广播失败: " + e.getMessage());
        }
    }

    private void unregisterRouterWatcher() {
        if (routerWatcher == null) return;
        try { unregisterReceiver(routerWatcher); } catch (Exception ignored) { }
        routerWatcher = null;
    }

    /**
     * 启动时拉起高德和网易云。
     *
     * 为什么要拉起来：
     *   - 高德不运行 → AmapLink 绑定不上 → 拿不到导航数据
     *   - 网易云不运行 → 没有媒体通知 → 拿不到歌曲信息
     *
     * 注意：用 FLAG_ACTIVITY_NEW_TASK，且不放到前台抢焦点——高德会在后台起来，
     * 用户不需要手动切换。
     */
    private void launchCompanionApps() {
        launchPackage("com.autonavi.minimap", "高德地图");
        launchPackage("com.netease.cloudmusic", "网易云音乐");
    }

    private void launchPackage(String pkg, String label) {
        try {
            android.content.Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
            if (i == null) {
                Log2.w(TAG, label + " 未安装，跳过");
                return;
            }
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            Log2.i(TAG, "已拉起 " + label);
        } catch (Exception e) {
            Log2.w(TAG, "拉起 " + label + " 失败: " + e.getMessage());
        }
    }

    /**
     * 启动/重连入口。
     *
     * 两种来源：
     *   1. 普通启动 —— 只在没建立过 proxy 时才建
     *   2. 蓝牙重连（带 EXTRA_FORCE_RESET）—— 强制重建
     *
     * 第 2 种是修「断连后车机搜不到 app」的关键：
     * TRANSPORT_DISCONNECT 之后 SDK 自己不会重新建 SPP 连接，
     * 必须我们把旧 proxy 扔掉重新来一遍。
     */
    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        /*
         * ★ 第一件事就进前台。
         *
         *   SdlReceiver 用 startForegroundService 启动本服务，Android 要求
         *   5 秒内必须调 startForeground()，否则抛
         *   `did not then call Service.startForeground()` 并杀服务。
         */
        startAsForeground();
        isForeground = true;
        updateNotification();

        /*
         * 诊断：这条启动是谁发起的。
         *
         * 正常只有一种来源 —— `SdlReceiver.onSdlEnabled`（官方启动路径）。
         * 出现「系统重启」说明进程被系统重拉，那时没有车机连接，需要重建。
         */
        Log2.i(TAG, "服务启动来源: "
                + (intent == null ? "系统重启（intent=null）" : "SdlReceiver（官方启动路径）"));

        boolean forceReset = intent != null
                && intent.getBooleanExtra(EXTRA_FORCE_RESET, false);

        if (forceReset) {
            Log2.i(TAG, "收到强制重置请求（蓝牙重连）");
            // 无论 proxy 对象在不在，都重建
            resetProxy();
        } else if (needRebuild()) {
            /*
             * ★ 不能只看连接对象 == null。
             *
             *   连接断开后 SdlManager 会自己 dispose 并在 onDestroy() 里把它置空，
             *   但如果连接只是失效、对象还在，SDK 也不会自动重建 SPP 连接。
             *   所以只要 lifecycle 回到 DISCONNECTED，就要重新来一遍，
             *   否则会出现「蓝牙断开 → 用户手动开 App → 跳过重建 → 监听永远死着」。
             */
            Log2.i(TAG, "重建连接（SdlManager=" + (sdlManager == null ? "null" : "失效") + "）");
            if (sdlManager == null) {
                // 重复的服务启动请求不能绕过等待，也不能延长兜底时间。
                if (pendingAudioWait == null && !retryPending) {
                    if (missingA2dp()) {
                        Log2.i(TAG, "首次启动等待 A2DP，" + FAST_FAIL_RETRY_DELAY_MS + "ms 兜底");
                        new AudioWait(true).schedule();
                        updateNotification();
                    } else {
                        Log2.i(TAG, "无需等待 A2DP，首次启动 SdlManager");
                        startProxy();
                    }
                }
            } else {
                resetProxy();
            }
        } else {
            Log2.i(TAG, "复用连接（" + lifecycle.describe() + "）");
        }

        return START_STICKY;
    }

    /** 是否需要重建连接 */
    private boolean needRebuild() {
        if (sdlManager == null) return true;
        // 连接对象在，但连接已断 —— 必须重建
        return lifecycle.getState() == SyncLifecycle.State.DISCONNECTED;
    }

    /** 蓝牙重连时用的标记 */
    public static final String EXTRA_FORCE_RESET = "FORCE_RESET";

    @Override
    public void onDestroy() {
        cancelAudioWait();
        stopDiagnostic("服务停止");
        Log2.i(TAG, "服务销毁");
        unregisterRouterWatcher();
        /*
         * ★ 这里绝对不能再 NotificationCatcher.setMusicListener(null)。
         *
         *   那个监听器现在是 SyncPlayCore（应用级）注册的，服务只是"借用连接"。
         *   服务一销毁就把它置空，等于把数据采集也掐死了：
         *   界面上预览会一直停在「空闲 / 问候语」，歌曲永远进不来（踩过）。
         */
        com.xigaigai.syncglance.core.SyncPlayCore.get().detachSender();
        disposing = true;
        SdlManager old = sdlManager;
        sdlManager = null;
        if (old != null) {
            try { old.dispose(); } catch (Exception ignored) { }
        }
        instance = null;

        /*
         * 官方 Integration Basics - Java「Exiting the Foreground」：
         * "don't leave your notification in the notification tray" —— 退出前台并移除通知。
         * **不删通知渠道**：渠道是用户可见的设置项（重要性可能被用户调过），删了下次要重建。
         */
        try {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } catch (Exception ignored) { }
        isForeground = false;

        // 服务退出前把日志缓冲刷到文件。
        // 连接类问题最关键的证据往往就是"最后几秒"，攒批写可能会漏掉它们。
        try { Log2.flushNow(); } catch (Exception ignored) { }

        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    /*
     * ⚠ 2026-11-22 变更史（重要，别再走一遍弯路）
     *
     *   ① 白天：用户嫌通知栏两条重复，要求去掉我们这条 → 本服务降级为普通后台服务，
     *      SdlReceiver 改用 startService。文档见 docs/通知移除与存活权衡.md。
     *   ② 同日晚：查清「两条通知」是 SDL 的固有设计（SDL-0309 提案原文：
     *      router service 一条 + 每个 SDL app 自己的 manager service 各一条，
     *      且开发者无法影响、官方提案想加开关但被 Rejected），用户决定恢复。
     *   ③ 现在：恢复前台服务 + 常驻通知，**但换了文案风格**（对齐官方截图）：
     *      标题用应用名，正文是 `Connected through SDL (HMI: 内容)`，
     *      小图标用 SDL 的 sdl_tray_icon，**不设大图标**。
     *
     *   改回普通服务时必须同时改三处，缺一处会崩：
     *     ① 这里删掉 startForeground / 通知构造；
     *     ② onStartCommand 里删掉 startAsForeground()；
     *     ③ SdlReceiver.onSdlEnabled 里的 API 31+ 分支（发 PendingIntent）也要停用
     *        —— 那个 PendingIntent 是 `getForegroundService` 的，服务不再是前台服务时
     *        系统会按 FGS 语义拉起、5 秒内没 startForeground 就被杀。
     */

    // ---------------- 前台服务 ----------------

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm == null) return;
            // 渠道可能被用户调过重要性，已存在就不要覆盖用户的选择
            if (nm.getNotificationChannel(CHANNEL_ID) != null) return;
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "SyncPlay 连接状态", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
    }

    /** 启动/刷新前台通知 */
    private void startAsForeground() {
        startForeground(NOTIF_ID, buildNotification());
    }

    /**
     * 构造通知。
     *
     * <h3>样式对齐官方截图</h3>
     * SDL 官方 App 自己那条长这样：
     * <pre>
     *   [小图标]  Connected through SDL
     * </pre>
     * 所以这里：标题用应用名，正文是状态，**只有小图标、不设大图标**
     * （大图标是 Router 那条才有的绿色六边形，我们不要）。
     */
    private Notification buildNotification() {
        Notification.Builder b = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);

        b.setContentTitle(getString(com.xigaigai.syncglance.R.string.app_name))
         .setContentText(notificationText())
         .setSmallIcon(com.xigaigai.syncglance.R.drawable.sdl_tray_icon)
         .setOngoing(true)
         .setShowWhen(false)
         .setOnlyAlertOnce(true);      // 状态刷新也不响铃、不闪

        try {
            Intent i = new Intent(this, com.xigaigai.syncglance.activity.MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            int flags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                    ? android.app.PendingIntent.FLAG_UPDATE_CURRENT
                      | android.app.PendingIntent.FLAG_IMMUTABLE
                    : android.app.PendingIntent.FLAG_UPDATE_CURRENT;
            b.setContentIntent(android.app.PendingIntent.getActivity(this, 0, i, flags));
        } catch (Exception ignored) { }

        return b.build();
    }

    /** 通知正文（纯逻辑在 {@link com.xigaigai.syncglance.display.ConnectionStatus}） */
    private String notificationText() {
        AudioWait wait = pendingAudioWait;
        if (wait != null && wait.initial) return "正在连接，等待蓝牙音频";
        return com.xigaigai.syncglance.display.ConnectionStatus.text(
                lifecycle == null ? null : lifecycle.getState(),
                renderer == null ? null : renderer.currentState(),
                Boolean.TRUE.equals(routerAlive),
                closedOnce,
                managerStarted,
                retryPending,
                fastFailRetryCount,
                FAST_FAIL_MAX_RETRY);
    }

    /** 上次推送的正文。内容没变就不重发，省电。 */
    private String lastNotifText;

    /** 状态变化时刷新通知。 */
    public void updateNotification() {
        try {
            // 还没进前台（onCreate 早于 onStartCommand）时不能 notify，直接跳过；
            // 进前台由 onStartCommand 负责，它一定会调 startAsForeground()。
            if (!isForeground) return;

            String text = notificationText();
            if (text.equals(lastNotifText)) return;
            lastNotifText = text;

            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.notify(NOTIF_ID, buildNotification());
        } catch (Exception e) {
            Log2.w(TAG, "刷新通知失败: " + e.getMessage());
        }
    }

    /** 是否已经调过 startForeground */
    private boolean isForeground = false;

    // ---------------- 连接 ----------------

    public void startProxy() {
        if (sdlManager != null) return;
        cancelAudioWait();
        // 新一轮建连：注册标记和重试标记都归零
        managerStarted = false;
        everGotHmiStatus = false;
        try {
            /*
             * SDL 库内部日志已经在 SyncGlanceApp.onCreate() 里统一打开了
             * （那里两个进程都会走到，而且连接失败时也能开上 —— 放在这里太晚）。
             * 详见 SyncGlanceApp 里的注释：库日志的 tag **不是** "SDL"，
             * 抓法用 `adb logcat --uid=<uid>`。
             */

            /*
             * ★ 5.x 的建连入口：SdlManager。
             *
             *   与 4.12.2 的差异（逐条对应，别漏）：
             *     1. isMediaApplication 没有直接 setter —— 只能靠 setAppTypes([MEDIA]) 推导。
             *        漏了它 → isMediaApplication=false → 车机很可能不再给 mediaTrack 和第 3/4 行，
             *        整个双屏布局会崩。这是本次迁移最容易踩的坑。
             *     2. autoActivateID：5.8.0 **整套删掉了**（Builder 无 API、
             *        RegisterAppInterfaceResponse 无该字段、整个 classes 搜不到 AutoActivate）。
             *        官方在 5.x 的对应机制是 setResumeHash（RPC 会话恢复），
             *        见下面 builder.setResumeHash(RESUME_HASH) 的注释。
             *     3. 语言：新版 Builder 在 build() 时若 hmiLanguage 为 null 会强制设成 EN_US。
             *        实测这台车机是 ZH-CN，所以这里显式写死 ZH_CN（按用户要求）。
             *     4. build() 之后要调 start()，是异步的；onStart() 才是"注册完成"。
             */
            final long gen = ++generation;      // 本次连接的代际，旧 connection 的回调会被它过滤掉
            proxyStartedAt = android.os.SystemClock.elapsedRealtime();   // 诊断用，见 handleConnectionClosed

            Vector<AppHMIType> appTypes = new Vector<>();
            appTypes.add(AppHMIType.MEDIA);

            java.util.Map<FunctionID, OnRPCNotificationListener> listeners = new java.util.HashMap<>();
            listeners.put(FunctionID.ON_HMI_STATUS, notified(n -> onHmiStatus((OnHMIStatus) n)));
            listeners.put(FunctionID.ON_COMMAND, notified(n -> onCommand((OnCommand) n)));
            listeners.put(FunctionID.ON_BUTTON_PRESS, notified(n -> onButtonPress((OnButtonPress) n)));
            listeners.put(FunctionID.ON_BUTTON_EVENT, notified(n -> onButtonEvent((OnButtonEvent) n)));
            listeners.put(FunctionID.ON_DRIVER_DISTRACTION, notified(n -> onDriverDistraction((OnDriverDistraction) n)));
            listeners.put(FunctionID.ON_PERMISSIONS_CHANGE, notified(n -> onPermissionsChange((OnPermissionsChange) n)));

            SdlManager.Builder builder = new SdlManager.Builder(
                    this, APP_ID, APP_NAME, newManagerListener(gen));
            /*
             * ★ 传输配置：必须显式传 FLAG_MULTI_SECURITY_OFF（2026-11-22 确认的根因）。
             *
             *   官方 Integration Basics 的写法就是三参：
             *     new MultiplexTransportConfig(this, APP_ID, MultiplexTransportConfig.FLAG_MULTI_SECURITY_OFF)
             *
             *   为什么非它不可 —— 反编译 RouterServiceValidator 看到的：
             *
             *     · 默认安全等级 = getSecurityLevel() = SharedPreferences 里的
             *       sdl_rsvp_security_level，默认 **32（MED）**
             *     · validateAsync() 有两条路：
             *         路径 A：consumeQueuedRouterService() 拿到的 Router **属于本应用** →
             *                 onFinishedValidation(true)，**跳过全部校验**
             *         路径 B：队列为空 → FindRouterTask 通用查找 → checkTrustedRouter()
             *     · checkTrustedRouter 里 trusted = (securityLevel == 0)；
             *       否则要求 wasInstalledByAppStore(pkg) 且 isTrustedPackage(pkg)：
             *         - 我们是 adb 安装，installer 为 null → wasInstalledByAppStore = false
             *         - 信任列表缓存是空的（{"response":{}}）→ isTrustedPackage = false
             *       → trusted = false → Router 被判不可信 → SdlManager **同步** onDestroy
             *
             *   实车表现（2026-11-21 18:12~18:15）：路径 A 命中就成功，
             *   一旦走路径 B 就 2ms / 7ms / 12ms 秒退 —— 而「首次连接能行、
             *   恢复连接不行」正是这两条路的差别。
             *
             *   传 OFF(0) 之后：checkTrustedRouter 直接 trusted = true，
             *   且 createTrustedListRequest 也不再访问
             *   woprjr.smartdevicelink.com 去拉信任列表。两条路都通。
             *
             *   代价：不再校验 Router 的信任性。对自用应用可接受；
             *   而且本车机是 SDL 2.1，MED 等级要求的加密它本来也不支持。
             */
            builder.setTransportType(new MultiplexTransportConfig(
                    getApplicationContext(), APP_ID,
                    MultiplexTransportConfig.FLAG_MULTI_SECURITY_OFF));
            Log2.i(TAG, "传输 Multiplex + SECURITY_OFF");
            builder.setShortAppName(SHORT_APP_NAME);
            builder.setAppTypes(appTypes);                       // → isMediaApplication = true
            builder.setLanguage(Language.ZH_CN);                  // 硬写中文

            /*
             * ★ 应用级语音名（RegisterAppInterface.vrSynonyms，2026-11-30）
             *
             *   用户说这个名字就能唤起/选中本应用。车机是**本地语法**识别，
             *   多词短语的发音规则不完全可控，所以这里只放一个值，
             *   并且**中间带空格**（"sync play" 而不是 "SyncPlay"）——
             *   连写成一个词时车机可能按音节念成 /sɪŋkpleɪ/，用户很难对上。
             *
             *   文档 §6.12.2：数组 1~100 个元素，每个 ≤ 40 字符；
             *   不得与其他已注册应用的同义词重复（大小写不敏感）。
             */
            java.util.Vector<String> vrNames = new java.util.Vector<>();
            vrNames.add("sync play");
            builder.setVrSynonyms(vrNames);

            /*
             * ★ TTS 发音写法（RegisterAppInterface.ttsName，2026-11-30 补）
             *
             *   规范原文（MOBILE_API.xml）：
             *     "TTS string for VR recognition of the mobile application name,
             *      e.g. 'My S D L App'. Meant to overcome any failing on speech engine
             *      in properly pronouncing / understanding app name."
             *
             *   它和 vrSynonyms 的分工：
             *     vrSynonyms —— 用户**能叫出**的名字（识别侧）
             *     ttsName    —— TTS 引擎**怎么念**这个名字（发音侧）
             *
             *   两者必须一致，都用 "sync play"（中间空格）。
             *   规范示例 "My S D L App" 把字母拆开是为了绕开引擎念错缩写；
             *   而 "sync" 是正常英文词，拆字母反而更怪，所以保持原词。
             *
             *   结构是 TTSChunk[]（1~100 个），不是 String。
             */
            java.util.Vector<TTSChunk> ttsNames = new java.util.Vector<>();
            ttsNames.add(tts(VoiceCommandTable.SPOKEN_NAME));
            builder.setTtsName(ttsNames);

            builder.setRPCNotificationListeners(listeners);       // 注册前预挂，避免漏掉早期通知

            /*
             * ★ 会话恢复：5.x 只剩 setResumeHash（2026-11-22 查证）。
             *
             *   4.12.2 有 SdlProxyBuilder.Builder.setAutoActivateID(String)，
             *   但 5.8.0 **把整个能力删了** —— 硬证据：
             *     · SdlManager.Builder 上没有任何 AutoActivate 相关 API
             *     · RegisterAppInterfaceResponse 里连 autoActivateID 字段都没有
             *     · 整个 sdl_android 5.8.0 的 classes 搜不到 "AutoActivate" 字样
             *   （SharedPreferences 里那个 auto_activate_id 是更早版本的残留：
             *     4.12.2 也不写这个键，它只存在于 proxy 层内存里。）
             *
             *   所以严格意义上「恢复 autoActivateID」在 5.x 做不到。
             *   官方在 5.x 提供的对应机制是 resumeHash（RPC 会话恢复）：
             *   同一个 hash 的会话在断连后可以恢复状态，而不是重新注册一遍。
             *
             *   ⚠ 它需要车机支持 resumption（SDL 4.0+）。本车机是 SDL 2.1，
             *     大概率不支持 —— 不支持时车机会忽略 hashID 字段，不影响连接。
             *     若以后实测发现 RAI 被拒，把下面这行注释掉即可。
             */
            builder.setResumeHash(RESUME_HASH);

            sdlManager = builder.build();
            lifecycle.onProxyCreated();
            updateNotification();
            // 把发送通道挂到 SyncPlayCore（渲染器与数据采集都在那边）
            com.xigaigai.syncglance.core.SyncPlayCore.get()
                    .attachSender(new com.xigaigai.syncglance.display.StateRenderer.Sender() {
                        @Override
                        public void send(com.smartdevicelink.proxy.RPCMessage msg) {
                            sendRpc((RPCRequest) msg);
                        }

                        @Override
                        public void sendShow(Show show, java.util.function.Consumer<Boolean> done) {
                            show.setCorrelationID(nextCorr());
                            sendRpcInternal(show, null, response ->
                                    done.accept(response != null && Boolean.TRUE.equals(response.getSuccess())));
                        }

                        @Override
                        public void sendWithAck(com.smartdevicelink.proxy.RPCMessage msg,
                                                Runnable onDone) {
                            sendRpcWithAck((RPCRequest) msg, onDone);
                        }
                    });
            audioMissingAtStart = missingA2dp();
            sdlManager.start();
            Log2.i(TAG, "SdlManager 启动（" + APP_NAME + " / " + APP_ID + "）");
        } catch (Exception e) {
            Log2.e(TAG, "创建 SdlManager 失败", e);
            sdlManager = null;
            lifecycle.onProxyClosed();
        }
    }

    /**
     * 小工具：5.x 的 {@link OnRPCNotificationListener} 是抽象类不是接口，
     * 不能直接写 lambda，这里包一层。参数用 Consumer 只是为了让调用处保持简洁。
     */
    private static OnRPCNotificationListener notified(
            java.util.function.Consumer<RPCNotification> handler) {
        return new OnRPCNotificationListener() {
            @Override
            public void onNotified(RPCNotification notification) {
                handler.accept(notification);
            }
        };
    }

    // ---------------- 关于 autoActivateID（迁移版缺失项）----------------

    /*
     * 4.12.2 时我们持久化并回传 autoActivateID，让车机能凭它把 App 直接重新激活到
     * HMILevel=FULL（不用用户再去车机菜单里点一次）。
     *
     * 5.8.0 的 SdlManager.Builder 里<b>没有</b>对应 API —— 只有 setResumeHash，
     * 而那是 RPC 会话恢复（resumption）机制，需要车机支持 SDL 4.0+ 的 resumption，
     * SYNC 1.1（SDL 2.1）基本不可能支持。
     *
     * 所以迁移版暂时放弃这个能力；如果上车验证发现"杀掉 App 后车机不再自动激活"
     * 影响使用，得考虑退回 4.12.2 或自定义 RAI。
     */

    /**
     * 重置连接。
     * 断开 → 释放资源 → 重新初始化，完成后可以接受新的 SYNC 连接。
     */
    public void resetProxy() {
        Log2.i(TAG, "重置连接");
        stopDiagnostic("重建连接");
        disposing = true;                 // 告诉 onDestroy()：这是我们主动拆的，别重复收尾
        SdlManager old = sdlManager;
        sdlManager = null;
        com.xigaigai.syncglance.core.SyncPlayCore.get().detachSender();
        if (old != null) {
            try { old.dispose(); } catch (Exception ignored) { }
        }
        lifecycle.onProxyClosed();
        menusBuilt = false;
        renderer.onDisconnected();
        disposing = false;
        startProxy();
    }

    /*
     * 这里曾经有一套「失焦被车机终止后补发」的机制：
     *   pendingTimerResend + lastTimerMode/H/M/S + resendTimerIfNeeded()。
     *
     * 已删除。它和 SyncPlayCore 里的 timerPendingSend、以及 StateRenderer 的
     * 节流指纹三方互相兜底，谁也说不清算哪条路径生效；而且它对 PAUSE 直接跳过，
     * 暂停态其实也需要补发（两步法定格）。现在补发只有一条路径：
     * 回到 FULL 时 SyncPlayCore.pushClockForce() 按本地状态重算重投。
     */

    // ---------------- 发送 ----------------

    /**
     * 统一发送入口。
     *
     * 文档 3.3.1.1：**只有 HMI_FULL 才能发 RPC**。
     * 非 FULL 时直接丢弃并记日志，避免抛 SdlException 刷屏。
     */
    public void sendRpc(RPCRequest req) {
        sendRpcInternal(req, null);
    }

    /**
     * 发一条，并在车机响应后回调。
     *
     * <p>{@link com.xigaigai.syncglance.display.ClockDispatcher} 用它把所有时钟指令
     * 排成严格串行的一条线。回调必须<b>恰好一次</b> —— 没连 / 非 FULL / 抛异常这些
     * "根本发不出去"的情况也要立刻回调，否则时钟队列会卡死，那一格再也不更新。</p>
     */
    public void sendRpcWithAck(RPCRequest req, Runnable onDone) {
        sendRpcInternal(req, onDone);
    }

    private void sendRpcInternal(RPCRequest req, Runnable onDone) {
        sendRpcInternal(req, onDone, null);
    }

    private void sendRpcInternal(RPCRequest req, Runnable onDone,
                                 java.util.function.Consumer<RPCResponse> result) {
        sendRpcInternal(req, onDone, result, false);
    }

    private void sendRpcInternal(RPCRequest req, Runnable onDone,
                                 java.util.function.Consumer<RPCResponse> result, boolean test) {
        if (sdlManager == null) {
            Log2.w(TAG, "✗ 未连接，丢弃 " + req.getFunctionName());
            if (result != null) result.accept(null);
            finish(onDone);
            return;
        }
        if (!lifecycle.canSendRpc()) {
            Log2.w(TAG, "✗ 当前 " + lifecycle.describe() + "，不能发 "
                    + req.getFunctionName() + "（需 HMI_FULL）");
            if (result != null) result.accept(null);
            finish(onDone);
            return;
        }
        final java.util.concurrent.atomic.AtomicBoolean fired =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        final Runnable once = () -> {
            if (fired.compareAndSet(false, true)) finish(onDone);
        };
        try {
            /*
             * ★ 5.x 没有全局的"响应回调"了（4.x 是一个巨长的 IProxyListenerALM 接口）。
             *   这里给每条请求挂一个通用 OnRPCResponseListener：
             *     · 保住原来的日志能力（看到每条 RPC 的结果码）
             *     · 同时作为时钟队列的"这一条发完了"信号
             */
            req.setOnRPCResponseListener(new OnRPCResponseListener() {
                @Override
                public void onResponse(int correlationId, RPCResponse response) {
                    if (response != null) {
                        Log2.rawMsg("←", response);
                        if (!response.getSuccess()) {
                            Log2.w(TAG, response.getFunctionName() + " ← " + response.getResultCode()
                                    + (response.getInfo() == null ? "" : " " + response.getInfo()));
                            // 带 endTime 的歌曲正计时被拒 → 关掉该特性并重推（降级）
                            if (!test) onClockEndTimeRejected(req, response);
                        }
                    }
                    if (result != null) result.accept(response);
                    once.run();
                }
            });
            sdlManager.sendRPC(req);
            Log2.i(TAG, "→ " + req.getFunctionName() + " #" + req.getCorrelationID());
            logRawJson("→", req);
        } catch (Exception e) {
            Log2.e(TAG, "发送失败: " + req.getFunctionName(), e);
            if (result != null) result.accept(null);
            once.run();
        }
    }

    private static void finish(Runnable onDone) {
        if (onDone != null) onDone.run();
    }

    /**
     * 歌曲正计时带的 {@code endTime}（= 歌曲总时长）被车机拒了。
     *
     * <p>这条特性是「给播放时间一个终点」的实验：车机若不认 {@code endTime}
     * 就会整条 {@code REJECTED}，那么连播放时间都不显示了 —— 所以必须降级：
     * 关掉 endTime，把时钟重推一遍（这次不带它）。</p>
     *
     * @return true = 识别出这是 endTime 引起的失败
     */
    private boolean onClockEndTimeRejected(RPCRequest req, RPCResponse response) {
        if (!(req instanceof SetMediaClockTimer)) return false;
        SetMediaClockTimer t = (SetMediaClockTimer) req;
        if (t.getEndTime() == null) return false;
        Log2.w(TAG, "车机不接受 endTime（" + response.getResultCode()
                + "），关闭「歌曲总时长」并重推时钟");
        com.xigaigai.syncglance.core.SyncPlayCore.get().disableSongEndTime();
        return true;
    }

    /*
     * 这里曾有 sendRpcSequential()，用 SDL 的 sendSequentialRPCs 发两步法。
     *
     * 2026-11-27 删除。它只保证「一次调用内」有序 —— 两次独立调用之间仍会交错
     * （导航 ETA 的两步法和计时器的两步法撞在一起），而车机那边只有一块表。
     * 现在所有时钟指令都走 display/ClockDispatcher：单 in-flight、逐条等响应、
     * 新批次覆盖排队旧批次。
     */

    private void logRawJson(String dir, com.smartdevicelink.proxy.RPCMessage m) {        if (!Log2.isRawEnabled() || m == null) return;
        try {
            org.json.JSONObject o = m.serializeJSON();
            Log2.raw(dir, o == null ? null : o.toString());
        } catch (Exception e) {
            Log2.raw(dir, "（序列化失败: " + e.getMessage() + "）");
        }
    }

    // ---------------- 动作 ----------------

    /**
     * 计时器 —— 只做转发。
     *
     * 真正的实现搬到了 {@code SyncPlayCore}：计时器是**本地状态**（车机拿到指令后
     * 自己走表），跟连接没有必然关系；而本 Service 现在是「断开就 stopSelf」
     * （官方语义），平时根本不存在。挂在服务上的话，没连接时点按钮只会收到
     * "服务未启动"，连屏幕预览都看不到 —— 踩过。
     */
    public void doTimer(int h, int m, int s, String mode) {
        com.xigaigai.syncglance.core.SyncPlayCore.get().doTimer(h, m, s, mode);
    }

    /** 改名（固定标题） */
    public void doChangeName(String name) {
        ChangeRegistration c = new ChangeRegistration();
        c.setAppName(name);
        c.setLanguage(Language.ZH_CN);
        c.setHmiDisplayLanguage(Language.ZH_CN);
        c.setCorrelationID(nextCorr());
        sendRpc(c);
    }

    /**
     * 构造一个 TTSChunk。
     *
     * <p>★ 5.8.0 里<b>没有</b> {@code TTSChunkFactory}（那是旧 SyncProxy 时代的工具类），
     * 必须手工 {@code new} 并显式 setType —— 缺 {@code type} 会被车机判
     * {@code INVALID_DATA: A mandatory label in the json message is missing: .type}
     * （官方文档 FAQ 4.2.2.12 专门提到过这个坑）。</p>
     */
    private static TTSChunk tts(String text) {
        TTSChunk c = new TTSChunk();
        c.setType(SpeechCapabilities.TEXT);
        c.setText(text);
        return c;
    }

    /**
     * 设置帮助提示词与超时提示词（{@code SetGlobalProperties}）。
     *
     * <h3>为什么必须在 AddCommand 之前调用</h3>
     * 官方文档 <b>要求 5.1.6</b>：
     * <i>"Your application shall send a SetGlobalProperties to establish an advanced
     * help prompt before sending any voice commands."</i>
     *
     * <p>不设的话，车机会用默认值 —— 把每条命令的<b>第一个</b> vrCommand 念一遍，
     * 长列表又慢又难听。</p>
     *
     * <p>⚠️ 这个 helpPrompt <b>不被 PerformInteraction 使用</b>：
     * 文档 §6.21.2 明确写了 PerformInteraction 有自己的 helpPrompt 字段。
     * 倒计时那个选择列表要单独传（见 {@link #doPerformCountdownInteraction()}）。</p>
     */
    public void doSetGlobalProperties() {
        sendGlobalHelp(true);
    }

    private static boolean helpRejected(RPCResponse response) {
        if (response == null || Boolean.TRUE.equals(response.getSuccess())) return false;
        Result result = response.getResultCode();
        return result == Result.INVALID_DATA || result == Result.UNSUPPORTED_RESOURCE
                || result == Result.REJECTED;
    }

    private void sendGlobalHelp(boolean withScreenHelp) {
        SetGlobalProperties c = new SetGlobalProperties();
        java.util.Vector<TTSChunk> help = new java.util.Vector<>();
        java.util.List<String> examples = VoiceCommandTable.HELP;
        help.add(tts(VoiceCommandTable.SPOKEN_HELP));
        c.setHelpPrompt(help);
        if (withScreenHelp) {
            Vector<VrHelpItem> items = new Vector<>();
            for (String example : examples) items.add(new VrHelpItem(example, items.size() + 1));
            c.setVrHelpTitle("您可以说");
            c.setVrHelp(items);
        }

        java.util.Vector<TTSChunk> timeout = new java.util.Vector<>();
        timeout.add(tts("没听清，请再说一次"));
        c.setTimeoutPrompt(timeout);

        c.setCorrelationID(nextCorr());
        long gen = generation;
        sendRpcInternal(c, null, response -> {
            if (withScreenHelp && gen == generation && lifecycle.canSendRpc() && helpRejected(response)) {
                Log2.w(TAG, "车机拒绝屏幕帮助，回退到语音提示");
                sendGlobalHelp(false);
            }
        });
    }
    /** 纯语音省略 menuParams，纯菜单省略 vrCommands，不能发送空数组。 */
    public static AddCommand buildCommand(int cmdId, String menuName, Integer parentId,
                                          java.util.List<String> phrases) {
        AddCommand c = new AddCommand();
        c.setCmdID(cmdId);
        if (menuName != null) {
            MenuParams mp = new MenuParams();
            mp.setMenuName(menuName);
            if (parentId != null) mp.setParentID(parentId);
            c.setMenuParams(mp);
        }
        if (!phrases.isEmpty()) c.setVrCommands(new Vector<>(phrases));
        return c;
    }

    private void addCommand(int id, String name, Integer parent, java.util.List<String> phrases) {
        AddCommand c = buildCommand(id, name, parent, phrases);
        c.setCorrelationID(nextCorr());
        sendRpc(c);
    }

    /** AddSubMenu */
    public void doAddSubMenu(int menuId, String name) {
        AddSubMenu c = new AddSubMenu();
        c.setMenuID(menuId);
        c.setMenuName(name);
        c.setCorrelationID(nextCorr());
        sendRpc(c);
    }

    // ---------------- 倒计时的时长选择（ChoiceSet + PerformInteraction）----------------

    /**
     * 创建倒计时选项集（连接建立时建一次，之后复用）。
     *
     * <p>文档 §4.1.3.1 建议：列表已知时在初始化阶段建好并复用，
     * 不要每次用之前现建现删（立刻删刚用过的 ChoiceSet 会有异常行为）。</p>
     *
     * <p>文档 §6.10：{@code choices} 数组 1~100 个元素；每个 Choice 必须有
     * {@code choiceID} 和 {@code menuName}，{@code vrCommands} 可选。</p>
     */
    public void doCreateCountdownChoiceSet() {
        java.util.Vector<Choice> choices = new java.util.Vector<>();
        for (com.xigaigai.syncglance.voice.CountdownChoices.Slot s
                : com.xigaigai.syncglance.voice.CountdownChoices.SLOTS) {
            Choice ch = new Choice();
            ch.setChoiceID(s.choiceId);
            ch.setMenuName(s.label);
            java.util.Vector<String> vr = new java.util.Vector<>(s.vr);
            ch.setVrCommands(vr);
            choices.add(ch);
        }

        CreateInteractionChoiceSet rpc = new CreateInteractionChoiceSet();
        rpc.setInteractionChoiceSetID(com.xigaigai.syncglance.voice.CountdownChoices.CHOICE_SET_ID);
        rpc.setChoiceSet(choices);
        rpc.setCorrelationID(nextCorr());
        sendRpc(rpc);
        Log2.i(TAG, "CreateInteractionChoiceSet（倒计时 " + choices.size() + " 档）");
    }

    /**
     * 弹出倒计时时长选择（{@code PerformInteraction}）。
     *
     * <h3>约束（官方文档 §6.21）</h3>
     * <ul>
     *   <li><b>仅 HMI FULL 可用</b> —— 非 FULL 会被 REJECTED，调用前要检查</li>
     *   <li>需要 {@code SystemContext=MAIN}；VR/MENU 进行中排队等待</li>
     *   <li>{@code timeout} 范围 5000~100000ms</li>
     *   <li><b>helpPrompt 必须在这里单独传</b>，SetGlobalProperties 那个不算数</li>
     * </ul>
     *
     * <p><b>交互模式按触发来源决定</b>（2026-11-30）。</p>
     *
     * <p>文档 §9.7.1 的三种模式：</p>
     * <ul>
     *   <li>{@code VR_ONLY} —— <i>"occur only through TTS and VR"</i>，
     *       <b>按键选择在协议层就被禁掉</b>。最初配的是这个，结果按上下键没反应，
     *       一度以为是车机不支持列表。</li>
     *   <li>{@code MANUAL_ONLY} —— 靠显示呈现、用
     *       {@code SEEKRIGHT/SEEKLEFT/TUNEUP/TUNEDOWN} 翻选、{@code OK} 确认。</li>
     *   <li>{@code BOTH} —— 两者都行。</li>
     * </ul>
     *
     * <p>{@code OnCommand.triggerSource} 能区分命令来自语音还是菜单：
     * 语音来 → {@code BOTH}（可以先说也可以直接按）；
     * 菜单来 → {@code MANUAL_ONLY}（用户本来就在按，不该再等他说话）。</p>
     *
     * <p>⚠️ 本车机实测 <b>{@code TUNEUP} / {@code TUNEDOWN} 不支持</b>
     * （返回 {@code UNSUPPORTED_RESOURCE}，见 AGENTS.md §6.3），
     * 翻选只能靠 {@code SEEKRIGHT} / {@code SEEKLEFT}。</p>
     *
     * @param fromVoice true = 语音触发（用 BOTH）；false = 菜单触发（用 MANUAL_ONLY）
     */
    public void doPerformCountdownInteraction(boolean fromVoice) {
        performCountdown(fromVoice, fromVoice);
    }

    private void performCountdown(boolean fromVoice, boolean withScreenHelp) {
        if (lifecycle == null || !lifecycle.canSendRpc()) {
            Log2.w(TAG, "倒计时选择：当前不是 FULL，跳过");
            return;
        }

        PerformInteraction rpc = new PerformInteraction();
        // 显示在第 1 行（会被「正在聆听」之类的提示覆盖，仅作占位）
        rpc.setInitialText("选择倒计时");

        java.util.Vector<TTSChunk> prompt = new java.util.Vector<>();
        prompt.add(tts("请选择倒计时时长"));
        rpc.setInitialPrompt(prompt);

        rpc.setInteractionMode(fromVoice ? InteractionMode.BOTH : InteractionMode.MANUAL_ONLY);
        if (withScreenHelp) {
            Vector<VrHelpItem> items = new Vector<>();
            for (com.xigaigai.syncglance.voice.CountdownChoices.Slot slot
                    : com.xigaigai.syncglance.voice.CountdownChoices.SLOTS) {
                items.add(new VrHelpItem(slot.vr.get(0), items.size() + 1));
            }
            rpc.setVrHelp(items);
        }

        java.util.Vector<Integer> ids = new java.util.Vector<>();
        ids.add(com.xigaigai.syncglance.voice.CountdownChoices.CHOICE_SET_ID);
        rpc.setInteractionChoiceSetIDList(ids);

        java.util.Vector<TTSChunk> help = new java.util.Vector<>();
        help.add(tts("可选：" + com.xigaigai.syncglance.voice.CountdownChoices.allLabelsSpoken()));
        rpc.setHelpPrompt(help);

        java.util.Vector<TTSChunk> timeout = new java.util.Vector<>();
        timeout.add(tts("没听清，请再说一次"));
        rpc.setTimeoutPrompt(timeout);

        rpc.setTimeout(10000);

        final int corr = nextCorr();
        rpc.setCorrelationID(corr);

        /*
         * ★ PerformInteraction 的响应用独立的监听器接：它是唯一一个
         *   "响应里带着用户选择结果"的 RPC（choiceID / triggerSource）。
         *
         *   注意通用路径（sendRpc）挂的那种监听器只记日志，
         *   不会把 choiceID 交给业务层，所以这里必须单独挂。
         *
         *   文档 §6.21.3：交互结束的四种情形 —— 用户选了、超时、
         *   用户按 PTT/Menu 打断、系统事件（来电等）。
         *   只有"用户选了"才带 choiceID；其余情况 choiceID 为 null。
         */
        long gen = generation;
        rpc.setOnRPCResponseListener(new OnRPCResponseListener() {
            @Override
            public void onResponse(int correlationId, RPCResponse response) {
                if (response == null) return;
                Log2.rawMsg("←", response);

                if (gen != generation || !lifecycle.canSendRpc()) return;
                if (withScreenHelp && helpRejected(response)) {
                    Log2.w(TAG, "倒计时屏幕帮助被拒，回退到原选择列表");
                    performCountdown(fromVoice, false);
                    return;
                }
                if (!(response instanceof PerformInteractionResponse)) {
                    return;
                }
                PerformInteractionResponse r = (PerformInteractionResponse) response;
                if (!r.getSuccess()) {
                    Log2.w(TAG, "倒计时选择结束（无选择）: " + r.getResultCode());
                    return;
                }
                Integer choiceId = r.getChoiceID();
                /*
                 * ★ 用响应里的 triggerSource 决定要不要反馈，而不是"发起方式"。
                 *
                 *   它表示**用户是怎么选时长的**（MENU 按键 / VR 说话），
                 *   比"命令从哪来"更贴近当下的意图：
                 *     语音说「倒计时」+ 按键选时长 → 这会儿他在按，别出声
                 *     语音说「倒计时」+ 语音说时长 → 全程语音，该复述
                 *
                 *   实车证据（2026-11-30）：菜单点「开始倒计时」再按键选时长，
                 *   却照样 Speak + Alert，就是因为这里原来没判来源。
                 */
                TriggerSource selectedBy = r.getTriggerSource();
                Log2.i(TAG, "倒计时选择 ← choiceID=" + choiceId + " 选择方式=" + selectedBy);
                CommandRouter.handleCountdownChoice(SdlService.this, choiceId, selectedBy);
            }
        });

        sdlManager.sendRPC(rpc);
        logRawJson("→", rpc);
        Log2.i(TAG, "PerformInteraction（倒计时时长）corr=" + corr);
    }

    /**
     * 连上车机后自动建菜单 + 语音命令 + 倒计时选择集。
     *
     * <h3>顺序按官方文档 §4.1.4 的推荐</h3>
     * <pre>
     *   1. SetGlobalProperties   ← 帮助提示词（要求 5.1.6：必须在任何语音命令之前）
     *   2. AddSubMenu            ← 父菜单先建，子项才有地方挂
     *   3. AddCommand            ← 语音命令（顺序见 VoiceCommandTable，常用的在前）
     *   4. CreateInteractionChoiceSet  ← 倒计时的时长选择集
     * </pre>
     *
     * <p>子项必须带 parentID，否则会挂成顶级项（AppLinkPro 实测过的坑）。</p>
     */
    public void buildMenus() {
        if (menusBuilt) return;
        menusBuilt = true;

        // ---- ① 帮助提示词（必须在语音命令之前）----
        doSetGlobalProperties();

        // ---- ② 父菜单 ----
        doAddSubMenu(CommandRouter.MENU_MUSIC, "音乐");
        doAddSubMenu(CommandRouter.MENU_NAV, "导航");
        doAddSubMenu(CommandRouter.MENU_TIMER, "计时");
        doAddSubMenu(CommandRouter.MENU_ABOUT, "关于");

        // ---- ③ 语音命令：全部来自 VoiceCommandTable（单一数据源）----
        java.util.List<String> dup = com.xigaigai.syncglance.voice.VoiceCommandTable.findDuplicates();
        for (String d : dup) {
            // 说法重复会让后注册的那条被车机判 DUPLICATE_NAME，实车上只表现为"没反应"
            Log2.w(TAG, "⚠ 语音说法重复（会被车机拒绝）: " + d);
        }
        int menuCount = 0, voiceCount = 0;
        for (VoiceCommandTable.Cmd cmd : VoiceCommandTable.ALL) {
            addCommand(cmd.cmdId, cmd.menuName, cmd.parentMenuId, cmd.vr);
            if (cmd.menuName != null) menuCount++;
            if (!cmd.vr.isEmpty()) voiceCount++;
        }

        /*
         * 关于：字段名单独一项，值按「每行 7 汉字 = 14 半角」折成若干项。
         *
         * ★ 项数不固定：字段值长度变了，折出来的行数就变。
         *   cmdID 从 CMD_ABOUT_BASE 起<b>顺序分配</b>，保证每项各不相同 ——
         *   共用同一个 cmdID 会让车机菜单注册失败（用户 2026-11-30 实测）。
         * ★ 点这些项不发任何 RPC（纯展示），处理在 CommandRouter 的 isAboutItem 分支。
         * ★ 这些项<b>不注册语音</b>（见 addAboutField 里的注释）。
         */
        String ver = com.xigaigai.syncglance.util.AppInfo.versionName(this);
        int code = com.xigaigai.syncglance.util.AppInfo.versionCode(this);

        aboutBlankSeq = 0;      // 占位序号每次重建都从头数
        int nextId = CommandRouter.CMD_ABOUT_BASE + 1;
        nextId = addAboutField(nextId, "版本", ver + "（构建 " + code + "）");
        nextId = addAboutField(nextId, "作者", com.xigaigai.syncglance.util.AppInfo.AUTHOR);
        nextId = addAboutField(nextId, "开源地址", com.xigaigai.syncglance.util.AppInfo.SOURCE);
        nextId = addAboutField(nextId, "开源协议", com.xigaigai.syncglance.util.AppInfo.LICENSE);

        int aboutItems = nextId - CommandRouter.CMD_ABOUT_BASE - 1;

        // ---- ④ 倒计时的时长选择集 ----
        doCreateCountdownChoiceSet();

        Log2.i(TAG, "菜单 4 父 + " + (menuCount + aboutItems) + " 子"
                + "（语音命令 " + voiceCount + "，关于 " + aboutItems + " 项，"
                + "重复说法 " + dup.size() + "）");
    }

    /**
     * 往「关于」父菜单里加一个字段：<b>字段名单独一项</b>，值按 7 汉字/行折成若干项。
     *
     * <p>★ 一组正好占满<b>一页</b>（{@link #MENU_PAGE_LINES} 行）：字段名 + 折行值
     * 不够一页时用空白项补齐，这样下一组一定从新的一页开始，
     * 不会出现「作者的第二行跟开源的字段名挤在同一屏」。</p>
     *
     * @param startId 这一组的起始 cmdID
     * @return 下一个可用 cmdID
     */
    private int addAboutField(int startId, String label, String value) {
        java.util.List<String> lines = new java.util.ArrayList<>();
        lines.add(label);
        lines.addAll(wrapForMenu(value));

        // 补齐到整页；每条的 menuName 必须唯一，否则车机会把同名项合并掉
        while (lines.size() % MENU_PAGE_LINES != 0) {
            aboutBlankSeq++;
            lines.add(blankMenuLine(aboutBlankSeq));
        }

        int id = startId;
        for (String line : lines) {
            // ★ 不注册语音：版本号/作者/地址/协议这些纯展示项，
            //   注册成语音命令只会白占说法、还容易跟别的东西撞车。
            //   文档 §6.5：没有 vrCommands 的命令语音不可达，菜单仍可点。
            addCommand(id++, line, CommandRouter.MENU_ABOUT, java.util.Collections.emptyList());
        }
        return id;
    }

    /**
     * 车机菜单每页几行。
     *
     * <p>实车按 4 行一页翻（用户 2026-12-01 确认）。「关于」的每个字段组都补齐到这个
     * 行数，保证一组独占一页。</p>
     */
    private static final int MENU_PAGE_LINES = 4;

    /**
     * 补齐到整页用的占位串：<b>{@code -} + 60 个空格 + 序号</b>。
     *
     * <p>三次实测后剩下的唯一可行形状（2026-12-01）：</p>
     * <pre>
     *   " "              → REJECTED Provided menu text is invalid.（纯空白）
     *   "      …     1"  → REJECTED（以空白开头也不行）
     *   "____"           → SUCCESS，但同名被车机合并成一条
     * </pre>
     *
     * <p>所以必须<b>可见字符开头</b>（{@code -}）才能过校验，序号负责让 menuName 唯一。
     * 中间塞 60 个空格，把序号推到一屏之外 —— 车机菜单行比正文宽，
     * 20 个空格时序号还会露出来，所以加到 60。</p>
     */
    private static String blankMenuLine(int seq) {
        return BLANK_MENU_LINE_PREFIX + seq;
    }

    /** 占位前缀：一个短横线 + 60 个空格（短横线过校验，空格把序号推出屏幕） */
    private static final String BLANK_MENU_LINE_PREFIX = "-" + " ".repeat(60);

    /** 占位项的全局序号，每次 buildMenus 从 1 重新开始 */
    private int aboutBlankSeq = 0;

    /** 菜单一行能放几个半角单位 = 7 个汉字（车机屏幕容量，见 AGENTS.md 6.2） */
    private static final int MENU_LINE_HALF = 14;

    /**
     * 按车机菜单宽度折行。
     *
     * <p>优先在空格 / `/` / `,` 处断开，避免把单词或网址切得莫名其妙；
     * 没有可断点时才硬切（比如一长串没有分隔符的域名）。</p>
     */
    private static java.util.List<String> wrapForMenu(String text) {
        java.util.List<String> out = new java.util.ArrayList<>();
        String rest = text == null ? "" : text.trim();

        while (!rest.isEmpty()) {
            int used = 0;
            int cut = 0;
            int lastBreak = -1;

            for (int i = 0; i < rest.length(); i++) {
                char c = rest.charAt(i);
                int w = c < 0x80 ? 1 : 2;
                if (used + w > MENU_LINE_HALF) break;
                used += w;
                cut = i + 1;
                if (c == ' ' || c == '/' || c == ',' || c == '·') lastBreak = i;
            }
            if (cut == 0) cut = 1;

            int take = cut;
            if (cut < rest.length() && lastBreak > 0 && lastBreak + 1 < cut) {
                take = lastBreak + 1;          // 断在分隔符之后
            }

            String line = rest.substring(0, take).trim();
            if (!line.isEmpty()) out.add(line);
            rest = rest.substring(take).trim();
        }
        return out;
    }

    /**
     * 订阅按键 —— 只订阅车机声明支持的。
     *
     * 之前踩过的坑：
     *   - OK 订阅了两次 → 第二次返回 IGNORED
     *   - TUNEUP / TUNEDOWN 车机不支持 → UNSUPPORTED_RESOURCE
     *
     * 现在从 RegisterAppInterfaceResponse 里读 buttonCapabilities，
     * 只发车机确实支持的，换车机也不用改代码。
     */
    public void subscribeAllKeys() {
        java.util.Set<ButtonName> supported = supportedButtons();
        java.util.Set<ButtonName> sent = new java.util.HashSet<>();
        int ok = 0, skipped = 0;

        for (ButtonName b : KeyMap.ALL_SUBSCRIBE) {
            if (sent.contains(b)) {           // 去重
                Log2.w(TAG, "跳过重复的按键 " + b);
                continue;
            }
            if (!supported.isEmpty() && !supported.contains(b)) {
                Log2.i(TAG, "跳过 " + b + "（不支持）");
                skipped++;
                continue;
            }
            sent.add(b);
            doSubscribe(b);
            ok++;
        }
        Log2.i(TAG, "SubscribeButton " + ok + (skipped > 0 ? "（跳过 " + skipped + "）" : ""));
    }

    /** 车机声明支持的按键集合；读不到就返回空集（表示不做过滤） */
    private java.util.Set<ButtonName> supportedButtons() {
        java.util.Set<ButtonName> out = new java.util.HashSet<>();
        if (sdlManager == null) return out;
        try {
            RegisterAppInterfaceResponse rai = sdlManager.getRegisterAppInterfaceResponse();
            if (rai == null) return out;
            java.util.List<ButtonCapabilities> caps = rai.getButtonCapabilities();
            if (caps == null) return out;
            for (ButtonCapabilities c : caps) {
                if (c != null && c.getName() != null) out.add(c.getName());
            }
        } catch (Exception e) {
            Log2.w(TAG, "读按键能力失败: " + e.getMessage());
        }
        return out;
    }

    /** 重连后允许重新建菜单 */

    /** SubscribeButton */
    public void doSubscribe(ButtonName name) {
        SubscribeButton s = new SubscribeButton();
        s.setButtonName(name);
        s.setCorrelationID(nextCorr());
        sendRpc(s);
    }

    /** Speak */
    public void doSpeak(String text) {
        Speak s = new Speak();
        s.setTtsChunks(chunks(text));
        s.setCorrelationID(nextCorr());
        sendRpc(s);
    }

    /**
     * Alert：只在车机上显示一行文字，<b>不说话</b>。
     *
     * <p>用于「屏幕提示」开关 —— 识别结果以文字形式闪一下，
     * 不打断正在播放的音乐（{@link #doSpeak} 会打断）。</p>
     *
     * <p>约束（文档 §6.9）：</p>
     * <ul>
     *   <li>{@code alertText1/2} 和 {@code ttsChunks} 三者<b>至少要有一个</b>；
     *       这里只给 alertText1</li>
     *   <li>{@code duration} 范围 3000~10000ms，省略默认 5000</li>
     *   <li>仅 FULL 可用；同一时刻只能有一个 Alert，第二个会被拒</li>
     *   <li>{@code playTone} 默认 true —— 这里关掉，避免多一声提示音</li>
     * </ul>
     *
     * @param text 要显示的文字（长度受 RegisterAppInterface 响应的能力表约束）
     */
    public void doAlert(String text) {
        if (text == null || text.trim().isEmpty()) return;
        Alert a = new Alert();
        a.setAlertText1(text.trim());
        a.setDuration(3000);
        a.setPlayTone(false);        // 只显示，不出提示音
        a.setCorrelationID(nextCorr());
        sendRpc(a);
    }

    /** 构造一段 TTS 文本（多行会合成一条，逗号处自然停顿） */
    private static java.util.Vector<TTSChunk> chunks(String text) {
        java.util.Vector<TTSChunk> v = new java.util.Vector<>();
        v.add(tts(text));
        return v;
    }

    // ---------------- 数据入口 ----------------

    /*
     * 歌曲 / 导航的数据采集已经搬进 SyncPlayCore（与连接解耦）：
     *   - 通知监听  → SyncPlayCore.musicListener
     *   - 高德 AIDL → SyncPlayCore.navListener
     *   - 推送时钟  → SyncPlayCore.pushClock()
     * 服务这边只需要在需要时读 renderer，不再承担数据入口的职责。
     */

    /** 设置导航数据（外部手动调用时用；正常数据流走 SyncPlayCore） */
    public void setNavigation(Navigation nav) {
        com.xigaigai.syncglance.core.SyncPlayCore.get().setNavigation(nav);
    }

    // 「导航优先」开关不在这里：它是显示层状态，走
    // renderer.setNavPriority() / isNavPriority()，见 StateRenderer。
    // （旧的两个 setManualNavMode/isManualNavMode 改的是 Navigation.manualMode，
    //   那个标志对显示无实际影响，已删除。）

    // ---------------- 生命周期回调（核心）----------------

    /**
     * HMI 状态变化 —— 整个连接生命周期的中心。
     *
     * 5.x 里这个通知通过 {@code FunctionID.ON_HMI_STATUS} 注册（见 startProxy），
     * 不再是 4.x 那个 {@code onOnHMIStatus} 接口方法。
     *
     * 规则：
     *   - 只有 FULL 能发 RPC
     *   - 首次进入 FULL 要做完整初始化（建菜单、订阅按键）
     *   - 从 FULL 掉出去时，车机会自动终止我们正在进行的操作
     */
    public void onHmiStatus(OnHMIStatus n) {
        Log2.rawMsg("←", n);
        // 收到任何 HMI 报文 = 传输层真的通了；重置秒失败计数（连接不是"秒失败"）
        everGotHmiStatus = true;
        fastFailRetryCount = 0;
        SyncLifecycle.State prev = lifecycle.onHmiStatus(
                n.getHmiLevel(), n.getFirstRun(),
                n.getSystemContext(), n.getAudioStreamingState());
        if (testing()) {
            diagnostic.hmi();
            if (!lifecycle.canSendRpc()) stopDiagnostic("离开 FULL");
        }

        Log2.i(TAG, "OnHMIStatus: " + prev + " → " + lifecycle.describe()
                + " firstRun=" + lifecycle.isFirstRun()
                + " ctx=" + lifecycle.getContext());

        // 同步给 AmapLink —— 没连车机时跳过解密省 CPU
        com.xigaigai.syncglance.nav.AmapLinkClient.setHeadUnitConnected(
                lifecycle.canSendRpc());

        closedOnce = false;        // 又连上了，"连接关闭"作废
        updateNotification();      // 通知正文跟着 HMI 等级走

        // 通知渲染器：连上/断开了都要重新评估能不能画
        renderer.onLifecycleChanged();

        if (lifecycle.justBecameFull(prev)) {
            Log2.i(TAG, "进入 FULL");
            initializeForConnection();
        } else if (lifecycle.justLostFocus(prev)) {
            // 文档 3.4.4.4：FULL/LIMITED 期间发起的操作会被车机自动终止
            Log2.w(TAG, "失去焦点（" + lifecycle.getState() + "）");
            onLostFocus();
        }
    }

    /**
     * 把 RegisterAppInterface 的响应完整 dump 出来。
     *
     * 这是**车机能力清单**，包含：
     *   - 每个文本行的宽度和字符集
     *   - 可用的物理按键列表
     *   - 语音识别能力
     *   - 支持的语言、显示类型
     *
     * 分析屏幕行为时这是最权威的依据。
     */
    private void dumpRaiResponse() {
        if (sdlManager == null) return;
        try {
            RegisterAppInterfaceResponse rai = sdlManager.getRegisterAppInterfaceResponse();
            if (rai == null) {
                Log2.w(TAG, "RegisterAppInterfaceResponse 为空");
                return;
            }
            Log2.rawMsg("←RAI", rai);

            /*
             * 2026-11-26：从 ~30 行压到 ~5 行。
             *
             * 原来把 16 个文本字段、13 个按键逐个列一遍，每次连接都刷一屏。
             * 现在只留「能据此判断行为差异」的信息：
             *   · 显示类型 / 时钟格式 / 字段数 + 非 40 宽度的例外
             *   · 按键数量 + 名字（一行排开）
             *   · 软键数 / 预设键区 / HMI 能力 / 诊断模式 / 语音与 VR
             * 需要原文时上层还有 Log2.rawMsg("←RAI", rai)。
             */
            StringBuilder sb = new StringBuilder("=== RAI ===\n");

            try {
                SdlMsgVersion v = rai.getSdlMsgVersion();
                if (v != null) {
                    sb.append("协议 ").append(v.getMajorVersion())
                      .append('.').append(v.getMinorVersion()).append(" / ");
                }
            } catch (Exception ignored) { }
            sb.append("SDL ").append(rai.getSdlVersion())
              .append(" / 系统 ").append(rai.getSystemSoftwareVersion())
              .append(" / ").append(rai.getLanguage()).append('\n');

            DisplayCapabilities dc = rai.getDisplayCapabilities();
            if (dc != null) {
                sb.append("显示 ").append(dc.getDisplayType());
                java.util.List<MediaClockFormat> mcf = dc.getMediaClockFormats();
                if (mcf != null) sb.append(" / 时钟 ").append(mcf);
                java.util.List<TextField> fields = dc.getTextFields();
                if (fields != null) {
                    // 16 个字段全是 rows=1 / CID1SET / width=40，只有 scrollableMessageBody=200
                    sb.append("\n文本 ").append(fields.size())
                      .append(" 个（rows=1 CID1SET，width 40");
                    for (TextField tf : fields) {
                        if (tf.getWidth() != 40) {
                            sb.append("；").append(tf.getName()).append('=').append(tf.getWidth());
                        }
                    }
                    sb.append("）");
                }
            }

            // 按键能力
            java.util.List<ButtonCapabilities> bc = rai.getButtonCapabilities();
            if (bc != null) {
                sb.append("\n按键 ").append(bc.size()).append(": ");
                for (int i = 0; i < bc.size(); i++) {
                    if (i > 0) sb.append(' ');
                    sb.append(bc.get(i).getName());
                }
            }

            java.util.List<SoftButtonCapabilities> sbc = rai.getSoftButtonCapabilities();
            sb.append("\n软键 ").append(sbc == null || sbc.isEmpty() ? "无" : sbc.size());
            try {
                PresetBankCapabilities pbc = rai.getPresetBankCapabilities();
                sb.append(" / 预设键区 ").append(pbc == null ? "无" : "有");
            } catch (Exception ignored) { }
            try {
                HMICapabilities hc = rai.getHmiCapabilities();
                if (hc != null) {
                    sb.append(" / HMI navi=").append(hc.isNavigationAvailable())
                      .append(" phone=").append(hc.isPhoneCallAvailable())
                      .append(" video=").append(hc.isVideoStreamingAvailable());
                }
            } catch (Exception ignored) { }
            java.util.List<Integer> diag = rai.getSupportedDiagModes();
            sb.append(" / 诊断 ").append(diag == null || diag.isEmpty() ? "无" : diag);

            java.util.List<SpeechCapabilities> sc = rai.getSpeechCapabilities();
            if (sc != null) sb.append("\n语音 ").append(sc);
            java.util.List<VrCapabilities> vc = rai.getVrCapabilities();
            if (vc != null) sb.append(" / VR ").append(vc);

            Log2.i(TAG, sb.toString());
        } catch (Exception e) {
            Log2.w(TAG, "dump 车机能力失败: " + e.getMessage());
        }
    }

    /**
     * 每次进入 FULL 都要做的初始化。
     *
     * 文档 3.4.2.2 明确：OnProxyClosed 之后，
     * 车机上所有 menu command / choice set / button subscription 都被删了，
     * 重连必须重建。
     */
    private void initializeForConnection() {
        if (lifecycle.isInitialized()) {
            /*
             * 本次连接已经初始化过（菜单/订阅都在），但那只是"连接层"的初始化。
             *
             * ★ 车机那边**已经把时钟格清空了** —— 掉出 FULL 时它会丢弃
             *   SetMediaClockTimer 建立的定时器（文档 3.4.4.4：FULL/LIMITED
             *   期间发起的操作会被车机自动终止）。所以回到 FULL 必须
             *   重新把时钟推一遍，否则那一格永远空着。
             *
             *   以前这里只是 markDirty("reFULL")，结果就是：
             *   导航中切走再切回来 → 到达时刻一直不显示（用户 2026-11-21 报告）。
             */
            Log2.i(TAG, "回到 FULL，重推时钟");
            renderer.markDirty("reFULL");
            com.xigaigai.syncglance.core.SyncPlayCore.get().pushClockForce();
            return;
        }
        lifecycle.markInitialized();

        // 0. dump 车机能力清单（只在第一次）
        dumpRaiResponse();

        // 1. 建菜单（父菜单 + 子项）
        buildMenus();

        // 2. 订阅按键
        subscribeAllKeys();

        // 3. ★ 按当前状态强制重推一次时钟
        //     覆盖：计时器在跑 / 暂停（按本地记录重算读数）、倒计时已到期（保留 00:00）、
        //     以及导航 ETA / 播放时间 / CLEAR。
        //     车机那边的格子刚被清空，指纹会误判"不用发" —— 这里是<b>唯一</b>的补发路径
        //     （App 没连车机时设的计时器、失焦期间被车机终止的计时器，都在这一步重投）。
        com.xigaigai.syncglance.core.SyncPlayCore.get().pushClockForce();

        // 4. 画初始界面
        renderer.markDirty("init");
    }

    /**
     * 失去焦点时的处理。
     * 文档：非 FULL 时不能发 RPC，所以这里只做本地状态处理。
     */
    private void onLostFocus() {
        com.xigaigai.syncglance.core.SyncPlayCore.get().endClockSession();
        menusBuilt = false;   // 下次回到 FULL 需要重建
        // 清掉显示缓存，回到 FULL 时强制重绘
        renderer.onDisconnected();
        // 计时器状态在本地保留 —— 车机侧的表会被 HMI 掉级终止，
        // 回到 FULL 时由 pushClockForce() 按本地状态重投（不需要额外标记）
    }


    // ---------------- 通知回调（5.x 按 FunctionID 注册，替代 4.x 的巨型监听接口）----------------

    /** 菜单项 / 语音命令触发（不走 OnButtonPress） */
    private void onCommand(OnCommand n) {
        if (testing()) return;
        Log2.rawMsg("←", n);
        /*
         * ★ triggerSource 能区分这条命令是「语音说的」还是「菜单点的」。
         *
         *   文档 1.6.0 的 OnCommand 没有这个字段，但本车机实发的报文里有
         *   （2026-11-30 实测：{"name":"OnCommand","parameters":
         *    {"triggerSource":"MENU","cmdID":1002}}），SDL 5.8.0 的
         *   OnCommand.getTriggerSource() 也有。
         *
         *   用途：
         *     · 反馈只在语音触发时给（按键操作突然说话/弹窗很突兀）
         *     · 倒计时选择模式：语音来 → BOTH，菜单来 → MANUAL_ONLY
         */
        TriggerSource src = n.getTriggerSource();
        Log2.i(TAG, "OnCommand cmdID=" + n.getCmdID() + " 来源=" + src);
        CommandRouter.handle(this, n.getCmdID(), src);
    }

    /** 物理键 + 软键回调 */
    private void onButtonPress(OnButtonPress n) {
        DiagnosticRunner run = diagnostic;
        if (run != null && run.active()) {
            Integer key = n.getCustomButtonID();
            if (n.getButtonName() == ButtonName.CUSTOM_BUTTON && key != null)
                main.post(() -> run.key(key));
            return;
        }
        Log2.rawMsg("←", n);
        Log2.i(TAG, "OnButtonPress " + n.getButtonName() + " " + n.getButtonPressMode()
                + (n.getCustomButtonID() == null ? "" : " id=" + n.getCustomButtonID()));

        // ★ 软键走独立分支：它不在物理键表里，也没有 SubscribeButton
        if (n.getButtonName() == ButtonName.CUSTOM_BUTTON) {
            CommandRouter.handleSoftButton(this, n.getCustomButtonID());
            return;
        }
        CommandRouter.handleButton(this, n.getButtonName(), n.getButtonPressMode());
    }

    private void onButtonEvent(OnButtonEvent n) {
        Log2.rawMsg("←", n);
        Log2.i(TAG, "OnButtonEvent " + n.getButtonName() + " " + n.getButtonEventMode()
                + (n.getCustomButtonID() == null ? "" : " id=" + n.getCustomButtonID()));
    }

    private void onDriverDistraction(OnDriverDistraction n) {
        Log2.rawMsg("←", n);
        Log2.i(TAG, "OnDriverDistraction " + n.getState());
    }

    private void onPermissionsChange(OnPermissionsChange n) {
        Log2.rawMsg("←", n);
        Log2.i(TAG, "OnPermissionsChange");
    }

    // ---------------- SdlManagerListener（5.x 的连接生命周期）----------------

    /**
     * 5.x 要求把连接回调挂到一个 {@link SdlManagerListener} 上。
     *
     * ★ 必须用内部类，<b>不能</b>让 SdlService 直接 implement 这个接口：
     *   它的回调叫 {@code onDestroy()}，和 Service 自己的 {@code onDestroy()}
     *   同名同签名 —— 一个类里只有一个方法，两套语义会打架
     *   （连接一断开就误跑 Service 的销毁逻辑，把 instance 置空，UI 就找不到服务了）。
     *
     * ★ 每次 startProxy() 都新建一个，并带上「代际」：
     *   dispose() 是异步的，旧 manager 的 onDestroy 可能在新 manager 建好之后才到，
     *   届时如果照单全收，会把刚建好的连接和 sender 一起清掉。
     *   所以回调里先比对代际，过期的直接忽略。
     */
    private SdlManagerListener newManagerListener(final long gen) {
        return new SdlManagerListener() {
            @Override
            public void onStart() {
                if (gen != generation) return;
                Log2.i(TAG, "RAI 成功，等 HMI");
                managerStarted = true;
                updateNotification();
                /*
                 * ★ 注册一完成就把车机能力清单 dump 出来。
                 *
                 *   以前只在「进入 FULL」时 dump（initializeForConnection）。
                 *   但真正出问题时往往进不到 FULL —— 注册被拒、或者车机一直不给 HMI。
                 *   那种情况下 App 内日志里一条车机回执都没有，等于瞎猜。
                 *   放在这里，无论后面能不能到 FULL，车机返回的 RAI 响应都会留在日志里。
                 */
                dumpRaiResponse();
            }

            @Override
            public void onDestroy() {
                if (gen != generation) {
                    Log2.i(TAG, "忽略过期连接对象的 onDestroy（代际 " + gen
                            + " ≠ 当前 " + generation + "）");
                    return;
                }
                if (disposing) return;      // 我们自己 dispose 的，收尾已在调用处做过
                handleConnectionClosed();
            }

            @Override
            public void onError(String info, Exception e) {
                Log2.e(TAG, "onError: " + info, e);
            }

            @Override
            public boolean onSystemInfoReceived(SystemInfo systemInfo) {
                return true;                // 不做系统信息拦截
            }

            /**
             * 车机回报的语言与请求不符时，5.x 会问我们要不要改注册信息。
             * 我们硬写 ZH_CN（本车实测就是 ZH-CN），返回 null 表示"不改"，
             * 让 SDK 走它自己的 ChangeRegistration 流程。
             */
            @Override
            public LifecycleConfigurationUpdate managerShouldUpdateLifecycle(Language language, Language hmiLanguage) {
                Log2.w(TAG, "车机语言与请求不符：language=" + language + " hmi=" + hmiLanguage);
                return null;
            }
        };
    }

    /**
     * 连接结束时的本地收尾（等价于 4.x 的 onProxyClosed）。
     *
     * ★ <b>完全照官方 hello_sdl 的做法：收尾之后把 Service 停掉</b>（`stopSelf`）。
     *
     *   用户原则（`AGENTS.md` §1.1）：**连接生命周期控制始终保持与 SDL 官方一致，
     *   没必要自己乱改，除非发现了难以解决的兼容性问题。**
     *
     *   官方没有应用层重试 —— 重连靠 SDL 官方链路：
     *     车机重连 → ACL_CONNECTED → SdlReceiver/SdlRouterService 起路由
     *     → sdl.router.startservice / onSdlEnabled → 系统重新拉起本 Service → 重建 SdlManager
     *
     *   所以本 Service 只在**车机连接期间**存活，断开就退出。
     *
     *   千万不要加「每 5 秒重建、最多 12 次」这类应用层重试：会让车机侧
     *   反复看到同一个 appName 的注册请求，卡在「恢复连接」不动（踩过）。
     *   也不要不 stopSelf 来硬撑常驻生命周期（试过，为了常驻通知而偏离官方语义，
     *   最终按用户要求改回来了）。注意 2026-11-22 起本服务已不再持有通知，
     *   但「断开即退出、靠广播链路重新拉起」这条语义没变。
     */
    private void handleConnectionClosed() {
        stopDiagnostic("连接关闭");
        /*
         * 诊断信息（2026-11-21 加，纯日志）：实车上出现过「onSdlEnabled → 服务创建
         * → 58~115ms 就自毁」，当时判断不了原因。这里把三个关键量打出来：
         *
         *   建连至今 ms  —— 几十毫秒 = 根本没握手成功；几秒 = 握手后断开
         *   RouterAlive   —— false 说明 Router 那时不在，绑定注定失败
         *   代际           —— 对不上说明是旧 manager 的迟到回调
         */
        long sinceStart = (proxyStartedAt == 0)
                ? -1
                : android.os.SystemClock.elapsedRealtime() - proxyStartedAt;
        proxyStartedAt = 0;

        /*
         * ★ 受控重试（2026-11-22）：只在「秒失败 + 零 HMI 报文 + 未超限」时，
         *   不 stopSelf，延迟重建。这是对 5.x 与 4.x 本质差异的补救 ——
         *   4.x 的 TransportBroker 会自己等/重试 Router，5.x 的 TransportManager
         *   绑不上就同步 onDestroy。
         *
         *   与 §1.1 禁止的「每 5 秒重建 ×12 次」有本质区别：
         *     - 4.x 时代重试时 RAI 已发出，车机侧反复收到注册请求 → 卡「恢复连接」
         *     - 这里 sinceStart < 500ms 且从未收到 OnHMIStatus，说明传输根本没建立、
         *       RAI 没发出去，车机侧零感知，重试是安全的
         */
        if (sinceStart >= 0 && sinceStart < FAST_FAIL_MS
                && !everGotHmiStatus
                && fastFailRetryCount < FAST_FAIL_MAX_RETRY) {
            fastFailRetryCount++;
            Log2.w(TAG, "秒失败 " + sinceStart + "ms / HMI=0 / Router=" + routerDiagnostic()
                    + " → " + (audioMissingAtStart ? "等待 A2DP，" : "")
                    + FAST_FAIL_RETRY_DELAY_MS + "ms 兜底重试 "
                    + fastFailRetryCount + "/" + FAST_FAIL_MAX_RETRY);
            // 收掉这次失败占的资源，但**不 stopSelf**
            sdlManager = null;
            lifecycle.onProxyClosed();
            com.xigaigai.syncglance.nav.AmapLinkClient.setHeadUnitConnected(false);
            renderer.onDisconnected();
            com.xigaigai.syncglance.core.SyncPlayCore.get().detachSender();
            retryPending = true;
            updateNotification();
            AudioWait retry = new AudioWait(false);
            retryHandler.post(retry::schedule);
            return;
        }

        Log2.i(TAG, "连接结束（" + lifecycle.getState() + "）" + sinceStart + "ms / Router="
                + routerDiagnostic() + " / gen=" + generation);
        /*
         * 「连接关闭」只在**真的跟车机对上过话**之后才成立。
         *
         * 停在 CONNECTING 就断的，说明 SdlManager 建好了但车机一条 OnHMIStatus 都没回
         * （RouterService 没跑 / 车机没选中），这时报「未连接（连接关闭）」会误导。
         *
         * 注意：本方法末尾就 stopSelf 了，所以这个状态实际上几乎看不到；
         * 留着是为了「服务因为别的原因仍活着」的情况下语义正确。
         */
        SyncLifecycle.State beforeClose = lifecycle.getState();
        closedOnce = beforeClose != SyncLifecycle.State.CONNECTING
                && beforeClose != SyncLifecycle.State.DISCONNECTED;
        sdlManager = null;
        lifecycle.onProxyClosed();
        // 断开了，导航数据不用解码了（省 CPU）
        com.xigaigai.syncglance.nav.AmapLinkClient.setHeadUnitConnected(false);
        // 车机侧所有菜单/订阅都已被删除，重连要全量重建
        menusBuilt = false;
        renderer.onDisconnected();
        com.xigaigai.syncglance.core.SyncPlayCore.get().detachSender();

        // 断开瞬间刷成「Connection closed」，随后 stopSelf 会连通知一起收走
        updateNotification();
        stopSelf();          // ★ 官方语义：断开就退出，等广播链路重新拉起
    }
}

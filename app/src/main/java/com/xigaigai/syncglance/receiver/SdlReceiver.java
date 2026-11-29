package com.xigaigai.syncglance.receiver;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import com.smartdevicelink.transport.SdlBroadcastReceiver;
import com.smartdevicelink.transport.TransportConstants;
import com.smartdevicelink.util.AndroidTools;
import com.xigaigai.syncglance.service.SdlService;
import com.xigaigai.syncglance.util.Log2;

/**
 * SDL 官方生命周期入口，实现与官方示例 hello_sdl_android 的 SdlReceiver 一致。
 *
 * <p>对照来源：
 * <a href="https://github.com/smartdevicelink/sdl_java_suite/blob/master/android/hello_sdl_android/src/main/java/com/sdl/hellosdlandroid/SdlReceiver.java">hello_sdl_android / SdlReceiver.java</a>、
 * <a href="https://github.com/smartdevicelink/sdl_evolution/blob/master/proposals/0345-android-12-issues.md">SDL-0345（Accepted）</a>。</p>
 *
 * <p>库的 {@link SdlBroadcastReceiver} 负责两件事：收到 {@code ACL_CONNECTED} 时唤起
 * RouterService；车机连通 Router 后再通过 {@code sdl.router.startservice} 回调
 * {@link #onSdlEnabled}。所以本应用**不要**自己从系统广播启服务 —— 那会抢在 Router
 * 就绪之前建连接，必然失败（见 docs/连接可靠性排查.md）。</p>
 */
public class SdlReceiver extends SdlBroadcastReceiver {

    private static final String TAG = "SdlReceiver";

    /**
     * 告诉 SDL 库本地 RouterService 是哪个类。
     *
     * <p>⚠ 这里**故意写全限定名**、且文件顶部**不 import** 库的 {@code SdlRouterService}：
     * 我们的子类与基类同名（官方 Must），而 Java 的单类型 import 会遮蔽同包同名类 ——
     * 一旦 import 了库那个，`SdlRouterService.class` 就解析成基类，运行时会库判非法。</p>
     */
    @Override
    public Class<? extends com.smartdevicelink.transport.SdlRouterService> defineLocalSdlRouterClass() {
        return SdlRouterService.class;
    }

    /**
     * 车机已连通 RouterService，启动 SdlService。
     *
     * <p>逐句对应官方示例，不要改动顺序：
     * {@code setClass} 必须在取 PendingIntent 之前，否则那个
     * {@code FLAG_MUTABLE | Intent.FILL_IN_COMPONENT} 的空壳 Intent 没有组件可填，
     * {@code send()} 会静默失败（服务起不来，但发送方拿不到任何错误）。</p>
     */
    @Override
    public void onSdlEnabled(Context context, Intent intent) {
        Log2.i(TAG, "SDL Enabled");

        intent.setClass(context, SdlService.class);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent pendingIntent = (PendingIntent) intent
                    .getParcelableExtra(TransportConstants.PENDING_INTENT_EXTRA);
            if (pendingIntent != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    // 官方在缺权限时走 requestUsbAccessory()；本应用只支持蓝牙，直接放弃
                    if (!AndroidTools.hasForegroundServiceTypePermission(context)) {
                        Log2.w(TAG, "缺少 connectedDevice 前台服务权限，放弃启动 SdlService");
                        return;
                    }
                }
                try {
                    // 让处于前台的 RouterService 代我们启动，绕开 Android 12 的后台限制
                    pendingIntent.send(context, 0, intent);
                } catch (PendingIntent.CanceledException e) {
                    Log2.e(TAG, "PendingIntent 发送失败", e);
                }
            } else {
                // 官方此处不做任何事；记一条日志，便于确认是不是库的广播变了
                Log2.e(TAG, "Android 12+ 的广播里没有 PendingIntent，SdlService 未启动");
            }
        } else {
            // SdlService needs to be foregrounded in Android O and above
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent);
            } else {
                context.startService(intent);
            }
        }
    }

    /**
     * 应用冷启动时补一次「现在连上了吗」（官方 {@code queryForConnectedService}）。
     *
     * <p>场景：上车时应用没起来 → 车机连不上放弃 → 用户后来才打开应用。
     * 这时 RouterService 可能已经退到后台，主动问一句能让它重新挂起来。</p>
     *
     * <p>★ debug 包下库会先跑 IntegrationValidator，配置不符会抛 RuntimeException，
     * 所以这里必须吞掉异常，否则用户一开应用就崩。</p>
     *
     * @return true = 调用成功；false = 抛异常了（调用方可以稍后重试）
     */
    public static boolean pokeIfBluetoothConnected(Context context) {
        if (context == null) return false;
        try {
            queryForConnectedService(context);
            Log2.i(TAG, "已调用 queryForConnectedService（探测已连接的车机）");
            return true;
        } catch (Exception e) {
            // 打上类型名：这条常常 message 为空，只打 getMessage() 查不出东西
            Log2.w(TAG, "queryForConnectedService 失败: "
                    + e.getClass().getSimpleName() + " " + e.getMessage());
            return false;
        }
    }
}

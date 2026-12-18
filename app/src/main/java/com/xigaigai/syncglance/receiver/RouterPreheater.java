package com.xigaigai.syncglance.receiver;

import android.Manifest;
import android.app.ActivityManager;
import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.SystemClock;

import com.smartdevicelink.transport.TransportConstants;
import com.xigaigai.syncglance.util.Log2;

/** 仅由主进程的 BootReceiver 在白名单通过后调用，不接管 SDK 的连接和超时。 */
public final class RouterPreheater {
    private static final String PREFS = "router_prefs";
    private static final String KEY = "preheat";
    static final String REQUEST_TIME = "com.xigaigai.syncglance.nxt.PREHEAT_TIME";
    private static long lastRequest = -3000L;

    private RouterPreheater() {}

    public static boolean isEnabled(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false);
    }

    public static void setEnabled(Context context, boolean enabled) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, enabled).apply();
    }

    static void onHeadUnitConnected(Context context, BluetoothDevice device) {
        if (!isEnabled(context)) return;
        try {
            if (Build.VERSION.SDK_INT >= 31 && context.checkSelfPermission(
                    Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                Log2.w("Router", "跳过预热：缺少蓝牙连接权限");
                return;
            }
            long now = SystemClock.elapsedRealtime();
            if (now - lastRequest < 3000L || hasVisibleRouter(context)) {
                Log2.i("Router", "跳过预热：近期已请求或已有可见 Router");
                return;
            }
            Intent request = new Intent(context, SdlRouterService.class)
                    .setAction(TransportConstants.ROUTER_SERVICE_ACTION)
                    .putExtra(TransportConstants.FOREGROUND_EXTRA, true)
                    .putExtra(BluetoothDevice.EXTRA_DEVICE, device)
                    .putExtra(REQUEST_TIME, now);
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(request);
            else context.startService(request);
            lastRequest = now;
            Log2.i("Router", "已请求蓝牙预热");
        } catch (RuntimeException e) {
            Log2.w("Router", "预热失败，保留 SDK 自动连接：" + e.getClass().getSimpleName());
        }
    }

    // 与 SDK 一样只检查系统允许查看的服务。新版 Android 可能看不到其他应用。
    @SuppressWarnings("deprecation")
    private static boolean hasVisibleRouter(Context context) {
        ActivityManager manager = context.getSystemService(ActivityManager.class);
        for (ActivityManager.RunningServiceInfo service : manager.getRunningServices(Integer.MAX_VALUE)) {
            if ("com.smartdevicelink.router".equals(service.process)) return true;
        }
        return false;
    }
}

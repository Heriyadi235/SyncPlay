package com.xigaigai.syncglance.util;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationManager;
import android.os.SystemClock;

import androidx.core.content.ContextCompat;

import android.location.LocationListener;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.AtomicFile;
import java.io.*;
import java.util.List;

/** 仅在目标车机断开时取一次位置。广播和定位回调都在主线程执行。 */
public final class ParkingStore {

    private static final String TAG = "Parking";
    private static final String PREF = "parking";
    /** 只接受 3 分钟内的定位，太旧会指到上一个地方 */
    private static final long MAX_AGE_MS = 3 * 60 * 1000L;
    /** 精度太差的位置没有找车意义 */
    private static final float MAX_ACCURACY_M = 100f;

    private ParkingStore() { }

    /** 一条停车位置记录。 */
    public static final class Spot {
        public final double latitude;
        public final double longitude;
        public final long time;

        private Spot(double latitude, double longitude, long time) {
            this.latitude = latitude;
            this.longitude = longitude;
            this.time = time;
        }
    }

    private static Spot last;
    private static boolean loaded;
    private static Capture current;

    public static boolean enabled(Context ctx) {
        return ctx.getSharedPreferences(PREF, 0).getBoolean("auto", false);
    }

    public static void setEnabled(Context ctx, boolean enabled) {
        ctx.getSharedPreferences(PREF, 0).edit().putBoolean("auto", enabled).apply();
        if (!enabled) cancel();
    }

    public static boolean precise(Context ctx) {
        return ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    public static boolean background(Context ctx) {
        return Build.VERSION.SDK_INT < 29 || ContextCompat.checkSelfPermission(ctx,
                Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private static AtomicFile file(Context ctx) {
        return new AtomicFile(new File(ctx.getNoBackupFilesDir(), "parking_spot"));
    }

    private static boolean valid(double lat, double lon) {
        return Math.abs(lat) <= 90 && Math.abs(lon) <= 180;
    }

    public static synchronized Spot load(Context ctx) {
        if (loaded) return last;
        loaded = true;
        try (DataInputStream in = new DataInputStream(file(ctx).openRead())) {
            double lat = in.readDouble(), lon = in.readDouble();
            if (valid(lat, lon)) last = new Spot(lat, lon, in.readLong());
        } catch (IOException ignored) { /* 首次使用或旧版记录 */ }
        SharedPreferences old = ctx.getSharedPreferences(PREF, 0);
        if (last == null && old.contains("lat") && old.contains("lon")) {
            try {
                double lat = Double.parseDouble(old.getString("lat", ""));
                double lon = Double.parseDouble(old.getString("lon", ""));
                if (valid(lat, lon)) {
                    last = new Spot(lat, lon, old.getLong("time", 0));
                    save(ctx, last);
                }
            } catch (NumberFormatException bad) {
                Log2.w(TAG, "旧停车坐标无效");
            }
        }
        return last;
    }

    private static synchronized boolean save(Context ctx, Spot spot) {
        AtomicFile target = file(ctx);
        FileOutputStream out = null;
        try {
            out = target.startWrite();
            DataOutputStream data = new DataOutputStream(out);
            data.writeDouble(spot.latitude);
            data.writeDouble(spot.longitude);
            data.writeLong(spot.time);
            data.flush();
            target.finishWrite(out);
        } catch (IOException failure) {
            if (out != null) target.failWrite(out);
            Log2.w(TAG, "停车位置写入失败");
            return false;
        }
        loaded = true;
        last = spot;
        ctx.getSharedPreferences(PREF, 0).edit().remove("lat").remove("lon")
                .remove("time").remove("accuracy").apply();
        return true;
    }

    public static void cancel() {
        if (current != null) current.finish(false);
    }

    public static void record(Context ctx, Runnable done) {
        cancel();
        current = new Capture(ctx.getApplicationContext(), done);
        try {
            current.start();
        } catch (RuntimeException error) {
            Log2.w(TAG, "停车定位异常 " + error.getClass().getSimpleName());
            if (current != null) current.finish(true);
        }
    }

    private static final class Capture implements LocationListener {
        final Context app;
        final Runnable done;
        final Handler main = new Handler(Looper.getMainLooper());
        final Runnable timeout = () -> finish(true);
        LocationManager manager;
        Location best;
        long bestTime = Long.MIN_VALUE;
        boolean inaccurate;

        Capture(Context app, Runnable done) {
            this.app = app;
            this.done = done;
        }

        @SuppressWarnings("deprecation")
        void start() {
            if (!precise(app)) {
                Log2.i(TAG, "缺少精确定位权限，保留原停车点");
                finish(false);
                return;
            }
            manager = app.getSystemService(LocationManager.class);
            if (manager == null) {
                Log2.w(TAG, "系统定位服务不可用");
                finish(false);
                return;
            }
            List<String> providers = manager.getProviders(true);
            for (String provider : providers) {
                try { consider(manager.getLastKnownLocation(provider)); }
                catch (SecurityException | IllegalArgumentException ignored) { }
            }
            if (best != null && ageMs(best) <= 10000 && best.getAccuracy() <= 30) {
                finish(true);
                return;
            }
            if (!background(app)) {
                Log2.i(TAG, "未授权后台定位，仅尝试使用缓存");
                finish(true);
                return;
            }
            // 广播有执行时限。多个来源仅各请求一次，取得精确点或到期即全部解除。
            main.postDelayed(timeout, 7000);
            boolean waiting = false;
            for (String provider : providers) {
                if (LocationManager.PASSIVE_PROVIDER.equals(provider)) continue;
                try {
                    manager.requestSingleUpdate(provider, this, Looper.getMainLooper());
                    waiting = true;
                } catch (SecurityException | IllegalArgumentException ignored) { }
            }
            if (!waiting) {
                Log2.i(TAG, "无可用主动定位来源");
                finish(true);
            }
        }

        void consider(Location fix) {
            if (fix == null || !valid(fix.getLatitude(), fix.getLongitude())) return;
            long age = ageMs(fix);
            if (age < 0 || age > MAX_AGE_MS) return;
            if (!(fix.getAccuracy() > 0 && fix.getAccuracy() <= MAX_ACCURACY_M)) {
                inaccurate = true;
                return;
            }
            long time = SystemClock.elapsedRealtime() - age;
            if (best == null || time > bestTime + 10000 ||
                    (Math.abs(time - bestTime) <= 10000 && fix.getAccuracy() < best.getAccuracy())) {
                best = fix;
                bestTime = time;
            }
        }

        @Override public void onLocationChanged(Location fix) {
            if (current != this) return;
            consider(fix);
            if (best != null && ageMs(best) <= 10000 && best.getAccuracy() <= 30) finish(true);
        }

        void finish(boolean keep) {
            if (current != this) return;
            current = null;
            main.removeCallbacks(timeout);
            try {
                if (manager != null) {
                    try { manager.removeUpdates(this); } catch (RuntimeException ignored) { }
                }
                if (!keep || !enabled(app) || !precise(app)) return;
                if (best == null || ageMs(best) > MAX_AGE_MS) {
                    Log2.i(TAG, inaccurate ? "定位精度不足，保留原停车点" : "没有三分钟内的可用定位，保留原停车点");
                    return;
                }
                if (save(app, new Spot(best.getLatitude(), best.getLongitude(), System.currentTimeMillis()))) {
                    Log2.i(TAG, "停车位置已记录，精度约 " + Math.round(best.getAccuracy())
                            + " 米，定位距今 " + ageMs(best) / 1000 + " 秒");
                }
            } finally {
                done.run();
            }
        }

        @Override public void onProviderEnabled(String provider) { }
        @Override public void onProviderDisabled(String provider) { }
        @Override public void onStatusChanged(String provider, int status, Bundle extras) { }
    }

    /** 距离这次定位过去了多久；部分 provider 没填 elapsedRealtime，退回系统时间判断。 */
    private static long ageMs(Location fix) {
        if (fix.getElapsedRealtimeNanos() > 0) {
            return (SystemClock.elapsedRealtimeNanos() - fix.getElapsedRealtimeNanos()) / 1_000_000L;
        }
        long time = fix.getTime();
        return time > 0 ? System.currentTimeMillis() - time : Long.MAX_VALUE;
    }
}

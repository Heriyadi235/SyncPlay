package com.xigaigai.syncglance.util;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationManager;
import android.os.SystemClock;

import androidx.core.content.ContextCompat;

/**
 * 停车位置：车机蓝牙断开时记录一次手机定位，首页卡片与高德跳转读取。
 *
 * <p>只读取各 provider 的最后已知位置，不在断开广播里主动发起定位
 * （后台主动定位需要 ACCESS_BACKGROUND_LOCATION）。坐标只存本机私有存储。</p>
 */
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

    /** 读取上次记录的停车位置；没有或数据无效返回 null。 */
    public static Spot load(Context ctx) {
        if (ctx == null) return null;
        try {
            SharedPreferences sp = ctx.getApplicationContext()
                    .getSharedPreferences(PREF, Context.MODE_PRIVATE);
            String lat = sp.getString("lat", null);
            String lon = sp.getString("lon", null);
            if (lat == null || lon == null) return null;
            double latitude = Double.parseDouble(lat);
            double longitude = Double.parseDouble(lon);
            if (!(Math.abs(latitude) <= 90 && Math.abs(longitude) <= 180)) return null;
            return new Spot(latitude, longitude, sp.getLong("time", 0));
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** 车机蓝牙断开时调用：取最新的最后已知定位并保存。 */
    public static void record(Context ctx) {
        if (ctx == null) return;
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            Log2.i(TAG, "无精确定位权限，跳过停车位置记录");
            return;
        }
        LocationManager manager = ctx.getSystemService(LocationManager.class);
        if (manager == null) {
            Log2.w(TAG, "LocationManager 不可用，跳过停车位置记录");
            return;
        }
        Location best = null;
        long bestAge = Long.MAX_VALUE;
        try {
            for (String provider : manager.getProviders(true)) {
                Location fix;
                try {
                    fix = manager.getLastKnownLocation(provider);
                } catch (SecurityException | IllegalArgumentException e) {
                    continue;
                }
                if (fix == null) continue;
                long age = ageMs(fix);
                if (age < 0 || age > MAX_AGE_MS) continue;
                if (best == null || age < bestAge) {
                    best = fix;
                    bestAge = age;
                }
            }
        } catch (RuntimeException e) {
            Log2.w(TAG, "读取定位失败: " + e.getClass().getSimpleName());
            return;
        }
        if (best == null) {
            Log2.i(TAG, "没有可用定位，不覆盖旧停车位置");
            return;
        }
        double latitude = best.getLatitude();
        double longitude = best.getLongitude();
        if (!(Math.abs(latitude) <= 90 && Math.abs(longitude) <= 180)) {
            Log2.w(TAG, "定位坐标无效，不覆盖旧停车位置");
            return;
        }
        float accuracy = best.getAccuracy();
        if (!(accuracy > 0 && accuracy <= MAX_ACCURACY_M)) {
            Log2.i(TAG, "定位精度不足，不覆盖旧停车位置");
            return;
        }
        ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .edit()
                .putString("lat", Double.toString(latitude))
                .putString("lon", Double.toString(longitude))
                .putLong("time", System.currentTimeMillis())
                .putFloat("accuracy", accuracy)
                .apply();
        Log2.i(TAG, "停车位置已记录（精度约 " + Math.round(accuracy) + " 米）");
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

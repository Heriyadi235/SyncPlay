package com.xigaigai.syncglance.activity;

import android.net.Uri;

import java.util.Locale;

final class Destination {
    final double latitude, longitude;

    Destination(double lat, double lon) {
        if (!(Math.abs(lat) <= 90 && Math.abs(lon) <= 180)) throw new IllegalArgumentException();
        latitude = lat;
        longitude = lon;
    }

    static boolean usable(float accuracy, long ageMs) {
        return accuracy > 0 && accuracy <= 50 && ageMs >= 0 && ageMs <= 15000;
    }

    String navigationUri() {
        // 系统卫星坐标由高德转换。路线偏好沿用高德本地设置。
        return String.format(Locale.ROOT,
                "androidamap://navi?sourceApplication=SyncPlay&lat=%.7f&lon=%.7f&dev=1&style=0",
                latitude, longitude);
    }

    /** 只在地图上显示该坐标，不直接进入路线规划。 */
    String viewMapUri() {
        return String.format(Locale.ROOT,
                "androidamap://viewMap?sourceApplication=SyncPlay&lat=%.7f&lon=%.7f&dev=1&poiname=%s",
                latitude, longitude, Uri.encode("停车位置"));
    }
}

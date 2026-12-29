package com.xigaigai.syncglance.activity;

import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.widget.TextView;
import android.widget.Toast;

import com.xigaigai.syncglance.R;
import com.xigaigai.syncglance.nav.AmapLinkClient;
import com.xigaigai.syncglance.util.ParkingStore;

import java.util.Locale;

/** 首页「停车位置」卡片：小字显示经纬度，按钮用高德显示该坐标。 */
final class ParkingCard {

    private final MainActivity host;
    private final TextView coords;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final TextView longitude;
    private ParkingStore.Spot shown;

    ParkingCard(MainActivity activity) {
        host = activity;
        longitude = activity.findViewById(R.id.tvParkingLon);
        coords = activity.findViewById(R.id.tvParkingCoords);
        activity.findViewById(R.id.btnParkingView).setOnClickListener(v -> open());
        refresh();
    }

    /** 由首页每秒刷新调用；文本没变就不动控件。 */
    void refresh() {
        ParkingStore.Spot spot = ParkingStore.load(host);
        if (shown == spot) return;
        shown = spot;
        coords.setText(spot == null ? "暂无停车位置" : coordinate(spot.latitude, "N", "S"));
        longitude.setText(spot == null ? "" : coordinate(spot.longitude, "E", "W"));
    }

    private static String coordinate(double value, String positive, String negative) {
        return String.format(Locale.ROOT, "%.6f° %s", Math.abs(value), value < 0 ? negative : positive);
    }

    private void open() {
        ParkingStore.Spot spot = ParkingStore.load(host);
        if (spot == null) {
            Toast.makeText(host, "暂无停车位置", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            Destination destination = new Destination(spot.latitude, spot.longitude);
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(destination.viewMapUri()));
            intent.setPackage("com.autonavi.minimap");
            host.startActivity(intent);
            Toast.makeText(host, "已打开高德查看停车位置", Toast.LENGTH_SHORT).show();
            main.postDelayed(() -> AmapLinkClient.get(host).wakeUp(), 6000);
        } catch (Exception e) {
            Toast.makeText(host, "启动高德失败，请确认装了高德", Toast.LENGTH_SHORT).show();
        }
    }
}

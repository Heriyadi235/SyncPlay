package com.xigaigai.syncglance.activity;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.AtomicFile;
import android.widget.Button;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;

import com.xigaigai.syncglance.R;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

public final class SavedPlaces implements DefaultLifecycleObserver {
    private static final String FINE = Manifest.permission.ACCESS_FINE_LOCATION;
    private final SettingsActivity host;
    private final LocationManager manager;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ActivityResultLauncher<String[]> request;
    private boolean home;
    private LocationListener listener;
    private AlertDialog progress;

    private static AtomicFile file(android.content.Context host, boolean home) {
        return new AtomicFile(new File(host.getNoBackupFilesDir(), home ? "place_home" : "place_work"));
    }

    static Destination read(android.content.Context host, boolean home) {
        try (DataInputStream in = new DataInputStream(file(host, home).openRead())) {
            return new Destination(in.readDouble(), in.readDouble());
        } catch (IOException | IllegalArgumentException e) {
            return null;
        }
    }

    public static void navigate(com.xigaigai.syncglance.service.SdlService svc, boolean home) {
        Destination place = read(svc, home);
        if (place == null) {
            svc.doAlert("请在手机设置");
            return;
        }
        android.content.Intent intent = new android.content.Intent(android.content.Intent.ACTION_VIEW,
                android.net.Uri.parse(place.navigationUri())).setPackage("com.autonavi.minimap")
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
        if (intent.resolveActivity(svc.getPackageManager()) == null) {
            svc.doAlert("未安装高德");
            return;
        }
        com.xigaigai.syncglance.model.Navigation nav = svc.getRenderer().getNavigation();
        boolean confirm = nav != null && nav.hasData();
        if (!confirm) {
            try {
                svc.startActivity(intent);
                svc.doAlert("已请求导航");
            } catch (RuntimeException ignored) { confirm = true; }
        }
        // 后台启动可能被系统静默拦截。已有路线时始终由手机确认。
        androidx.core.app.NotificationManagerCompat manager =
                androidx.core.app.NotificationManagerCompat.from(svc);
        if (!manager.areNotificationsEnabled()) {
            if (confirm) svc.doAlert("请在手机操作");
            return;
        }
        android.app.PendingIntent action = android.app.PendingIntent.getActivity(svc, 510,
                intent, android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT);
        try {
            manager.notify(510, new androidx.core.app.NotificationCompat.Builder(svc, "syncglance")
                    .setSmallIcon(R.drawable.sdl_tray_icon)
                    .setContentTitle(home ? "导航回家" : "导航去公司")
                    .setContentText(confirm ? "点按确认切换目的地" : "若高德未启动，点按继续")
                    .setContentIntent(action).setTimeoutAfter(60000).setAutoCancel(true)
                    .setVisibility(androidx.core.app.NotificationCompat.VISIBILITY_PRIVATE).build());
            if (confirm) svc.doAlert("请在手机确认");
        } catch (SecurityException ignored) {
            if (confirm) svc.doAlert("请在手机操作");
        }
    }

    SavedPlaces(SettingsActivity activity, Bundle state) {
        host = activity;
        home = state != null && state.getBoolean("placeHome");
        manager = host.getSystemService(LocationManager.class);
        request = host.registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), result -> {
            if (precise()) locate();
            else message("需要精确位置，请在应用权限中开启");
        });
        host.getLifecycle().addObserver(this);
        refresh();
        String target = host.getIntent().getStringExtra("place");
        if (state == null && target != null) choose("home".equals(target));
    }

    void saveState(Bundle out) { out.putBoolean("placeHome", home); }

    private void refresh() {
        bind(true, R.id.placeHome);
        bind(false, R.id.placeWork);
    }

    private void bind(boolean isHome, int id) {
        Button button = host.findViewById(id);
        button.setText((isHome ? "家" : "公司") + (read(host, isHome) == null ? "  ·  未设置" : "  ·  已保存"));
        button.setOnClickListener(v -> choose(isHome));
    }

    private String label() { return home ? "家" : "公司"; }

    private boolean precise() {
        return host.checkSelfPermission(FINE) == PackageManager.PERMISSION_GRANTED;
    }

    private void choose(boolean isHome) {
        home = isHome;
        AlertDialog.Builder dialog = new AlertDialog.Builder(host).setTitle("设置" + label() + "的位置")
                .setMessage("建议在停车场入口或小区门口设置。精确坐标保存在本机，点导航时传给高德。")
                .setPositiveButton("使用当前位置", (d, i) -> {
                    if (precise()) locate();
                    else request.launch(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION, FINE});
                }).setNegativeButton("取消", null);
        if (read(host, home) != null) dialog.setNeutralButton("删除", (d, i) ->
                new AlertDialog.Builder(host).setMessage("删除已保存的" + label() + "位置？")
                        .setPositiveButton("删除", (a, b) -> { file(host, home).delete(); refresh(); })
                        .setNegativeButton("取消", null).show());
        dialog.show();
    }

    private void locate() {
        if (manager == null || !manager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            message("请先开启系统定位和精确位置");
            return;
        }
        progress = new AlertDialog.Builder(host).setTitle("正在定位 · " + label())
                .setMessage("请在室外等待卫星定位，最长 60 秒。")
                .setNegativeButton("取消", (d, i) -> stop()).setOnCancelListener(d -> stop()).show();
        listener = new LocationListener() {
            @Override public void onLocationChanged(Location fix) {
                if (listener != this) return;
                long age = (SystemClock.elapsedRealtimeNanos() - fix.getElapsedRealtimeNanos()) / 1000000L;
                if (!Destination.usable(fix.getAccuracy(), age)) return;
                stop();
                new AlertDialog.Builder(host).setTitle("保存为" + label() + "？")
                        .setMessage("当前定位精度约 " + Math.round(fix.getAccuracy()) + " 米。保存将替换该地点原有位置。")
                        .setPositiveButton("保存", (d, i) -> save(fix)).setNegativeButton("取消", null).show();
            }
            @Override public void onProviderDisabled(String provider) { if (listener == this) stop(); }
            @Override public void onProviderEnabled(String provider) {}
            @Override public void onStatusChanged(String provider, int status, Bundle extras) {}
        };
        try {
            manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, listener, Looper.getMainLooper());
            handler.postDelayed(() -> { stop(); message("没有获得可靠位置，请到室外重试"); }, 60000);
        } catch (SecurityException | IllegalArgumentException e) {
            stop();
            message("无法定位，请检查精确位置权限");
        }
    }

    private void stop() {
        handler.removeCallbacksAndMessages(null);
        if (listener != null) manager.removeUpdates(listener);
        listener = null;
        if (progress != null) progress.dismiss();
        progress = null;
    }

    @Override public void onStop(LifecycleOwner owner) { stop(); }

    private void save(Location fix) {
        AtomicFile dest = file(host, home);
        FileOutputStream stream = null;
        try {
            stream = dest.startWrite();
            DataOutputStream out = new DataOutputStream(stream);
            out.writeDouble(fix.getLatitude());
            out.writeDouble(fix.getLongitude());
            out.flush();
            dest.finishWrite(stream);
            refresh();
            message(label() + "的位置已保存");
        } catch (IOException e) {
            dest.failWrite(stream);
            message("保存失败，请重试");
        }
    }

    private void message(String text) { Toast.makeText(host, text, Toast.LENGTH_LONG).show(); }
}

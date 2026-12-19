package com.xigaigai.syncglance.activity;

import android.Manifest;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.os.Handler;
import android.os.Looper;
import android.widget.EditText;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;
import androidx.core.location.LocationManagerCompat;
import androidx.core.os.CancellationSignal;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;

import com.xigaigai.syncglance.R;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import javax.net.ssl.HttpsURLConnection;

/** 仅首页可见时定位。持久化天气结果和手填城市，不存坐标。 */
final class WeatherCard implements DefaultLifecycleObserver {
    private static final String COARSE = Manifest.permission.ACCESS_COARSE_LOCATION;
    private final MainActivity host;
    private final SharedPreferences prefs;
    private final TextView icon, temperature, note;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ActivityResultLauncher<String> permission;
    private final java.util.List<CancellationSignal> signals = new java.util.ArrayList<>();
    private int generation;

    WeatherCard(MainActivity activity) {
        host = activity;
        prefs = host.getSharedPreferences("weather", 0);
        icon = host.findViewById(R.id.weatherIcon);
        temperature = host.findViewById(R.id.weatherTemp);
        note = host.findViewById(R.id.weatherNote);
        permission = host.registerForActivityResult(new ActivityResultContracts.RequestPermission(),
                granted -> {
                    if (granted) select("");
                    else cityDialog();
                });
        host.findViewById(R.id.weatherCard).setOnClickListener(v ->
                new AlertDialog.Builder(host).setTitle("首页天气")
                    .setMessage("首页打开时向 Open-Meteo 查询天气。定位仅发送保留一位小数的经纬度，也可直接发送城市名。")
                    .setPositiveButton("大致位置", (d, i) -> {
                        if (allowed()) select("");
                        else permission.launch(COARSE);
                    })
                    .setNeutralButton("手填城市", (d, i) -> cityDialog())
                    .setNegativeButton("关闭天气", (d, i) -> {
                        cancel();
                        prefs.edit().clear().apply();
                        render();
                    }).show());
        host.getLifecycle().addObserver(this);
    }

    private boolean allowed() {
        return host.checkSelfPermission(COARSE) == PackageManager.PERMISSION_GRANTED;
    }

    private void cityDialog() {
        EditText input = new EditText(host);
        input.setSingleLine();
        input.setHint("输入城市名");
        input.setText(prefs.getString("city", ""));
        new AlertDialog.Builder(host).setTitle("按城市查询").setView(input)
                .setPositiveButton("查询", (d, i) -> {
                    String city = input.getText().toString().trim();
                    if (!city.isEmpty()) select(city);
                }).setNegativeButton("取消", null).show();
    }

    private void select(String city) {
        prefs.edit().clear().putString("city", city).apply();
        refresh();
    }

    private void render() {
        icon.setText(prefs.getString("icon", "🌤"));
        temperature.setText(prefs.getString("temp", "—°"));
        note.setText(prefs.getString("note", "点按获取天气"));
    }

    @Override public void onStart(LifecycleOwner owner) {
        render();
        long age = System.currentTimeMillis() - prefs.getLong("time", 0);
        if (prefs.contains("city") && (age < 0 || age >= 1800000L)) refresh();
    }

    @Override public void onStop(LifecycleOwner owner) { cancel(); }

    private void cancel() {
        generation++;
        main.removeCallbacksAndMessages(null);
        for (CancellationSignal signal : signals) signal.cancel();
        signals.clear();
    }

    private void fail(String message) {
        cancel();
        temperature.setText("—°");
        icon.setText("☁️");
        note.setText(message);
    }

    private void refresh() {
        cancel();
        String city = prefs.getString("city", "");
        temperature.setText("—°");
        note.setText("正在查询…");
        if (!city.isEmpty()) {
            fetch(generation, city, 0, 0);
            return;
        }
        if (!allowed()) {
            fail("点按授权或填城市");
            return;
        }
        LocationManager manager = host.getSystemService(LocationManager.class);
        if (manager == null || !LocationManagerCompat.isLocationEnabled(manager)) {
            fail("请开启定位或填城市");
            return;
        }
        android.location.Location newest = null;
        for (String provider : manager.getProviders(true)) {
            try {
                android.location.Location last = manager.getLastKnownLocation(provider);
                if (last != null && (newest == null ||
                        last.getElapsedRealtimeNanos() > newest.getElapsedRealtimeNanos())) newest = last;
            } catch (RuntimeException ignored) { /* 部分来源要求精确位置 */ }
        }
        if (newest != null && Weather.recent((android.os.SystemClock.elapsedRealtimeNanos()
                - newest.getElapsedRealtimeNanos()) / 1000000L)) {
            fetch(generation, "", newest.getLatitude(), newest.getLongitude());
            return;
        }
        int request = generation;
        note.setText("正在获取大致位置");
        for (String provider : new String[]{LocationManager.NETWORK_PROVIDER, "fused", LocationManager.PASSIVE_PROVIDER}) {
            if (request != generation) return;
            CancellationSignal signal = new CancellationSignal();
            try {
                if (!manager.isProviderEnabled(provider)) continue;
                signals.add(signal);
                LocationManagerCompat.getCurrentLocation(manager, provider, signal,
                        ContextCompat.getMainExecutor(host), location -> {
                            if (request != generation || location == null) return;
                            cancel();
                            note.setText("正在查询天气");
                            fetch(generation, "", location.getLatitude(), location.getLongitude());
                        });
            } catch (RuntimeException unavailable) {
                signals.remove(signal);
            }
        }
        if (request != generation) return;
        if (signals.isEmpty()) fail("定位不可用，可填城市");
        else main.postDelayed(() -> fail("未定位，点按可填城市"), 25000);
    }

    private void fetch(int id, String city, double latitude, double longitude) {
        new Thread(() -> {
            try {
                double lat = latitude, lon = longitude;
                String name = "附近";
                if (!city.isEmpty()) {
                    JSONObject place = read("https://geocoding-api.open-meteo.com/v1/search?language=zh&count=1&name="
                            + URLEncoder.encode(city.replaceFirst("(?<=.)市$", ""), "UTF-8"))
                            .getJSONArray("results").getJSONObject(0);
                    lat = place.getDouble("latitude");
                    lon = place.getDouble("longitude");
                    name = place.getString("name");
                }
                JSONObject now = read("https://api.open-meteo.com/v1/forecast?latitude="
                        + Weather.coordinate(lat) + "&longitude=" + Weather.coordinate(lon)
                        + "&current=temperature_2m,weather_code,is_day").getJSONObject("current");
                String[] sky = Weather.condition(now.getInt("weather_code"), now.getInt("is_day") == 1).split(" ");
                String temp = Math.round(now.getDouble("temperature_2m")) + "°";
                String summary = sky[1] + " · " + name;
                main.post(() -> {
                    if (generation != id) return;
                    prefs.edit().putLong("time", System.currentTimeMillis()).putString("temp", temp)
                            .putString("icon", sky[0]).putString("note", summary).apply();
                    render();
                });
            } catch (Exception error) {
                main.post(() -> {
                    if (generation == id) fail(error instanceof java.net.SocketTimeoutException ? "天气接口超时" :
                            error instanceof java.io.IOException ? "天气网络不可用" :
                            city.isEmpty() ? "天气数据异常" : "请核对城市名称");
                });
            }
        }, "Weather").start();
    }

    private static JSONObject read(String url) throws Exception {
        HttpsURLConnection conn = (HttpsURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(8000);
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                conn.getInputStream(), StandardCharsets.UTF_8))) {
            StringBuilder data = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) data.append(line);
            return new JSONObject(data.toString());
        } finally {
            conn.disconnect();
        }
    }
}

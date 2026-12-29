package com.xigaigai.syncglance.activity;

import android.Manifest;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import android.widget.TextView;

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
    // 缓存保存带度数符号的数值，手机和车机显示时共用两个字符的摄氏单位。
    static String celsius(String value) {
        if (value == null || value.isEmpty() || value.endsWith("°C")) return value;
        return value.endsWith("°") ? value + "C" : value;
    }

    private static final String COARSE = Manifest.permission.ACCESS_COARSE_LOCATION;
    private final MainActivity host;
    private final SharedPreferences prefs;
    private final TextView icon, temperature, note;
    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean refreshing;
    private final Runnable restoreNote;
    private final java.util.List<CancellationSignal> signals = new java.util.ArrayList<>();
    private int generation;

    WeatherCard(MainActivity activity) {
        host = activity;
        prefs = host.getSharedPreferences("weather", 0);
        icon = host.findViewById(R.id.weatherIcon);
        temperature = host.findViewById(R.id.weatherTemp);
        note = host.findViewById(R.id.weatherNote);
        restoreNote = () -> {
            note.setText(previousNote);
            previousNote = null;
        };
        host.findViewById(R.id.weatherCard).setOnClickListener(v -> manualRefresh());
        host.getLifecycle().addObserver(this);
    }

    private CharSequence previousNote;

    private void manualRefresh() {
        if (missingLocation()) return;
        if (refreshing) return;
        long now = System.currentTimeMillis();
        long wait = Weather.manualWait(now, prefs.getLong("manual", 0));
        if (wait > 0) {
            if (previousNote == null) {
                previousNote = note.getText();
                note.setText("正在更新…");
                main.postDelayed(restoreNote, 800);
            }
            return;
        }
        prefs.edit().putLong("manual", now).apply();
        refresh();
    }

    private boolean missingLocation() {
        if (!prefs.getString("city", "").isEmpty()
                || host.checkSelfPermission(COARSE) == PackageManager.PERMISSION_GRANTED) return false;
        temperature.setText("—°C");
        note.setText("没有定位权限，请在权限检查中授权或手填城市");
        return true;
    }

    private void render() {
        icon.setText(prefs.getString("icon", "🌤"));
        temperature.setText(celsius(prefs.getString("temp", "—°")));
        note.setText(prefs.getString("note", "点按刷新天气"));
    }

    @Override public void onStart(LifecycleOwner owner) {
        render();
        long now = System.currentTimeMillis();
        if (!missingLocation() && Weather.autoDue(now, prefs.getLong("time", 0))
                && Weather.manualWait(now, prefs.getLong("lastAttempt", 0)) == 0) refresh();
    }

    @Override public void onStop(LifecycleOwner owner) {
        cancel();
        refreshing = false;
    }

    private void cancel() {
        previousNote = null;
        generation++;
        main.removeCallbacksAndMessages(null);
        for (CancellationSignal signal : signals) signal.cancel();
        signals.clear();
    }

    private void fail(String message) {
        cancel();
        refreshing = false;
        if (prefs.contains("time")) {
            render();
            Toast.makeText(host, message + "，保留上次天气", Toast.LENGTH_SHORT).show();
        } else {
            temperature.setText("—°C");
            icon.setText("☁️");
            note.setText(message);
        }
    }

    private void refresh() {
        cancel();
        refreshing = true;
        prefs.edit().putLong("lastAttempt", System.currentTimeMillis()).apply();
        String city = prefs.getString("city", "");
        note.setText("正在查询…");
        if (!city.isEmpty()) {
            fetch(generation, city, 0, 0);
            return;
        }
        if (host.checkSelfPermission(COARSE) != PackageManager.PERMISSION_GRANTED) {
            fail("请在设置中授权或填城市");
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
        else main.postDelayed(() -> fail("未定位，请在设置中填城市"), 25000);
    }

    // 与天气查询共用工作线程及粗略坐标，地名解析失败不丢弃温度。
    @SuppressWarnings("deprecation")
    private String locality(double latitude, double longitude) {
        try {
            if (!android.location.Geocoder.isPresent()) return "";
            android.location.Geocoder geo = new android.location.Geocoder(
                    host.getApplicationContext(), java.util.Locale.CHINA);
            java.util.List<android.location.Address> list = geo.getFromLocation(
                    Double.parseDouble(Weather.coordinate(latitude)),
                    Double.parseDouble(Weather.coordinate(longitude)), 1);
            if (list == null || list.isEmpty()) return "";
            android.location.Address address = list.get(0);
            String city = address.getLocality(), district = address.getSubLocality();
            if (city == null) city = address.getAdminArea();
            if (city == null) city = "";
            return district == null || city.endsWith(district) ? city : city + district;
        } catch (Exception ignored) {
            return "";
        }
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
                String place = city.isEmpty() ? locality(lat, lon) : name;
                String summary = sky[1] + " · " + (place.isEmpty() ? name : place);
                main.post(() -> {
                    if (generation != id) return;
                    refreshing = false;
                    prefs.edit().putLong("time", System.currentTimeMillis()).putString("temp", temp)
                            .putString("place", place).putString("icon", sky[0]).putString("note", summary).apply();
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

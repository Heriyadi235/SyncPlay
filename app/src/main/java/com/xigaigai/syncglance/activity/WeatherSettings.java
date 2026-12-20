package com.xigaigai.syncglance.activity;

import android.Manifest;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.widget.Button;
import android.widget.EditText;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import com.xigaigai.syncglance.R;

/** 只在设置页选择天气来源，查询由首页发起。 */
final class WeatherSettings {
    private final SettingsActivity host;
    private final SharedPreferences prefs;
    private final Button button;
    private final ActivityResultLauncher<String> permission;

    WeatherSettings(SettingsActivity host) {
        this.host = host;
        prefs = host.getSharedPreferences("weather", 0);
        button = host.findViewById(R.id.weatherSettings);
        permission = host.registerForActivityResult(new ActivityResultContracts.RequestPermission(),
                granted -> {
                    if (granted) select("");
                    else cityDialog();
                });
        button.setOnClickListener(v -> show());
        updateLabel();
    }

    private void updateLabel() {
        String city = prefs.getString("city", null);
        button.setText("首页天气 · " + (city == null ? "已关闭" : city.isEmpty() ? "大致位置" : city));
    }

    private void show() {
        new AlertDialog.Builder(host).setTitle("首页天气")
                .setMessage("进入首页时，上次成功更新超过 1 小时才会自动查询。点天气卡片可手动刷新，每 3 分钟一次。\n\n天气由 Open-Meteo 提供。使用大致位置时只发送保留一位小数的经纬度；手填城市时发送城市名。")
                .setPositiveButton("大致位置", (d, i) -> {
                    String coarse = Manifest.permission.ACCESS_COARSE_LOCATION;
                    if (host.checkSelfPermission(coarse) == PackageManager.PERMISSION_GRANTED) select("");
                    else permission.launch(coarse);
                })
                .setNeutralButton("手填城市", (d, i) -> cityDialog())
                .setNegativeButton("关闭天气", (d, i) -> select(null)).show();
    }

    private void cityDialog() {
        EditText input = new EditText(host);
        input.setSingleLine();
        input.setHint("输入城市名");
        input.setText(prefs.getString("city", ""));
        new AlertDialog.Builder(host).setTitle("按城市查询").setView(input)
                .setPositiveButton("保存", (d, i) -> {
                    String city = input.getText().toString().trim();
                    if (!city.isEmpty()) select(city);
                }).setNegativeButton("取消", null).show();
    }

    private void select(String city) {
        if (city != null && city.equals(prefs.getString("city", null))) return;
        SharedPreferences.Editor edit = prefs.edit().clear();
        if (city != null) edit.putString("city", city);
        edit.apply();
        updateLabel();
    }
}

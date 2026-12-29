package com.xigaigai.syncglance.activity;

import android.content.Context;
import com.xigaigai.syncglance.receiver.RouterPreheater;
import com.xigaigai.syncglance.sdl.sdk.Sdl58Connection;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.smartdevicelink.proxy.rpc.enums.ButtonName;
import com.xigaigai.syncglance.R;
import com.xigaigai.syncglance.nav.AmapLinkClient;
import com.xigaigai.syncglance.service.KeyMap;
import com.xigaigai.syncglance.util.BackgroundStore;
import com.xigaigai.syncglance.util.Log2;
import com.xigaigai.syncglance.util.ParkingStore;
import android.Manifest;
import android.os.Build;

/** 设置、权限与调试工具。 */
public class SettingsActivity extends AppCompatActivity {

    private static final String TAG = "Settings";

    private SavedPlaces places;
    private final ActivityResultLauncher<String[]> parkingFine = registerForActivityResult(
            new ActivityResultContracts.RequestMultiplePermissions(), granted -> {
                updateParking();
                if (ParkingStore.enabled(this) && ParkingStore.precise(this)) offerBackground();
            });
    private final ActivityResultLauncher<String> parkingBackground = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> updateParking());

    @Override protected void onResume() {
        super.onResume();
        permissionUpdate.run();
        updateParking();
    }

    private final Runnable permissionUpdate = new Runnable() {
        @Override public void run() {
            refreshPermissions();
            findViewById(R.id.permissionSummary).postDelayed(this, 1000);
        }
    };

    @Override protected void onPause() {
        findViewById(R.id.permissionSummary).removeCallbacks(permissionUpdate);
        super.onPause();
    }

    private com.xigaigai.syncglance.sdl.PermissionProfile renderedPermissions;
    private String permissionTitle;

    private void refreshPermissions() {
        com.xigaigai.syncglance.service.SdlService service =
                com.xigaigai.syncglance.service.SdlService.getInstance();
        TextView summary = findViewById(R.id.permissionSummary);
        TextView rules = findViewById(R.id.permissionRules);
        com.xigaigai.syncglance.sdl.PermissionProfile profile =
                service == null ? null : service.currentPermissions();
        String level = service == null ? "DISCONNECTED" : service.currentLevel();
        String title = "车机 RPC 权限    " + (rules.getVisibility() == View.VISIBLE ? "收起 ▴" : "展开 ▾")
                + "\n" + ("DISCONNECTED".equals(level) ? "未连接" : profile.summary(level));
        if (!title.equals(permissionTitle)) {
            permissionTitle = title;
            summary.setText(title);
            summary.setOnClickListener(v -> {
                rules.setVisibility(rules.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
                refreshPermissions();
            });
        }
        if (renderedPermissions != profile) {
            renderedPermissions = profile;
            rules.setText(profile == null ? "" : profile.describeRules());
        }
    }

    private void updateParking() {
        boolean enabled = ParkingStore.enabled(this);
        boolean precise = ParkingStore.precise(this);
        boolean background = ParkingStore.background(this);
        String status = !enabled ? "关闭时保留上次停车点。" : !precise ? "需要开启精确位置。"
                : !background ? "仅使用可访问的缓存，后台可能漏记。建议允许始终访问位置。"
                : "已允许后台精确定位。";
        ((TextView)findViewById(R.id.parkingPermission)).setText(
                "车机蓝牙断开时尝试定位一次，即使应用在后台。仅在本机保存最近停车点，不记录行驶轨迹。\n" + status);
        findViewById(R.id.parkingGrant).setVisibility(enabled && (!precise || !background) ? View.VISIBLE : View.GONE);
    }

    private void parkingPermissions() {
        startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.fromParts("package", getPackageName(), null)));
    }

    private void offerBackground() {
        if (Build.VERSION.SDK_INT < 29 || ParkingStore.background(this)) return;
        new AlertDialog.Builder(this).setTitle("允许后台记录停车位置？")
                .setMessage("车机蓝牙断开时，SyncPlay 会尝试获取一次精确位置，方便找车。"
                        + "位置仅保存在本机。请在位置权限中选择「始终允许」。暂不开启时仅尝试读取缓存。")
                .setNegativeButton("暂不开启", null)
                .setPositiveButton("去设置", (dialog, which) -> {
                    if (Build.VERSION.SDK_INT == 29)
                        parkingBackground.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION);
                    else parkingPermissions();
                }).show();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        places.saveState(out);
    }

    static void bindSwitches(AppCompatActivity host) {
        com.xigaigai.syncglance.voice.VoiceFeedback.init(host);

        android.widget.Switch preheat = host.findViewById(R.id.swRouterPreheat);
        preheat.setChecked(RouterPreheater.isEnabled(host));
        preheat.setOnCheckedChangeListener((btn, checked) ->
                RouterPreheater.setEnabled(host, checked));

        android.widget.Switch swSpeak = host.findViewById(R.id.swVoiceSpeak);
        swSpeak.setChecked(com.xigaigai.syncglance.voice.VoiceFeedback.isSpeakEnabled());
        swSpeak.setOnCheckedChangeListener((btn, checked) -> {
            com.xigaigai.syncglance.voice.VoiceFeedback.setSpeakEnabled(checked);
            Log2.i(TAG, "语音复述: " + (checked ? "开" : "关"));
        });

        android.widget.Switch swAlert = host.findViewById(R.id.swVoiceAlert);
        swAlert.setChecked(com.xigaigai.syncglance.voice.VoiceFeedback.isAlertEnabled());
        swAlert.setOnCheckedChangeListener((btn, checked) -> {
            com.xigaigai.syncglance.voice.VoiceFeedback.setAlertEnabled(checked);
            Log2.i(TAG, "屏幕提示: " + (checked ? "开" : "关"));
        });
    }



    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);
        android.content.SharedPreferences dashboards=getSharedPreferences(
                com.xigaigai.syncglance.dashboard.Dashboards.STORE,MODE_PRIVATE);
        android.widget.Switch simulate=findViewById(R.id.swDashboardSimulation);
        simulate.setChecked(dashboards.getBoolean(DashboardController.SIMULATE,false));
        simulate.setOnCheckedChangeListener((button,on)->{
            com.xigaigai.syncglance.vehicle.VehicleData.instance().setSimulation(on);
            if (on) TelemetryRecorder.stopForSimulation();
            dashboards.edit().putBoolean(DashboardController.SIMULATE,on).apply();
        });

        new VehiclePhoto(this);
        new WeatherSettings(this);
        android.widget.Switch parking = findViewById(R.id.swAutoParking);
        parking.setChecked(ParkingStore.enabled(this));
        parking.setOnCheckedChangeListener((button, on) -> {
            ParkingStore.setEnabled(this, on);
            updateParking();
            if (!on) return;
            if (ParkingStore.precise(this)) offerBackground();
            else parkingFine.launch(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.ACCESS_FINE_LOCATION});
        });
        findViewById(R.id.parkingGrant).setOnClickListener(v -> parkingPermissions());
        android.widget.Switch details = findViewById(R.id.swConnectionLog);
        details.setChecked(Log2.isDetailedConnection());
        details.setOnCheckedChangeListener((button, enabled) -> Log2.setDetailedConnection(enabled));
        android.widget.Switch rawJson = findViewById(R.id.swRawJson);
        rawJson.setChecked(Log2.isRawEnabled());
        rawJson.setOnCheckedChangeListener((button, enabled) -> Log2.setRawEnabled(enabled));
        Button theme = findViewById(R.id.themeMode);
        String[] labels = {"跟随系统", "浅色", "深色"};
        int[] modes = {androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM,
                androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO,
                androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES};
        android.content.SharedPreferences prefs = getSharedPreferences("appearance", MODE_PRIVATE);
        int current = prefs.getInt("mode", modes[0]);
        int selected = current == modes[1] ? 1 : current == modes[2] ? 2 : 0;
        theme.setText("显示模式 · " + labels[selected]);
        theme.setOnClickListener(v -> {
            int active = prefs.getInt("mode", modes[0]);
            new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("显示模式").setSingleChoiceItems(labels, active == modes[1] ? 1 : active == modes[2] ? 2 : 0, (dialog, index) -> {
                    dialog.dismiss();
                    if (active == modes[index]) return;
                    theme.setText("显示模式 · " + labels[index]);
                    prefs.edit().putInt("mode", modes[index]).apply();
                    androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(modes[index]);
                }).show();
        });
        places = new SavedPlaces(this, savedInstanceState);

        // ==================== 空闲界面 ====================

        /*
         * 编辑搬进了独立页 IdleTextActivity。
         *
         * 这一页放的是「出问题才用」的维护/调试功能，而空闲界面文字是日常会改的东西，
         * 混在一起找起来费劲（用户 2026-11-30 要求拆开）。
         */
        findViewById(R.id.btnEditIdle).setOnClickListener(v ->
                startActivity(new Intent(this, IdleTextActivity.class)));

        // ==================== 语音反馈 ====================

        /*
         * 两个互相独立的开关（用户 2026-11-30 定）：
         *   语音复述 —— 命令执行后用 TTS 播报一句（「好的，下一首」）
         *   屏幕提示 —— 用 Alert 把命令名显示在车机上（不发声，不打断音乐）
         *
         * 状态存在 VoiceFeedback 里（SharedPreferences），车机侧读它决定发不发。
         */
        bindSwitches(this);
        android.widget.Switch drivingLock = findViewById(R.id.swDrivingLock);
        drivingLock.setChecked(Sdl58Connection.drivingLockEnabled(this));
        drivingLock.setOnCheckedChangeListener((button, enabled) ->
                Sdl58Connection.setDrivingLockEnabled(this, enabled));

        // ==================== 连接与权限 ====================

        findViewById(R.id.btnPermCheck).setOnClickListener(v -> checkAllPermissions());


        /*
         * 「重新连接高德」：探活，死了就重置预算重绑。
         *
         * ★ 这是唯一能让重试预算立刻满血复活的入口。自动重试链试满 8 次就停了
         *   （见 AmapLinkClient.MAX_ATTEMPTS），之后想再连上只能靠事件唤醒。
         */
        findViewById(R.id.btnReconnectNav).setOnClickListener(v -> {
            AmapLinkClient amap = AmapLinkClient.get(this);
            if (amap.isRegistered() && amap.isLinkAlive()) {
                Log2.connection(TAG, "手动重新连接 → 连接正常，跳过");
                toast("连接正常，无需重连");
                return;
            }
            toast("正在重新连接高德…");
            Log2.connection(TAG, "手动重新连接 AmapLink（连接已失效或未连接）");
            amap.wakeUpFromMapLaunch();
        });

        // ==================== 调试工具 ====================

        findViewById(R.id.btnCapabilityScan).setOnClickListener(v -> startActivity(new Intent(this, CapabilityScanActivity.class)));
        findViewById(R.id.btnVehicleViewer).setOnClickListener(v -> startActivity(new Intent(this, VehicleViewerActivity.class)));
        findViewById(R.id.btnKeyMap).setOnClickListener(v -> showKeyMapDialog());

        findViewById(R.id.btnRpcPerformance).setOnClickListener(v -> {
            startActivity(new Intent(this, RpcPerformanceActivity.class));
            overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left);
        });

        findViewById(R.id.btnOpenLog).setOnClickListener(v -> {
            startActivity(new Intent(this, LogActivity.class));
            overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left);
        });

        // ==================== 关于 ====================

        /*
         * 和车机那边保持一致：点进去是一个「菜单」（逐行列出字段），
         * 而不是一口气弹一大段文本 —— 车机自带的关于页也是这么做的。
         */
        findViewById(R.id.btnAbout).setOnClickListener(v ->
                startActivity(new Intent(this, AboutActivity.class)));
    }

    // ---------------- 权限 ----------------

    /** 一键检查并申请所有必要权限 */
    private void checkAllPermissions() {
        StringBuilder sb = new StringBuilder();

        // 1. 蓝牙
        boolean btOk = true;
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            btOk = androidx.core.content.ContextCompat.checkSelfPermission(this,
                    android.Manifest.permission.BLUETOOTH_CONNECT)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED;
        }
        sb.append("蓝牙权限：").append(btOk ? "✓" : "✗").append('\n');

        // 2. 通知显示（targetSdk 33+ 前台服务通知必需）
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            boolean postOk = androidx.core.content.ContextCompat.checkSelfPermission(this,
                    android.Manifest.permission.POST_NOTIFICATIONS)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED;
            sb.append("通知显示：").append(postOk ? "✓" : "✗（前台服务通知不会显示）").append('\n');
        }

        // 3. 通知读取（读歌名/歌词用，和上面那个不是一回事）
        boolean notifOk = com.xigaigai.syncglance.service.NotificationCatcher.isEnabled(this);
        sb.append("通知读取：").append(notifOk ? "✓" : "✗").append('\n');

        sb.append("大致定位：").append(hasLocation() ? "✓" : "✗").append('\n');

        // 4. 高德关联启动（只能提示）
        sb.append("高德关联启动：需在系统设置里手动开启\n");
        sb.append("电池优化白名单：建议开启\n");

        new AlertDialog.Builder(this)
                .setTitle("手机权限检查")
                .setMessage(sb.toString())
                .setPositiveButton("申请权限", (d, w) -> requestRuntimePermissions())
                .setNeutralButton("开通知读取", (d, w) -> openNotifSettings(this))
                .setNegativeButton("关闭", null)
                .show();
    }

    private boolean hasLocation() {
        return checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    private void requestRuntimePermissions() {
        java.util.List<String> need = new java.util.ArrayList<>();
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            if (androidx.core.content.ContextCompat.checkSelfPermission(this,
                    android.Manifest.permission.BLUETOOTH_CONNECT)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                need.add(android.Manifest.permission.BLUETOOTH_CONNECT);
                need.add(android.Manifest.permission.BLUETOOTH_SCAN);
            }
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            if (androidx.core.content.ContextCompat.checkSelfPermission(this,
                    android.Manifest.permission.POST_NOTIFICATIONS)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                need.add(android.Manifest.permission.POST_NOTIFICATIONS);
            }
        }
        if (!hasLocation()) need.add(android.Manifest.permission.ACCESS_COARSE_LOCATION);
        if (need.isEmpty()) { toast("权限都已授予"); return; }
        requestPermissions(need.toArray(new String[0]), 1001);
    }

    static void openNotifSettings(android.app.Activity host) {
        try {
            host.startActivity(new Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
            android.widget.Toast.makeText(host, "请在列表里找到 SyncPlay 并打开", android.widget.Toast.LENGTH_SHORT).show();
        } catch (RuntimeException e) {
            android.widget.Toast.makeText(host, "无法打开设置", android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    // ---------------- 键位 ----------------

    private void showKeyMapDialog() {
        final Context ctx = this;
        String[] labels = new String[KeyMap.BINDABLE.length];
        for (int i = 0; i < KeyMap.BINDABLE.length; i++) {
            int cmd = KeyMap.BINDABLE[i];
            ButtonName bound = KeyMap.get(ctx).findKeyFor(cmd, KeyMap.ALL_SUBSCRIBE);
            labels[i] = KeyMap.labelOf(cmd) + "  →  " + (bound == null ? "未绑定" : bound.name());
        }
        new AlertDialog.Builder(this)
                .setTitle("键位设置")
                .setItems(labels, (d, which) -> pickButtonFor(KeyMap.BINDABLE[which]))
                .setNegativeButton("重置默认", (d, w) -> {
                    KeyMap.get(ctx).resetAll();
                    toast("已重置");
                })
                .setNeutralButton("关闭", null)
                .show();
    }

    private void pickButtonFor(int cmdId) {
        final Context ctx = this;
        final String[] names = new String[KeyMap.ALL_SUBSCRIBE.length];
        for (int i = 0; i < KeyMap.ALL_SUBSCRIBE.length; i++) {
            names[i] = KeyMap.ALL_SUBSCRIBE[i].name();
        }
        new AlertDialog.Builder(this)
                .setTitle("把「" + KeyMap.labelOf(cmdId) + "」绑到哪个键？")
                .setItems(names, (d, which) -> {
                    KeyMap.get(ctx).bind(KeyMap.ALL_SUBSCRIBE[which], cmdId);
                    toast("已绑定 " + names[which]);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}

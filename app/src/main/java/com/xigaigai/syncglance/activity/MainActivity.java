package com.xigaigai.syncglance.activity;

import android.Manifest;
import android.app.WallpaperManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.xigaigai.syncglance.R;
import com.xigaigai.syncglance.core.SyncPlayCore;
import com.xigaigai.syncglance.media.NeteaseControl;
import com.xigaigai.syncglance.model.Navigation;
import com.xigaigai.syncglance.model.NowPlaying;
import com.xigaigai.syncglance.nav.AmapLinkClient;
import com.xigaigai.syncglance.util.BackgroundStore;
import com.xigaigai.syncglance.util.Log2;

/** 车辆首页和连接详情共用可见时刷新机制。 */
public class MainActivity extends AppCompatActivity {

    private static final String TAG = "UI";

    private final Handler main = new Handler(Looper.getMainLooper());

    // 状态卡片控件
    private VehiclePanel panel;
    private boolean details;
    private boolean connection;
    private boolean mediaAccess;
    private com.xigaigai.syncglance.display.ScreenPreviewView preview;
    private TextView tvTimerValue;
    private TextView tvTimerHint;
    private LinearLayout cardTimer;
    private ParkingCard parkingCard;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        details = getIntent().getBooleanExtra("vehicleDetails", false);
        getWindow().requestFeature(android.view.Window.FEATURE_ACTIVITY_TRANSITIONS);
        getWindow().setSharedElementEnterTransition(new android.transition.TransitionSet()
                .addTransition(new android.transition.ChangeBounds())
                .addTransition(new android.transition.ChangeImageTransform()).setDuration(380));
        connection = details && getIntent().getBooleanExtra("connectionTab", false);
        setContentView(connection ? R.layout.activity_connection_details : details ? R.layout.activity_vehicle_details : R.layout.activity_main);
        if (!connection) getWindow().setStatusBarColor(getColor(R.color.sky_start));
        Log2.init(this);

        if (!details) {
            bindHome();
        } else {
            if (connection) bindViews();
            else {
                findViewById(R.id.backHome).setOnClickListener(v -> finishAfterTransition());
                new VehiclePhoto(this);
                panel = new VehiclePanel(this);
            }

            return;
        }
        requestRuntimePermissions();

        /*
         * ★ 不在 Activity 里建连接，只做官方探测（2026-11-21 实车修正）。
         *
         *   以前这里是 startSdlService() —— 直接 startForegroundService
         *   → SdlService.onCreate → SdlManager.start()。两个问题：
         *     1. 打开 App 时车机往往还没连 Router，SdlManager 会在 5~11ms 内自毁；
         *     2. 车机真连着的时候，onSdlEnabled 那条官方链路本来就会把服务叫起来。
         *
         *   官方 hello_sdl 的 Activity 里也只调 queryForConnectedService。
         */
        if (!com.xigaigai.syncglance.receiver.SdlReceiver.pokeIfBluetoothConnected(this)) {
            Log2.w(TAG, "探测已连接车机失败（不影响后续 ACL_CONNECTED 链路）");
        }
    }

    private void bindHome() {
        new WeatherCard(this);
        findViewById(R.id.telemetryCard).setOnClickListener(v ->
                startActivity(new Intent(this, TelemetryActivity.class)));
        parkingCard = new ParkingCard(this);
        new VehiclePhoto(this);
        tvTimerValue = findViewById(R.id.tvTimerValue);
        tvTimerHint = findViewById(R.id.tvTimerHint);
        cardTimer = findViewById(R.id.cardTimer);
        cardTimer.setOnClickListener(v -> cycleTimer());
        cardTimer.setOnLongClickListener(v -> { showCountdownDialog(); return true; });
        findViewById(R.id.vehicle).setOnClickListener(v -> startActivity(
                new Intent(this, MainActivity.class).putExtra("vehicleDetails", true),
                android.app.ActivityOptions.makeSceneTransitionAnimation(this,
                        android.util.Pair.create(findViewById(R.id.vehicleSky), "vehicleSky"),
                        android.util.Pair.create(v, "vehicle")).toBundle()));
        findViewById(R.id.vehicleLink).setOnClickListener(v -> findViewById(R.id.vehicle).performClick());
        findViewById(R.id.details).setOnClickListener(v -> startActivity(
                new Intent(this, MainActivity.class).putExtra("vehicleDetails", true)
                        .putExtra("connectionTab", true)));
        findViewById(R.id.btnGoHome).setOnClickListener(v -> navigateTo("home", "回家"));
        findViewById(R.id.btnGoWork).setOnClickListener(v -> navigateTo("work", "去公司"));
        ((View) findViewById(R.id.navBubble).getParent()).setOnClickListener(v -> {
            android.widget.HorizontalScrollView cards = findViewById(R.id.homeCards);
            cards.smoothScrollTo(findViewById(R.id.navCard).getLeft()
                    - findViewById(R.id.weatherCard).getLeft(), 0);
        });
        View.OnClickListener music = v -> {
            if (!mediaAccess) {
                SettingsActivity.openNotifSettings(this);
                return;
            }
            NowPlaying song = SyncPlayCore.get().song();
            if (song == null || !song.hasData()) NeteaseControl.startPlayback(this);
            else NeteaseControl.toggle(this);
        };
        ((View) findViewById(R.id.musicBubble).getParent()).setOnClickListener(v -> {
            if (!mediaAccess) music.onClick(v);
            else findViewById(R.id.playCard).requestRectangleOnScreen(
                    new android.graphics.Rect(0, 0, findViewById(R.id.playCard).getWidth(), 1));
        });
        findViewById(R.id.playCard).setOnClickListener(music);
        findViewById(R.id.playToggle).setOnClickListener(music);
    }

    private void bubble(int id, String value, boolean active) {
        TextView view = findViewById(id);
        view.setText(value);
        view.setTextColor(getColor(active ? R.color.bubble_active : R.color.bubble_idle));
    }

    private void refreshHome() {
        java.util.Calendar now = java.util.Calendar.getInstance();
        int hour = now.get(java.util.Calendar.HOUR_OF_DAY);
        ((TextView) findViewById(R.id.greeting)).setText(hour < 5 ? "夜深了" :
                hour < 11 ? "早上好" : hour < 14 ? "中午好" : hour < 18 ? "下午好" : "晚上好");
        ((TextView) findViewById(R.id.today)).setText(
                new java.text.SimpleDateFormat("M月d日  EEEE", java.util.Locale.CHINA).format(now.getTime()));
        SyncPlayCore core = SyncPlayCore.get();
        NowPlaying song = core.song();
        boolean hasSong = song != null && song.hasData();
        boolean playing = hasSong && song.playing;
        bubble(R.id.musicBubble, !mediaAccess ? "未授权" : playing ? "播放中" : hasSong ? "已暂停" : "未播放", playing);
        ((TextView) findViewById(R.id.trackTitle)).setText(!mediaAccess ? "需开启通知使用权" : hasSong ? emptyToDash(song.title) : "未在播放");
        ((TextView) findViewById(R.id.playToggle)).setText(!mediaAccess ? "前往授权" : playing ? "暂停" : "播放");
        Navigation nav = core.renderer().getNavigation();
        boolean guiding = nav != null && nav.hasData();
        boolean map = AmapLinkClient.get(this).isConnected();
        bubble(R.id.navBubble, guiding ? "导航中" : map ? "已连接" : "未连接", guiding || map);
        String state = "未连接";
        if (core.lifecycle() != null) {
            switch (core.lifecycle().getState()) {
                case CONNECTING: state = "连接中"; break;
                case NONE: state = "待激活"; break;
                case BACKGROUND: state = "后台"; break;
                case LIMITED: state = "受限"; break;
                case FULL: state = "已连接"; break;
                default: break;
            }
        }
        bubble(R.id.linkBubble, state, core.lifecycle() != null && core.lifecycle().canSendRpc());
        refreshTimerCard();
        ((TextView) findViewById(R.id.telemetryHint)).setText(TelemetryRecorder.active ?
                TelemetryRecorder.status : "查看实时数据   ›");
        if (parkingCard != null) parkingCard.refresh();
    }

    private void bindViews() {
        preview = new com.xigaigai.syncglance.display.ScreenPreviewView(findViewById(R.id.previewInclude));
        findViewById(R.id.backHome).setOnClickListener(v -> finishAfterTransition());
        findViewById(R.id.performance).setOnClickListener(v -> startActivity(new Intent(this, RpcPerformanceActivity.class)));
        findViewById(R.id.openSettings).setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        findViewById(R.id.openLog).setOnClickListener(v -> startActivity(new Intent(this, LogActivity.class)));
    }

    @Override protected void onDestroy() {
        if (preview != null) preview.release();
        super.onDestroy();
    }

    // ---------------- 状态刷新 ----------------

    /** 主界面状态刷新间隔 */
    private static final long STATE_TICK_MS = 1000;

    private final Runnable stateTicker = new Runnable() {
        @Override
        public void run() {
            refreshState();
            main.postDelayed(this, STATE_TICK_MS);
        }
    };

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
    private void refreshState() {
        if (!details) { refreshHome(); return; }
        if (panel != null) { panel.tick(); return; }
        refreshPermissions();
        com.xigaigai.syncglance.display.ScreenFrame frame = SyncPlayCore.get().renderer().getLastFrame();
        preview.render(frame);
        boolean second = frame != null && (!android.text.TextUtils.isEmpty(frame.f3)
                || !android.text.TextUtils.isEmpty(frame.f4));
        findViewById(R.id.canvas2).setVisibility(second ? View.VISIBLE : View.GONE);
        com.xigaigai.syncglance.sdl.SessionTrace.Snapshot s =
                com.xigaigai.syncglance.service.SdlService.rpcPerformance();
        String summary = "等待车机连接";
        if (s != null) {
            summary = (s.closed ? "最近会话" : "当前会话") + "   ·   发送 " + s.total.sent
                    + "   成功 " + s.total.success + "   失败 " + s.total.failed
                    + "\n平均耗时 " + (s.total.averageMs < 0 ? "—" : s.total.averageMs + " ms")
                    + "   ·   待确认 " + s.total.pending;
        }
        ((TextView)findViewById(R.id.rpcSummary)).setText(summary);
        String log = Log2.getUiLog().trim();
        int start = log.length();
        for (int i = 0; i < 3 && start >= 0; i++) start = log.lastIndexOf('\n', start - 1);
        ((TextView)findViewById(R.id.logSummary)).setText(log.isEmpty() ? "暂无日志" : log.substring(start + 1));
    }

    /** 计时卡 */
    private void refreshTimerCard() {
        if (tvTimerValue == null) return;
        com.xigaigai.syncglance.display.StateRenderer r = SyncPlayCore.get().renderer();

        if (!r.isTimerActive()) {
            tvTimerValue.setText("—");
            tvTimerHint.setText("轻触开始 · 长按倒计时");
            return;
        }
        tvTimerValue.setText(r.timerDisplayText());
        if (!r.isTimerRunning()) {
            tvTimerHint.setText("已暂停 · 再点清零");
        } else if (r.isTimerCountdown()) {
            tvTimerHint.setText("倒计时中 · 再点暂停");
        } else {
            tvTimerHint.setText("正计时中 · 再点暂停");
        }
    }

    // ---------------- 计时器 ----------------

    /**
     * 计时卡的三态循环 —— 由<b>短按</b>触发（车机底栏「计时」键的逻辑也一样）。
     *
     * <pre>
     *   未激活 --点--> 正计时开始
     *   走秒中 --点--> 暂停（定格）
     *   暂停中 --点--> 清零
     * </pre>
     *
     * <p>倒计时不走这里 —— 它的时长要用户选，由<b>长按</b>调
     * {@link #showCountdownDialog()}。</p>
     */
    private void cycleTimer() {
        com.xigaigai.syncglance.display.StateRenderer r = SyncPlayCore.get().renderer();
        if (!r.isTimerActive()) {
            timer(0, 0, 0, "COUNTUP");
            toast("正计时开始");
        } else if (r.isTimerRunning()) {
            timer(0, 0, 0, "PAUSE");
            toast("计时暂停");
        } else {
            timer(0, 0, 0, "CLEAR");
            toast("计时清零");
        }
        refreshTimerCard();
    }

    private void timer(int h, int m, int s, String mode) {
        /*
         * ★ 直接走 SyncPlayCore，不依赖 SdlService 实例。
         *
         *   计时器是本地状态（车机拿到指令后自己走表），没连车机也该能设。
         *   SdlService 现在是「断开就 stopSelf」（官方语义），平时根本不存在。
         */
        SyncPlayCore.get().doTimer(h, m, s, mode);
    }

    /**
     * 倒计时时长选择：时 / 分 / 秒 三个滚轮。由<b>长按计时卡</b>触发。
     *
     * <p>⚠️ 2026-11-29 修复：主界面重做成卡片时，这个方法连同原来的「倒计时」
     * 按钮一起被删掉了，导致<b>倒计时完全没有入口</b>。现在接回长按。</p>
     *
     * <p>2026-11-27 台架实测车机时钟格<b>小时位只有一个字符</b>：
     * {@code 9:59:59} SUCCESS、{@code 10:05:00} 直接 ABORTED。
     * 所以小时给 <b>0~9</b>，分 / 秒 0~59，最大时长 {@code 9:59:59}。
     * 这里限住之后，用户不可能设出会被车机拒收的值。</p>
     */
    private void showCountdownDialog() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setGravity(android.view.Gravity.CENTER);
        int pad = (int) (14 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);

        android.widget.NumberPicker hourPicker = new android.widget.NumberPicker(this);
        android.widget.NumberPicker minPicker = new android.widget.NumberPicker(this);
        android.widget.NumberPicker secPicker = new android.widget.NumberPicker(this);
        for (android.widget.NumberPicker p : new android.widget.NumberPicker[]{hourPicker, minPicker, secPicker}) {
            p.setMinValue(0);
            p.setMaxValue(59);
            p.setFormatter(v -> String.format(java.util.Locale.US, "%02d", v));
            // 三个滚轮平分宽度，窄屏也放得下
            p.setLayoutParams(new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        // ★ 只有小时位是单字符：车机 10:00:00 起会被 ABORTED，所以压到 0~9
        hourPicker.setMaxValue(com.xigaigai.syncglance.display.ClockRpc.HOURS_MAX);
        hourPicker.setValue(0);
        minPicker.setValue(5);
        secPicker.setValue(0);

        root.addView(hourPicker);
        root.addView(pickerLabel(" 时 "));
        root.addView(minPicker);
        root.addView(pickerLabel(" 分 "));
        root.addView(secPicker);
        root.addView(pickerLabel(" 秒 "));

        new AlertDialog.Builder(this)
                .setTitle("倒计时时长")
                .setView(root)
                .setPositiveButton("开始", (d, w) -> {
                    int h = hourPicker.getValue();
                    int m = minPicker.getValue();
                    int s = secPicker.getValue();
                    if (h == 0 && m == 0 && s == 0) { toast("时长不能为 0"); return; }
                    timer(h, m, s, "COUNTDOWN");
                    toast("倒计时 " + fmtHMS(h, m, s));
                    refreshTimerCard();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private TextView pickerLabel(String text) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(16);
        v.setTextColor(ContextCompat.getColor(this, R.color.text_primary));
        return v;
    }

    /** 时长显示：有小时才画小时段（与车机时钟格一致） */
    private static String fmtHMS(int h, int m, int s) {
        if (h > 0) return String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, s);
        return String.format(java.util.Locale.US, "%02d:%02d", m, s);
    }

    // ---------------- 导航 ----------------

    /**
     * 打开高德 —— 已连接就只跳转；未连接则拉起高德并重试绑定。
     *
     * 未连接时通过 {@link AmapLinkClient#wakeUpFromMapLaunch()} 无条件重置预算 + 立即重绑，
     * 对应参考实现 hypercar 的 {@code start(context, mapStarted = true)}。
     */
    private void launchAmapAndConnect() {
        AmapLinkClient amap = AmapLinkClient.get(this);

        if (amap.isRegistered()) {
            openAmap();
            toast("已打开高德");
            return;
        }
        if (!openAmap()) return;
        toast("已打开高德，正在连接…");
        Log2.i(TAG, "手动拉起高德，5 秒后重绑 AmapLink");
        main.postDelayed(amap::wakeUpFromMapLaunch, 5000);
    }

    /** 打开高德主界面；返回是否成功 */
    private boolean openAmap() {
        try {
            Intent i = getPackageManager().getLaunchIntentForPackage("com.autonavi.minimap");
            if (i == null) { toast("高德未安装"); return false; }
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            return true;
        } catch (Exception e) {
            toast("打开高德失败");
            return false;
        }
    }

    private void navigateTo(String type, String label) {
        Destination destination = SavedPlaces.read(this, "home".equals(type));
        if (destination == null) {
            startActivity(new Intent(this, SettingsActivity.class).putExtra("place", type));
            return;
        }
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(destination.navigationUri()));
            intent.setPackage("com.autonavi.minimap");
            startActivity(intent);
            toast("已请求高德导航" + label);
            main.postDelayed(() -> AmapLinkClient.get(this).wakeUp(), 6000);
        } catch (Exception e) {
            toast("启动高德导航失败，请确认装了高德");
        }
    }

    // ---------------- 权限 ----------------

    /**
     * 申请运行时权限。
     *
     * 蓝牙（Android 12+ 拆分的那两个）和通知（Android 13+）一起申请：
     * targetSdk 35 后，前台服务的常驻通知依赖 POST_NOTIFICATIONS。
     */
    private void requestRuntimePermissions() {
        java.util.List<String> need = new java.util.ArrayList<>();

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.ACCESS_FINE_LOCATION);
            need.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT)
                    != PackageManager.PERMISSION_GRANTED) {
                need.add(Manifest.permission.BLUETOOTH_CONNECT);
                need.add(Manifest.permission.BLUETOOTH_SCAN);
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                need.add(Manifest.permission.POST_NOTIFICATIONS);
            }
        }
        if (need.isEmpty()) return;
        requestPermissions(need.toArray(new String[0]), 1001);
    }

    // ---------------- 工具 ----------------

    private static String emptyToDash(String s) {
        return (s == null || s.trim().isEmpty()) ? "—" : s;
    }

    @Override
    protected void onResume() {
        super.onResume();
        mediaAccess = com.xigaigai.syncglance.service.NotificationCatcher.isEnabled(this);

        if (connection) SettingsActivity.bindSwitches(this);

        refreshState();
        // 只在页面可见时刷新状态；onPause 会停掉
        main.removeCallbacks(stateTicker);
        main.postDelayed(stateTicker, STATE_TICK_MS);

        /*
         * 用户回到主界面 = 一次「他可能刚开过高德」的时机。
         * 这是**一次性**调用，不是轮询：只在页面可见时触发，没有定时器。
         * wakeUp() 内部自带幂等：已连接 / 正在连接中都会静默返回。
         */
        main.postDelayed(() -> {
            if (isFinishing() || isDestroyed()) return;
            AmapLinkClient amap = AmapLinkClient.get(this);
            if (!amap.isRegistered()) {
                Log2.i(TAG, "主界面恢复，补一次 AmapLink 重试（若已连接则静默跳过）");
                amap.wakeUp();
            }
        }, 1500);
    }

    @Override
    protected void onPause() {
        main.removeCallbacks(stateTicker);
        super.onPause();
        if (panel != null) panel.leave();
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
}

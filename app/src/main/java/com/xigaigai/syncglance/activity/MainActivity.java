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

/**
 * SyncPlay 主界面 —— 毛玻璃卡片风格（2026-11-29 重做）。
 *
 * <h3>设计意图</h3>
 * 像旧版 CarPlay 连接后手机端的样子：只显示<b>关键状态</b>，不放一堆按钮。
 * 以前这一屏什么都有（播放、计时、软键测试、字符测试…），正式使用时很乱。
 *
 * <h3>现在的结构</h3>
 * <pre>
 *   ① 品牌卡   福特椭圆标 + 连接状态圆点 + 一句话状态
 *   ② 媒体卡   歌名 / 歌手 / 歌词预览，点卡片切播放暂停
 *   ③ 导航卡   导航状态与当前指令
 *      计时卡   剩余时间与状态
 *   ④ 快速操作 网易云 / 回家 / 去公司
 *   ⑤ 齿轮     进 {@link SettingsActivity}（全部调试功能在那）
 * </pre>
 *
 * <h3>★ 业务逻辑一行没变</h3>
 * 每个入口的行为与以前完全一致，只是换了触发方式（按钮 → 卡片点击）。
 * 真正被删掉的只有「暂停/继续」按钮 —— 它的功能并进了媒体卡点击。
 */
public class MainActivity extends AppCompatActivity {

    private static final String TAG = "UI";

    private final Handler main = new Handler(Looper.getMainLooper());

    // 状态卡片控件
    private boolean details;
    private View dotConn;
    private TextView tvConnState;
    private TextView tvConnDetail;
    private TextView tvSongTitle;
    private TextView tvSongArtist;
    private TextView tvLyricLine;
    private TextView tvNavState;
    private TextView tvNavDetail;
    private TextView tvTimerValue;
    private TextView tvTimerHint;
    private android.widget.FrameLayout cardMedia;
    private LinearLayout cardNav;
    private LinearLayout cardTimer;
    private android.widget.ImageButton btnPlayPause;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        details = getIntent().getBooleanExtra("vehicleDetails", false);
        setContentView(details ? R.layout.activity_vehicle_details : R.layout.activity_main);
        Log2.init(this);

        if (!details) {
            bindHome();
        } else {
            bindViews();
            applyBackground();
            wireActions();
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
        getWindow().setStatusBarColor(Color.rgb(0, 79, 136));
        new VehiclePhoto(this);
        tvTimerValue = findViewById(R.id.tvTimerValue);
        tvTimerHint = findViewById(R.id.tvTimerHint);
        cardTimer = findViewById(R.id.cardTimer);
        cardTimer.setOnClickListener(v -> cycleTimer());
        cardTimer.setOnLongClickListener(v -> { showCountdownDialog(); return true; });
        findViewById(R.id.details).setOnClickListener(v -> startActivity(
                new Intent(this, MainActivity.class).putExtra("vehicleDetails", true)));
        findViewById(R.id.btnGoHome).setOnClickListener(v -> navigateTo("home", "回家"));
        findViewById(R.id.btnGoWork).setOnClickListener(v -> navigateTo("work", "去公司"));
        View.OnClickListener music = v -> {
            NowPlaying song = SyncPlayCore.get().song();
            if (song == null || !song.hasData()) NeteaseControl.startPlayback(this);
            else NeteaseControl.toggle(this);
        };
        findViewById(R.id.playCard).setOnClickListener(music);
        findViewById(R.id.playToggle).setOnClickListener(music);
    }

    private void bubble(int id, String value, boolean active) {
        TextView view = findViewById(id);
        view.setText(value);
        view.setTextColor(active ? 0xff87f6c8 : 0xffb8e6ff);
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
        bubble(R.id.musicBubble, playing ? "播放中" : hasSong ? "已暂停" : "未播放", playing);
        ((TextView) findViewById(R.id.trackTitle)).setText(hasSong ? emptyToDash(song.title) : "未在播放");
        ((TextView) findViewById(R.id.playToggle)).setText(playing ? "暂停" : "播放");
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
    }

    private void bindViews() {
        dotConn     = findViewById(R.id.dotConn);
        tvConnState = findViewById(R.id.tvConnState);
        tvConnDetail= findViewById(R.id.tvConnDetail);
        tvSongTitle = findViewById(R.id.tvSongTitle);
        tvSongArtist= findViewById(R.id.tvSongArtist);
        tvLyricLine = findViewById(R.id.tvLyricLine);
        tvNavState  = findViewById(R.id.tvNavState);
        tvNavDetail = findViewById(R.id.tvNavDetail);
        tvTimerValue= findViewById(R.id.tvTimerValue);
        tvTimerHint = findViewById(R.id.tvTimerHint);
        cardMedia   = findViewById(R.id.cardMedia);
        cardNav     = findViewById(R.id.cardNav);
        cardTimer   = findViewById(R.id.cardTimer);
        btnPlayPause= findViewById(R.id.btnPlayPause);
    }

    /**
     * 当前背景的来源指纹（自定义文件的长度 + 修改时间，或 "default"）。
     *
     * <p>为什么要记它：{@link #applyBackground()} 现在每次 {@code onResume} 都跑，
     * 但绝大多数返回都是「用户什么都没改」—— 没必要每次都重新解码一张 1MB 的位图。
     * 指纹没变就直接返回。</p>
     */
    private String lastBgKey;

    /**
     * 铺背景图，给毛玻璃卡片做底。
     *
     * <h3>两个来源，优先级明确</h3>
     * <ol>
     *   <li><b>用户在设置里选的自定义图</b>（{@link BackgroundStore}，私有目录副本）</li>
     *   <li>都没有 → 内置的 {@code R.drawable.bg_default}</li>
     * </ol>
     * 加载失败时 ImageView 保持空，露出根布局的深色渐变 —— 永远不会白屏。
     *
     * <h3>★ 为什么每次 onResume 都要调（而不只是 onCreate）</h3>
     * 用户去设置页换完背景再返回时，MainActivity 实例<b>还活着</b>
     * （只是 onPause → onResume），onCreate 不会再跑，新图就永远不显示。
     * 这是实测踩到的坑：日志「自定义背景已保存」有、文件也写了，界面却没变。
     *
     * <h3>为什么不用系统壁纸</h3>
     * 试过 {@link WallpaperManager#getDrawable()}，实机日志报
     * {@code Permission android.permission.READ_EXTERNAL_STORAGE denied} ——
     * 这个接口<b>并不零权限</b>，在 Android 13+ 上还要打交道已废弃的存储模型。
     * 所以改成「用户在设置页从相册选一张」（Photo Picker，零权限）。
     *
     * <h3>模糊</h3>
     * Android 12+ 用 {@code RenderEffect} 做真模糊 —— 毛玻璃卡片是半透明白，
     * 直接叠在清晰照片上会糊成一片、文字读不清。低版本靠
     * {@code bg_wallpaper_scrim} 那层遮罩硬压。
     */
    private void applyBackground() {
        ImageView bg = findViewById(R.id.ivWallpaper);
        if (bg == null) return;
        try {
            // 指纹：文件换了才重新解码
            java.io.File f = BackgroundStore.file(this);
            String key = (f.exists() && f.length() > 0)
                    ? ("custom:" + f.length() + ":" + f.lastModified())
                    : "default";
            if (key.equals(lastBgKey)) return;
            lastBgKey = key;

            android.graphics.Bitmap custom = BackgroundStore.load(this);
            if (custom != null) {
                bg.setImageBitmap(custom);
                Log2.i(TAG, "使用自定义背景（" + custom.getWidth() + "x" + custom.getHeight() + "）");
            } else {
                bg.setImageResource(R.drawable.bg_default);
                Log2.i(TAG, "使用内置默认背景");
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                bg.setRenderEffect(RenderEffect.createBlurEffect(
                        28f, 28f, Shader.TileMode.CLAMP));
            }
        } catch (Exception e) {
            Log2.w(TAG, "背景图加载失败，使用深色渐变兜底: " + e.getMessage());
        }
    }

    private void wireActions() {
        // ---- 齿轮 → 设置 ----
        findViewById(R.id.backHome).setOnClickListener(v -> finish());
        findViewById(R.id.performance).setOnClickListener(v ->
                startActivity(new Intent(this, RpcPerformanceActivity.class)));
        findViewById(R.id.openSettings).setOnClickListener(v ->
                startActivity(new Intent(this, SettingsActivity.class)));

        // ---- 媒体卡：点卡片任意处也能切播放暂停 ----
        cardMedia.setOnClickListener(v -> {
            NeteaseControl.toggle(this);
            toast("切换播放状态");
        });

        // ---- 媒体卡右下角的圆形播放键（与点卡片等效）----
        btnPlayPause.setOnClickListener(v -> {
            NeteaseControl.toggle(this);
            refreshMediaCard();
        });

        // ---- 计时卡：短按 = 正计时/暂停/清零 三态循环；长按 = 设置倒计时 ----
        cardTimer.setOnClickListener(v -> cycleTimer());
        cardTimer.setOnLongClickListener(v -> {
            showCountdownDialog();
            return true;      // ★ 消费掉，避免长按后再触发短按的循环
        });

        // ---- 导航卡：点一下 = 打开高德（已连接就只跳转）----
        cardNav.setOnClickListener(v -> launchAmapAndConnect());

        // ---- 快速操作 ----
        findViewById(R.id.btnPlayNetease).setOnClickListener(v -> {
            NeteaseControl.startPlayback(this);
            toast("已唤起网易云");
        });
        findViewById(R.id.btnGoHome).setOnClickListener(v -> navigateTo("home", "回家"));
        findViewById(R.id.btnGoWork).setOnClickListener(v -> navigateTo("work", "去公司"));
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

    /**
     * 刷新四张卡片。
     *
     * ★ 状态不依赖 SdlService 是否存活：连接状态、媒体、导航分别来自
     *   SyncPlayCore.lifecycle() / renderer / AmapLinkClient，
     *   服务退出（没连车机时 SDL 5.x 会这样）也照样能看到手机侧状态。
     */
    private void refreshState() {
        if (!details) { refreshHome(); return; }
        refreshConnCard();
        refreshMediaCard();
        refreshNavCard();
        refreshTimerCard();
    }

    /** ① 连接卡：圆点 + 一句话状态 */
    private void refreshConnCard() {
        if (tvConnState == null) return;

        SyncPlayCore core = SyncPlayCore.get();
        boolean connected = core.lifecycle() != null && core.lifecycle().canSendRpc();

        tvConnState.setText(connected ? "已连接 SYNC" : "未连接 SYNC");
        dotConn.setBackgroundTintList(ColorStateList.valueOf(
                ContextCompat.getColor(this, connected ? R.color.status_ok : R.color.status_off)));

        // 详细原因放小字里（技术描述不再占主标题的位置）
        if (connected) {
            tvConnDetail.setText("");
        } else {
            tvConnDetail.setText(shortReason(core.lifecycle() == null
                    ? null : core.lifecycle().describe()));
        }
    }

    /**
     * 把 lifecycle 的技术描述翻译成一句人话。
     *
     * 原文形如「未连接（Router 服务运行中）」，直接显示会吓人；
     * 这里只挑最可能的原因说给用户听。
     */
    private static String shortReason(String describe) {
        if (describe == null || describe.isEmpty()) return "打开车机上的 SyncPlay NXT 以连接";
        if (describe.contains("蓝牙")) return "请先连接车机蓝牙";
        if (describe.contains("Router")) return "等待车机连接（蓝牙已通）";
        if (describe.contains("关闭")) return "连接已关闭，稍后自动重试";
        return "打开车机上的 SyncPlay NXT 以连接";
    }

    /** ② 媒体卡 */
    private void refreshMediaCard() {
        if (tvSongTitle == null) return;
        NowPlaying np = SyncPlayCore.get().song();
        if (np == null || !np.hasData()) {
            tvSongTitle.setText("未在播放");
            tvSongArtist.setText("在网易云里播放后这里会显示");
            tvLyricLine.setText("");
            // 没歌时按钮显示「播放」，点了会去唤起网易云
            btnPlayPause.setImageResource(R.drawable.ic_play);
            return;
        }
        tvSongTitle.setText(emptyToDash(np.title));
        tvSongArtist.setText(emptyToDash(np.artist));
        tvLyricLine.setText(np.playing ? "正在播放" : "已暂停");
        // ★ 正在播 → 显示「暂停」图标；否则显示「播放」图标
        btnPlayPause.setImageResource(np.playing ? R.drawable.ic_pause : R.drawable.ic_play);
    }

    /** ③ 导航卡 */
    private void refreshNavCard() {
        if (tvNavState == null) return;
        AmapLinkClient amap = AmapLinkClient.get(this);
        Navigation nav = SyncPlayCore.get().renderer().getNavigation();
        boolean hasNav = nav != null && nav.hasData();

        if (hasNav) {
            // 有导航数据：标题就直接给指令，这才是用户关心的
            String instr = nav.instruction == null ? "" : nav.instruction;
            String dist  = nav.remainDistance == null ? "" : nav.remainDistance;
            tvNavState.setText(instr.isEmpty() ? "导航中" : instr);
            String detail = (nav.road == null ? "" : nav.road) + "  " + dist;
            tvNavDetail.setText(detail.trim());
        } else {
            /*
             * 没导航数据：区分「连上了但没开始导航」和「压根没连上」。
             *
             * ★ 以前两种情况都写「点击打开高德地图」，于是出现过
             *   「已连接」+「点击打开高德地图」这种自相矛盾的显示。
             */
            String status = amap.displayStatus();
            if (amap.isConnected()) {
                tvNavState.setText("已连接");
                tvNavDetail.setText("未在导航 · 点击打开高德");
            } else if (status.startsWith("⚠")) {
                tvNavState.setText("连接已失效");
                tvNavDetail.setText("去设置里重新连接");
            } else if (status.contains("尝试重连")) {
                tvNavState.setText("重连中");
                tvNavDetail.setText(status);
            } else {
                tvNavState.setText("未连接");
                tvNavDetail.setText("点击打开高德地图");
            }
        }
    }

    /** 计时卡 */
    private void refreshTimerCard() {
        if (tvTimerValue == null) return;
        com.xigaigai.syncglance.display.StateRenderer r = SyncPlayCore.get().renderer();

        if (!r.isTimerActive()) {
            tvTimerValue.setText("—");
            tvTimerHint.setText("点击正计时 · 长按倒计时");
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

    /**
     * 用 amapuri 协议让高德直接开始导航。
     *
     * @param type "home" 或 "work"（高德内置的常用地址）
     */
    private void navigateTo(String type, String label) {
        try {
            String uri = "amapuri://route/plan/?sourceApplication=SyncPlay&keyword="
                    + ("home".equals(type) ? "家" : "公司");
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setData(Uri.parse(uri));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            toast("正在导航" + label + "…");
            Log2.i(TAG, "导航到" + label + ": " + uri);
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

        /*
         * ★ 背景图必须在这里刷，不能只在 onCreate 里刷。
         *
         *   用户去设置页换完背景再返回时，MainActivity 实例**还活着**
         *   （只是走了 onPause → onResume），onCreate 不会再跑 ——
         *   于是新选的图根本不显示。这是实测踩到的坑：
         *   日志里「自定义背景已保存」有了，文件也写了 378KB，界面却还是旧的。
         */
        if (details) applyBackground();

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
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
}

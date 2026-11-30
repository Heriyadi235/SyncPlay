package com.xigaigai.syncglance.activity;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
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
    private LinearLayout cardMedia;
    private LinearLayout cardNav;
    private LinearLayout cardTimer;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        Log2.init(this);

        bindViews();
        wireActions();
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
    }

    private void wireActions() {
        // ---- 齿轮 → 设置 ----
        findViewById(R.id.btnSettings).setOnClickListener(v ->
                startActivity(new Intent(this, SettingsActivity.class)));

        // ---- 媒体卡：点一下切换播放暂停 ----
        cardMedia.setOnClickListener(v -> {
            NeteaseControl.toggle(this);
            toast("切换播放状态");
        });

        // ---- 计时卡：点一下 = 正计时 / 暂停 / 清零 三态循环 ----
        cardTimer.setOnClickListener(v -> cycleTimer());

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
    private static final long STATE_TICK_MS = 2000;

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
        if (describe == null || describe.isEmpty()) return "打开车机上的 SyncPlay 以连接";
        if (describe.contains("蓝牙")) return "请先连接车机蓝牙";
        if (describe.contains("Router")) return "等待车机连接（蓝牙已通）";
        if (describe.contains("关闭")) return "连接已关闭，稍后自动重试";
        return "打开车机上的 SyncPlay 以连接";
    }

    /** ② 媒体卡 */
    private void refreshMediaCard() {
        if (tvSongTitle == null) return;
        NowPlaying np = SyncPlayCore.get().song();
        if (np == null || !np.hasData()) {
            tvSongTitle.setText("未在播放");
            tvSongArtist.setText("在网易云里播放后这里会显示");
            tvLyricLine.setText("");
            return;
        }
        tvSongTitle.setText(emptyToDash(np.title));
        tvSongArtist.setText(emptyToDash(np.artist));
        tvLyricLine.setText(np.playing ? "正在播放" : "已暂停");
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
            tvTimerHint.setText("点击开始正计时");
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
     * 计时卡的三态循环（和车机底栏「计时」键的逻辑一致，但这里是本地驱动）。
     *
     * <pre>
     *   未激活 --点--> 正计时开始
     *   走秒中 --点--> 暂停（定格）
     *   暂停中 --点--> 清零
     * </pre>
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

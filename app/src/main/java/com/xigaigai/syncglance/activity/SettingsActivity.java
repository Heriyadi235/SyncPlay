package com.xigaigai.syncglance.activity;

import android.content.Context;
import com.xigaigai.syncglance.receiver.RouterPreheater;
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
import com.xigaigai.syncglance.core.SyncPlayCore;
import com.xigaigai.syncglance.display.StateRenderer;
import com.xigaigai.syncglance.nav.AmapLinkClient;
import com.xigaigai.syncglance.service.KeyMap;
import com.xigaigai.syncglance.service.SdlService;
import com.xigaigai.syncglance.util.BackgroundStore;
import com.xigaigai.syncglance.util.Log2;

/**
 * 设置页 —— 从主界面右上角齿轮进入。
 *
 * <h3>为什么要有这一页</h3>
 * 主界面以前把「调试按钮」和「核心功能」平铺在一起，正式使用时看着很乱。
 * 现在主界面只留核心卡片（连接 / 媒体 / 导航 / 计时），
 * 而权限检查、重置连接、软键测试这些<b>日常不用、出问题才需要</b>的东西全搬到这里。
 *
 * <h3>搬过来的原则</h3>
 * 只搬"入口"，<b>不搬逻辑</b> —— 每个按钮的行为和以前完全一致，
 * 都是从 {@link SyncPlayCore} / {@link SdlService} / {@link AmapLinkClient} 取值。
 * 所以这些改动不影响车机显示，也不改变任何连接行为。
 *
 * <p>⚠️ 调试工具<b>不要删</b>：软键测试、键位设置是以后验证车机问题
 * （多格高亮、跳屏、翻页）的唯一手段，只是收进了这一页。</p>
 */
public class SettingsActivity extends AppCompatActivity {

    private static final String TAG = "Settings";

    private Button softBtn;

    /** 选背景图的文件选择器（SAF）启动器（必须在 onCreate 之前注册） */
    private ActivityResultLauncher<String[]> pickBackgroundLauncher;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        softBtn = findViewById(R.id.btnSoftButton);
        updateSoftButtonLabel(currentSoftKeyCount());

        // ==================== 外观 ====================

        /*
         * 更换背景图 —— 走系统文件选择器 SAF（ActivityResultContracts.OpenDocument）。
         *
         * <h3>★ 为什么不用 Photo Picker</h3>
         * 一开始用的是 {@code PickVisualMedia}（Photo Picker），实测发现它
         * <b>只显示它认为是"用户相册"的内容</b>：B 站保存的
         * {@code Pictures/Bilibili/bili_poster-*.png}、酷安的
         * {@code Pictures/CoolMarket/<哈希>.jpeg} 全都看不见 ——
         * 明明文件在、也没 .nomedia、媒体库也正常（17186 张）。
         * Photo Picker 把这些当成"App 缓存目录"过滤掉了。
         *
         * SAF 则是真正的文件浏览器，能翻任意目录，用户选哪个就授权哪个。
         *
         * <h3>依然零权限</h3>
         * SAF 走的是存储访问框架：用户选中一个文件，系统就把那一个 URI
         * 临时授权给本应用，<b>不需要 READ_EXTERNAL_STORAGE / READ_MEDIA_IMAGES</b>。
         * 读完立刻转存到私有目录（见 BackgroundStore），之后再也不碰原文件。
         */
        pickBackgroundLauncher = registerForActivityResult(
                new ActivityResultContracts.OpenDocument(),
                uri -> {
                    if (uri == null) {
                        Log2.i(TAG, "用户取消选择背景图");
                        return;
                    }
                    if (BackgroundStore.importFrom(this, uri)) {
                        toast("背景已更新，返回主界面查看");
                    } else {
                        toast("这个文件不是图片，或无法解析");
                    }
                });

        findViewById(R.id.btnPickBackground).setOnClickListener(v -> {
            try {
                // "image/*" 让系统文件选择器只列图片（含 png/jpg/webp 等）
                pickBackgroundLauncher.launch(new String[]{"image/*"});
            } catch (Exception e) {
                Log2.w(TAG, "打开文件选择器失败: " + e.getMessage());
                toast("无法打开文件选择器");
            }
        });

        findViewById(R.id.btnResetBackground).setOnClickListener(v -> {
            if (!BackgroundStore.hasCustom(this)) {
                Log2.i(TAG, "恢复默认背景：当前本来就没有自定义背景");
                toast("当前用的就是默认背景");
                return;
            }
            BackgroundStore.clear(this);
            toast("已恢复默认背景");
        });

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
        com.xigaigai.syncglance.voice.VoiceFeedback.init(this);

        android.widget.Switch preheat = findViewById(R.id.swRouterPreheat);
        preheat.setChecked(RouterPreheater.isEnabled(this));
        preheat.setOnCheckedChangeListener((btn, checked) ->
                RouterPreheater.setEnabled(this, checked));

        android.widget.Switch swSpeak = findViewById(R.id.swVoiceSpeak);
        swSpeak.setChecked(com.xigaigai.syncglance.voice.VoiceFeedback.isSpeakEnabled());
        swSpeak.setOnCheckedChangeListener((btn, checked) -> {
            com.xigaigai.syncglance.voice.VoiceFeedback.setSpeakEnabled(checked);
            Log2.i(TAG, "语音复述: " + (checked ? "开" : "关"));
        });

        android.widget.Switch swAlert = findViewById(R.id.swVoiceAlert);
        swAlert.setChecked(com.xigaigai.syncglance.voice.VoiceFeedback.isAlertEnabled());
        swAlert.setOnCheckedChangeListener((btn, checked) -> {
            com.xigaigai.syncglance.voice.VoiceFeedback.setAlertEnabled(checked);
            Log2.i(TAG, "屏幕提示: " + (checked ? "开" : "关"));
        });

        // ==================== 连接与权限 ====================

        findViewById(R.id.btnPermCheck).setOnClickListener(v -> checkAllPermissions());

        findViewById(R.id.btnReset).setOnClickListener(v -> {
            SdlService s = SdlService.getInstance();
            if (s != null) {
                s.resetProxy();
                toast("已重置连接");
            } else {
                toast("服务未启动（车机没连时这是正常的）");
            }
        });

        /*
         * 「重新连接高德」：探活，死了就重置预算重绑。
         *
         * ★ 这是唯一能让重试预算立刻满血复活的入口。自动重试链试满 8 次就停了
         *   （见 AmapLinkClient.MAX_ATTEMPTS），之后想再连上只能靠事件唤醒。
         */
        findViewById(R.id.btnReconnectNav).setOnClickListener(v -> {
            AmapLinkClient amap = AmapLinkClient.get(this);
            if (amap.isRegistered() && amap.isLinkAlive()) {
                Log2.i(TAG, "手动重新连接 → 连接正常，跳过");
                toast("连接正常，无需重连");
                return;
            }
            toast("正在重新连接高德…");
            Log2.i(TAG, "手动重新连接 AmapLink（连接已失效或未连接）");
            amap.wakeUpFromMapLaunch();
        });

        // ==================== 调试工具 ====================

        findViewById(R.id.btnNavMode).setOnClickListener(v -> toggleNavMode());

        /*
         * 软键测试：在 3 ~ 8 之间循环。
         *
         *   ★ 下限是 3 —— 格1 播放/暂停、格2 导航/占位、格3 计时 都是正常功能，
         *     测试键只能追加在后面，不能把它们挤掉。
         *   ★ 上限是 8 —— 车机最多认 8 个（AGENTS.md 6.4）。
         *   ★ 走 SyncPlayCore 而不是 SdlService 实例：软键数量是本地状态，
         *     服务按官方语义「断开就 stopSelf」，平时不存在。
         */
        softBtn.setOnClickListener(v -> {
            StateRenderer r = SyncPlayCore.get().renderer();
            if (r == null) { toast("渲染器未就绪"); return; }
            int n = r.getSoftKeyCount() + 1;
            if (n > StateRenderer.SOFT_KEY_MAX) n = StateRenderer.SOFT_KEY_DEFAULT;
            r.setSoftKeyCount(n);
            updateSoftButtonLabel(n);
            if (n == StateRenderer.SOFT_KEY_DEFAULT) {
                toast("软键回到 3 个（播放 · 导航/占位 · 计时）");
            } else {
                toast("软键 " + n + " 个：测试键追加在计时后面，看车机怎么翻页");
            }
        });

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

    @Override
    protected void onResume() {
        super.onResume();
        updateSoftButtonLabel(currentSoftKeyCount());
    }

    private static int currentSoftKeyCount() {
        StateRenderer r = SyncPlayCore.get().renderer();
        return r == null ? StateRenderer.SOFT_KEY_DEFAULT : r.getSoftKeyCount();
    }

    private void updateSoftButtonLabel(int n) {
        if (softBtn != null) softBtn.setText("软键测试：" + n + " 个");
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

        // 4. 高德关联启动（只能提示）
        sb.append("高德关联启动：需在系统设置里手动开启\n");
        sb.append("电池优化白名单：建议开启\n");

        new AlertDialog.Builder(this)
                .setTitle("权限检查")
                .setMessage(sb.toString())
                .setPositiveButton("申请权限", (d, w) -> requestRuntimePermissions())
                .setNeutralButton("开通知读取", (d, w) -> openNotifSettings())
                .setNegativeButton("关闭", null)
                .show();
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
        if (need.isEmpty()) { toast("权限都已授予"); return; }
        requestPermissions(need.toArray(new String[0]), 1001);
    }

    private void openNotifSettings() {
        try {
            toast("请在列表里找到 SyncPlay 并打开");
            startActivity(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"));
        } catch (Exception e) {
            toast("无法打开设置");
        }
    }

    // ---------------- 导航优先 ----------------

    /**
     * 切换「导航优先」，与车机底栏第 2 格（软键 9002）是同一个开关。
     *
     * <p>只在混合模式（导航 + 歌曲同时有）下看得出效果：
     * 开 → 第 1 屏导航、第 2 屏歌曲；关 → 第 1 屏歌曲、第 2 屏导航。</p>
     */
    private void toggleNavMode() {
        StateRenderer r = SyncPlayCore.get().renderer();
        if (r == null) { toast("渲染器未就绪"); return; }
        boolean on = !r.isNavPriority();
        r.setNavPriority(on);
        toast("导航优先：" + (on ? "开" : "关")
                + (r.isMixedState() ? "" : "（当前非混合模式，切换后暂无变化）"));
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

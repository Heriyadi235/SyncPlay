package com.xigaigai.syncglance.activity;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.view.MenuItem;
import android.widget.Button;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.xigaigai.syncglance.R;
import com.xigaigai.syncglance.diagnostic.DiagnosticReport;
import com.xigaigai.syncglance.core.SyncPlayCore;
import com.xigaigai.syncglance.display.ScreenPreviewView;
import com.xigaigai.syncglance.display.StateRenderer;
import com.xigaigai.syncglance.nav.AmapLinkClient;
import com.xigaigai.syncglance.service.NotificationCatcher;
import com.xigaigai.syncglance.service.SdlService;
import com.xigaigai.syncglance.util.Log2;

/**
 * 通信日志 + 车机屏幕预览。
 *
 * 从主界面左边缘右滑进入。
 *
 * 上半部分：日志（可复制、分享、切换原始 JSON、清空）
 * 下半部分：车机屏幕的字符预览
 */
public class LogActivity extends AppCompatActivity {

    private TextView logView;
    private ScrollView logScroll;
    private ScreenPreviewView previewCtrl;
    private Button rawBtn;
    private Button pauseBtn;

    private boolean autoRefresh = true;
    private int lastLength = -1;

    private final Handler main = new Handler();
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            refreshDiagnostic();
            if (autoRefresh) {
                refreshLog();
                refreshPreview();
            }
            main.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_log);
        setupDiagnostic();

        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setTitle("信息");
        }

        logView = findViewById(R.id.logText);
        logScroll = findViewById(R.id.logScroll2);
        previewCtrl = new ScreenPreviewView(findViewById(R.id.previewInclude));
        rawBtn = findViewById(R.id.btnRawToggle);
        pauseBtn = findViewById(R.id.btnPauseScroll);

        logView.setTextIsSelectable(true);
        updateRawButton();

        findViewById(R.id.btnCopy).setOnClickListener(v -> copyAll());
        findViewById(R.id.btnShare).setOnClickListener(v -> shareAll());
        findViewById(R.id.btnClear).setOnClickListener(v -> {
            Log2.clear();
            logView.setText("");
            lastLength = -1;
            toast("已清空");
        });
        findViewById(R.id.btnRawToggle).setOnClickListener(v -> {
            Log2.setRawEnabled(!Log2.isRawEnabled());
            updateRawButton();
        });
        pauseBtn.setOnClickListener(v -> {
            autoRefresh = !autoRefresh;
            pauseBtn.setText(autoRefresh ? "暂停刷新" : "继续刷新");
            if (autoRefresh) { refreshLog(); refreshPreview(); }
        });

        // 清空歌词缓存：歌词匹配错了 / 负缓存把有歌词的歌锁死，都靠它强制重查
        findViewById(R.id.btnClearLyricCache).setOnClickListener(v -> confirmClearLyricCache());

        refreshLog();
        refreshPreview();
    }

    /** 清空歌词缓存（二次确认，避免误触把几十首歌的缓存删了） */
    private void confirmClearLyricCache() {
        new AlertDialog.Builder(this)
                .setTitle("清空歌词缓存")
                .setMessage("会删除已缓存的歌词（含「无歌词」负缓存），并重新查询当前这首歌。\n不影响设置和其它数据。")
                .setPositiveButton("清空", (d, w) -> {
                    int removed = SyncPlayCore.get().clearLyricCache();
                    toast(removed > 0 ? "已清空 " + removed + " 个缓存文件，正在重查歌词"
                                      : "缓存本来就是空的，已重新查询");
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void updateRawButton() {
        rawBtn.setText("JSON:" + (Log2.isRawEnabled() ? "开" : "关"));
    }

    private void refreshLog() {
        String full = Log2.getFullLog();
        if (full.isEmpty()) full = Log2.getUiLog();
        if (full.length() == lastLength) return;
        lastLength = full.length();
        logView.setText(full);
        if (logScroll != null) {
            logScroll.post(() -> logScroll.fullScroll(ScrollView.FOCUS_DOWN));
        }
    }

    /**
     * 刷新车机屏幕预览。
     *
     * 预览器只吃「一帧」——由 StateRenderer 算出「如果现在发会发什么」。
     * 它不依赖 SdlService 是否存活，也不关心歌词怎么切、数据从哪来；
     * 计时器那一格由预览器自己按 ClockInstruction 走表。
     */
    private void refreshPreview() {
        if (previewCtrl == null) return;
        previewCtrl.render(SyncPlayCore.get().renderer().getLastFrame());
    }

    private String currentText() {
        String full = Log2.getFullLog();
        return full.isEmpty() ? Log2.getUiLog() : full;
    }

    private void copyAll() {
        String text = currentText();
        if (text.trim().isEmpty()) { toast("日志是空的"); return; }
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("SyncPlay log", text));
            toast("已复制 " + text.length() + " 字符");
        }
    }

    private void setupDiagnostic() {
        android.widget.Spinner screen = findViewById(R.id.diagnosticScreen);
        screen.setAdapter(new android.widget.ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, new String[]{"选屏幕", "MFD3", "MFD4"}));
        findViewById(R.id.diagnosticStart).setOnClickListener(v -> {
            if (screen.getSelectedItemPosition() < 1) { toast("请选择实际屏幕型号"); return; }
            SdlService svc = SdlService.getInstance();
            if (svc == null) { toast("请先连接车机"); return; }
            toast(svc.startDiagnostic(screen.getSelectedItem().toString()));
            refreshDiagnostic();
        });
        findViewById(R.id.diagnosticStop).setOnClickListener(v -> {
            SdlService svc = SdlService.getInstance();
            if (svc != null) svc.stopDiagnostic("手动停止");
            refreshDiagnostic();
        });
        findViewById(R.id.diagnosticShare).setOnClickListener(v -> {
            String[] names = DiagnosticReport.list(this);
            if (names.length == 0) { toast("暂无诊断报告"); return; }
            new AlertDialog.Builder(this).setTitle("选择诊断报告（最新在前）")
                    .setItems(names, (dialog, i) -> {
                        try {
                            Intent share = new Intent(Intent.ACTION_SEND).setType("text/plain")
                                    .putExtra(Intent.EXTRA_SUBJECT, names[i])
                                    .putExtra(Intent.EXTRA_TEXT, DiagnosticReport.read(this, names[i]));
                            startActivity(Intent.createChooser(share, "分享诊断报告"));
                        } catch (java.io.IOException e) { toast("读取报告失败"); }
                    }).show();
        });
    }

    private void refreshDiagnostic() {
        SdlService svc = SdlService.getInstance();
        boolean running = svc != null && svc.testing();
        TextView status = findViewById(R.id.diagnosticStatus);
        status.setText(svc == null ? "车机未连接 · 仅限停车测试" : svc.diagnosticStatus());
        findViewById(R.id.diagnosticStart).setEnabled(!running);
        findViewById(R.id.diagnosticStop).setEnabled(running);
        findViewById(R.id.diagnosticScreen).setEnabled(!running);
        findViewById(R.id.diagnosticShare).setEnabled(!running);
        android.widget.ProgressBar bar = findViewById(R.id.diagnosticProgress);
        bar.setProgress(svc == null ? 0 : svc.diagnosticProgress());
    }

    private void shareAll() {
        String text = currentText();
        if (text.trim().isEmpty()) { toast("日志是空的"); return; }
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_SUBJECT, "SyncPlay 日志");
        i.putExtra(Intent.EXTRA_TEXT, text);
        startActivity(Intent.createChooser(i, "分享日志"));
    }

    @Override
    protected void onResume() {
        super.onResume();
        autoRefresh = true;
        lastLength = -1;
        /*
         * ★ 信息页打开 = 用户正在看车机屏幕预览。
         *
         *   不是 HMI_FULL 的时候，导航包只在"有人看"的时候才解码 —— AES-GCM 是
         *   CPU 大头，后台一直解密纯属浪费电。两页都不满足时仍然读 fd 并关闭，
         *   只记心跳，不解密。（原来那个「始终解析导航包」开关就是干这个的，现已去掉）
         */
        AmapLinkClient.setPreviewVisible(true);
        previewCtrl.render(SyncPlayCore.get().renderer().getLastFrame());
        // 预览可见 = 「有人在看」，位置心跳要跟着起来（歌词才会滚）
        SyncPlayCore.get().renderer().ensureTickers();
        main.post(ticker);
    }

    @Override
    protected void onPause() {
        main.removeCallbacks(ticker);
        AmapLinkClient.setPreviewVisible(false);
        // 预览不可见了，位置心跳可能就该停了（没连车机时尤其要停）
        SyncPlayCore.get().renderer().ensureTickers();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        /*
         * ★ 必须 stop 预览器的内部计时器。
         *
         *   ScreenPreviewView 里有一台 400ms 的 clockTicker（模拟车机时钟格走表），
         *   它是自续期的：只要启动过就永不停。以前这里没有 onDestroy、也没人调
         *   release()，后果是「打开过一次信息页，400ms 的 ticker 就永久跑下去」，
         *   而且一直持有本 Activity 的 View 引用（耗电 + 泄漏）。
         */
        main.removeCallbacks(ticker);
        if (previewCtrl != null) previewCtrl.release();
        AmapLinkClient.setPreviewVisible(false);
        super.onDestroy();
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            overridePendingTransition(R.anim.slide_in_left, R.anim.slide_out_right);
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    public void onBackPressed() {
        super.onBackPressed();
        overridePendingTransition(R.anim.slide_in_left, R.anim.slide_out_right);
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
}

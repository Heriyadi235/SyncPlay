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
import com.xigaigai.syncglance.service.SdlService;
import com.xigaigai.syncglance.util.Log2;

/** 通信日志与专项诊断。 */
public class LogActivity extends AppCompatActivity {

    private TextView logView;
    private ScrollView logScroll;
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
            getSupportActionBar().setTitle("通信日志");
        }

        logView = findViewById(R.id.logText);
        logScroll = findViewById(R.id.logScroll2);
        pauseBtn = findViewById(R.id.btnPauseScroll);

        logView.setTextIsSelectable(true);

        findViewById(R.id.btnCopy).setOnClickListener(v -> copyAll());
        findViewById(R.id.btnShare).setOnClickListener(v -> shareAll());
        findViewById(R.id.btnClear).setOnClickListener(v -> {
            Log2.clear();
            logView.setText("");
            lastLength = -1;
            toast("已清空");
        });
        pauseBtn.setOnClickListener(v -> {
            autoRefresh = !autoRefresh;
            pauseBtn.setText(autoRefresh ? "暂停刷新" : "继续刷新");
            if (autoRefresh) refreshLog();
        });

        // 清空歌词缓存：歌词匹配错了 / 负缓存把有歌词的歌锁死，都靠它强制重查
        findViewById(R.id.btnClearLyricCache).setOnClickListener(v -> confirmClearLyricCache());

        refreshLog();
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
        String address = getString(R.string.feedback_email);
        boolean raw = Log2.isRawEnabled();
        new AlertDialog.Builder(this).setTitle("通过邮件上传日志")
                .setMessage((address.isEmpty() ? "请在邮件中填写收件人。" : "收件人：" + address)
                        + "\n\n附件包含应用和 Android 版本、权限及开关状态、连接事件、RPC 统计和异常类型。"
                        + (raw ? "\n\n已开启原始 JSON，附件将包含近期车机 RPC 报文，可能含车架号、诊断数据、位置、歌曲、设备标识等隐私信息。可取消并在设置中关闭记录后再上传。" : "不附带原始 JSON。")
                        + "\n\n请在邮件应用中核对附件并补充问题描述，确认后再发送。")
                .setNegativeButton("取消", null)
                .setPositiveButton("撰写邮件", (dialog, which) -> BugReport.compose(this, address, raw))
                .show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        autoRefresh = true;
        lastLength = -1;
        main.post(ticker);
    }

    @Override
    protected void onPause() {
        main.removeCallbacks(ticker);
        super.onPause();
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

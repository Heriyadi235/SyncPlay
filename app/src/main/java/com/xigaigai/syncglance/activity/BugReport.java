package com.xigaigai.syncglance.activity;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.widget.Toast;

import androidx.core.content.FileProvider;
import com.xigaigai.syncglance.receiver.RouterPreheater;
import com.xigaigai.syncglance.sdl.SessionTrace;
import com.xigaigai.syncglance.sdl.sdk.Sdl58Connection;
import com.xigaigai.syncglance.service.NotificationCatcher;
import com.xigaigai.syncglance.service.SdlService;
import com.xigaigai.syncglance.R;
import com.xigaigai.syncglance.util.AppInfo;
import com.xigaigai.syncglance.util.Log2;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class BugReport {
    // 只提取已知事件，绝不复制整行、异常消息、RPC 参数或堆栈。
    private static final Pattern EVENT = Pattern.compile(
            "^(\\d{2}:\\d{2}:\\d{2}\\.\\d{3})  \\[(?:SyncPlay|Render|Crash|Clock)\\] [⚠✗❌ ]*"
            + "(进入 FULL|失去焦点|SdlManager 启动|重置连接|RAI 成功|Show 未确认|未捕获异常"
            + "|OnDriverDistraction DD_(?:ON|OFF)|RouterService (?:已启动|已退出)"
            + "|OnHMIStatus: [A-Z_]{1,15} → 已连接\\((?:NONE|BACKGROUND|LIMITED|FULL)\\)"
            + "|(?:Show|SetMediaClockTimer|AddCommand|AddSubMenu|SubscribeButton|PerformInteraction|Alert|Speak)"
            + " ← (?:DISALLOWED|REJECTED|ABORTED|INVALID_DATA|UNSUPPORTED_RESOURCE|TIMED_OUT|GENERIC_ERROR))");
    private static final Pattern ERROR = Pattern.compile(
            "\\b(ActivityNotFoundException|NullPointerException|SecurityException|IllegalStateException"
            + "|IllegalArgumentException|SocketTimeoutException|IOException|OutOfMemoryError|RuntimeException)\\b");

    static String events(String log) {
        StringBuilder out = new StringBuilder();
        boolean crash = false;
        for (String line : log.split("\n")) {
            Matcher m = EVENT.matcher(line);
            if (m.find()) {
                out.append(m.group(1)).append(' ').append(m.group(2)).append('\n');
                crash = m.group(2).equals("未捕获异常");
            } else if (line.matches("^\\d\\d:.*")) crash = false;
            if (crash) {
                Matcher error = ERROR.matcher(line);
                if (error.find()) out.append("  ").append(error.group()).append('\n');
            }
        }
        return out.toString();
    }

    private static final Pattern RPC = Pattern.compile(
            "^\\d{2}:\\d{2}:\\d{2}\\.\\d{3}  (?:→|←|←RAI) \\{.*\\}$");

    static String attachment(String log, boolean includeRaw) {
        String summary = events(log);
        if (!includeRaw) return summary;
        StringBuilder out = new StringBuilder(summary).append("\n近期原始 RPC JSON\n");
        for (String line : log.split("\\r?\\n")) {
            if (RPC.matcher(line).matches()) out.append(line).append('\n');
        }
        return out.toString();
    }

    private static String recent(boolean includeRaw) {
        File file = new File(Log2.logFilePath());
        if (file.isFile()) {
            try (RandomAccessFile input = new RandomAccessFile(file, "r")) {
                long length = input.length();
                int size = (int) Math.min(length, 1024 * 1024);
                input.seek(length - size);
                byte[] bytes = new byte[size];
                input.readFully(bytes);
                return attachment(new String(bytes, StandardCharsets.UTF_8), includeRaw);
            } catch (IOException ignored) { /* 日志轮转时使用内存记录 */ }
        }
        return attachment(Log2.getFullLog(), includeRaw);
    }

    private static File create(Activity host, boolean includeRaw) throws IOException {
        StringBuilder text = new StringBuilder("SyncPlay ").append(AppInfo.versionName(host))
                .append(" / ").append(AppInfo.GIT_REVISION).append(" / ").append(AppInfo.BUILD_TIME)
                .append("\nAndroid API ").append(Build.VERSION.SDK_INT)
                .append("\n通知使用权 ").append(NotificationCatcher.isEnabled(host))
                .append("\n蓝牙连接权限 ").append(Build.VERSION.SDK_INT < 31 ||
                        host.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED)
                .append("\nRouter 预热 ").append(RouterPreheater.isEnabled(host))
                .append("\n驾驶锁屏 ").append(Sdl58Connection.drivingLockEnabled(host))
                .append("\n本地 JSON ").append(Log2.isRawEnabled());
        SdlService service = SdlService.getInstance();
        text.append("\nHMI ").append(service == null || service.getLifecycle() == null
                ? "未连接" : service.getLifecycle().getState().name());
        SessionTrace.Snapshot trace = SdlService.rpcPerformance();
        if (trace != null) {
            text.append(trace.closed ? "\n最近会话" : "\n当前会话")
                    .append("（毫秒，-1 表示未记录）注册=").append(trace.registrationMs)
                    .append(" FULL=").append(trace.fullMs).append(" 首次显示确认=").append(trace.showMs)
                    .append("\nRPC 发送 成功 失败 待响应 平均毫秒 最大毫秒\n");
            for (SessionTrace.Row row : trace.rows) {
                text.append(row.name).append(' ').append(row.sent).append(' ').append(row.success)
                        .append(' ').append(row.failed).append(' ').append(row.pending)
                        .append(' ').append(row.averageMs).append(' ').append(row.maxMs).append('\n');
            }
        }
        text.append("\n近期事件（本地时间，可跨会话）\n").append(recent(includeRaw && Log2.isRawEnabled()));
        File dir = new File(host.getCacheDir(), "feedback");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException();
        File[] old = dir.listFiles();
        if (old != null) for (File f : old) {
            if (System.currentTimeMillis() - f.lastModified() > 86400000L) f.delete();
        }
        File file = File.createTempFile("SyncPlay-", ".txt", dir);
        try (FileOutputStream output = new FileOutputStream(file)) {
            output.write(text.toString().getBytes(StandardCharsets.UTF_8));
        }
        return file;
    }

    static void compose(Activity host, String address, boolean includeRaw) {
        new Thread(() -> {
            try {
                Uri uri = FileProvider.getUriForFile(host, host.getPackageName() + ".feedback", create(host, includeRaw));
                host.runOnUiThread(() -> {
                    if (!host.isFinishing() && !host.isDestroyed()) openMail(host, address, uri, false);
                });
            } catch (IOException | RuntimeException e) {
                host.runOnUiThread(() -> Toast.makeText(host, "无法生成反馈附件", Toast.LENGTH_SHORT).show());
            }
        }, "BugReport").start();
    }

    static void shareScan(Activity host, String json) {
        new Thread(() -> {
            try {
                File dir = new File(host.getCacheDir(), "feedback");
                if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException();
                File file = File.createTempFile("SyncPlay-vehicle-", ".json", dir);
                try (FileOutputStream output = new FileOutputStream(file)) {
                    output.write(json.getBytes(StandardCharsets.UTF_8));
                }
                Uri uri = FileProvider.getUriForFile(host,host.getPackageName() + ".feedback",file);
                host.runOnUiThread(() -> {
                    if (!host.isFinishing() && !host.isDestroyed())
                        openMail(host,host.getString(R.string.feedback_email),uri,true);
                });
            } catch (IOException | RuntimeException error) {
                host.runOnUiThread(() -> Toast.makeText(host,"无法生成探测报告",Toast.LENGTH_SHORT).show());
            }
        },"VehicleReport").start();
    }

    private static void openMail(Activity host, String address, Uri uri, boolean scan) {
        Intent mail = new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"));
        Intent send = new Intent(Intent.ACTION_SEND).setType(scan ? "application/json" : "text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, "SyncPlay " + AppInfo.versionName(host) + (scan ? " 车辆能力探测" : " 问题反馈"))
                .putExtra(Intent.EXTRA_TEXT, scan ? "车型及年款：\n测试时车辆状态：\n补充说明：\n" : "车型及车机屏幕：\n发生时间：\n复现步骤：\n实际现象：\n预期表现：\n")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (!address.isEmpty()) send.putExtra(Intent.EXTRA_EMAIL, new String[]{address});
        send.setClipData(ClipData.newRawUri("SyncPlay", uri));
        ArrayList<Intent> apps = new ArrayList<>();
        HashSet<String> packages = new HashSet<>();
        PackageManager pm = host.getPackageManager();
        for (ResolveInfo info : pm.queryIntentActivities(mail, PackageManager.MATCH_DEFAULT_ONLY)) {
            String pkg = info.activityInfo.packageName;
            Intent target = new Intent(send).setPackage(pkg);
            if (packages.add(pkg) && target.resolveActivity(pm) != null) apps.add(target);
        }
        try {
            if (!apps.isEmpty()) {
                Intent chooser = Intent.createChooser(apps.remove(0), "选择邮件应用");
                if (!apps.isEmpty()) chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, apps.toArray(new Intent[0]));
                host.startActivity(chooser);
                return;
            }
        } catch (android.content.ActivityNotFoundException | SecurityException ignored) { }
        Toast.makeText(host, "未找到支持附件的邮件应用，请先安装并配置邮箱", Toast.LENGTH_LONG).show();
    }
}

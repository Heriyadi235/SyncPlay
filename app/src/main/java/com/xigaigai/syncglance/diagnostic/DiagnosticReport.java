package com.xigaigai.syncglance.diagnostic;

import android.content.Context;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 独立于通用日志轮转，每个事件写完即关闭，断联或进程退出也能保留已记录的部分。 */
public final class DiagnosticReport {
    private final File directory;
    private final String name;
    private final SimpleDateFormat time = new SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT);
    boolean failed;

    DiagnosticReport(Context context) {
        directory = directory(context);
        name = new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.ROOT).format(new Date());
    }

    private static File directory(Context c) {
        return new File(c.getNoBackupFilesDir(), "diagnostics");
    }

    synchronized void record(String test, String event, String detail) {
        try {
            if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException();
            String stamp = time.format(new Date());
            JSONObject row = new JSONObject().put("time", stamp).put("case", test)
                    .put("event", event).put("detail", detail);
            append(".txt", stamp + "  " + test + "  " + event + "  " + detail);
            append(".jsonl", row.toString());
        } catch (Exception e) {
            failed = true;
        }
    }

    private void append(String suffix, String line) throws IOException {
        try (FileOutputStream out = new FileOutputStream(new File(directory, name + suffix), true)) {
            out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
        }
    }

    public static String[] list(Context context) {
        String[] files = directory(context).list((dir, filename) -> filename.endsWith(".txt"));
        if (files == null) return new String[0];
        java.util.Arrays.sort(files, java.util.Collections.reverseOrder());
        return files;
    }

    public static String read(Context context, String file) throws IOException {
        StringBuilder text = new StringBuilder(file).append('\n');
        try (BufferedReader input = new BufferedReader(new InputStreamReader(
                new FileInputStream(new File(directory(context), file)), StandardCharsets.UTF_8))) {
            String line;
            while ((line = input.readLine()) != null) text.append(line).append('\n');
        }
        return text.toString();
    }
}

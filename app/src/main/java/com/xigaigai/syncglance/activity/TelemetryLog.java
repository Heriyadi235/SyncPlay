package com.xigaigai.syncglance.activity;

import com.xigaigai.syncglance.R;
import com.xigaigai.syncglance.vehicle.VehicleData;
import com.xigaigai.syncglance.vehicle.api.VehicleDataProvider.*;

import java.io.*;
import java.util.*;

/** 每行保存一条真实样本或缺口，使用相对时间，不保存车辆身份。仅在记录线程使用。 */
final class TelemetryLog implements Closeable {
    private final File dir;
    private final long origin;
    private final String session;
    private BufferedWriter out;
    int count;
    private Collection<String> selected = TelemetryFields.DEFAULTS;

    void select(Collection<String> ids) {
        selected = TelemetryFields.select(ids);
    }

    TelemetryLog(File dir, String session, long origin) {
        this.dir = dir;
        this.session = session;
        this.origin = origin;
    }

    static File[] list(File dir) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException();
        File[] files = dir.listFiles((d, name) -> name.endsWith(".txt"));
        if (files == null) throw new IOException();
        Arrays.sort(files, Comparator.comparingLong(File::lastModified).reversed());
        return files;
    }

    boolean accepts(Session current) {
        return Objects.equals(session, current.sessionId) && current.connection != Connection.DISCONNECTED;
    }

    void append(Event e) throws IOException {
        if (!accepts(e.session) || e.elapsedNanos < origin) return;
        String data;
        if (e.kind == Kind.GAP && out != null) {
            Set<String> affected = new LinkedHashSet<>(e.gap.fields);
            affected.retainAll(selected);
            if (affected.isEmpty()) return;
            data = "数据间断  " + affected + "  " + e.gap.reason;
        } else if (e.kind == Kind.SAMPLE && selected.contains(e.fieldId)
                && e.state.quality == Quality.VALID && e.state.last != null) {
            FieldSpec spec = com.xigaigai.syncglance.vehicle.api.Catalog.FIELDS.get(e.fieldId);
            if (spec == null || !spec.recordable || spec.sensitive || e.state.last.value == null) return;
            data = spec.name + "  " + e.state.last.value + " " + spec.unit;
            if (out == null) {
                File[] previous = list(dir);
                File file = File.createTempFile("segment-", ".txt", dir);
                out = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(file), "UTF-8"));
                out.write(startLabel() + "\n");
                for (int i = 9; i < previous.length; i++)
                    if (!previous[i].delete()) throw new IOException();
            }
            count++;
        } else return;
        out.write(String.format(Locale.ROOT, "%7.3f s    %s%n", (e.elapsedNanos - origin) / 1e9, data));
        out.flush();
    }

    private String startLabel() {
        return new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(new Date());
    }

    static String read(File file, boolean titleOnly) throws IOException {
        try (BufferedReader in = new BufferedReader(new InputStreamReader(new FileInputStream(file), "UTF-8"))) {
            String title = in.readLine();
            if (title == null) return "记录不完整";
            if (titleOnly) return title;
            ArrayDeque<String> rows = new ArrayDeque<>();
            String row;
            while ((row = in.readLine()) != null) {
                if (rows.size() == 100) rows.removeFirst();
                rows.addLast(row);
            }
            StringBuilder preview = new StringBuilder();
            for (String line : rows) preview.append(line).append('\n');
            return preview.toString();
        }
    }

    @Override public void close() throws IOException {
        if (out != null) out.close();
    }
}

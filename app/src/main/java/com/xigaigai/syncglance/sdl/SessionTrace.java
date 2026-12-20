package com.xigaigai.syncglance.sdl;

import java.util.LinkedHashMap;
import java.util.Map;

/** 一个管理器代次一份统计，只记录事件、RPC 名称与单调时钟差值。 */
public final class SessionTrace {
    private final long start;
    private final long generation;
    private long registered = -1, full = -1, shown = -1;
    private boolean closed;
    private long closedAt;
    private final Map<String, Counts> byName = new LinkedHashMap<>();

    private static final class Counts {
        int sent, ok, failed;
        long total, max;
    }

    public static final class Row {
        public final String name;
        public final int sent, success, failed, pending;
        public final long averageMs, maxMs;

        private Row(String name, Counts counts) {
            this.name = name;
            sent = counts.sent;
            success = counts.ok;
            failed = counts.failed;
            int done = success + failed;
            pending = sent - done;
            averageMs = done == 0 ? -1 : counts.total / done;
            maxMs = done == 0 ? -1 : counts.max;
        }
    }

    /** 只复制数值和 RPC 名称，不持有服务、SDK 请求或响应。 */
    public static final class Snapshot {
        public final boolean closed;
        public final long generation, elapsedMs, registrationMs, fullMs, showMs;
        public final java.util.List<Row> rows;
        public final Row total;

        private Snapshot(SessionTrace trace, long now) {
            generation = trace.generation;
            closed = trace.closed;
            elapsedMs = (closed ? trace.closedAt : now) - trace.start;
            registrationMs = trace.registered;
            fullMs = trace.full;
            showMs = trace.shown;
            Counts all = new Counts();
            java.util.List<Row> copy = new java.util.ArrayList<>();
            trace.byName.forEach((name, c) -> {
                copy.add(new Row(name, c));
                all.sent += c.sent;
                all.ok += c.ok;
                all.failed += c.failed;
                all.total += c.total;
                all.max = Math.max(all.max, c.max);
            });
            total = new Row("全部", all);
            rows = java.util.Collections.unmodifiableList(copy);
        }
    }

    public synchronized Snapshot snapshot(long now) { return new Snapshot(this, now); }

    public SessionTrace(long generation, long now) {
        this.generation = generation;
        start = now;
    }

    public synchronized void registered(long now) {
        if (!closed && registered < 0) registered = now - start;
    }

    public synchronized void full(long now) {
        if (!closed && full < 0) full = now - start;
    }

    public synchronized boolean active() { return !closed; }

    public final class Request {
        private final Counts counts;
        private final long sentAt;
        private final boolean show;
        private boolean completed;

        private Request(Counts counts, long now, boolean show) {
            this.counts = counts;
            this.sentAt = now;
            this.show = show;
        }

        /** 只有首次完成且仍属本会话的回调才能进入业务层。 */
        public boolean complete(boolean success, long now) {
            synchronized (SessionTrace.this) {
                if (closed || completed) return false;
                completed = true;
                if (success) counts.ok++; else counts.failed++;
                long elapsed = now - sentAt;
                counts.total += elapsed;
                counts.max = Math.max(counts.max, elapsed);
                if (show && success && shown < 0) shown = now - start;
                return true;
            }
        }
    }

    public synchronized Request begin(String name, long now) {
        if (closed) return null;
        Counts counts = byName.computeIfAbsent(name, key -> new Counts());
        counts.sent++;
        return new Request(counts, now, "Show".equals(name));
    }

    public synchronized String close(long now) {
        if (closed) return null;
        closed = true;
        closedAt = now;
        StringBuilder result = new StringBuilder("会话统计 gen=").append(generation)
                .append(" 耗时ms=").append(now - start)
                .append(" RAI=").append(registered).append(" FULL=").append(full)
                .append(" 首次Show确认=").append(shown);
        for (Map.Entry<String, Counts> entry : byName.entrySet()) {
            Counts c = entry.getValue();
            int done = c.ok + c.failed;
            result.append("\n").append(entry.getKey()).append(" 发送=").append(c.sent)
                    .append(" 成功=").append(c.ok).append(" 失败=").append(c.failed)
                    .append(" 未确认=").append(c.sent - done)
                    .append(" 平均ms=").append(done == 0 ? -1 : c.total / done)
                    .append(" 最大ms=").append(c.max);
        }
        return result.toString();
    }
}

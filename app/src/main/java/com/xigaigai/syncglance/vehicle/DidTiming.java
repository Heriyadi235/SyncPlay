package com.xigaigai.syncglance.vehicle;

import java.util.*;

/** 使用单调时钟。整包的往返时间不能计作某个 DID 的独立耗时。 */
final class DidTiming {
    private static final class Stats {
        long count, average, peak, last;
        void record(long ms) {
            last = ms;
            peak = Math.max(peak,ms);
            average = (++count == 1) ? ms : (3 * average + ms + 3) / 4;
        }
    }
    private final Map<String,Stats> singles = new HashMap<>();
    private final Map<String,Stats> batches = new LinkedHashMap<String,Stats>(64,0.75f,true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String,Stats> e) {
            return size() > 64;
        }
    };
    void clear() { singles.clear(); batches.clear(); }
    void invalidate(String id) { singles.remove(id); }
    long cost(String id) {
        Stats s = singles.get(id);
        return s == null ? Long.MAX_VALUE : Math.max(s.last,s.average);
    }
    String record(List<String> ids, long ms) {
        boolean batch = ids.size() > 1;
        List<String> key = new ArrayList<>(ids);
        Collections.sort(key);
        Stats s = (batch ? batches : singles).computeIfAbsent(batch ? key.toString() : ids.get(0),k -> new Stats());
        s.record(Math.max(1,ms));
        return (batch ? "整包×" + ids.size() : "单项") + " · " + s.count
                + " 次 · 加权均值 " + s.average + " ms · 峰值 " + s.peak + " ms";
    }
}

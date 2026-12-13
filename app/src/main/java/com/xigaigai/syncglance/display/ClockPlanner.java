package com.xigaigai.syncglance.display;

import java.util.Locale;

/** 应用时钟格的显示规则。输入和结果均与 SDL 版本无关。 */
public final class ClockPlanner {
    /** 这一格现在归谁 */
    public enum Source { TIMER, ETA, SONG, EMPTY }

    /** 决策输入快照 */
    public static final class Input {
        // ---- 用户计时器 ----
        /** 未清零即为 true（含暂停态）——「占屏」的判据 */
        public boolean timerActive;
        /** 真正在走秒 */
        public boolean timerRunning;
        /** 倒计时方向 */
        public boolean timerCountdown;
        public int timerH, timerM, timerS;
        /** 计时起点（RESUME 时会被平移） */
        public long timerStartMs;
        /** 暂停时刻（0 = 没在暂停） */
        public long timerPausedMs;

        // ---- 导航 ETA ----
        /** {@code "HH:mm"} 形式，null/空 = 没有导航 */
        public String etaText;

        // ---- 歌曲 ----
        public boolean songPresent;
        public boolean songPlaying;
        public long songPosMs;
        public long songDurationMs;
        public String songTitle = "";
        public String songArtist = "";
        /**
         * 拖动世代号（每次位置跳变 +1）。
         *
         * <p>★ 必须混进指纹，否则「同一首歌内拖进度条」会被指纹去重拦掉：
         * 歌名/歌手/总长都没变 → 指纹相同 → 判定"时钟没变化" → 不重发指令
         * → 车机时钟停在旧读数上（2026-11-30 实车证实）。</p>
         */
        public long songSeekEpoch;
        /** 是否给正计时带 endTime（= 歌曲总时长）。默认关，实车验证后再开 */
        public boolean songEndTimeEnabled;

        public long nowMs;
    }

    /** 决策结果 */
    public static final class Plan {
        public final Source source;
        public final ClockInstruction preview;
        public final long startSeconds;
        public final long endMillis;
        public final String fingerprint;

        Plan(Source source, ClockInstruction preview, long startSeconds, long endMillis, String fingerprint) {
            this.source = source;
            this.preview = preview;
            this.startSeconds = startSeconds;
            this.endMillis = endMillis;
            this.fingerprint = fingerprint;
        }
    }

    private ClockPlanner() { }

    public static Plan plan(Input in) {
        if (in.timerActive) {
            long value = timerValueSeconds(in);
            if (!in.timerRunning) return frozen(Source.TIMER, value, "timer|pause|" + value);
            ClockInstruction.Mode mode = in.timerCountdown
                    ? ClockInstruction.Mode.COUNTDOWN : ClockInstruction.Mode.COUNTUP;
            ClockInstruction display = ClockInstruction.of(mode, in.timerH, in.timerM, in.timerS, in.timerStartMs);
            String key = mode + "|" + in.timerStartMs + "|" + in.timerH + ":" + in.timerM + ":" + in.timerS;
            return new Plan(Source.TIMER, display, value, 0, key);
        }
        if (in.etaText != null && in.etaText.contains(":")) {
            String[] parts = in.etaText.split(":");
            try {
                int hour = Integer.parseInt(parts[0].trim());
                int minute = Integer.parseInt(parts[1].trim());
                return frozen(Source.ETA, hour * 60L + minute, "eta|" + in.etaText);
            } catch (NumberFormatException | IndexOutOfBoundsException ignored) {
                // 无法显示的 ETA 让位给歌曲。
            }
        }
        if (in.songPresent) {
            long pos = Math.max(0, in.songPosMs) / 1000;
            if (!in.songPlaying) return frozen(Source.SONG, pos, "song|pause|" + pos);
            long end = in.songEndTimeEnabled && in.songDurationMs - 1000 > in.songPosMs
                    ? in.songDurationMs : 0;
            String key = "song|play|" + in.songTitle + "|" + in.songArtist + "|" + end + "|" + in.songSeekEpoch;
            return new Plan(Source.SONG, instruction(ClockInstruction.Mode.COUNTUP, pos, in.nowMs), pos, end, key);
        }
        return new Plan(Source.EMPTY, ClockInstruction.none(), 0, 0, "empty");
    }

    private static Plan frozen(Source source, long value, String key) {
        return new Plan(source, instruction(ClockInstruction.Mode.PAUSE, value, 0), value, 0, key);
    }

    private static ClockInstruction instruction(ClockInstruction.Mode mode, long value, long anchor) {
        return ClockInstruction.of(mode, (int) (value / 3600), (int) (value / 60 % 60), (int) (value % 60), anchor);
    }

    static long timerValueSeconds(Input in) {
        long ref = in.timerRunning ? in.nowMs : in.timerPausedMs;
        long elapsed = Math.max(0, ref - in.timerStartMs) / 1000;
        long total = in.timerH * 3600L + in.timerM * 60L + in.timerS;
        return in.timerCountdown ? Math.max(0, total - elapsed) : total + elapsed;
    }
    /** 日志/指纹用的统一格式：有小时才画小时段，与车机一致 */
    static String fmt(long h, long m, long s) {
        if (h > 0) return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        return String.format(Locale.US, "%02d:%02d", m, s);
    }
}

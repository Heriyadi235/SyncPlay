package com.xigaigai.syncglance.activity;

import java.util.Locale;

final class Weather {
    static boolean recent(long ageMillis) {
        return ageMillis >= 0 && ageMillis <= 30 * 60_000L;
    }

    static String coordinate(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    static String condition(int code, boolean day) {
        if (code == 0 || code == 1) return day ? "☀️ 晴" : "🌙 晴";
        if (code == 2 || code == 3) return "☁️ 多云";
        if (code == 45 || code == 48) return "🌫️ 雾";
        if (code >= 95 && code <= 99) return "⛈️ 雷雨";
        if ((code >= 71 && code <= 77) || code == 85 || code == 86) return "❄️ 雪";
        if ((code >= 51 && code <= 67) || (code >= 80 && code <= 82)) return "🌧️ 雨";
        return "— 未知";
    }
}

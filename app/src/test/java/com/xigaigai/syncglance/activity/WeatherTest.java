package com.xigaigai.syncglance.activity;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class WeatherTest {
    @Test public void autoRefreshOnlyAfterOneHour() {
        long start = 10_000L;
        org.junit.Assert.assertTrue(Weather.autoDue(start, 0));
        org.junit.Assert.assertFalse(Weather.autoDue(start + 3_600_000, start));
        org.junit.Assert.assertTrue(Weather.autoDue(start + 3_600_001, start));
        org.junit.Assert.assertTrue(Weather.autoDue(start - 1, start));
    }

    @Test public void manualRefreshCooldown() {
        long start = 10_000L;
        assertEquals(0L, Weather.manualWait(start, 0));
        assertEquals(180_000L, Weather.manualWait(start, start));
        assertEquals(1L, Weather.manualWait(start + 179_999, start));
        assertEquals(0L, Weather.manualWait(start + 180_000, start));
        assertEquals(0L, Weather.manualWait(start - 1, start));
    }

    @Test public void recentLocationOnly() {
        org.junit.Assert.assertFalse(Weather.recent(-1));
        org.junit.Assert.assertTrue(Weather.recent(1800000));
        org.junit.Assert.assertFalse(Weather.recent(1800001));
    }

    @Test public void roundsBeforeSending() {
        assertEquals("-12.3", Weather.coordinate(-12.345));
        assertEquals("8.0", Weather.coordinate(7.99));
    }

    @Test public void rendersNightAndPrecipitation() {
        assertEquals("🌙 晴", Weather.condition(0, false));
        assertEquals("❄️ 雪", Weather.condition(86, true));
        assertEquals("⛈️ 雷雨", Weather.condition(95, true));
        assertEquals("— 未知", Weather.condition(-1, true));
    }
}

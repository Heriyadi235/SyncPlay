package com.xigaigai.syncglance.activity;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class WeatherTest {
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

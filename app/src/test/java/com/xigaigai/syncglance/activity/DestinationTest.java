package com.xigaigai.syncglance.activity;

import static org.junit.Assert.*;
import org.junit.Test;

public class DestinationTest {
    @Test public void coordinatesAndConversion() {
        assertEquals("androidamap://navi?sourceApplication=SyncPlay%20NXT&lat=1.2500000&lon=-2.5000000&dev=1&style=0",
                new Destination(1.25, -2.5).navigationUri());
    }

    @Test public void rejectOldOrInaccurateFix() {
        assertTrue(Destination.usable(50, 15000));
        assertFalse(Destination.usable(51, 100));
        assertFalse(Destination.usable(5, 15001));
        assertFalse(Destination.usable(0, 0));
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectCorruptLocation() { new Destination(Double.NaN, 0); }
}

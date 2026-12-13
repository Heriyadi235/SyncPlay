package com.xigaigai.syncglance.display;

import com.smartdevicelink.proxy.rpc.SetMediaClockTimer;
import com.smartdevicelink.proxy.rpc.enums.UpdateMode;
import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

public class ClockStateTest {
    @Test public void countdownRestoresDirectionAfterPauseAndReconnect() {
        ClockState clock = new ClockState();
        clock.change(0, 4, 0, "COUNTDOWN", 1000);
        clock.change(0, 0, 0, "PAUSE", 41000);
        assertFalse(clock.change(0, 0, 0, "PAUSE", 48000));
        List<SetMediaClockTimer> frozen = ClockRpc.commands(ClockPlanner.plan(clock.snapshot(60000)));
        assertEquals(2, frozen.size());
        assertEquals(UpdateMode.COUNTUP, frozen.get(0).getUpdateMode());
        assertEquals(UpdateMode.PAUSE, frozen.get(1).getUpdateMode());
        assertNull(frozen.get(1).getStartTime());
        assertNull(frozen.get(1).getEndTime());
        clock.change(0, 0, 0, "RESUME", 61000);
        ClockPlanner.Plan resumed = ClockPlanner.plan(clock.snapshot(62000));
        assertEquals(199, resumed.startSeconds);
        SetMediaClockTimer rpc = ClockRpc.commands(resumed).get(0);
        assertEquals(UpdateMode.COUNTDOWN, rpc.getUpdateMode());
        assertEquals(3, rpc.getStartTime().getMinutes().intValue());
        assertEquals(19, rpc.getStartTime().getSeconds().intValue());
        ClockPlanner.Plan restored = ClockPlanner.plan(clock.snapshot(67000));
        assertEquals(194, restored.startSeconds);
        assertEquals(resumed.fingerprint, restored.fingerprint);
    }

    @Test public void expiryFiresOnceAndHoldsZeroUntilCleared() {
        ClockState clock = new ClockState();
        clock.change(0, 0, 5, "COUNTDOWN", 1000);
        assertFalse(clock.takeExpiry(5999));
        assertTrue(clock.takeExpiry(6000));
        assertFalse(clock.takeExpiry(7000));
        assertEquals(0, ClockPlanner.plan(clock.snapshot(7000)).startSeconds);
        assertTrue(clock.active());
        clock.change(0, 0, 0, "CLEAR", 8000);
        assertFalse(clock.active());
    }

    @Test public void navigationEndsAndClockFallsBackToSongOrEmpty() {
        ClockState clock = new ClockState();
        ClockPlanner.Input in = clock.snapshot(1000);
        in.songPresent = true;
        in.songPlaying = true;
        in.songPosMs = 21000;
        in.etaText = "16:21";
        ClockPlanner.Plan eta = ClockPlanner.plan(in);
        assertEquals("16:21", eta.preview.displayText());
        assertEquals(2, ClockRpc.commands(eta).size());
        in.etaText = null;
        assertEquals(ClockPlanner.Source.SONG, ClockPlanner.plan(in).source);
        in.songPresent = false;
        assertEquals(UpdateMode.CLEAR, ClockRpc.commands(ClockPlanner.plan(in)).get(0).getUpdateMode());
    }

    @Test public void reentryDiscardsOnlyTimersPastFreshnessWindow() {
        ClockState clock = new ClockState();
        clock.change(0, 0, 0, "COUNTUP", 1000);
        long boundary = 1000 + 12 * 3600000L;
        assertFalse(clock.discardIfStale(boundary));
        assertTrue(clock.discardIfStale(boundary + 1));
        assertFalse(clock.active());
    }
}

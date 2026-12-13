package com.xigaigai.syncglance.service;

import org.junit.Test;
import static com.xigaigai.syncglance.service.NotificationCatcher.sessionRank;
import static org.junit.Assert.assertTrue;

public class MediaPriorityTest {
    @Test public void playingBeatsPausedEvenWhenPausedIsKnownAndCurrent() {
        assertTrue(sessionRank(true, false, false) > sessionRank(false, true, true));
    }

    @Test public void tieBreaksByKnownPlayerThenCurrentSession() {
        assertTrue(sessionRank(true, true, false) > sessionRank(true, false, true));
        assertTrue(sessionRank(true, true, true) > sessionRank(true, true, false));
    }
}

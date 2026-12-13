package com.xigaigai.syncglance.service;

import android.media.session.PlaybackState;
import org.junit.Test;
import static com.xigaigai.syncglance.service.NotificationCatcher.Playback.*;
import static com.xigaigai.syncglance.service.NotificationCatcher.resolvePlayback;
import static org.junit.Assert.assertEquals;

public class PlaybackTest {
    @Test public void playingAfterThirtySecondsStillPauses() {
        assertEquals(PLAYING, resolvePlayback(PlaybackState.STATE_PLAYING, false, 33711));
    }

    @Test public void pausedAfterOneMinuteStillResumes() {
        assertEquals(PAUSED, resolvePlayback(PlaybackState.STATE_PAUSED, true, 60000));
    }

    @Test public void missingSessionOrExpiredCacheHasNoDirection() {
        assertEquals(UNKNOWN, NotificationCatcher.playbackOf(null));
        assertEquals(UNKNOWN, resolvePlayback(null, true, 30001));
        assertEquals(UNKNOWN, resolvePlayback(null, false, -1));
        assertEquals(PLAYING, resolvePlayback(null, true, 200));
        assertEquals(PAUSED, resolvePlayback(null, false, 200));
    }
}

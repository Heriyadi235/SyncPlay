package com.xigaigai.syncglance.nav;

import static com.xigaigai.syncglance.nav.AmapRetryWindow.Trigger.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class AmapRetryWindowTest {
    private final AmapRetryWindow w = new AmapRetryWindow();

    @Test public void mergesPendingRetries() {
        assertTrue(w.wake(START, 0));
        w.schedule();
        assertFalse(w.wake(FOREGROUND, 62000));
        assertFalse(w.wake(START, 62000));
        assertTrue(w.wake(NOTIFICATION, 62001));
        assertFalse(w.consume());
        w.schedule();
        assertFalse(w.wake(NOTIFICATION, 62002));
        assertTrue(w.consume());
        assertFalse(w.consume());
    }

    @Test public void cooldownAndDedupe() {
        assertTrue(w.wake(FOREGROUND, 1));
        assertFalse(w.wake(FOREGROUND, 60000));
        assertTrue(w.wake(FOREGROUND, 60001));
        assertTrue(w.exhausted(80000));
        assertFalse(w.wake(FOREGROUND, 379999));
        assertTrue(w.wake(FOREGROUND, 380000));
        assertFalse(w.exhausted(390000));
        assertTrue(w.wake(USER, 390001));
        assertTrue(w.wake(NOTIFICATION, 390002));
        w.schedule();
        w.reset();
        assertFalse(w.consume());
        assertTrue(w.exhausted(400000));
    }
}

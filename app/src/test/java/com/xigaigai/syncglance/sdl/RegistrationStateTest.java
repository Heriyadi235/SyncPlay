package com.xigaigai.syncglance.sdl;

import org.junit.Test;
import static org.junit.Assert.*;
import static com.xigaigai.syncglance.sdl.RegistrationSession.State.*;

public class RegistrationStateTest {
    @Test public void earlyFullAndLateEventsCannotReopenSession() {
        RegistrationSession session = new RegistrationSession(1, 0);
        assertEquals(STARTING, session.state());
        session.focus(true, 1);
        assertTrue(session.managerStarted(2));
        assertEquals(FULL, session.state());
        session.focus(false, 3);
        session.focus(false, 4);
        assertEquals(SUSPENDED, session.state());
        session.focus(true, 5);
        assertEquals(FULL, session.state());
        session.unregistered("断开");
        session.unregistered("重复");
        session.focus(true, 6);
        assertFalse(session.managerStarted(7));
        assertEquals(UNREGISTERED, session.state());
        assertEquals("断开", session.exitReason());
        assertNotNull(session.close(8));
        assertNull(session.close(9));
        assertEquals(CLOSED, session.state());
        assertFalse(session.live());
    }

    @Test public void newRegistrationStartsWithoutFocus() {
        RegistrationSession session = new RegistrationSession(2, 10);
        assertTrue(session.managerStarted(11));
        session.focus(false, 12);
        assertEquals(REGISTERED, session.state());
        assertNull(session.exitReason());
        assertSame(PermissionProfile.UNKNOWN, session.permissions());
    }
}

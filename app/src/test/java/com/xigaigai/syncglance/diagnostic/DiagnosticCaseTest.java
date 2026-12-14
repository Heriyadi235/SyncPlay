package com.xigaigai.syncglance.diagnostic;

import com.smartdevicelink.proxy.rpc.Alert;
import com.smartdevicelink.proxy.rpc.SetMediaClockTimer;
import com.smartdevicelink.proxy.rpc.Show;
import com.smartdevicelink.proxy.rpc.SoftButton;
import java.util.HashSet;
import org.junit.Test;
import static org.junit.Assert.*;

public class DiagnosticCaseTest {
    @Test public void screensAlwaysMarkTestModeAndUseDedicatedButtons() {
        HashSet<Integer> ids = new HashSet<>();
        assertEquals(17, DiagnosticCase.values().length);
        for (DiagnosticCase c : DiagnosticCase.values()) {
            Show frame = c.screen(false);
            assertEquals("测试模式 " + c.name(), frame.getMainField1());
            assertEquals(frame.getMainField1(), c.screen(true).getMainField1());
            assertEquals(3, frame.getSoftButtons().size());
            for (SoftButton key : frame.getSoftButtons()) {
                assertTrue(key.getSoftButtonID() >= 12000);
                assertTrue(ids.add(key.getSoftButtonID()));
            }
        }
    }

    @Test public void clockTransitionsAndAlertParameters() {
        String[] expected = {"CLEAR", "COUNTUP", "PAUSE", "RESUME", "COUNTUP",
                "CLEAR COUNTDOWN", "COUNTUP COUNTDOWN", "COUNTUP PAUSE COUNTDOWN",
                "COUNTUP PAUSE CLEAR COUNTDOWN", "CLEAR COUNTDOWN", "CLEAR COUNTDOWN",
                "CLEAR COUNTDOWN", "CLEAR Alert", "Alert", "Alert", "Alert", "CLEAR COUNTDOWN Alert"};
        for (DiagnosticCase c : DiagnosticCase.values()) {
            StringBuilder sequence = new StringBuilder();
            for (int i = 0; i < c.size(); i++) {
                Object rpc = c.request(i);
                if (rpc instanceof Alert) {
                    Alert a = (Alert) rpc;
                    assertEquals(5000, a.getDuration().intValue());
                    assertEquals(c != DiagnosticCase.T13, a.getPlayTone());
                    assertEquals(c == DiagnosticCase.T15, a.getAlertText2() != null);
                    sequence.append(" Alert");
                } else {
                    SetMediaClockTimer clock = (SetMediaClockTimer) rpc;
                    String mode = clock.getUpdateMode().toString();
                    sequence.append(" ").append(mode);
                    assertEquals(mode.startsWith("COUNT"), clock.getStartTime() != null);
                    assertEquals(c == DiagnosticCase.T10 && mode.equals("COUNTDOWN"), clock.getEndTime() != null);
                    if ("COUNTDOWN".equals(mode)) {
                        assertEquals(c == DiagnosticCase.T11, clock.getAudioStreamingIndicator() == null);
                        assertEquals(c == DiagnosticCase.T17 ? 10 : 30, clock.getStartTime().getSeconds().intValue());
                    }
                }
            }
            assertEquals(c.name(), expected[c.ordinal()], sequence.toString().trim());
        }
    }
}

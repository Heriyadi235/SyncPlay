package com.xigaigai.syncglance.sdl;

import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;

public class PermissionSummaryTest {
    @Test public void displayExcludesUserDenialsAndKeepsOtherLevels() {
        PermissionProfile.Rule rule = new PermissionProfile.Rule(
                Arrays.asList("FULL", "LIMITED"), Collections.singleton("LIMITED"),
                Arrays.asList("speed", "vin", "rpm"), Collections.singleton("vin"));
        PermissionProfile profile = new PermissionProfile(Collections.singletonMap("GetVehicleData", rule));
        assertEquals(Collections.singleton("FULL"), rule.allowedLevels());
        assertEquals(Collections.singleton("LIMITED"), rule.deniedLevels());
        assertEquals(Arrays.asList("rpm", "speed"), new ArrayList<>(rule.allowedParameters()));
        assertEquals(Collections.singleton("vin"), rule.deniedParameters());
        assertEquals(PermissionProfile.Decision.USER_DISALLOWED, profile.check("GetVehicleData", "LIMITED"));
        assertEquals(PermissionProfile.Decision.HMI_RESTRICTED, profile.check("GetVehicleData", "BACKGROUND"));
        assertEquals(PermissionProfile.Decision.ALLOWED, profile.check("GetVehicleData", "FULL", "speed"));
        assertThrows(UnsupportedOperationException.class, () -> profile.rules().clear());
        assertThrows(UnsupportedOperationException.class, () -> rule.allowedParameters().clear());
    }

    @Test public void emptyGrantThenFull() {
        assertTrue(PermissionProfile.UNKNOWN.summary("FULL").contains("等待"));
        PermissionProfile empty = new PermissionProfile(Collections.singletonMap("ReadDID",
                new PermissionProfile.Rule(Collections.emptyList(), null, null, null)));
        assertTrue(empty.summary("FULL").contains("检查车机授权"));
        PermissionProfile granted = new PermissionProfile(Collections.singletonMap("GetVehicleData",
                new PermissionProfile.Rule(Arrays.asList("FULL","LIMITED"), null,
                        Collections.singletonList("speed"), Collections.singletonList("vin"))));
        assertTrue(granted.summary("FULL").contains("1 / 1"));
        assertTrue(granted.summary("NONE").contains("0 / 1"));
        assertTrue(granted.describeRules().contains("用户拒绝参数  [vin]"));
    }
}

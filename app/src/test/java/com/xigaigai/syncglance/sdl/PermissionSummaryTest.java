package com.xigaigai.syncglance.sdl;

import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;

public class PermissionSummaryTest {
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

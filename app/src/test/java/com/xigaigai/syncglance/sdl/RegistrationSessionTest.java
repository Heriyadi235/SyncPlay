package com.xigaigai.syncglance.sdl;

import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;
import static com.xigaigai.syncglance.sdl.PermissionProfile.Decision.*;

public class RegistrationSessionTest {
    private static final List<String> FULL_ONLY = Collections.singletonList("FULL");

    private PermissionProfile profile(PermissionProfile.Rule rule) {
        return new PermissionProfile(Collections.singletonMap("TestRpc", rule));
    }

    @Test public void userDenialAndParameterScope() {
        List<String> allowed = new ArrayList<>(Arrays.asList("speed", "rpm", "vin"));
        PermissionProfile p = profile(new PermissionProfile.Rule(FULL_ONLY, null, allowed,
                Collections.singletonList("vin")));
        allowed.clear();
        assertEquals(ALLOWED, p.check("TestRpc", "FULL", "speed", "rpm"));
        assertEquals(USER_DISALLOWED, p.check("TestRpc", "FULL", "speed", "vin"));
        assertEquals(POLICY_DISALLOWED, p.check("TestRpc", "FULL", "speed", "other"));
        assertEquals(HMI_RESTRICTED, p.check("TestRpc", "LIMITED"));
        assertEquals(UNKNOWN, p.check("Other", "FULL"));
    }

    @Test public void emptyParameterListIsNotBlanketDenialOrGrant() {
        PermissionProfile p = profile(new PermissionProfile.Rule(FULL_ONLY, null, Collections.emptyList(), null));
        assertEquals(ALLOWED, p.check("TestRpc", "FULL"));
        assertEquals(UNKNOWN, p.check("TestRpc", "FULL", "speed"));
        assertEquals(USER_DISALLOWED, profile(new PermissionProfile.Rule(FULL_ONLY, FULL_ONLY, null, null))
                .check("TestRpc", "FULL"));
    }

    @Test public void permissionsBeforeRegistrationAndRevocation() {
        RegistrationSession s = new RegistrationSession(1, 0);
        s.permissionsChanged(profile(new PermissionProfile.Rule(FULL_ONLY, null, null, null)));
        s.languageChanged("ZH_CN", null);
        s.registered("SUCCESS", "EN_US", "ZH_CN", HeadUnitProfile.UNKNOWN);
        assertEquals("ZH_CN", s.language());
        assertEquals(ALLOWED, s.permissions().check("TestRpc", "FULL"));
        s.permissionsChanged(profile(new PermissionProfile.Rule(Collections.emptySet(), null, null, null)));
        assertEquals(POLICY_DISALLOWED, s.permissions().check("TestRpc", "FULL"));
        s.trace.close(80);
        s.hashChanged(true);
        assertFalse(s.hashSeen());
        assertEquals(UNKNOWN, new RegistrationSession(2, 81).permissions().check("TestRpc", "FULL"));
    }

    @Test public void capabilitiesAreIndependentOfScreenLayout() {
        HeadUnitProfile profile = new HeadUnitProfile("2.0", "MFD4", false, Collections.singleton("OK"),
                Collections.singletonMap("mainField1", 40), Collections.singleton("CLOCK3"));
        assertTrue(profile.maySubscribe("OK"));
        assertFalse(profile.maySubscribe("TUNEUP"));
        assertTrue(HeadUnitProfile.UNKNOWN.maySubscribe("OK"));
        assertEquals(Integer.valueOf(40), profile.fieldWidths.get("mainField1"));
    }
    @Test public void vehicleHmiDoesNotGrantDisplayAccess() {
        RegistrationSession session = new RegistrationSession(7,0);
        session.focus("BACKGROUND",1);
        assertFalse(session.vehiclesReady());
        session.managerStarted(2);
        assertTrue(session.vehiclesReady());
        assertNotEquals(RegistrationSession.State.FULL,session.state());
        session.focus("LIMITED",3);
        assertTrue(session.vehiclesReady());
        session.focus("NONE",4);
        assertFalse(session.vehiclesReady());
        session.close(5);
        session.focus("FULL",6);
        assertFalse(session.vehiclesReady());
    }

    @Test public void vehicleGrantIsScopedToFunctionLevelAndParameter() {
        Map<String,PermissionProfile.Rule> rules = new HashMap<>();
        for (String name : Arrays.asList("GetVehicleData","SubscribeVehicleData","OnVehicleData","Show"))
            rules.put(name,new PermissionProfile.Rule(Collections.singleton("BACKGROUND"),null,
                    Collections.singleton("rpm"),null));
        rules.put("UnsubscribeVehicleData",new PermissionProfile.Rule(FULL_ONLY,null,Collections.singleton("rpm"),null));
        PermissionProfile p = new PermissionProfile(rules);
        assertEquals(ALLOWED,p.vehicle("GetVehicleData","BACKGROUND","rpm"));
        assertEquals(POLICY_DISALLOWED,p.vehicle("GetVehicleData","BACKGROUND","speed"));
        assertEquals(HMI_RESTRICTED,p.vehicle("SubscribeVehicleData","BACKGROUND","rpm"));
        assertEquals(POLICY_DISALLOWED,p.vehicle("Show","BACKGROUND","rpm"));
        assertFalse(p.permits("Show",false));
        assertEquals(UNKNOWN,p.vehicle("ReadDID","BACKGROUND",null));
    }
}

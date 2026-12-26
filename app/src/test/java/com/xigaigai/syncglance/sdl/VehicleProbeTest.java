package com.xigaigai.syncglance.sdl;

import com.smartdevicelink.proxy.rpc.*;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class VehicleProbeTest {
    @Test public void focusPresetsRequestOnlyTheSelectedDid() {
        Set<Integer> seen = new HashSet<>();
        for (FocusDid preset : FocusDid.values()) {
            ReadDID read = (ReadDID) VehicleProbe.DID.request(preset.ecu, preset.did);
            assertEquals(Integer.valueOf("BCM".equals(preset.module) ? 0x726 : 0x7E0), read.getEcuName());
            int code = Integer.parseInt(preset.did, 16);
            assertTrue(seen.add(code));
            assertEquals(Collections.singletonList(code), read.getDidLocation());
        }
        assertEquals("F40C", FocusDid.values()[0].did);
    }
    @Test public void tirePressureUsesBcmInWheelOrder() {
        FocusDid[] wheels = {FocusDid.FRONT_LEFT, FocusDid.FRONT_RIGHT, FocusDid.REAR_RIGHT, FocusDid.REAR_LEFT};
        for (int i = 0; i < wheels.length; i++) {
            assertEquals("BCM", wheels[i].module);
            assertEquals("726", wheels[i].ecu);
            assertEquals(0x2813 + i, Integer.parseInt(wheels[i].did, 16));
        }
    }
    @Test public void navigationFitsAuditedAppLinkCoreFields() {
        for (VehicleProbe step : VehicleProbe.values()) {
            if (!"ShowConstantTBT".equals(step.rpc)) continue;
            ShowConstantTbt msg = (ShowConstantTbt) step.request("", "");
            assertNull(msg.getTimeToDestination());
            assertNull(msg.getTurnIcon());
            assertNull(msg.getNextTurnIcon());
            if (step == VehicleProbe.COMPLETE) {
                assertEquals(Boolean.TRUE, msg.getManeuverComplete());
                assertNull(msg.getNavigationText1());
                assertNull(msg.getDistanceToManeuver());
                continue;
            }
            assertNull(msg.getManeuverComplete());
            assertEquals("前方右转", msg.getNavigationText1());
            assertEquals("测试路", msg.getNavigationText2());
            assertEquals(step == VehicleProbe.SHOW ? null : "16:25", msg.getEta());
            assertEquals(step == VehicleProbe.SHOW ? null : "5 km", msg.getTotalDistance());
            if (step == VehicleProbe.SHOW || step == VehicleProbe.ETA) {
                assertNull(msg.getDistanceToManeuver());
                assertNull(msg.getDistanceToManeuverScale());
            } else {
                assertEquals(1000.5d, msg.getDistanceToManeuverScale(), 0);
                assertEquals(step == VehicleProbe.FAR ? 800.5d : 200.5d, msg.getDistanceToManeuver(), 0);
            }
            if (step == VehicleProbe.KEYS) {
                assertEquals(1, msg.getSoftButtons().size());
                assertEquals(Integer.valueOf(VehicleProbe.TBT_TEST_KEY), msg.getSoftButtons().get(0).getSoftButtonID());
            } else assertNull(msg.getSoftButtons());
        }
    }
    @Test public void exactRpcNames() {
        for (VehicleProbe p : VehicleProbe.values()) {
            assertEquals(p.rpc, p.request("0x0123", "abcd").getFunctionName());
            assertFalse(p.allowed(PermissionProfile.UNKNOWN));
        }
    }
    @Test public void permissionIsPerField() {
        PermissionProfile profile = new PermissionProfile(Collections.singletonMap("GetVehicleData",
                new PermissionProfile.Rule(Collections.singleton("FULL"), null, Collections.singleton("speed"), null)));
        assertTrue(VehicleProbe.SPEED.allowed(profile));
        assertFalse(VehicleProbe.VIN.allowed(profile));
        assertFalse(VehicleProbe.DID.allowed(profile));
        GetVehicleData request = (GetVehicleData) VehicleProbe.SPEED.request("", "");
        assertEquals(Boolean.TRUE, request.getSpeed());
        assertNull(request.getVin());
    }
    @Test public void readOneIdentifier() {
        ReadDID read = (ReadDID) VehicleProbe.DID.request("0x0123", "abcd");
        assertEquals(Integer.valueOf(0x123), read.getEcuName());
        assertEquals(Collections.singletonList(0xabcd), read.getDidLocation());
        for (String bad : Arrays.asList("", "-1", "10000", "0x", "1,2", "0xFFFF1")) {
            try { VehicleProbe.hex(bad); fail(bad); } catch (IllegalArgumentException expected) { }
        }
    }
    @Test public void missingIsNotZero() {
        GetVehicleDataResponse reply = new GetVehicleDataResponse();
        reply.setSuccess(true);
        reply.setResultCode(com.smartdevicelink.proxy.rpc.enums.Result.SUCCESS);
        assertTrue(VehicleProbe.RPM.describe(reply).contains("未返回"));
        reply.setRpm(0);
        assertTrue(VehicleProbe.RPM.describe(reply).endsWith("= 0"));
        reply.setVin("ABCDEF1234");
        assertTrue(VehicleProbe.VIN.describe(reply).contains("ABCDEF1234"));
        reply.setInfo("test detail");
        assertTrue(VehicleProbe.VIN.describe(reply).contains("test detail"));
    }
}

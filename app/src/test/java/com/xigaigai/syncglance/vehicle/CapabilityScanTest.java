package com.xigaigai.syncglance.vehicle;

import com.smartdevicelink.proxy.*;
import com.smartdevicelink.proxy.rpc.*;
import com.smartdevicelink.proxy.rpc.enums.*;
import com.xigaigai.syncglance.sdl.PermissionProfile;
import java.util.*;
import org.junit.*;
import static org.junit.Assert.*;
import static com.xigaigai.syncglance.vehicle.VehicleScheduler.MS;
import static com.xigaigai.syncglance.vehicle.VehicleSchedulerTest.ok;

public class CapabilityScanTest {
    final VehicleScheduler scheduler = new VehicleScheduler(new VehicleStream(System::nanoTime,()->{}),v->v);
    VehicleProfile profile;
    PermissionProfile grants;
    @Before public void setup() throws Exception {
        profile = VehicleProfileTest.read("default",null);
        Map<String,PermissionProfile.Rule> rules = new HashMap<>();
        for (String rpc : Arrays.asList("GetVehicleData","SubscribeVehicleData","UnsubscribeVehicleData","OnVehicleData"))
            rules.put(rpc,new PermissionProfile.Rule(Collections.singleton("FULL"),null,
                    Collections.singleton("rpm"),null));
        grants = new PermissionProfile(rules);
    }
    private CapabilityScan scan(VehicleData.ScanMode mode) {
        return new CapabilityScan(mode,profile,PowerState.ACCESSORY,PowerState.UNKNOWN);
    }
    @Test public void onlyAllowedAndPreserveZero() {
        CapabilityScan scan = scan(VehicleData.ScanMode.GET);
        RPCRequest request = scan.next(0,grants,scheduler);
        assertTrue(((GetVehicleData)request).getRpm());
        scan.finish(request,ok(new GetVehicleDataResponse().setRpm(0)),MS);
        assertNull(scan.next(500*MS,grants,scheduler));
        assertTrue(scan.done);
        assertEquals(36,scan.rows.size());
        com.google.gson.JsonObject report = com.google.gson.JsonParser.parseString(scan.export(PowerState.UNKNOWN)).getAsJsonObject();
        assertEquals(1,report.get("attempts").getAsInt());
        assertEquals(1,report.get("validValues").getAsInt());
        assertEquals("ACCESSORY",report.get("testState").getAsString());
        assertTrue(scan.status().contains("VALID  0"));
        assertTrue(scan.status().contains("POLICY_DISALLOWED"));
        assertEquals("MISSING",CapabilityScan.classify("rpm",null));
        assertEquals("INVALID",CapabilityScan.classify("rpm",-1));
    }
    @Test public void cancelReleasesAcceptedSubscription() {
        CapabilityScan s = scan(VehicleData.ScanMode.SUBSCRIBE);
        RPCRequest req = s.next(0,grants,scheduler);
        VehicleDataResult result = new VehicleDataResult().setResultCode(VehicleDataResultCode.SUCCESS);
        s.finish(req,ok(new SubscribeVehicleDataResponse().setRpm(result)),MS);
        assertNull(s.next(300*MS,grants,scheduler));
        s.cancelled = true;
        RPCRequest release = s.next(301*MS,grants,scheduler);
        assertTrue(release instanceof UnsubscribeVehicleData);
        s.finish(release,ok(new UnsubscribeVehicleDataResponse().setRpm(result)),302*MS);
        assertNull(s.next(700*MS,grants,scheduler));
        assertTrue(s.done);
    }
    @Test public void noDidOnUnknownModel() {
        CapabilityScan s = scan(VehicleData.ScanMode.DID);
        assertNull(s.next(0,grants,scheduler));
        assertTrue(s.done);
    }
}

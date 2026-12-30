package com.xigaigai.syncglance.vehicle;

import com.smartdevicelink.proxy.*;
import com.smartdevicelink.proxy.rpc.*;
import com.smartdevicelink.proxy.rpc.enums.*;
import com.xigaigai.syncglance.sdl.PermissionProfile;
import com.xigaigai.syncglance.vehicle.api.VehicleDataProvider.*;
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
        scheduler.stream.connect(VehicleStreamTest.ready("scan"),0);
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
    @Test public void batchRunsSingleControlsThenMatchesUnorderedResults() throws Exception {
        VehicleProfile focus = VehicleProfileTest.read("ford-focus-c346a",profile);
        DidBenchmark batch = new DidBenchmark(focus,Arrays.asList("coolantTemperature","engineLoad"),1);
        CapabilityScan scan = new CapabilityScan(VehicleData.ScanMode.BATCH,focus,PowerState.ENGINE_RUNNING,PowerState.UNKNOWN);
        scan.benchmark(batch);
        grants = new PermissionProfile(Collections.singletonMap("ReadDID",
                new PermissionProfile.Rule(Collections.singleton("FULL"),null,null,null)));
        int[] addresses = {0x038F,0xF404};
        for (int i=0;i<2;i++) {
            ReadDID req = (ReadDID)scan.next(i*500*MS,grants,scheduler);
            assertEquals(Collections.singletonList(addresses[i]),req.getDidLocation());
            scan.finish(req,ok(new ReadDIDResponse().setDidResult(Collections.singletonList(
                    VehicleProfileTest.did(addresses[i],i==0?"124B":"80")))),(i*500+100)*MS);
        }
        assertNull(scan.next(999*MS,grants,scheduler));
        ReadDID req = (ReadDID)scan.next(1000*MS,grants,scheduler);
        assertEquals(Arrays.asList(0x038F,0xF404),req.getDidLocation());
        scan.finish(req,ok(new ReadDIDResponse().setDidResult(Arrays.asList(
                VehicleProfileTest.did(0xF404,"80"),VehicleProfileTest.did(0x038F,"124B")))),1300*MS);
        assertNull(scan.next(1500*MS,grants,scheduler));
        assertTrue(scan.done);
        assertEquals(2,batch.summary().getAsJsonObject("2").get("validItems").getAsInt());
        assertEquals(300,batch.summary().getAsJsonObject("2").get("p95Ms").getAsInt());
        assertTrue(batch.verified.contains(Arrays.asList("coolantTemperature","engineLoad")));
        assertTrue(scan.export(PowerState.UNKNOWN).contains("batchStatistics"));
    }
    @Test public void partialAndDuplicateAreNotComplete() throws Exception {
        VehicleProfile focus = VehicleProfileTest.read("ford-focus-c346a",profile);
        DidBenchmark b = new DidBenchmark(focus,Arrays.asList("tirePressure.fl","tirePressure.fr"),1);
        DIDResult left = VehicleProfileTest.did(0x2813,"0291");
        com.google.gson.JsonObject row = new com.google.gson.JsonObject();
        DIDResult busy = VehicleProfileTest.did(0x2814,"").setResultCode(
                com.smartdevicelink.proxy.rpc.enums.VehicleDataResultCode.IGNORED);
        assertTrue(b.result(2,ok(new ReadDIDResponse().setDidResult(Arrays.asList(busy,left))),
                row,0,MS).endsWith("1/2"));
        assertEquals("IGNORED",row.getAsJsonObject("fields").getAsJsonObject("tirePressure.fr")
                .get("status").getAsString());
        assertTrue(b.verified.isEmpty());
        assertTrue(b.result(2,ok(new ReadDIDResponse().setDidResult(Arrays.asList(left,left))),
                new com.google.gson.JsonObject(),0,MS).endsWith("0/2"));
        assertTrue(b.result(2,ok(new ReadDIDResponse().setDidResult(Collections.singletonList(left))),
                new com.google.gson.JsonObject(),0,MS).endsWith("1/2"));
    }
    @Test(expected=IllegalArgumentException.class) public void rejectsMixedEcu() throws Exception {
        new DidBenchmark(VehicleProfileTest.read("ford-focus-c346a",profile),
                Arrays.asList("coolantTemperature","tirePressure.fr"),1);
    }
    @Test public void noDidOnUnknownModel() {
        CapabilityScan s = scan(VehicleData.ScanMode.DID);
        assertNull(s.next(0,grants,scheduler));
        assertTrue(s.done);
    }
    @Test public void scanUsesActualLevelNotDisplayPermission() {
        scheduler.stream.connect(new Session(
                "scan",null,"BACKGROUND",Connection.READY,
                Reason.OK,0,0),0);
        CapabilityScan denied = scan(VehicleData.ScanMode.GET);
        assertNull(denied.next(0,grants,scheduler));
        assertTrue(denied.status().contains("HMI_RESTRICTED"));
        PermissionProfile allowed = new PermissionProfile(Collections.singletonMap("GetVehicleData",
                new PermissionProfile.Rule(Collections.singleton("BACKGROUND"),null,Collections.singleton("rpm"),null)));
        assertTrue(scan(VehicleData.ScanMode.GET).next(0,allowed,scheduler) instanceof GetVehicleData);
    }
}

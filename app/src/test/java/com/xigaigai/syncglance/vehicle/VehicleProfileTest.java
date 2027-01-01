package com.xigaigai.syncglance.vehicle;

import com.smartdevicelink.proxy.rpc.*;
import com.smartdevicelink.proxy.rpc.enums.VehicleDataResultCode;
import org.junit.Test;
import com.xigaigai.syncglance.vehicle.api.Catalog;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import static org.junit.Assert.*;

public class VehicleProfileTest {
    @Test public void focusSamplingPeriodsFollowCatalogWithoutEnablingCandidates() throws Exception {
        VehicleProfile base = read("default",null);
        VehicleProfile focus = read("ford-focus-c346a",base);
        VehicleProfile probe = read("probes/focus",base);
        List<String> fast = Arrays.asList("shortTrim","longTrim","absoluteLoad","lambdaB1","pedalD",
                "maf","throttlePct","relativeThrottle","steerTorque","steerAngle","steerActual");
        VehicleProfile applied = focus.apply(probe,new HashSet<>(fast));
        for (String id : fast) {
            assertFalse(id,focus.routes.containsKey(id));
            long expected = Arrays.asList("shortTrim","longTrim","lambdaB1","maf","throttlePct","relativeThrottle")
                    .contains(id) ? 500 : 1000;
            assertEquals(id,expected,Catalog.FIELDS.get(id).periodMs);
            assertEquals(id,expected == 500 ? 5000 : 3000,Catalog.FIELDS.get(id).expiresMs);
            assertEquals(id,expected,applied.routes.get(id).period);
        }
        for (String id : Arrays.asList("coolantObd","oilTempObd"))
            assertEquals(id,5000,probe.routes.get(id).period);
        assertEquals(2000,probe.routes.get("catalyst").period);
        for (String id : Arrays.asList("moduleVoltage","bcmVoltage","batteryCurrent"))
            assertEquals(id,3000,probe.routes.get(id).period);
        assertEquals(30000,focus.routes.get("tirePressure.fl").period);
    }

    @Test public void offlineTelemetryMatchesModelAndNeverEnablesLiveRoutes() throws Exception {
        VehicleProfile base = read("default",null);
        VehicleProfile focus = read("ford-focus-c346a",base);
        VehicleProfile probe = read("probes/focus",base);
        Set<String> saved = new HashSet<>(Arrays.asList("bcmVoltage","maf","removedField"));
        for (String manual : Arrays.asList("","focus")) {
            VehicleProfile offline = VehicleData.OfflineOptions.resolve(manual,"focus",base,focus,probe,saved);
            Set<String> options = offline.routes.keySet();
            assertEquals("ReadDID · ECU 726 / DID 402A",offline.routes.get("bcmVoltage").describe("bcmVoltage"));
            assertEquals("SubscribeVehicleData · rpm\nGetVehicleData · rpm",offline.routes.get("rpm").describe("rpm"));
            assertTrue(options.containsAll(Arrays.asList("bcmVoltage","maf","tirePressure.fl")));
            assertFalse(options.contains("removedField"));
            assertFalse(options.contains("lambdaB1"));
        }
        assertFalse(focus.routes.containsKey("bcmVoltage"));
        assertSame(base,VehicleData.OfflineOptions.resolve("kuga","focus",base,focus,probe,saved));
        assertSame(base,VehicleData.OfflineOptions.resolve("","unknown",base,base,null,saved));
        assertSame(focus,VehicleData.OfflineOptions.resolve("","focus",base,focus,probe,Collections.emptySet()));
    }

    static VehicleProfile read(String name, VehicleProfile base) throws Exception {
        try (Reader r = Files.newBufferedReader(Paths.get("src/main/assets/vehicles",name + ".json"))) {
            return new VehicleProfile(r, base);
        }
    }
    static DIDResult did(int id, String data) {
        return new DIDResult().setDidLocation(id).setResultCode(VehicleDataResultCode.SUCCESS).setData(data);
    }
    @Test public void selectAndDecode() throws Exception {
        VehicleProfile base = read("default",null), focus = read("ford-focus-c346a",base);
        List<VehicleProfile> all = Arrays.asList(base,focus);
        assertSame(base,VehicleProfile.select(all,"Ford",null,null));
        assertSame(base,VehicleProfile.select(all,"Ford","EDGE","2015"));
        assertSame(focus,VehicleProfile.select(all,"Ford","C346A FOCUS CHINA   ","2015"));
        assertNull(base.routes.get("speed").did);
        assertNotNull(focus.routes.get("vin"));
        Set<String> nativeIds = new TreeSet<>();
        focus.routes.forEach((id,route) -> {
            if (route.sources.contains(VehicleProfile.Path.GET) || route.sources.contains(VehicleProfile.Path.SUBSCRIBE))
                nativeIds.add(id);
        });
        assertEquals(new TreeSet<>(Arrays.asList("vin","odometer","speed","rpm","externalTemperature")),nativeIds);
        assertEquals(100d,focus.routes.get("engineLoad").did.decode(did(0xF404,"FF")),0);
        assertEquals(14,focus.routes.size());
        assertEquals(9,focus.routes.values().stream().filter(r -> r.did != null).count());
        assertTrue(focus.requireRunning);
        for (String model : Arrays.asList("focus","mondeo","kuga")) {
            VehicleProfile probe = read("probes/"+model,base);
            long expected = model.equals("focus") ? 56 : model.equals("mondeo") ? 54 : 58;
            assertEquals(expected,probe.routes.values().stream().filter(route -> route.did != null).count());
            assertEquals(model.equals("kuga"),probe.routes.containsKey("boosterPressure"));
            assertEquals(!model.equals("focus"),probe.routes.containsKey("hybridSoc"));
            assertFalse(focus.routes.containsKey("fuelRate"));
            VehicleProfile applied = focus.apply(probe,new HashSet<>(Arrays.asList("fuelRate","pid00","rpm")));
            assertNotNull(applied.routes.get("fuelRate"));
            assertNull(applied.routes.get("rpm").did);
            assertFalse(applied.routes.containsKey("pid00"));
        }
        VehicleProfile candidates = read("probes/focus",base);
        assertEquals(5d,candidates.routes.get("fuelRate").did.decode(did(0xF45E,"0064")),0);
        assertEquals(-5d,candidates.routes.get("engineTorquePercent").did.decode(did(0xF462,"78")),0);
        DidProfile coolant = focus.routes.get("coolantTemperature").did;
        assertEquals(73.171875,coolant.decode(did(0x38f,"124B")),0);
        assertEquals(-1d,coolant.decode(did(0x38f,"FFC0")),0);
        DidProfile fr = focus.routes.get("tirePressure.fr").did;
        assertEquals(0x726,fr.ecu);
        assertEquals(226.49,fr.decode(did(0x2814,"0291")),0.02);
        assertNull(fr.decode(did(0x2813,"0291")));
        assertNull(fr.decode(did(0x2814,"ffff")));
        assertNull(fr.decode(did(0x2814,"0291").setResultCode(VehicleDataResultCode.INVALID_ID)));
        assertFalse(VehicleSignals.valid("tirePressure.fr",fr.decode(did(0x2814,"2814"))));
    }
    private static void sample(VehicleProfile p, String id, int ecu, int code, String raw, double expected) {
        DidProfile route = p.routes.get(id).did;
        assertEquals(id,ecu,route.ecu);
        Double value = route.decode(did(code,raw));
        assertNotNull(id,value);
        assertEquals(id,expected,value,0.001);
        assertTrue(id,VehicleSignals.valid(id,value));
    }
    @Test public void probeSourcesAndUnits() throws Exception {
        VehicleProfile base = read("default",null);
        for (String model : Arrays.asList("focus","mondeo","kuga")) {
            VehicleProfile p = read("probes/"+model,base);
            assertEquals(Collections.singletonList(VehicleProfile.Path.GET),p.routes.get("odometer").sources);
            Set<Integer> removed = new HashSet<>(Arrays.asList(0x404C,0x4027,0xF400,0xF420,0xF440));
            Set<String> addresses = new HashSet<>();
            for (VehicleProfile.Route r : p.routes.values()) if (r.did != null) {
                assertFalse(removed.contains(r.did.did));
                assertTrue(addresses.add(r.did.ecu+"/"+r.did.did));
            }
            sample(p,"cabinTemp",0x726,0xDD04,"A8",21);
            assertNull(p.routes.get("cabinTemp").did.decode(did(0xDD04,"FF")));
            sample(p,"bcmVoltage",0x726,0x402A,"80",12.4);
            sample(p,"batteryCurrent",0x726,0x4090,"1F40",-11.7);
            sample(p,"pedal032b",0x7E0,0x032B,"64",50);
            sample(p,"accPedalPosition",0x7E0,0x09D4,"32",25);
            sample(p,"fanTarget",0x7E0,0x03B9,"3333",40);
            sample(p,"fanRpm",0x7E0,0x099F,"1770",1500);
            sample(p,"grillePosition",0x7E0,0x0580,"FF",100);
            sample(p,"baro0353",0x7E0,0x0353,"0190",99.989);
            assertFalse(VehicleSignals.valid("fanTarget",150d));
            assertFalse(VehicleSignals.valid("pedal032b",101d));
            assertFalse(VehicleSignals.valid("baro0353",0d));
            VehicleProfile applied = base.apply(p,new HashSet<>(Arrays.asList(
                    "clusterDistance","batteryAge","accPedalPosition","pedal032b")));
            assertEquals(1,base.maxDidBatch);
            assertEquals(5,applied.maxDidBatch);
            assertFalse(applied.routes.containsKey("clusterDistance"));
            assertFalse(applied.routes.containsKey("batteryAge"));
            assertEquals(0x032B,applied.routes.get("pedal032b").did.did);
            assertEquals(0x09D4,applied.routes.get("accPedalPosition").did.did);
        }
    }
    @Test public void readNative() {
        assertEquals(0d,VehicleSignals.read(new GetVehicleDataResponse().setRpm(0),"rpm"));
        assertEquals(-8.5,VehicleSignals.read(new OnVehicleData().setExternalTemperature(-8.5),"externalTemperature"));
        assertNull(VehicleSignals.read(new OnVehicleData(),"speed"));
        assertFalse(VehicleSignals.valid("fuelLevel",106d));
    }
}

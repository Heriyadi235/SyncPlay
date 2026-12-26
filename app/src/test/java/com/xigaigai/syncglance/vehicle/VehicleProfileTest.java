package com.xigaigai.syncglance.vehicle;

import com.smartdevicelink.proxy.rpc.*;
import com.smartdevicelink.proxy.rpc.enums.VehicleDataResultCode;
import org.junit.Test;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import static org.junit.Assert.*;

public class VehicleProfileTest {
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
        assertEquals(5d,focus.routes.get("fuelRate").did.decode(did(0xF45E,"0064")),0);
        assertEquals(-5d,focus.routes.get("engineTorquePercent").did.decode(did(0xF462,"78")),0);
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
    @Test public void readNative() {
        assertEquals(0d,VehicleSignals.read(new GetVehicleDataResponse().setRpm(0),"rpm"));
        assertEquals(-8.5,VehicleSignals.read(new OnVehicleData().setExternalTemperature(-8.5),"externalTemperature"));
        assertNull(VehicleSignals.read(new OnVehicleData(),"speed"));
        assertFalse(VehicleSignals.valid("fuelLevel",106d));
    }
}

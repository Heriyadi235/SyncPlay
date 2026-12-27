package com.xigaigai.syncglance.activity;

import com.xigaigai.syncglance.R;
import com.xigaigai.syncglance.vehicle.VehicleData;
import com.xigaigai.syncglance.vehicle.api.VehicleDataProvider.*;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class TelemetryLogTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();
    private final Session session = new Session("a", "", "FULL", Connection.READY, Reason.OK, 0, 0);

    private Event sample(String id, double value) {
        Sample sample = new Sample("a", id, value, 500000000, Source.QUERY);
        FieldState state = new FieldState(Capability.AVAILABLE, Quality.VALID, Reason.OK, sample);
        return new Event(session, 1, sample.elapsedNanos, Kind.SAMPLE, id, state, null);
    }

    @Test public void recordsOnlyRealSelectedSamples() throws Exception {
        try (TelemetryLog log = new TelemetryLog(folder.getRoot(), "a", 0)) {
            log.append(sample("odometer", 55));
            assertEquals(0, TelemetryLog.list(folder.getRoot()).length);
            log.append(sample("speed", 0));
            log.append(sample("rpm", 850));
            assertEquals(2, log.count);
            assertFalse(log.accepts(new Session("b", "", "FULL", Connection.READY, Reason.OK, 0, 0)));
            assertFalse(log.accepts(new Session("a", "", "NONE", Connection.DISCONNECTED, Reason.OFFLINE, 0, 0)));
        }
        String text = TelemetryLog.read(TelemetryLog.list(folder.getRoot())[0], false);
        assertTrue(text.contains("0.500000000 s"));
        assertTrue(text.contains("0.0 km/h"));
        assertTrue(text.contains("850.0 rpm"));
    }

    @Test public void retainsTenAndBoundsPreview() throws Exception {
        for (int i = 0; i < 11; i++) {
            try (TelemetryLog log = new TelemetryLog(folder.getRoot(), "a", 0)) {
                for (int j = 0; j < 101; j++) log.append(sample("speed", j));
            }
        }
        java.io.File[] files = TelemetryLog.list(folder.getRoot());
        assertEquals(10, files.length);
        assertEquals(100, TelemetryLog.read(files[0], false).split("\n").length);
    }

    @Test public void profileFiltersSelection() {
        assertEquals(java.util.Collections.singleton("rpm"),TelemetryFields.supported(
                java.util.Arrays.asList("gear","rpm"),java.util.Collections.singleton("rpm")));
    }

    @Test public void selectionFiltersIdentityAndPreservesCadence() throws Exception {
        java.util.Set<String> ids = TelemetryFields.select(java.util.Arrays.asList("speed", "vin", "odometer", "unknown"));
        assertEquals(2, ids.size());
        assertTrue(TelemetryFields.periods(ids).get(500L).contains("speed"));
        assertTrue(TelemetryFields.periods(ids).get(60000L).contains("odometer"));
        try (TelemetryLog log = new TelemetryLog(folder.getRoot(), "a", 0)) {
            log.select(ids);
            log.append(sample("odometer", 55));
            log.append(sample("rpm", 1000));
            log.select(java.util.Collections.singleton("prndl"));
            log.append(sample("speed", 60));
            Sample gear = new Sample("a", "prndl", "DRIVE", 800000000L, Source.QUERY);
            log.append(new Event(session, 2, gear.elapsedNanos, Kind.SAMPLE, "prndl",
                    new FieldState(Capability.AVAILABLE, Quality.VALID, Reason.OK, gear), null));
            assertEquals(2, log.count);
        }
        String text = TelemetryLog.read(TelemetryLog.list(folder.getRoot())[0], false);
        assertTrue(text.contains("累计里程"));
        assertTrue(text.contains("DRIVE"));
    }

    @Test public void staleIsNotCurrent() {
        Sample last = sample("speed", 35).state.last;
        assertNull(VehiclePanel.value(new FieldState(Capability.AVAILABLE, Quality.STALE, Reason.EXPIRED, last)));
    }
}

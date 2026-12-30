package com.xigaigai.syncglance.activity;

import com.xigaigai.syncglance.vehicle.api.VehicleDataProvider.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class VehicleStatusTest {
    private Session session(String hmi, Connection state, Reason reason, Reason preflight) {
        return new Session("s", null, hmi, state, reason, 0, 0, preflight);
    }

    @Test public void benchFailureSurvivesFocusChanges() {
        for (String level : new String[]{"FULL", "LIMITED", "BACKGROUND", "NONE"}) {
            Session s = session(level, level.equals("NONE") ? Connection.SUSPENDED : Connection.READY,
                    Reason.FOCUS, Reason.DATA_UNAVAILABLE);
            assertEquals("车辆数据不可用，本次连接已暂停采集", VehicleStatus.problem(s, false));
        }
    }

    @Test public void backgroundRequiresSuccessfulPreflightAndAuthorization() {
        for (String level : new String[]{"FULL", "LIMITED", "BACKGROUND"}) {
            assertEquals("", VehicleStatus.problem(session(level, Connection.READY, Reason.OK, Reason.OK), false));
            for (Reason reason : new Reason[]{Reason.PERMISSION, Reason.WAITING, Reason.FOCUS})
                assertFalse(VehicleStatus.problem(session(level, Connection.READY, reason, Reason.OK), false).isEmpty());
            for (Reason preflight : new Reason[]{Reason.PREFLIGHT_RUNNING, Reason.TIMEOUT,
                    Reason.WAITING, Reason.REJECTED, Reason.MISSING, Reason.INVALID_VALUE, Reason.PERMISSION})
                assertFalse(VehicleStatus.problem(session(level, Connection.READY, Reason.OK, preflight), false).isEmpty());
        }
    }

    @Test public void offlineAndSimulationDoNotExposeStaleErrors() {
        Session offline = session("NONE", Connection.DISCONNECTED, Reason.OFFLINE, Reason.TIMEOUT);
        assertEquals("车辆未连接", VehicleStatus.problem(offline, false));
        assertTrue(VehicleStatus.problem(offline, true).contains("虚拟模式"));
    }

    @Test public void fieldFailuresRemainDistinct() {
        assertEquals("状态受限", VehicleStatus.missing(new FieldState(Capability.DENIED, Quality.UNAVAILABLE, Reason.FOCUS, null)));
        assertEquals("未授权", VehicleStatus.missing(new FieldState(Capability.DENIED, Quality.UNAVAILABLE, Reason.PERMISSION, null)));
        assertEquals("暂不支持", VehicleStatus.missing(new FieldState(Capability.UNSUPPORTED, Quality.UNAVAILABLE, Reason.NO_ROUTE, null)));
    }
}

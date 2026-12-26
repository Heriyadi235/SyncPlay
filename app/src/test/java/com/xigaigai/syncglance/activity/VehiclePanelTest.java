package com.xigaigai.syncglance.activity;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class VehiclePanelTest {
    @Test public void registrationTitle() {
        assertEquals("我的车辆", VehiclePanel.title(null));
        assertEquals("我的车辆", VehiclePanel.title("    "));
        assertEquals("2015 C346A FOCUS CHINA", VehiclePanel.title("2015 C346A FOCUS CHINA      "));
    }
}

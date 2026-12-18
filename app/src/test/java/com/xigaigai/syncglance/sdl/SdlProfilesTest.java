package com.xigaigai.syncglance.sdl;

import com.smartdevicelink.proxy.rpc.*;
import com.smartdevicelink.proxy.rpc.enums.ButtonName;
import com.smartdevicelink.proxy.rpc.enums.HMILevel;
import java.util.Collections;
import org.junit.Test;
import static org.junit.Assert.*;

public class SdlProfilesTest {
    @Test public void sdkUsesSameNamesAsPermissions() {
        HMIPermissions hmi = new HMIPermissions().setAllowed(Collections.singletonList(HMILevel.HMI_FULL));
        PermissionItem item = new PermissionItem().setRpcName("Show").setHMIPermissions(hmi);
        PermissionProfile snapshot = SdlProfiles.permissions(new OnPermissionsChange()
                .setPermissionItem(Collections.singletonList(item)));
        assertEquals(PermissionProfile.Decision.ALLOWED, snapshot.check(new Show().getFunctionName(), "FULL"));
        assertEquals(PermissionProfile.Decision.HMI_RESTRICTED, snapshot.check("Show", "LIMITED"));
    }

    @Test public void missingDisplayDoesNotEraseButtons() {
        RegisterAppInterfaceResponse rai = new RegisterAppInterfaceResponse().setButtonCapabilities(
                Collections.singletonList(new ButtonCapabilities().setName(ButtonName.OK)));
        assertEquals(Collections.singleton("OK"), SdlProfiles.headUnit(rai).buttons);
    }
}

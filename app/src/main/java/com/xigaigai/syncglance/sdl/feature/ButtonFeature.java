package com.xigaigai.syncglance.sdl.feature;

import com.smartdevicelink.proxy.RPCRequest;
import com.smartdevicelink.proxy.rpc.SubscribeButton;
import com.smartdevicelink.proxy.rpc.enums.ButtonName;
import com.xigaigai.syncglance.sdl.HeadUnitProfile;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class ButtonFeature {
    private ButtonFeature() {}

    public static List<RPCRequest> subscriptions(HeadUnitProfile profile, ButtonName[] keys) {
        List<RPCRequest> requests = new ArrayList<>();
        Set<ButtonName> sent = new HashSet<>();
        for (ButtonName key : keys) {
            if (!profile.maySubscribe(key.name()) || !sent.add(key)) continue;
            SubscribeButton request = new SubscribeButton();
            request.setButtonName(key);
            requests.add(request);
        }
        return requests;
    }
}

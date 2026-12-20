package com.xigaigai.syncglance.sdl.feature;

import com.smartdevicelink.proxy.RPCRequest;
import com.smartdevicelink.proxy.rpc.SubscribeButton;
import com.smartdevicelink.proxy.rpc.enums.ButtonName;
import com.xigaigai.syncglance.sdl.HeadUnitProfile;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class ButtonFeature implements Feature {
    private final HeadUnitProfile profile;
    private final ButtonName[] keys;

    public ButtonFeature(HeadUnitProfile profile, ButtonName[] keys) {
        this.profile = profile;
        this.keys = keys.clone();
    }

    @Override public boolean acceptUnknownPermissions() { return true; }

    @Override public void register(Plan plan) {
        plan.add(Resource.BUTTONS, com.xigaigai.syncglance.sdl.rpc.RpcDispatcher.Priority.INITIALIZATION,
                subscriptions(profile, keys), false);
    }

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

package com.xigaigai.syncglance.sdl.sdk;

import com.smartdevicelink.protocol.enums.FunctionID;
import com.smartdevicelink.proxy.RPCNotification;
import com.smartdevicelink.proxy.rpc.listeners.OnRPCNotificationListener;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** 在注册前绑定通知，每次回调都复核所属会话。 */
final class Sdl58Events implements SdlSdk.Notifications {
    private final BooleanSupplier active;
    private final Map<FunctionID, OnRPCNotificationListener> listeners = new HashMap<>();

    public Sdl58Events(BooleanSupplier active) { this.active = active; }

    @Override public void on(FunctionID id, Consumer<RPCNotification> handler) {
        if (listeners.containsKey(id)) throw new IllegalArgumentException("重复通知 " + id);
        listeners.put(id, new OnRPCNotificationListener() {
            @Override public void onNotified(RPCNotification event) {
                if (active.getAsBoolean()) handler.accept(event);
            }
        });
    }

    Map<FunctionID, OnRPCNotificationListener> snapshot() { return new HashMap<>(listeners); }
}

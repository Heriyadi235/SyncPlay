package com.xigaigai.syncglance.sdl.sdk;

import com.smartdevicelink.proxy.RPCRequest;
import com.smartdevicelink.proxy.RPCResponse;
import com.smartdevicelink.proxy.rpc.listeners.OnRPCResponseListener;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

public final class Sdl58Transport implements RpcTransport<RPCRequest, RPCResponse> {
    @FunctionalInterface public interface Sender {
        void send(RPCRequest request) throws Exception;
    }

    private final Sender sender;
    private final Consumer<String> mismatch;

    public Sdl58Transport(Sender sender, Consumer<String> mismatch) {
        this.sender = sender;
        this.mismatch = mismatch;
    }

    @Override public void send(RPCRequest request, Consumer<RPCResponse> response) throws Exception {
        request.setOnRPCResponseListener(listener(request, response));
        sender.send(request);
    }

    OnRPCResponseListener listener(RPCRequest request, Consumer<RPCResponse> response) {
        AtomicBoolean delivered = new AtomicBoolean();
        return new OnRPCResponseListener() {
            @Override public void onResponse(int correlationId, RPCResponse reply) {
                if (!Objects.equals(request.getCorrelationID(), correlationId)
                        || (reply != null && !Objects.equals(request.getFunctionName(), reply.getFunctionName()))) {
                    mismatch.accept(request.getFunctionName());
                    return;
                }
                if (delivered.compareAndSet(false, true)) response.accept(reply);
            }
        };
    }
}

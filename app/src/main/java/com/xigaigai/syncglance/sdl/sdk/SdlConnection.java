package com.xigaigai.syncglance.sdl.sdk;

import com.smartdevicelink.managers.SdlManager;
import com.smartdevicelink.proxy.RPCRequest;
import com.smartdevicelink.proxy.RPCResponse;
import com.smartdevicelink.proxy.rpc.RegisterAppInterfaceResponse;

/** 一个管理器对应一次注册会话。 */
public interface SdlConnection extends RpcTransport<RPCRequest, RPCResponse> {
    void start() throws Exception;
    void dispose() throws Exception;
    RegisterAppInterfaceResponse getRegisterAppInterfaceResponse();

    /** 保留旧服务的 getProxy 入口，业务发送统一走 send。 */
    SdlManager manager();
}

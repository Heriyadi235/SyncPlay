package com.xigaigai.syncglance.sdl.sdk;

import java.util.function.Consumer;

/** 传输层只负责关联响应。权限、会话和超时由调用方维护。 */
@FunctionalInterface
public interface RpcTransport<Q, R> {
    void send(Q request, Consumer<R> response) throws Exception;
}

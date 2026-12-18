package com.xigaigai.syncglance.sdl.sdk;

import android.content.Context;
import com.smartdevicelink.protocol.enums.FunctionID;
import com.smartdevicelink.proxy.RPCNotification;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** 版本入口。保留共用的 SDL 消息类型，隐藏管理器构造和监听器实现。 */
public interface SdlSdk {
    interface Notifications {
        void on(FunctionID id, Consumer<RPCNotification> handler);
    }

    final class Identity {
        public final String id, name, shortName, resumeHash, spokenName;
        public Identity(String id, String name, String shortName, String resumeHash, String spokenName) {
            this.id = id;
            this.name = name;
            this.shortName = shortName;
            this.resumeHash = resumeHash;
            this.spokenName = spokenName;
        }
    }

    SdlConnection create(Context context, Identity identity, ConnectionListener listener,
                         BooleanSupplier current, Consumer<Notifications> register,
                         Consumer<String> mismatch) throws Exception;

    static SdlSdk defaultSdk() { return Sdl58Connection::create; }
}

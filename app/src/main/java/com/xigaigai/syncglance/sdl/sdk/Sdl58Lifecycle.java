package com.xigaigai.syncglance.sdl.sdk;

import com.smartdevicelink.managers.SdlManagerListener;
import com.smartdevicelink.managers.lifecycle.LifecycleConfigurationUpdate;
import com.smartdevicelink.proxy.rpc.enums.Language;
import com.smartdevicelink.util.SystemInfo;
import java.util.function.BooleanSupplier;
import java.util.concurrent.atomic.AtomicBoolean;

/** 与 Android Service 的 onDestroy 分开，丢弃已替换或主动释放的管理器回调。 */
final class Sdl58Lifecycle implements SdlManagerListener {
    private final BooleanSupplier current;
    private final ConnectionListener listener;
    private final AtomicBoolean closed = new AtomicBoolean();

    Sdl58Lifecycle(BooleanSupplier current, ConnectionListener listener) {
        this.current = current;
        this.listener = listener;
    }

    @Override public void onStart() {
        if (current.getAsBoolean() && !closed.get()) listener.registered();
    }

    @Override public void onDestroy() {
        if (current.getAsBoolean() && closed.compareAndSet(false, true)) listener.closed();
    }

    @Override public void onError(String info, Exception error) {
        if (current.getAsBoolean() && !closed.get()) listener.error(info, error);
    }

    @Override public boolean onSystemInfoReceived(SystemInfo info) { return true; }

    @Override public LifecycleConfigurationUpdate managerShouldUpdateLifecycle(Language voice, Language screen) {
        if (current.getAsBoolean() && !closed.get()) {
            listener.languageMismatch(String.valueOf(voice), String.valueOf(screen));
        }
        // SDL 5.8 在返回 null 时跳过本次 ChangeRegistration。
        return null;
    }
}

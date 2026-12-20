package com.xigaigai.syncglance.sdl.sdk;

import android.content.Context;
import com.smartdevicelink.managers.SdlManager;
import com.smartdevicelink.managers.lockscreen.LockScreenConfig;
import java.util.function.BooleanSupplier;
import com.smartdevicelink.proxy.RPCRequest;
import com.smartdevicelink.proxy.RPCResponse;
import com.smartdevicelink.proxy.rpc.RegisterAppInterfaceResponse;
import com.smartdevicelink.proxy.rpc.enums.AppHMIType;
import com.smartdevicelink.proxy.rpc.enums.Language;
import com.smartdevicelink.transport.MultiplexTransportConfig;
import com.smartdevicelink.proxy.rpc.TTSChunk;
import com.smartdevicelink.proxy.rpc.enums.SpeechCapabilities;
import java.util.Collections;
import java.util.Vector;
import java.util.function.Consumer;

public final class Sdl58Connection implements SdlConnection {
    private static final String LOCK_KEY = "driving_lock";

    public static boolean drivingLockEnabled(Context context) {
        return context.getSharedPreferences("driving", Context.MODE_PRIVATE).getBoolean(LOCK_KEY, false);
    }

    public static void setDrivingLockEnabled(Context context, boolean enabled) {
        context.getSharedPreferences("driving", Context.MODE_PRIVATE).edit().putBoolean(LOCK_KEY, enabled).apply();
    }

    private final SdlManager manager;
    private final Sdl58Transport transport;

    private Sdl58Connection(SdlManager manager, Consumer<String> mismatch) {
        this.manager = manager;
        transport = new Sdl58Transport(manager::sendRPC, mismatch);
    }

    static Sdl58Connection create(Context context, SdlSdk.Identity identity,
                                  ConnectionListener listener, BooleanSupplier current,
                                  Consumer<SdlSdk.Notifications> register,
                                  Consumer<String> mismatch) throws Exception {
        Sdl58Events events = new Sdl58Events(current);
        register.accept(events);
        SdlManager.Builder builder = new SdlManager.Builder(context, identity.id, identity.name,
                new Sdl58Lifecycle(current, listener));
        // 保留原有自用配置。OFF 不校验 Router 信任性，详见连接可靠性排查。
        MultiplexTransportConfig config = new MultiplexTransportConfig(context.getApplicationContext(),
                identity.id, MultiplexTransportConfig.FLAG_MULTI_SECURITY_OFF);
        // 音乐由外部播放器输出，允许在蓝牙音频就绪前建立 RPC 会话。
        config.setRequiresAudioSupport(false);
        builder.setTransportType(config);
        LockScreenConfig lock = new LockScreenConfig();
        lock.setDisplayMode(drivingLockEnabled(context)
                ? LockScreenConfig.DISPLAY_MODE_REQUIRED_ONLY
                : LockScreenConfig.DISPLAY_MODE_NEVER);
        builder.setLockScreenConfig(lock);
        builder.setShortAppName(identity.shortName);
        builder.setAppTypes(new Vector<>(Collections.singletonList(AppHMIType.MEDIA)));
        builder.setLanguage(Language.ZH_CN);
        // 保留识别词和发音中的空格。
        builder.setVrSynonyms(new Vector<>(Collections.singletonList(identity.spokenName)));
        TTSChunk spokenName = new TTSChunk();
        spokenName.setType(SpeechCapabilities.TEXT);
        spokenName.setText(identity.spokenName);
        builder.setTtsName(new Vector<>(Collections.singletonList(spokenName)));
        builder.setRPCNotificationListeners(events.snapshot());
        // 资源恢复哈希与旧版自动激活标识作用不同。
        builder.setResumeHash(identity.resumeHash);
        return new Sdl58Connection(builder.build(), mismatch);
    }

    @Override public void start() throws Exception { manager.start(); }
    @Override public void dispose() throws Exception { manager.dispose(); }
    @Override public SdlManager manager() { return manager; }
    @Override public RegisterAppInterfaceResponse getRegisterAppInterfaceResponse() {
        return manager.getRegisterAppInterfaceResponse();
    }

    @Override public void send(RPCRequest request, Consumer<RPCResponse> response) throws Exception {
        transport.send(request, response);
    }
}

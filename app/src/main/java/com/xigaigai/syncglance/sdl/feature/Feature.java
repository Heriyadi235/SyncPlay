package com.xigaigai.syncglance.sdl.feature;

import com.smartdevicelink.proxy.RPCRequest;
import com.xigaigai.syncglance.sdl.rpc.RpcDispatcher;
import java.util.List;

/** 功能声明初始化资源，不持有管理器，也不直接向车机发送。 */
@FunctionalInterface
public interface Feature {
    enum Resource {
        CHOICES("倒计时选择集"), BUTTONS("按键"), MUSIC("音乐"), NAV("导航"),
        TIMER("计时"), VOICE("纯语音"), ABOUT("关于");
        public final String label;
        Resource(String label) { this.label = label; }
    }

    interface Plan {
        void add(Resource key, RpcDispatcher.Priority priority, List<RPCRequest> items, boolean requiresFirst);
    }

    void register(Plan plan);

    /** 回调由注册表串行调用，只做本地状态维护，不等待 RPC。 */
    default void onActivate() {}
    default void onPause() {}
    default void onResume() {}
    default void onRelease() {}
}

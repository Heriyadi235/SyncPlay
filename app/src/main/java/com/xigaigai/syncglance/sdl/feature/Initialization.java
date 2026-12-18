package com.xigaigai.syncglance.sdl.feature;

import com.smartdevicelink.proxy.RPCRequest;
import com.smartdevicelink.proxy.rpc.enums.ButtonName;
import com.smartdevicelink.proxy.rpc.AddCommand;
import com.smartdevicelink.proxy.rpc.AddSubMenu;
import com.smartdevicelink.proxy.rpc.SubscribeButton;
import com.xigaigai.syncglance.sdl.HeadUnitProfile;
import com.xigaigai.syncglance.sdl.rpc.RpcDispatcher;
import com.xigaigai.syncglance.service.CommandRouter;
import java.util.Collections;
import java.util.function.BiConsumer;
import static com.xigaigai.syncglance.sdl.rpc.RpcDispatcher.Priority.*;

/** 每次注册只构造一次。失焦保留进度，断开废弃整组状态。 */
public final class Initialization implements AutoCloseable {
    private final RpcDispatcher<RPCRequest> dispatcher;
    private final FeatureRegistry registry;

    public Initialization(MenuFeature menu, HeadUnitProfile profile, ButtonName[] keys,
                          RpcDispatcher.Sender<RPCRequest> sender,
                          BiConsumer<String, RpcDispatcher.Result> report) {
        dispatcher = new RpcDispatcher<>(3000, sender,
                (rpc, result) -> report.accept(resource(rpc), result));
        registry = new FeatureRegistry(dispatcher, report,
                plan -> plan.add(Feature.Resource.CHOICES, INITIALIZATION,
                        Collections.singletonList(MenuFeature.choices()), false),
                new ButtonFeature(profile, keys), menu);
    }

    /** 只记录资源编号和按键名，避免将菜单文本带入统计。 */
    private static String resource(RPCRequest rpc) {
        String id = "";
        if (rpc instanceof AddCommand) id = " cmdID=" + ((AddCommand) rpc).getCmdID();
        if (rpc instanceof AddSubMenu) id = " menuID=" + ((AddSubMenu) rpc).getMenuID();
        if (rpc instanceof SubscribeButton) id = " key=" + ((SubscribeButton) rpc).getButtonName();
        return rpc.getFunctionName() + id + " corr=" + rpc.getCorrelationID();
    }

    public boolean choicesReady() { return registry.ready(Feature.Resource.CHOICES); }
    public void resume() { dispatcher.resume(); }
    public void pause() { dispatcher.pause(); }
    @Override public void close() { dispatcher.close(); }
}

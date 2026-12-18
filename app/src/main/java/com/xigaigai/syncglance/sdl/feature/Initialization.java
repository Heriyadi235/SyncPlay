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
import java.util.List;
import java.util.function.BiConsumer;
import static com.xigaigai.syncglance.sdl.rpc.RpcDispatcher.Priority.*;

/** 每次注册只构造一次。失焦保留进度，断开废弃整组状态。 */
public final class Initialization implements AutoCloseable {
    private final RpcDispatcher<RPCRequest> dispatcher;
    private volatile boolean choicesReady;

    public Initialization(MenuFeature menu, HeadUnitProfile profile, ButtonName[] keys,
                          RpcDispatcher.Sender<RPCRequest> sender,
                          BiConsumer<String, RpcDispatcher.Result> report) {
        dispatcher = new RpcDispatcher<>(3000, sender,
                (rpc, result) -> report.accept(resource(rpc), result));
        dispatcher.submit(INITIALIZATION, Collections.singletonList(MenuFeature.choices()), false, result -> {
            choicesReady = result == RpcDispatcher.Result.SUCCESS;
            report.accept("倒计时选择集", result);
        });
        List<RPCRequest> buttons = ButtonFeature.subscriptions(profile, keys);
        if (!buttons.isEmpty()) dispatcher.submit(INITIALIZATION, buttons, false, r -> report.accept("按键", r));
        parent(menu, CommandRouter.MENU_MUSIC, "音乐", INITIALIZATION, report);
        parent(menu, CommandRouter.MENU_NAV, "导航", INITIALIZATION, report);
        parent(menu, CommandRouter.MENU_TIMER, "计时", INITIALIZATION, report);
        List<RPCRequest> voice = menu.group(null, null);
        if (!voice.isEmpty()) dispatcher.submit(INITIALIZATION, voice, false, r -> report.accept("纯语音", r));
        parent(menu, CommandRouter.MENU_ABOUT, "关于", BACKGROUND, report);
    }

    /** 只记录资源编号和按键名，避免将菜单文本带入统计。 */
    private static String resource(RPCRequest rpc) {
        String id = "";
        if (rpc instanceof AddCommand) id = " cmdID=" + ((AddCommand) rpc).getCmdID();
        if (rpc instanceof AddSubMenu) id = " menuID=" + ((AddSubMenu) rpc).getMenuID();
        if (rpc instanceof SubscribeButton) id = " key=" + ((SubscribeButton) rpc).getButtonName();
        return rpc.getFunctionName() + id + " corr=" + rpc.getCorrelationID();
    }

    private void parent(MenuFeature menu, int id, String name, RpcDispatcher.Priority priority,
                        BiConsumer<String, RpcDispatcher.Result> report) {
        dispatcher.submit(priority, menu.group(id, name), true, r -> report.accept(name, r));
    }

    public boolean choicesReady() { return choicesReady; }
    public void resume() { dispatcher.resume(); }
    public void pause() { dispatcher.pause(); }
    @Override public void close() { dispatcher.close(); }
}

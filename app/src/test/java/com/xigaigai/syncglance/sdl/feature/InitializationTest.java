package com.xigaigai.syncglance.sdl.feature;

import com.smartdevicelink.proxy.RPCRequest;
import com.smartdevicelink.proxy.RPCResponse;
import com.xigaigai.syncglance.sdl.sdk.Sdl58Transport;
import com.smartdevicelink.proxy.rpc.*;
import com.smartdevicelink.proxy.rpc.enums.ButtonName;
import com.xigaigai.syncglance.sdl.HeadUnitProfile;
import com.xigaigai.syncglance.sdl.rpc.RpcDispatcher;
import com.xigaigai.syncglance.service.CommandRouter;
import com.xigaigai.syncglance.voice.VoiceCommandTable;
import org.junit.Test;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.Assert.*;

public class InitializationTest {
    @Test public void fullReplay() throws Exception { replay(false); }
    @Test public void rejectedMusicAndChoicesLeaveOtherGroupsUsable() throws Exception { replay(true); }

    private void replay(boolean reject) throws Exception {
        HeadUnitProfile profile = new HeadUnitProfile("2.0.0", "MFD4", false,
                Collections.singleton("OK"), Collections.emptyMap(), Collections.emptySet());
        List<RPCRequest> sent = new ArrayList<>();
        Map<String, RpcDispatcher.Result> groups = new HashMap<>();
        List<String> failed = new ArrayList<>();
        CountDownLatch done = new CountDownLatch(9);
        ButtonName[] keys = {ButtonName.OK, ButtonName.OK, ButtonName.TUNEUP};
        List<String> mismatches = new ArrayList<>();
        Sdl58Transport transport = new Sdl58Transport(rpc -> {
            sent.add(rpc);
            boolean denied = rpc instanceof CreateInteractionChoiceSet ||
                    (rpc instanceof AddSubMenu && ((AddSubMenu) rpc).getMenuID() == CommandRouter.MENU_MUSIC);
            RPCResponse response;
            if (rpc instanceof CreateInteractionChoiceSet) response = new CreateInteractionChoiceSetResponse();
            else if (rpc instanceof AddSubMenu) response = new AddSubMenuResponse();
            else if (rpc instanceof AddCommand) response = new AddCommandResponse();
            else response = new SubscribeButtonResponse();
            int id = rpc.getCorrelationID();
            // 每步插入一个错号成功响应和一个重复响应，均不得提前放行。
            response.setSuccess(true);
            rpc.getOnRPCResponseListener().onResponse(id + 1, response);
            response.setSuccess(!reject || !denied);
            rpc.getOnRPCResponseListener().onResponse(id, response);
            rpc.getOnRPCResponseListener().onResponse(id, response);
        }, mismatches::add);
        try (Initialization plan = new Initialization(new MenuFeature("1.0", 1), profile, keys,
                (rpc, ticket) -> {
                    if (!ticket.claim()) return;
                    rpc.setCorrelationID(sent.size() + 1);
                    try {
                        transport.send(rpc, response -> ticket.finish(Boolean.TRUE.equals(response.getSuccess())));
                    } catch (Exception error) {
                        ticket.finish(false);
                    }
                }, (name, result) -> {
                    if (name.contains(" corr=")) {
                        failed.add(name);
                        return;
                    }
                    groups.put(name, result);
                    done.countDown();
                })) {
            assertFalse(plan.choicesReady());
            plan.resume();
            assertTrue(done.await(5, TimeUnit.SECONDS));
            assertEquals(!reject, plan.choicesReady());
            assertEquals(9, groups.size());
            assertFalse(groups.containsKey(Feature.Resource.DASHBOARDS.label));
            assertEquals(reject ? RpcDispatcher.Result.BLOCKED : RpcDispatcher.Result.SUCCESS,
                    groups.get(Feature.Resource.COUNTDOWN_ENTRY.label));
            assertEquals(RpcDispatcher.Result.SUCCESS, groups.get(Feature.Resource.TIMER_COMMANDS.label));
            assertEquals(sent.size(), mismatches.size());
            assertEquals(reject ? 2 : 0, failed.size());
            if (reject) assertTrue(failed.get(1).contains("menuID=" + CommandRouter.MENU_MUSIC));
            assertEquals(reject ? 2 : 0, Collections.frequency(new ArrayList<>(groups.values()), RpcDispatcher.Result.FAILED));
            Set<Integer> parents = new HashSet<>(), ids = new HashSet<>();
            int buttons = 0, about = 0;
            for (RPCRequest rpc : sent) {
                if (rpc instanceof SubscribeButton) {
                    assertEquals(ButtonName.OK, ((SubscribeButton) rpc).getButtonName());
                    buttons++;
                } else if (rpc instanceof AddSubMenu) {
                    assertTrue(parents.add(((AddSubMenu) rpc).getMenuID()));
                } else if (rpc instanceof AddCommand) {
                    AddCommand cmd = (AddCommand) rpc;
                    assertTrue(ids.add(cmd.getCmdID()));
                    if (cmd.getMenuParams() == null) continue;
                    Integer parent = cmd.getMenuParams().getParentID();
                    if (parent == null) {
                        assertEquals(CommandRouter.CMD_VOICE_HELP, cmd.getCmdID().intValue());
                        continue;
                    }
                    assertTrue(parents.contains(parent));
                    if (parent == CommandRouter.MENU_ABOUT) {
                        assertEquals(CommandRouter.CMD_ABOUT_BASE + ++about, cmd.getCmdID().intValue());
                    }
                }
            }
            assertEquals(4, parents.size());
            assertFalse(parents.contains(CommandRouter.MENU_DASH));
            assertEquals(1, buttons);
            assertTrue(about >= 20);
            assertEquals(0, about % 4);
            for (VoiceCommandTable.Cmd cmd : VoiceCommandTable.ALL) {
                boolean omitted = reject && (Objects.equals(cmd.parentMenuId, CommandRouter.MENU_MUSIC)
                        || cmd.cmdId == CommandRouter.CMD_TIMER_DOWN);
                assertEquals(!omitted, ids.contains(cmd.cmdId));
            }
        }
    }
}

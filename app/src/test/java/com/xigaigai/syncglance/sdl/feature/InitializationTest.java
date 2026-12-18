package com.xigaigai.syncglance.sdl.feature;

import com.smartdevicelink.proxy.RPCRequest;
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
        CountDownLatch done = new CountDownLatch(7);
        ButtonName[] keys = {ButtonName.OK, ButtonName.OK, ButtonName.TUNEUP};
        try (Initialization plan = new Initialization(new MenuFeature("1.0", 1), profile, keys,
                (rpc, ticket) -> {
                    if (!ticket.claim()) return;
                    sent.add(rpc);
                    boolean denied = rpc instanceof CreateInteractionChoiceSet ||
                            (rpc instanceof AddSubMenu && ((AddSubMenu) rpc).getMenuID() == CommandRouter.MENU_MUSIC);
                    ticket.finish(!reject || !denied);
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
            assertEquals(7, groups.size());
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
                    assertTrue(parents.contains(parent));
                    if (parent == CommandRouter.MENU_ABOUT) {
                        assertEquals(CommandRouter.CMD_ABOUT_BASE + ++about, cmd.getCmdID().intValue());
                    }
                }
            }
            assertEquals(4, parents.size());
            assertEquals(1, buttons);
            assertTrue(about >= 20);
            assertEquals(0, about % 4);
            for (VoiceCommandTable.Cmd cmd : VoiceCommandTable.ALL) {
                boolean omitted = reject && Objects.equals(cmd.parentMenuId, CommandRouter.MENU_MUSIC);
                assertEquals(!omitted, ids.contains(cmd.cmdId));
            }
        }
    }
}

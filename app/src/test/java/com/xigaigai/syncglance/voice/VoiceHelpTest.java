package com.xigaigai.syncglance.voice;

import java.util.HashSet;
import java.util.Set;
import org.junit.Test;
import static org.junit.Assert.*;

public class VoiceHelpTest {
    @Test public void helpOnlyListsRegisteredCommands() {
        assertTrue(VoiceCommandTable.findDuplicates().isEmpty());
        Set<String> phrases = new HashSet<>();
        for (VoiceCommandTable.Cmd cmd : VoiceCommandTable.ALL) phrases.addAll(cmd.vr);
        assertEquals(4, VoiceCommandTable.HELP.size());
        for (String line : VoiceCommandTable.HELP) {
            assertTrue(com.xigaigai.syncglance.lyric.Lrc.widthOf(line) <= 14);
            for (String word : line.split("/")) assertTrue(word, phrases.contains(word));
        }
        assertFalse(phrases.contains("帮助"));
        assertTrue(VoiceCommandTable.SPOKEN_HELP.contains("sync play"));
        assertFalse(VoiceCommandTable.SPOKEN_HELP.contains("SyncPlay"));
    }

    @Test public void commandPayloadsKeepMenusSeparateFromSpeech() {
        Set<Integer> ids = new HashSet<>();
        for (VoiceCommandTable.Cmd c : VoiceCommandTable.ALL) {
            assertTrue(ids.add(c.cmdId));
            com.smartdevicelink.proxy.rpc.AddCommand rpc =
                    com.xigaigai.syncglance.service.SdlService.buildCommand(c.cmdId, c.menuName, c.parentMenuId, c.vr);
            boolean menuOnly = c.cmdId == 1004 || c.cmdId == 1005
                    || c.cmdId == 2001 || c.cmdId == 2002;
            assertEquals(menuOnly, rpc.getVrCommands() == null);
            assertEquals(c.cmdId == 1001 || c.cmdId == 1002 || c.cmdId == 1006 || c.cmdId == 1007, rpc.getMenuParams() == null);
        }
        assertTrue(VoiceCommandTable.byId(1006).vr.contains("播放"));
        assertTrue(VoiceCommandTable.byId(1007).vr.contains("暂停"));
        assertTrue(VoiceCommandTable.byId(1008).vr.contains("语音帮助"));
    }

    @Test public void countdownChoicesHaveDistinctSpokenLabels() {
        Set<String> labels = new HashSet<>();
        for (CountdownChoices.Slot slot : CountdownChoices.SLOTS) {
            assertFalse(slot.vr.get(0).trim().isEmpty());
            assertTrue(labels.add(slot.vr.get(0)));
        }
    }
}

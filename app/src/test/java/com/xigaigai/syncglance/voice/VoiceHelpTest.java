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
        assertTrue(phrases.containsAll(VoiceCommandTable.HELP));
    }

    @Test public void countdownChoicesHaveDistinctSpokenLabels() {
        Set<String> labels = new HashSet<>();
        for (CountdownChoices.Slot slot : CountdownChoices.SLOTS) {
            assertFalse(slot.vr.get(0).trim().isEmpty());
            assertTrue(labels.add(slot.vr.get(0)));
        }
    }
}

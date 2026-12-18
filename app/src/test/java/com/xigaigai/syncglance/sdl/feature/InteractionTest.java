package com.xigaigai.syncglance.sdl.feature;

import com.smartdevicelink.proxy.rpc.*;
import com.smartdevicelink.proxy.rpc.enums.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class InteractionTest {
    @Test public void helpFallbackKeepsSpeech() {
        SetGlobalPropertiesResponse response = new SetGlobalPropertiesResponse();
        response.setSuccess(false);
        response.setResultCode(Result.UNSUPPORTED_RESOURCE);
        assertTrue(VoiceFeature.helpRejected(response));
        response.setResultCode(Result.ABORTED);
        assertFalse(VoiceFeature.helpRejected(response));
        assertNotNull(VoiceFeature.help(true).getVrHelp());
        assertNull(VoiceFeature.help(false).getVrHelp());
        assertEquals(VoiceFeature.help(true).getHelpPrompt().get(0).getText(),
                VoiceFeature.help(false).getHelpPrompt().get(0).getText());
    }

    @Test public void interactionReferencesRegisteredChoices() {
        PerformInteraction voice = CountdownFeature.interaction(true, true);
        CreateInteractionChoiceSet choices = CountdownFeature.choices();
        assertEquals(choices.getInteractionChoiceSetID(), voice.getInteractionChoiceSetIDList().get(0));
        assertEquals(choices.getChoiceSet().size(), voice.getVrHelp().size());
        assertEquals(InteractionMode.BOTH, voice.getInteractionMode());
        assertNull(CountdownFeature.interaction(true, false).getVrHelp());
        assertEquals(InteractionMode.MANUAL_ONLY, CountdownFeature.interaction(false, false).getInteractionMode());
        assertEquals(Integer.valueOf(10000), voice.getTimeout());
    }

    @Test public void messagesKeepSilentAlertAndTextSpeech() {
        assertNull(MessageFeature.alert(" "));
        Alert alert = MessageFeature.alert(" 测试 ");
        assertEquals("测试", alert.getAlertText1());
        assertEquals(Boolean.FALSE, alert.getPlayTone());
        assertEquals(Integer.valueOf(3000), alert.getDuration());
        assertEquals(SpeechCapabilities.TEXT, MessageFeature.speak("测试").getTtsChunks().get(0).getType());
    }
}

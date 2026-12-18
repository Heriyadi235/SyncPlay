package com.xigaigai.syncglance.sdl.feature;

import com.smartdevicelink.proxy.rpc.Alert;
import com.smartdevicelink.proxy.rpc.Speak;
import java.util.Collections;

public final class MessageFeature {
    private MessageFeature() {}

    public static Speak speak(String text) {
        Speak rpc = new Speak();
        rpc.setTtsChunks(Collections.singletonList(VoiceFeature.tts(text)));
        return rpc;
    }

    public static Alert alert(String text) {
        if (text == null || text.trim().isEmpty()) return null;
        Alert a = new Alert();
        a.setAlertText1(text.trim());
        a.setDuration(3000);
        a.setPlayTone(false);        // 只显示，不出提示音
        return a;
    }
}

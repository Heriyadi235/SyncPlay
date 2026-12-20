package com.xigaigai.syncglance.sdl.feature;

import com.smartdevicelink.proxy.rpc.*;
import com.smartdevicelink.proxy.rpc.enums.*;
import java.util.Vector;
import com.smartdevicelink.proxy.RPCResponse;
import com.xigaigai.syncglance.voice.VoiceCommandTable;

public final class VoiceFeature {
    private VoiceFeature() {}

    /**
     * 构造一个 TTSChunk。
     *
     * <p>★ 5.8.0 里<b>没有</b> {@code TTSChunkFactory}（那是旧 SyncProxy 时代的工具类），
     * 必须手工 {@code new} 并显式 setType —— 缺 {@code type} 会被车机判
     * {@code INVALID_DATA: A mandatory label in the json message is missing: .type}
     * （官方文档 FAQ 4.2.2.12 专门提到过这个坑）。</p>
     */
    public static TTSChunk tts(String text) {
        TTSChunk c = new TTSChunk();
        c.setType(SpeechCapabilities.TEXT);
        c.setText(text);
        return c;
    }

    public static boolean helpRejected(RPCResponse response) {
        if (response == null || Boolean.TRUE.equals(response.getSuccess())) return false;
        Result result = response.getResultCode();
        return result == Result.INVALID_DATA || result == Result.UNSUPPORTED_RESOURCE
                || result == Result.REJECTED;
    }

    public static SetGlobalProperties help(boolean withScreenHelp) {
        SetGlobalProperties c = new SetGlobalProperties();
        java.util.Vector<TTSChunk> help = new java.util.Vector<>();
        java.util.List<String> examples = VoiceCommandTable.HELP;
        help.add(tts(VoiceCommandTable.SPOKEN_HELP));
        c.setHelpPrompt(help);
        if (withScreenHelp) {
            Vector<VrHelpItem> items = new Vector<>();
            for (String example : examples) items.add(new VrHelpItem(example, items.size() + 1));
            c.setVrHelpTitle("您可以说");
            c.setVrHelp(items);
        }

        java.util.Vector<TTSChunk> timeout = new java.util.Vector<>();
        timeout.add(tts("没听清，请再说一次"));
        c.setTimeoutPrompt(timeout);

        return c;
    }
}

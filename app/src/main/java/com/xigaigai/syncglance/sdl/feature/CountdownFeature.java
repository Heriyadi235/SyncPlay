package com.xigaigai.syncglance.sdl.feature;

import com.smartdevicelink.proxy.rpc.*;
import com.smartdevicelink.proxy.rpc.enums.*;
import java.util.Vector;
import java.util.Collections;
import com.xigaigai.syncglance.sdl.rpc.RpcDispatcher;
import static com.xigaigai.syncglance.sdl.feature.VoiceFeature.tts;

public final class CountdownFeature implements Feature {
    @Override public boolean acceptUnknownPermissions() { return true; }

    @Override public boolean dependenciesAllowed(Resource key,
            com.xigaigai.syncglance.sdl.PermissionProfile profile) {
        return profile.permits("PerformInteraction", acceptUnknownPermissions());
    }

    @Override public void register(Plan plan) {
        plan.add(Resource.CHOICES, RpcDispatcher.Priority.INITIALIZATION,
                Collections.singletonList(choices()), false);
    }

    public static CreateInteractionChoiceSet choices() {
        java.util.Vector<Choice> choices = new java.util.Vector<>();
        for (com.xigaigai.syncglance.voice.CountdownChoices.Slot s
                : com.xigaigai.syncglance.voice.CountdownChoices.SLOTS) {
            Choice ch = new Choice();
            ch.setChoiceID(s.choiceId);
            ch.setMenuName(s.label);
            java.util.Vector<String> vr = new java.util.Vector<>(s.vr);
            ch.setVrCommands(vr);
            choices.add(ch);
        }

        CreateInteractionChoiceSet rpc = new CreateInteractionChoiceSet();
        rpc.setInteractionChoiceSetID(com.xigaigai.syncglance.voice.CountdownChoices.CHOICE_SET_ID);
        rpc.setChoiceSet(choices);
        return rpc;
    }

    public static PerformInteraction interaction(boolean fromVoice, boolean withScreenHelp) {
        PerformInteraction rpc = new PerformInteraction();
        // 显示在第 1 行（会被「正在聆听」之类的提示覆盖，仅作占位）
        rpc.setInitialText("选择倒计时");

        java.util.Vector<TTSChunk> prompt = new java.util.Vector<>();
        prompt.add(tts("请选择倒计时时长"));
        rpc.setInitialPrompt(prompt);

        rpc.setInteractionMode(fromVoice ? InteractionMode.BOTH : InteractionMode.MANUAL_ONLY);
        if (withScreenHelp) {
            Vector<VrHelpItem> items = new Vector<>();
            for (com.xigaigai.syncglance.voice.CountdownChoices.Slot slot
                    : com.xigaigai.syncglance.voice.CountdownChoices.SLOTS) {
                items.add(new VrHelpItem(slot.vr.get(0), items.size() + 1));
            }
            rpc.setVrHelp(items);
        }

        java.util.Vector<Integer> ids = new java.util.Vector<>();
        ids.add(com.xigaigai.syncglance.voice.CountdownChoices.CHOICE_SET_ID);
        rpc.setInteractionChoiceSetIDList(ids);

        java.util.Vector<TTSChunk> help = new java.util.Vector<>();
        help.add(tts("可选：" + com.xigaigai.syncglance.voice.CountdownChoices.allLabelsSpoken()));
        rpc.setHelpPrompt(help);

        java.util.Vector<TTSChunk> timeout = new java.util.Vector<>();
        timeout.add(tts("没听清，请再说一次"));
        rpc.setTimeoutPrompt(timeout);

        rpc.setTimeout(10000);

        return rpc;
    }
}

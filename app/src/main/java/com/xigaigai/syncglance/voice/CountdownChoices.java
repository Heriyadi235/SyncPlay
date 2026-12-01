package com.xigaigai.syncglance.voice;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 倒计时的可选时长 —— 组织成 {@code ChoiceSet}，由 {@code PerformInteraction} 呈现。
 *
 * <h3>交互流程（用户 2026-11-30 要求）</h3>
 * <pre>
 *   用户说「倒计时」/ 点菜单「开始倒计时」
 *     → PerformInteraction(VR_ONLY)  ← 车机念「请选择倒计时时长」
 *     → 用户说「五分钟」
 *     → PerformInteractionResponse { choiceID=3 }
 *     → doTimer(0, 5, 0, COUNTDOWN)
 * </pre>
 *
 * <h3>文档依据（AppLink Android Developers Guide 1.6.0）</h3>
 * <ul>
 *   <li>§6.10 {@code CreateInteractionChoiceSet.choices}：1~100 个元素</li>
 *   <li>§6.21 {@code PerformInteraction}：仅 <b>FULL</b> 可用；
 *       {@code timeout} 范围 5000~100000ms，默认 10000</li>
 *   <li>§6.21.2：<b>PerformInteraction 不使用 SetGlobalProperties 里的 helpPrompt</b>，
 *       必须在这个 RPC 里单独传</li>
 *   <li>§4.1.3.2：最多连续 3 轮语音提示（驱动分心限制）—— 我们只 1 轮</li>
 * </ul>
 *
 * <h3>为什么不用 5.x 的 ChoiceSetManager</h3>
 * 那个管理器是给<b>触摸屏列表</b>用的（分页、键盘、滚动），
 * 本车机 {@code graphicSupported=false} 且没有触摸屏，走底层 RPC 更直接。
 */
public final class CountdownChoices {

    /**
     * ChoiceSet 的 ID。
     *
     * <p>与 cmdID 段区分开：cmdID 用 1001~1005 / 2001~2002 / 3001~3005 / 4000+，
     * 软键 ID 用 9001~9003，所以 ChoiceSet 取 7001 不会撞。</p>
     */
    public static final int CHOICE_SET_ID = 7001;

    /** 一个倒计时档位 */
    public static final class Slot {
        public final int choiceId;
        /** 菜单/提示里显示的名字，也用于复述（「好的，倒计时五分钟」） */
        public final String label;
        /** 中文复述用的带空格版本，例如「5 分钟」 */
        public final String speakLabel;
        public final long seconds;
        public final List<String> vr;

        Slot(int choiceId, String label, String speakLabel, long seconds, String... vr) {
            this.choiceId = choiceId;
            this.label = label;
            this.speakLabel = speakLabel;
            this.seconds = seconds;
            List<String> list = new ArrayList<>();
            for (String s : vr) {
                if (s != null && !s.trim().isEmpty()) list.add(s.trim());
            }
            if (list.isEmpty()) list.add(label);
            this.vr = Collections.unmodifiableList(list);
        }
    }

    /**
     * 常用档位（用户 2026-11-30 定：30 秒 + 3/5/10/15/30 分钟，<b>不要 1 分钟</b>）。
     *
     * <p>数字说法同时给「二十五分钟」和「25分钟」两种 —— 车机是本地语法识别，
     * 数字念法可能匹配其中之一。</p>
     */
    public static final List<Slot> SLOTS;

    static {
        List<Slot> l = new ArrayList<>();
        l.add(new Slot(1, "30 秒", "30 秒", 30,
                "三十秒", "30秒", "半分钟", "thirty seconds"));
        l.add(new Slot(2, "3 分钟", "3 分钟", 180,
                "三分钟", "3分钟", "three minutes"));
        l.add(new Slot(3, "5 分钟", "5 分钟", 300,
                "五分钟", "5分钟", "five minutes"));
        l.add(new Slot(4, "10 分钟", "10 分钟", 600,
                "十分钟", "10分钟", "ten minutes"));
        l.add(new Slot(5, "15 分钟", "15 分钟", 900,
                "十五分钟", "15分钟", "fifteen minutes"));
        l.add(new Slot(6, "30 分钟", "30 分钟", 1800,
                "三十分钟", "30分钟", "thirty minutes"));
        SLOTS = Collections.unmodifiableList(l);
    }

    /** 按 choiceID 找档位；找不到返回 null（超时/被打断时 choiceID 为 null） */
    public static Slot byChoiceId(Integer choiceId) {
        if (choiceId == null) return null;
        for (Slot s : SLOTS) {
            if (s.choiceId == choiceId) return s;
        }
        return null;
    }

    /** 所有可用说法拼成一句，用于 helpPrompt */
    public static String allLabelsSpoken() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < SLOTS.size(); i++) {
            if (i > 0) sb.append('、');
            sb.append(SLOTS.get(i).label);
        }
        return sb.toString();
    }

    private CountdownChoices() { }
}

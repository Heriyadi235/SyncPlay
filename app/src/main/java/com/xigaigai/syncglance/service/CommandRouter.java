package com.xigaigai.syncglance.service;

import com.smartdevicelink.proxy.rpc.enums.ButtonPressMode;
import com.smartdevicelink.proxy.rpc.enums.ButtonName;
import com.xigaigai.syncglance.util.Log2;

/**
 * 菜单与按键的路由。
 *
 * 菜单 ID 规划（cmdID 全局唯一）：
 *   1xxx  音乐
 *   2xxx  导航
 *   3xxx  计时
 *   9xx   父菜单本身
 */
public final class CommandRouter {

    private static final String TAG = "Router";

    // ---- 父菜单 ----
    public static final int MENU_DASH = 905;
    public static final int CMD_HOME_SCREEN = 5000, CMD_GO_HOME = 5001, CMD_GO_WORK = 5002;
    public static final int CMD_GROUP = 5100;
    public static final int MENU_MUSIC = 901;
    public static final int MENU_NAV = 902;
    public static final int MENU_TIMER = 903;
    public static final int MENU_ABOUT = 904;

    // ---- 音乐 ----
    public static final int CMD_PREV = 1001;
    public static final int CMD_NEXT = 1002;
    public static final int CMD_PLAY_PAUSE = 1003;
    public static final int CMD_SHOW_LYRIC = 1004;
    public static final int CMD_HIDE_LYRIC = 1005;
    public static final int CMD_PLAY = 1006;
    public static final int CMD_PAUSE = 1007;
    public static final int CMD_VOICE_HELP = 1008;

    // ---- 导航 ----
    public static final int CMD_NAV_ON = 2001;
    public static final int CMD_NAV_OFF = 2002;

    // ---- 软键 ----
    public static final int CMD_SOFT_PLAY_PAUSE = 9001;
    /** 软键 ID，必须和 Show.softButtons 里设的一致 */
    public static final int SOFT_BTN_PLAY_PAUSE = 9001;
    /**
     * 第 2 格「导航」键（{@code StateRenderer.SOFT_BUTTON_ID + 1}）。
     *
     * <p>只在混合模式（导航 + 歌曲同时有）下才显示为「导航」，
     * 其余状态下那格是占位 {@code -}，按压不响应。</p>
     */
    public static final int SOFT_BTN_NAV = 9002;
    /** 第 3 格「计时」键（StateRenderer.SOFT_BUTTON_ID + 2） */
    public static final int SOFT_BTN_TIMER = 9003;

    // ---- 计时 ----
    public static final int CMD_TIMER_UP = 3001;
    public static final int CMD_TIMER_DOWN = 3002;
    public static final int CMD_TIMER_PAUSE = 3003;
    public static final int CMD_TIMER_RESUME = 3004;
    public static final int CMD_TIMER_CLEAR = 3005;

    // ---- 关于 ----
    /*
     * 「关于」的菜单项数量是算出来的：每个字段占 1 项（字段名），
     * 值再按 7 汉字一行折成若干项 —— 所以总数随版本号/作者名/地址长度变化。
     *
     * cmdID 从 BASE 往后<b>顺序分配</b>，每项各不相同（共用同一个会让车机菜单注册失败，
     * 用户 2026-11-30 实测）。区间上限留足余量。
     */
    public static final int CMD_ABOUT_BASE = 4000;
    /** 关于最多占用多少个 cmdID（预留 60 项，实际约 10~12 项） */
    public static final int CMD_ABOUT_MAX = 60;

    /** 这个 cmdID 是不是「关于」的展示项 */
    public static boolean isAboutItem(int cmdId) {
        int n = cmdId - CMD_ABOUT_BASE;
        return n > 0 && n <= CMD_ABOUT_MAX;
    }

    private CommandRouter() { }

    /**
     * 处理菜单命令 / 语音命令。
     *
     * @param source 触发来源。{@code VR} = 语音说的，{@code MENU} = 菜单点的。
     *               用于决定要不要给反馈（按键操作突然说话很突兀），
     *               以及倒计时选择用哪种交互模式。
     */
    public static void handle(SdlService svc, int cmdId, com.smartdevicelink.proxy.rpc.enums.TriggerSource source) {
        // 只有语音触发才给反馈（复述 + 屏幕提示）
        boolean voice = source == com.smartdevicelink.proxy.rpc.enums.TriggerSource.TS_VR;
        if (cmdId >= CMD_GROUP && cmdId < CMD_GROUP + 10) {
            if (!svc.getRenderer().selectDashboard(cmdId - CMD_GROUP, false)) svc.doAlert("仪表已移除");
            return;
        }
        switch (cmdId) {
            case CMD_HOME_SCREEN:
                svc.getRenderer().selectDashboard(-1, false);
                return;
            case CMD_GO_HOME:
            case CMD_GO_WORK:
                com.xigaigai.syncglance.activity.SavedPlaces.navigate(svc, cmdId == CMD_GO_HOME);
                return;
            case CMD_PREV:
                Log2.i(TAG, "音乐：上一首");
                com.xigaigai.syncglance.media.NeteaseControl.previous(svc);
                if (voice) feedback(svc, "上一首");
                break;
            case CMD_NEXT:
                Log2.i(TAG, "音乐：下一首");
                com.xigaigai.syncglance.media.NeteaseControl.next(svc);
                if (voice) feedback(svc, "下一首");
                break;
            case CMD_VOICE_HELP:
                svc.doSpeak(com.xigaigai.syncglance.voice.VoiceCommandTable.SPOKEN_HELP);
                break;
            case CMD_PLAY:
                com.xigaigai.syncglance.media.NeteaseControl.resume(svc);
                if (voice) feedback(svc, "播放");
                break;
            case CMD_PAUSE:
                com.xigaigai.syncglance.media.NeteaseControl.pause(svc);
                if (voice) feedback(svc, "暂停");
                break;
            case CMD_PLAY_PAUSE:
                Log2.i(TAG, "音乐：播放暂停");
                String action = com.xigaigai.syncglance.media.NeteaseControl.toggle(svc);
                if (voice) feedback(svc, action);
                break;
            case CMD_SHOW_LYRIC:
                Log2.i(TAG, "音乐：显示歌词");
                // ★ 必须重新 load：「隐藏歌词」把 renderer 的歌词置空了，
                //   只 markDirty 的话永远显示「无歌词信息」。
                svc.reloadLyrics();
                if (voice) feedback(svc, "显示歌词");
                break;
            case CMD_HIDE_LYRIC:
                Log2.i(TAG, "音乐：隐藏歌词");
                svc.getRenderer().setLyrics(null);
                if (voice) feedback(svc, "隐藏歌词");
                break;

            case CMD_NAV_ON:
                // 导航优先：开（混合模式下导航占第 1 屏）
                svc.getRenderer().setNavPriority(true);
                if (voice) feedback(svc, "优先显示导航");
                break;
            case CMD_NAV_OFF:
                // 导航优先：关（歌曲占第 1 屏，导航退到第 2 屏）
                svc.getRenderer().setNavPriority(false);
                if (voice) feedback(svc, "优先显示歌曲");
                break;

            case CMD_TIMER_UP:
                svc.doTimer(0, 0, 0, "COUNTUP");
                if (voice) feedback(svc, "开始正计时");
                break;
            case CMD_TIMER_DOWN:
                /*
                 * ★ 倒计时不固定 5 分钟：弹出 ChoiceSet 让用户选时长。
                 *
                 *   交互模式按来源决定：
                 *     语音说「倒计时」  → BOTH（可以先说也可以直接按）
                 *     菜单点「开始倒计时」→ MANUAL_ONLY（他本来就在按，别等他说话）
                 */
                Log2.i(TAG, "计时：弹出倒计时时长选择（来源=" + source + "）");
                svc.doPerformCountdownInteraction(voice);
                break;
            case CMD_TIMER_PAUSE:
                svc.doTimer(0, 0, 0, "PAUSE");
                if (voice) feedback(svc, "计时暂停");
                break;
            case CMD_TIMER_RESUME:
                svc.doTimer(0, 0, 0, "RESUME");
                if (voice) feedback(svc, "计时继续");
                break;
            case CMD_TIMER_CLEAR:
                svc.doTimer(0, 0, 0, "CLEAR");
                if (voice) feedback(svc, "已清零");
                break;

            case CMD_SOFT_PLAY_PAUSE:
                Log2.i(TAG, "软键：播放/暂停");
                com.xigaigai.syncglance.media.NeteaseControl.toggle(svc);
                break;

            default:
                if (isAboutItem(cmdId)) {
                    /*
                     * 「关于」下的每一项都是纯展示：信息全写在菜单名里，点上去不发任何 RPC。
                     *
                     * ★ 曾经在这里做过「连点版本三次弹喵喵喵？」的彩蛋，已删除：
                     *   实测点一次菜单项车机就直接退回主界面，根本连不上第二下 ——
                     *   机制上做不成。
                     */
                    Log2.i(TAG, "关于：菜单项点击（仅展示，不发 RPC）cmdID=" + cmdId);
                    break;
                }
                Log2.w(TAG, "未知 cmdID=" + cmdId);
        }
    }

    /**
     * 操作完成后的反馈：语音复述 + 屏幕提示，两者各自受设置页的开关控制。
     *
     * <h3>设计（用户 2026-11-30 定）</h3>
     * <ul>
     *   <li><b>语音复述</b>：随机前缀 + 动作，例如「好的，下一首」
     *       —— 每次同一句太机械，前缀从池子里抽</li>
     *   <li><b>屏幕提示</b>：用 {@code Alert} 把动作名显示在车机上，
     *       <b>不带任何前缀</b>（用户明确要求不要「已识别：」这类字样）</li>
     *   <li>两个开关<b>互相独立</b>，都在设置页</li>
     * </ul>
     *
     * <h3>⚠️ 为什么 Alert 里不能显示"用户说了什么"</h3>
     * 车机的 {@code OnCommand} 只回 {@code cmdID}，<b>不带用户原话</b>。
     * 官方文档 §4.2.2.8 说得很直白：VR 是本地预定义语法识别，
     * 不支持把识别文本回传给应用。所以这里显示的是「我们理解成了哪个命令」。
     *
     * @param action 动作描述，例如「下一首」「已暂停」「优先显示导航」
     */
    private static void feedback(SdlService svc, String action) {
        if (action == null || action.isEmpty()) return;

        // ① 语音复述
        if (com.xigaigai.syncglance.voice.VoiceFeedback.isSpeakEnabled()) {
            String text = com.xigaigai.syncglance.voice.VoiceFeedback.confirmText(action);
            svc.doSpeak(text);
            Log2.i(TAG, "复述: " + text);
        }

        // ② 屏幕提示（只显示动作名，不带前缀）
        if (com.xigaigai.syncglance.voice.VoiceFeedback.isAlertEnabled()) {
            svc.doAlert(action);
            Log2.i(TAG, "提示: " + action);
        }
    }

    /**
     * 倒计时时长选择的结果。
     *
     * <p>由 {@link SdlService#doPerformCountdownInteraction(boolean)} 的响应监听器调用。</p>
     *
     * @param choiceId   用户选中的 choiceID；<b>null 表示没选</b>
     *                   （超时 / 按 PTT 打断 / 来电等，见文档 §6.21.3）
     * @param selectedBy 用户<b>怎么选的</b>（{@code TS_VR} 说话 / {@code TS_MENU} 按键）。
     *                   只有语音选的才给反馈 —— 按键选的时候突然出声很突兀。
     */
    public static void handleCountdownChoice(SdlService svc, Integer choiceId,
                                             com.smartdevicelink.proxy.rpc.enums.TriggerSource selectedBy) {
        com.xigaigai.syncglance.voice.CountdownChoices.Slot slot =
                com.xigaigai.syncglance.voice.CountdownChoices.byChoiceId(choiceId);
        if (slot == null) {
            // 超时或被中断：什么都不做，不要凭空起一个计时器
            Log2.i(TAG, "倒计时：未选择时长（choiceID=" + choiceId + "），不做处理");
            return;
        }

        long sec = slot.seconds;
        int h = (int) (sec / 3600);
        int m = (int) ((sec % 3600) / 60);
        int s = (int) (sec % 60);

        Log2.i(TAG, "倒计时：选定 " + slot.label + "（" + sec + " 秒）");
        svc.doTimer(h, m, s, "COUNTDOWN");

        // 只有"用嘴选"的才复述/弹提示
        if (selectedBy == com.smartdevicelink.proxy.rpc.enums.TriggerSource.TS_VR) {
            feedback(svc, "倒计时 " + slot.speakLabel);
        } else {
            Log2.i(TAG, "倒计时：按键选择，不反馈");
        }
    }

    /**
     * 处理软键按压。
     *
     * 车机回调形如：
     *   OnButtonPress { buttonName: CUSTOM_BUTTON, buttonPressMode: SHORT,
     *                   customButtonID: &lt;我们在 Show.softButtons 里设的 ID&gt; }
     *
     * 注意它<b>不走</b> OnCommand，也不在物理键表里，所以必须单独接。
     */
    public static void handleSoftButton(SdlService svc, Integer id) {
        if (id == null) {
            Log2.w(TAG, "软键：回调未带 customButtonID");
            return;
        }
        Log2.i(TAG, "软键按压 id=" + id);
        switch (id) {
            case SOFT_BTN_PLAY_PAUSE:
                // 软键是"按"的，不是语音 —— 传 MENU 表示不给反馈
                handle(svc, CMD_SOFT_PLAY_PAUSE,
                        com.smartdevicelink.proxy.rpc.enums.TriggerSource.TS_MENU);
                break;
            case SOFT_BTN_NAV:
                svc.getRenderer().swapPage();
                break;
            case SOFT_BTN_TIMER:
                handleTimerKey(svc);
                break;
            default:
                Log2.w(TAG, "软键 id=" + id + " 未绑定");
        }
    }

    /**
     * 第 3 格「计时」键：一次按键走一步。
     *
     * <pre>
     *   未激活            --点-->  正计时开始
     *   倒计时已到 00:00   --点-->  清零          ← 到期后只有手动点才清
     *   走秒中            --点-->  暂停（定格）
     *   暂停中            --点-->  清零
     *   清零后            --点-->  又开始正计时   ← 回到第一态，循环成立
     * </pre>
     *
     * 注意它同时管着倒计时：如果你先在 App 里开了 5 分钟倒计时，
     * 按这个键一样是"先暂停、再清零"，语义一致。
     *
     * <p>★ 倒计时到期后<b>不会</b>自动清除（用户 2026-11-27 的决定）：
     * 屏幕上保留 {@code 00:00}、底栏「计时」键保持高亮，直到用户按下这个键。</p>
     */
    private static void handleTimerKey(SdlService svc) {
        com.xigaigai.syncglance.display.StateRenderer r = svc.getRenderer();
        if (r == null) return;

        if (!r.isTimerActive()) {
            Log2.i(TAG, "计时键：开始正计时");
            svc.doTimer(0, 0, 0, "COUNTUP");
        } else if (r.isTimerExpired()) {
            /*
             * ★ 必须先判到期，再判「在跑」。
             *
             *   倒计时走到 0 之后 timerRunning 仍然是 true（我们没把它停掉），
             *   顺序反了就掉进下面的 PAUSE 分支 —— 用户按「清零」，
             *   车机收到的却是暂停，那一格还是 00:00。
             */
            Log2.i(TAG, "计时键：倒计时已到 00:00 → 清零");
            svc.doTimer(0, 0, 0, "CLEAR");
        } else if (r.isTimerRunning()) {
            Log2.i(TAG, "计时键：暂停");
            svc.doTimer(0, 0, 0, "PAUSE");
        } else {
            Log2.i(TAG, "计时键：清零");
            svc.doTimer(0, 0, 0, "CLEAR");
        }
    }

    // ---------------- 同键别名去重 ----------------

    /**
     * 本车 <b>OK 与 PLAY_PAUSE 是同一个物理键</b>，按一次会收到两条通知：
     *
     * <pre>
     * OnButtonPress { OK,         SHORT }
     * OnButtonPress { PLAY_PAUSE, SHORT }
     * </pre>
     *
     * 只处理其中一条即可，否则：
     *   · 两个键绑同一功能 → 执行两次，切换类动作互相抵消（播放→暂停→播放）
     *   · 两个键绑不同功能 → 一次按键触发两个动作
     *
     * ★ 注意<b>不能</b>按 cmdID 做通用去抖 —— 那会把「用户快速连按同一个键」
     *   也一起吃掉（快速切两首歌，第二下失效）。这里只针对这一对别名合并。
     */

    /** 别名合并的时间窗口。车机两条通知几乎同时到，200ms 足够 */
    private static final long ALIAS_WINDOW_MS = 200;

    /** 上一次<b>真正执行</b>的按键名 */
    private static ButtonName lastHandled = null;
    private static long lastHandledAt = 0;

    /** 这两个键名在硬件上是不是同一个键（且确实是两个不同的名字） */
    private static boolean isSamePhysicalKey(ButtonName a, ButtonName b) {
        if (a == null || b == null || a == b) return false;
        boolean aInPair = (a == ButtonName.OK || a == ButtonName.PLAY_PAUSE);
        boolean bInPair = (b == ButtonName.OK || b == ButtonName.PLAY_PAUSE);
        return aInPair && bInPair;
    }

    /** 处理物理按键 */
    public static void handleButton(SdlService svc, ButtonName btn, ButtonPressMode mode) {
        if (mode != ButtonPressMode.SHORT) return;   // 只响应短按

        if (btn.name().matches("PRESET_[0-9]") &&
                svc.getRenderer().selectDashboard(btn.name().charAt(7) - '0', true)) return;
        KeyMap km = KeyMap.get(svc);
        int cmd = km.commandFor(btn);
        if (cmd == 0) {
            Log2.i(TAG, "按键 " + btn + " 未绑定");
            // 未绑定的不参与别名判定：否则先按 OK（未绑定）、后按 PLAY_PAUSE
            // 时状态会对不上
            return;
        }

        // ★ 同一物理键的第二条通知直接丢弃
        long now = System.currentTimeMillis();
        if (isSamePhysicalKey(btn, lastHandled) && now - lastHandledAt < ALIAS_WINDOW_MS) {
            Log2.i(TAG, "按键 " + btn + " 与 " + lastHandled
                    + " 是同一物理键（" + (now - lastHandledAt) + "ms 内），忽略");
            return;
        }

        lastHandled = btn;
        lastHandledAt = now;

        Log2.i(TAG, "按键 " + btn + " → cmdID=" + cmd);
        // 物理键是"按"的，不是语音 —— 传 MENU 表示不给反馈
        handle(svc, cmd, com.smartdevicelink.proxy.rpc.enums.TriggerSource.TS_MENU);
    }
}

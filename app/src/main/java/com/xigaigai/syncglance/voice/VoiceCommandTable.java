package com.xigaigai.syncglance.voice;

import com.xigaigai.syncglance.service.CommandRouter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 语音命令表 —— <b>单一数据源</b>。
 *
 * <h3>为什么集中在这里</h3>
 * 命令的菜单名、语音说法以前散在 {@code SdlService.buildMenus()} 里，
 * 一条命令只能配一个说法。加英文说法、加同义词之后，如果还散着写，
 * 很容易出现「菜单名改了、语音没改」或者「两个命令用了同一个说法被车机拒绝」。
 *
 * <h3>官方文档的要求（AppLink Android Developers Guide 1.6.0）</h3>
 * <ul>
 *   <li>§6.5 {@code AddCommand.vrCommands}：数组，<b>至少一个非空元素</b>；
 *       没有 vrCommands 的命令语音不可达，没有 menuParams 的命令菜单不可达</li>
 *   <li>§4.1.3.1：<b>不能使用车机全局 VR 命令</b>，会被拒绝 ——
 *       {@code Phone / Navigation / Cancel / Help / USB / AM / FM / Bluetooth Audio}</li>
 *   <li>§6.12.2 {@code RegisterAppInterface.vrSynonyms}：每个 ≤ 40 字符</li>
 * </ul>
 *
 * <h3>⚠️ 说法必须全局唯一</h3>
 * 两个不同 cmdID 用了同一个说法，车机会报 {@code DUPLICATE_NAME}，
 * 后加的那条直接注册失败。本表的说法由 {@link #findDuplicates()} 在
 * 注册前自检。
 */
public final class VoiceCommandTable {

    /** 一条菜单命令 */
    public static final class Cmd {
        public final int cmdId;
        /** 纯语音命令不创建菜单项。 */
        public final String menuName;
        public final Integer parentMenuId;
        /** 语音说法（中英混合，全部注册） */
        public final List<String> vr;

        Cmd(int cmdId, String menuName, Integer parentMenuId, String... vr) {
            this.cmdId = cmdId;
            this.menuName = menuName;
            this.parentMenuId = parentMenuId;
            List<String> list = new ArrayList<>();
            for (String s : vr) {
                if (s != null && !s.trim().isEmpty()) list.add(s.trim());
            }
            if (list.isEmpty() && menuName == null) throw new IllegalArgumentException("命令缺少入口");
            this.vr = Collections.unmodifiableList(list);
        }
    }

    /**
     * 全部命令，<b>顺序即注册顺序</b>。
     *
     * <p>★ 文档 §4.2.2.4：先注册的命令先可用，所以常用的排前面。
     * 而且建议「先发 4~5 条最重要的，其余批量发」。本表按重要度排序。</p>
     */
    public static final List<Cmd> ALL;
    /** 斜线仅作屏幕分隔符，每个词单独注册。 */
    public static final List<String> HELP = java.util.Collections.unmodifiableList(
            java.util.Arrays.asList("播放/暂停/切歌", "上一首/下一首", "正计时/倒计时", "语音帮助"));
    public static final String SPOKEN_NAME = "sync play";
    public static final String SPOKEN_HELP = "您好，我是 " + SPOKEN_NAME + "。"
            + "控制音乐，可以说播放、暂停、上一首或下一首。说切歌，也能切到下一首。"
            + "使用计时器，可以说开始正计时、开始倒计时、暂停计时、继续计时或计时清零。"
            + "开始倒计时后，请按提示选择时长。再听一次，请说语音帮助。";

    static {
        List<Cmd> l = new ArrayList<>();

        // ---------- 音乐（最常用，排最前） ----------
        l.add(new Cmd(CommandRouter.CMD_NEXT, null, null,
                "下一首", "下一曲", "切歌", "跳过",
                "next song", "next track", "skip"));
        l.add(new Cmd(CommandRouter.CMD_HOME_SCREEN, "智能首页", CommandRouter.MENU_DASH, "返回首页"));
        l.add(new Cmd(CommandRouter.CMD_GO_HOME, "导航回家", CommandRouter.MENU_NAV, "导航回家"));
        l.add(new Cmd(CommandRouter.CMD_GO_WORK, "导航去公司", CommandRouter.MENU_NAV, "导航去公司"));
        l.add(new Cmd(CommandRouter.CMD_PLAY, null, null, "播放", "继续", "继续播放", "play", "resume"));
        l.add(new Cmd(CommandRouter.CMD_PAUSE, null, null, "暂停", "暂停播放", "pause"));
        l.add(new Cmd(CommandRouter.CMD_VOICE_HELP, "语音帮助", null,
                "语音帮助", "使用帮助", "怎么使用", "有哪些指令"));
        l.add(new Cmd(CommandRouter.CMD_PREV, null, null,
                "上一首", "上一曲", "前一首",
                "previous song", "last song"));
        l.add(new Cmd(CommandRouter.CMD_SHOW_LYRIC, "显示歌词", CommandRouter.MENU_MUSIC));
        l.add(new Cmd(CommandRouter.CMD_HIDE_LYRIC, "隐藏歌词", CommandRouter.MENU_MUSIC));

        // ---------- 导航 ----------
        l.add(new Cmd(CommandRouter.CMD_NAV_ON, "优先显示导航", CommandRouter.MENU_MUSIC));
        l.add(new Cmd(CommandRouter.CMD_NAV_OFF, "优先显示歌曲", CommandRouter.MENU_MUSIC));

        // ---------- 计时 ----------
        /*
         * ⚠️ 「暂停」这个词只给音乐用（用户 2026-11-30 明确）。
         * 计时器一律带「计时」二字，避免跟音乐的暂停撞车。
         */
        l.add(new Cmd(CommandRouter.CMD_TIMER_UP, "开始正计时", CommandRouter.MENU_TIMER,
                "正计时", "开始正计时", "开始计时",
                "count up", "start counting"));
        l.add(new Cmd(CommandRouter.CMD_TIMER_DOWN, "开始倒计时", CommandRouter.MENU_TIMER,
                "倒计时", "开始倒计时", "定时",
                "countdown", "start countdown", "timer"));
        l.add(new Cmd(CommandRouter.CMD_TIMER_PAUSE, "暂停计时", CommandRouter.MENU_TIMER,
                "暂停计时", "计时暂停",
                "pause timer"));
        l.add(new Cmd(CommandRouter.CMD_TIMER_RESUME, "继续计时", CommandRouter.MENU_TIMER,
                "继续计时", "计时继续",
                "resume timer"));
        l.add(new Cmd(CommandRouter.CMD_TIMER_CLEAR, "清零", CommandRouter.MENU_TIMER,
                "清零", "计时清零", "停止计时",
                "clear timer", "stop timer"));

        ALL = Collections.unmodifiableList(l);
    }

    /** 按 cmdID 找命令（复述时用，拿菜单名） */
    public static Cmd byId(int cmdId) {
        for (Cmd c : ALL) {
            if (c.cmdId == cmdId) return c;
        }
        return null;
    }

    /**
     * 自检：同一说法不能出现在两个命令上。
     *
     * <p>车机会报 {@code DUPLICATE_NAME} 让后注册的那条失败，
     * 而这个错误在实车上只表现为「这条命令不响应」，很难排查。
     * 所以在开发期就把它暴露出来。</p>
     *
     * @return 重复的说法列表；空表示没问题
     */
    public static List<String> findDuplicates() {
        List<String> dup = new ArrayList<>();
        java.util.Map<String, Integer> seen = new java.util.HashMap<>();
        for (Cmd c : ALL) {
            for (String v : c.vr) {
                String key = v.toLowerCase(java.util.Locale.ROOT);
                Integer prev = seen.put(key, c.cmdId);
                if (prev != null && prev != c.cmdId) {
                    dup.add(v + "（cmdID " + prev + " 与 " + c.cmdId + "）");
                }
            }
        }
        return dup;
    }

    private VoiceCommandTable() { }
}

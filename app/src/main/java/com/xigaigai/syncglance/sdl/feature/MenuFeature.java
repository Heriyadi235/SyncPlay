package com.xigaigai.syncglance.sdl.feature;

import com.smartdevicelink.proxy.RPCRequest;
import com.smartdevicelink.proxy.rpc.*;
import com.xigaigai.syncglance.service.CommandRouter;
import com.xigaigai.syncglance.voice.VoiceCommandTable;
import com.xigaigai.syncglance.sdl.rpc.RpcDispatcher.Priority;
import java.util.ArrayList;
import java.util.List;
import java.util.Vector;

/** 构造同一父菜单下的有序请求，发送和响应由会话管理。 */
public final class MenuFeature implements Feature {
    @Override public void register(Plan plan) {
        parent(plan, Resource.MUSIC, CommandRouter.MENU_MUSIC);
        parent(plan, Resource.NAV, CommandRouter.MENU_NAV);
        parent(plan, Resource.TIMER, CommandRouter.MENU_TIMER);
        plan.add(Resource.VOICE, Priority.INITIALIZATION, group(null, null), false);
        parent(plan, Resource.ABOUT, CommandRouter.MENU_ABOUT);
    }

    private void parent(Plan plan, Resource key, int id) {
        plan.add(key, key == Resource.ABOUT ? Priority.BACKGROUND : Priority.INITIALIZATION,
                group(id, key.label), true);
    }

    private final List<RPCRequest> about = new ArrayList<>();

    public MenuFeature(String ver, int code) {
        aboutBlankSeq = 0;      // 占位序号每次重建都从头数
        int nextId = CommandRouter.CMD_ABOUT_BASE + 1;
        nextId = addAboutField(nextId, "版本", ver + "（构建 " + code + "）");
        nextId = addAboutField(nextId, "作者", com.xigaigai.syncglance.util.AppInfo.AUTHOR);
        nextId = addAboutField(nextId, "开源地址", com.xigaigai.syncglance.util.AppInfo.SOURCE);
        nextId = addAboutField(nextId, "开源协议", com.xigaigai.syncglance.util.AppInfo.LICENSE);
        // 追加一页，原菜单 ID 不变。日期、时间和提交号各占一行。
        String buildTime = com.xigaigai.syncglance.util.AppInfo.BUILD_TIME;
        addAboutField(nextId, "编译时间", buildTime.substring(0, 10),
                buildTime.substring(11), "Git " + com.xigaigai.syncglance.util.AppInfo.GIT_REVISION);
    }

    public List<RPCRequest> group(Integer parent, String name) {
        List<RPCRequest> items = new ArrayList<>();
        if (parent != null) {
            AddSubMenu menu = new AddSubMenu();
            menu.setMenuID(parent);
            menu.setMenuName(name);
            items.add(menu);
        }
        for (VoiceCommandTable.Cmd cmd : VoiceCommandTable.ALL) {
            if (java.util.Objects.equals(cmd.parentMenuId, parent)) {
                items.add(buildCommand(cmd.cmdId, cmd.menuName, parent, cmd.vr));
            }
        }
        if (Integer.valueOf(CommandRouter.MENU_ABOUT).equals(parent)) items.addAll(about);
        return items;
    }

    /** 纯语音省略 menuParams，纯菜单省略 vrCommands，不能发送空数组。 */
    public static AddCommand buildCommand(int cmdId, String menuName, Integer parentId,
                                          java.util.List<String> phrases) {
        AddCommand c = new AddCommand();
        c.setCmdID(cmdId);
        if (menuName != null) {
            MenuParams mp = new MenuParams();
            mp.setMenuName(menuName);
            if (parentId != null) mp.setParentID(parentId);
            c.setMenuParams(mp);
        }
        if (!phrases.isEmpty()) c.setVrCommands(new Vector<>(phrases));
        return c;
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

    private int addAboutField(int startId, String label, String... values) {
        java.util.List<String> lines = new java.util.ArrayList<>();
        lines.add(label);
        for (String value : values) lines.addAll(wrapForMenu(value));

        // 补齐到整页；每条的 menuName 必须唯一，否则车机会把同名项合并掉
        while (lines.size() % MENU_PAGE_LINES != 0) {
            aboutBlankSeq++;
            lines.add(blankMenuLine(aboutBlankSeq));
        }

        int id = startId;
        for (String line : lines) {
            // ★ 不注册语音：版本号/作者/地址/协议这些纯展示项，
            //   注册成语音命令只会白占说法、还容易跟别的东西撞车。
            //   文档 §6.5：没有 vrCommands 的命令语音不可达，菜单仍可点。
            about.add(buildCommand(id++, line, CommandRouter.MENU_ABOUT, java.util.Collections.emptyList()));
        }
        return id;
    }

    /**
     * 车机菜单每页几行。
     *
     * <p>实车按 4 行一页翻（用户 2026-12-01 确认）。「关于」的每个字段组都补齐到这个
     * 行数，保证一组独占一页。</p>
     */
    private static final int MENU_PAGE_LINES = 4;

    /**
     * 补齐到整页用的占位串：<b>{@code -} + 60 个空格 + 序号</b>。
     *
     * <p>三次实测后剩下的唯一可行形状（2026-12-01）：</p>
     * <pre>
     *   " "              → REJECTED Provided menu text is invalid.（纯空白）
     *   "      …     1"  → REJECTED（以空白开头也不行）
     *   "____"           → SUCCESS，但同名被车机合并成一条
     * </pre>
     *
     * <p>所以必须<b>可见字符开头</b>（{@code -}）才能过校验，序号负责让 menuName 唯一。
     * 中间塞 60 个空格，把序号推到一屏之外 —— 车机菜单行比正文宽，
     * 20 个空格时序号还会露出来，所以加到 60。</p>
     */
    private static String blankMenuLine(int seq) {
        return BLANK_MENU_LINE_PREFIX + seq;
    }

    /** 占位前缀：一个短横线 + 60 个空格（短横线过校验，空格把序号推出屏幕） */
    private static final String BLANK_MENU_LINE_PREFIX = "-" + " ".repeat(60);

    /** 占位项的全局序号，每次 buildMenus 从 1 重新开始 */
    private int aboutBlankSeq = 0;

    /** 菜单一行能放几个半角单位 = 7 个汉字（车机屏幕容量，见 AGENTS.md 6.2） */
    private static final int MENU_LINE_HALF = 14;

    /**
     * 按车机菜单宽度折行。
     *
     * <p>优先在空格 / `/` / `,` 处断开，避免把单词或网址切得莫名其妙；
     * 没有可断点时才硬切（比如一长串没有分隔符的域名）。</p>
     */
    private static java.util.List<String> wrapForMenu(String text) {
        java.util.List<String> out = new java.util.ArrayList<>();
        String rest = text == null ? "" : text.trim();

        while (!rest.isEmpty()) {
            int used = 0;
            int cut = 0;
            int lastBreak = -1;

            for (int i = 0; i < rest.length(); i++) {
                char c = rest.charAt(i);
                int w = c < 0x80 ? 1 : 2;
                if (used + w > MENU_LINE_HALF) break;
                used += w;
                cut = i + 1;
                if (c == ' ' || c == '/' || c == ',' || c == '·') lastBreak = i;
            }
            if (cut == 0) cut = 1;

            int take = cut;
            if (cut < rest.length() && lastBreak > 0 && lastBreak + 1 < cut) {
                take = lastBreak + 1;          // 断在分隔符之后
            }

            String line = rest.substring(0, take).trim();
            if (!line.isEmpty()) out.add(line);
            rest = rest.substring(take).trim();
        }
        return out;
    }


}

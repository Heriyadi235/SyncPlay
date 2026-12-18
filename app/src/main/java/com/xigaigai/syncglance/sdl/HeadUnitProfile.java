package com.xigaigai.syncglance.sdl;

import java.util.*;

/** 注册回复的协议能力，不用协议宽度推测屏幕可见字符数。 */
public final class HeadUnitProfile {
    public static final HeadUnitProfile UNKNOWN = new HeadUnitProfile(null, null, null,
            Collections.emptySet(), Collections.emptyMap(), Collections.emptySet());
    public final String protocol, display;
    public final Boolean graphics;
    public final Set<String> buttons, clockFormats;
    public final Map<String, Integer> fieldWidths;

    public HeadUnitProfile(String protocol, String display, Boolean graphics,
                           Set<String> buttons, Map<String, Integer> widths, Set<String> clockFormats) {
        this.protocol = protocol;
        this.display = display;
        this.graphics = graphics;
        this.buttons = Collections.unmodifiableSet(new HashSet<>(buttons));
        this.fieldWidths = Collections.unmodifiableMap(new HashMap<>(widths));
        this.clockFormats = Collections.unmodifiableSet(new HashSet<>(clockFormats));
    }

    /** 未上报按键时保持旧版尝试订阅的行为。 */
    public boolean maySubscribe(String name) {
        return buttons.isEmpty() || buttons.contains(name);
    }
}

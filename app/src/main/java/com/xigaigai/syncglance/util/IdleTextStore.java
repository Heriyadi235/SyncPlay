package com.xigaigai.syncglance.util;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 空闲（IDLE）界面第 2~4 行的自定义文本。
 *
 * <h3>第 1 行不在这里</h3>
 * 第 1 行固定是时段问候语（早上好 / 上午好 / 下午好 / 晚上好），
 * 由 {@code StateRenderer.greeting()} 按系统时间算，用户不能改。
 *
 * <h3>留空 = 真的空</h3>
 * 清空并保存后，车机上那一行就是空白，<b>不会</b>回落成默认值。
 * 只有「从没设置过」时才用默认：
 *
 * <pre>
 *   第 2 行默认 = 西改改   （与加这个功能之前的外观一致）
 *   第 3、4 行默认 = 空
 * </pre>
 *
 * <p>每行宽度由界面层限制（7 汉字 / 14 半角，见 {@code SettingsActivity}），
 * 这里只负责存取。</p>
 */
public final class IdleTextStore {

    private static final String PREF = "idle_text";
    /** 对应车机第 2、3、4 行 */
    private static final String[] KEYS = {"line2", "line3", "line4"};
    private static final String DEFAULT_LINE2 = "西改改";

    private static volatile SharedPreferences sp;

    private IdleTextStore() { }

    /** 由 {@code SyncPlayCore.init()} 调用一次 */
    public static void init(Context ctx) {
        if (sp != null) return;
        sp = ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    /**
     * 第 2 / 3 / 4 行当前内容（长度固定 3）。
     *
     * <p>返回新数组，调用方随便改。</p>
     */
    public static String[] lines() {
        SharedPreferences p = sp;
        String[] out = new String[KEYS.length];
        for (int i = 0; i < KEYS.length; i++) {
            String def = (i == 0) ? DEFAULT_LINE2 : "";
            String v = p == null ? def : p.getString(KEYS[i], def);
            out[i] = v == null ? "" : v;
        }
        return out;
    }

    /** 保存三行（长度不足按空处理） */
    public static void save(String[] lines) {
        SharedPreferences p = sp;
        if (p == null) return;
        SharedPreferences.Editor ed = p.edit();
        for (int i = 0; i < KEYS.length; i++) {
            String v = (lines != null && i < lines.length && lines[i] != null)
                    ? lines[i].trim() : "";
            ed.putString(KEYS[i], v);
        }
        ed.apply();
    }

    /** 回到首次安装的默认值 */
    public static void reset() {
        SharedPreferences p = sp;
        if (p == null) return;
        p.edit().clear().apply();
    }
}

package com.xigaigai.syncglance.voice;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Random;

/**
 * 语音反馈：复述确认 + 屏幕提示，以及它们的<b>全局开关</b>。
 *
 * <h3>两个开关（用户 2026-11-30 定，放在设置页）</h3>
 * <ul>
 *   <li>{@link #isSpeakEnabled()} 语音复述 —— 操作完用 TTS 说一句确认</li>
 *   <li>{@link #isAlertEnabled()} 文字反馈 —— 用 Alert 把命令名显示在车机上</li>
 * </ul>
 * 两个开关<b>互相独立</b>，可以只开一个、都开、都关。
 * 默认：语音复述开、文字反馈关（车机上多弹一个窗通常是噪音）。
 *
 * <h3>为什么复述要随机前缀</h3>
 * 每次都是同一句「好的，下一首」会很机械。从池子里随机取一个前缀，
 * 听感自然一些。前缀和动作之间用逗号断开，TTS 停顿更像人说话。
 *
 * <h3>⚠️ Alert 里显示的是什么</h3>
 * 车机的 {@code OnCommand} / 软键回调<b>只带 cmdID，不带用户说的原话</b>
 * （官方文档 §4.2.2.8：VR 是本地语法识别，不返回转写文本）。
 * 所以这里显示的是「我们理解成了哪个命令」，不是「用户说了什么」。
 */
public final class VoiceFeedback {

    private static final String PREF = "voice_prefs";
    private static final String KEY_SPEAK = "speak_enabled";
    private static final String KEY_ALERT = "alert_enabled";

    /** 复述前缀池（随机取一个） */
    private static final String[] PREFIX = {
            "好的，", "没问题，", "收到，", "明白，", "马上，", "行了，", "可以，"
    };

    private static final Random RANDOM = new Random();

    private static volatile SharedPreferences sp;

    /** 必须在能用之前调一次（应用启动时） */
    public static void init(Context ctx) {
        if (sp == null) {
            sp = ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
        }
    }

    /** 语音复述是否开启（默认开） */
    public static boolean isSpeakEnabled() {
        SharedPreferences p = sp;
        return p == null || p.getBoolean(KEY_SPEAK, true);
    }

    public static void setSpeakEnabled(boolean on) {
        SharedPreferences p = sp;
        if (p != null) p.edit().putBoolean(KEY_SPEAK, on).apply();
    }

    /** 文字反馈（用 Alert 把命令名弹到车机上）是否开启（<b>默认关</b>） */
    public static boolean isAlertEnabled() {
        SharedPreferences p = sp;
        return p != null && p.getBoolean(KEY_ALERT, false);
    }

    public static void setAlertEnabled(boolean on) {
        SharedPreferences p = sp;
        if (p != null) p.edit().putBoolean(KEY_ALERT, on).apply();
    }

    /**
     * 生成一句带随机前缀的复述。
     *
     * @param action 动作描述，例如「下一首」「已暂停」「倒计时 5 分钟」
     * @return 例如「好的，下一首」；调用方负责判断开关
     */
    public static String confirmText(String action) {
        if (action == null || action.isEmpty()) return "";
        return PREFIX[RANDOM.nextInt(PREFIX.length)] + action;
    }

    private VoiceFeedback() { }
}

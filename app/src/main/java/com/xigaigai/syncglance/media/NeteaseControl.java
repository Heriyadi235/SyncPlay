package com.xigaigai.syncglance.media;

import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;

import com.xigaigai.syncglance.service.NotificationCatcher;
import com.xigaigai.syncglance.util.Log2;

/**
 * 播放器控制（当前主要服务网易云，实际上任何注册了 MediaSession 的播放器都适用）。
 *
 * <h3>两条通道，优先级不同（2026-11-30 实车修正）</h3>
 *
 * <pre>
 *   ① MediaController.getTransportControls()  ← 首选
 *   ② AudioManager.dispatchMediaKeyEvent()    ← 兜底
 * </pre>
 *
 * <p><b>为什么按键不能当主通道</b>：系统派发媒体键时并不是广播，而是投递给
 * <b>当前的 media button session</b>。这个会话只有在某个播放器的
 * {@code PlaybackState} 曾经是 {@code PLAYING} 并且被系统记录之后才会存在。
 * 一旦播放器是「暂停着新注册的会话」（蓝牙音频断连重建、播放器被系统回收后重启、
 * 车机刚连上时都是这种情况），系统那边就是 {@code Media button session is null}，
 * 按键被<b>直接丢弃</b>，日志里只会看到我们「发了键」，车机上却毫无反应。</p>
 *
 * <p>实车取证（2026-11-30）：暂停态下点车机「播放」软键，
 * {@code dumpsys media_session} 显示 {@code Media button session is null}，
 * 网易云始终保持 {@code PAUSED}；把会话弄成 PLAYING 之后再发同一个键立刻生效。
 * 直接调 {@code TransportControls.play()} 不经过这条路由，暂停态也能把歌放起来。</p>
 *
 * <p>兜底通道保留：控制器为 null（会话还没绑上、被回收、或播放器不暴露会话）时，
 * 按键至少还有机会。</p>
 */
public final class NeteaseControl {

    private static final String TAG = "Netease";
    public static final String PKG = "com.netease.cloudmusic";

    private NeteaseControl() { }

    /**
     * 开始播放。
     *
     * 关键：**已经在播放就不发播放键**。
     * 很多手机连上车载蓝牙时会自动按一次播放，重复发会导致播放/暂停来回切。
     *
     * 策略：
     *   1. 先查当前是否在播放 → 在播就什么都不做
     *   2. 没在播才启动 app + 发播放键
     */
    public static void startPlayback(Context ctx) {
        if (NotificationCatcher.isCurrentlyPlaying()) {
            Log2.i(TAG, "已在播放中（" + NotificationCatcher.getLastTitle()
                    + "），不重复发送播放键");
            return;
        }

        Log2.i(TAG, "当前未播放，先尝试只发播放键");

        // ★ 优先只发播放键，绝对不把网易云界面拉到前台。
        //
        //   历史行为：以前这里会 launchApp()，因为网易云没在前台时不响应按键。
        //   但那样每次点「播放网易云」都会跳出网易云主界面，在车里非常碍事 ——
        //   用户要的是"手机在兜里也能放歌"，不是"打开网易云"。
        //
        //   新策略：
        //     1. 先走会话 play()（暂停态下唯一可靠的路，见类注释），失败再发 PLAY 键
        //     2. 1.5 秒后仍没在播，才退回启动界面（此时是必要条件，不是打扰）
        if (!transport().play()) sendMediaKey(ctx, KeyEvent.KEYCODE_MEDIA_PLAY);

        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (NotificationCatcher.isCurrentlyPlaying()) {
                Log2.i(TAG, "媒体键已生效，未拉起界面");
                return;
            }
            Log2.i(TAG, "媒体键无效，改为启动网易云界面");
            if (launchApp(ctx)) {
                new Handler(Looper.getMainLooper()).postDelayed(() -> {
                    if (!NotificationCatcher.isCurrentlyPlaying()) {
                        if (!transport().play()) sendMediaKey(ctx, KeyEvent.KEYCODE_MEDIA_PLAY);
                    }
                }, 1200);
            }
        }, 1500);
    }

    /** 只发播放键（已经检查过状态） */
    public static void resume(Context ctx) {
        if (NotificationCatcher.isCurrentlyPlaying()) {
            Log2.i(TAG, "已在播放，跳过");
            return;
        }
        if (transport().play()) return;
        sendMediaKey(ctx, KeyEvent.KEYCODE_MEDIA_PLAY);
    }

    /** 只发暂停键 */
    public static void pause(Context ctx) {
        if (transport().pause()) return;
        sendMediaKey(ctx, KeyEvent.KEYCODE_MEDIA_PAUSE);
    }

    /** 返回与本次控制一致的语音反馈，系统切换键无法预知方向。 */
    public static String toggle(Context ctx) {
        Transport target = transport();
        NotificationCatcher.Playback state = NotificationCatcher.playbackOf(target.mc);
        Log2.i(TAG, "切换前的会话状态 " + state);
        if (state == NotificationCatcher.Playback.PLAYING && target.pause()) return "已暂停";
        if (state == NotificationCatcher.Playback.PAUSED && target.play()) return "开始播放";
        sendMediaKey(ctx, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
        return "切换播放状态";
    }

    public static void next(Context ctx) {
        if (transport().skipToNext()) return;
        sendMediaKey(ctx, KeyEvent.KEYCODE_MEDIA_NEXT);
    }

    public static void previous(Context ctx) {
        if (transport().skipToPrevious()) return;
        sendMediaKey(ctx, KeyEvent.KEYCODE_MEDIA_PREVIOUS);
    }

    // ---------------- 内部 ----------------

    /**
     * 走会话通道的一次尝试。
     *
     * <p>每次调用现场取控制器（会话可能刚被换掉），拿不到或抛异常就返回 false，
     * 由调用方回落到媒体按键。</p>
     */
    private static Transport transport() {
        return new Transport(NotificationCatcher.getBoundController());
    }

    private static final class Transport {
        private final android.media.session.MediaController mc;

        Transport(android.media.session.MediaController mc) { this.mc = mc; }

        boolean play()     { return call("play", c -> c.getTransportControls().play()); }
        boolean pause()    { return call("pause", c -> c.getTransportControls().pause()); }
        boolean skipToNext()     { return call("skipToNext", c -> c.getTransportControls().skipToNext()); }
        boolean skipToPrevious() { return call("skipToPrevious", c -> c.getTransportControls().skipToPrevious()); }

        private interface Action { void run(android.media.session.MediaController c); }

        private boolean call(String what, Action a) {
            if (mc == null) {
                Log2.i(TAG, "会话未绑定，回落媒体按键");
                return false;
            }
            try {
                a.run(mc);
                Log2.i(TAG, "→ 会话 " + what + "()");
                return true;
            } catch (Exception e) {
                Log2.w(TAG, "会话 " + what + "() 失败（" + e.getClass().getSimpleName()
                        + "），回落媒体按键");
                return false;
            }
        }
    }

    /** 启动网易云主界面 */
    private static boolean launchApp(Context ctx) {
        try {
            Intent i = ctx.getPackageManager().getLaunchIntentForPackage(PKG);
            if (i == null) {
                Log2.w(TAG, "找不到网易云的启动入口");
                return false;
            }
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
            Log2.i(TAG, "已启动网易云");
            return true;
        } catch (Exception e) {
            Log2.e(TAG, "启动网易云失败", e);
            return false;
        }
    }

    /**
     * 发一个媒体按键事件（兜底通道）。
     *
     * 用 AudioManager.dispatchMediaKeyEvent —— 系统级 API，会投递给当前的
     * media button session。注意这个会话在暂停态下可能是 null（见类注释），
     * 所以它只能当兜底。
     */
    private static void sendMediaKey(Context ctx, int keyCode) {
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) {
                Log2.w(TAG, "AudioManager 不可用");
                return;
            }
            long now = System.currentTimeMillis();
            KeyEvent down = new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0);
            KeyEvent up = new KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0);
            am.dispatchMediaKeyEvent(down);
            am.dispatchMediaKeyEvent(up);
            Log2.i(TAG, "→ 回落媒体按键 " + KeyEvent.keyCodeToString(keyCode));
        } catch (Exception e) {
            Log2.e(TAG, "发送媒体按键失败", e);
        }
    }
}

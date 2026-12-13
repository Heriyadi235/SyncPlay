package com.xigaigai.syncglance.service;

import android.app.Notification;
import android.content.ComponentName;
import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import com.xigaigai.syncglance.model.NowPlaying;
import com.xigaigai.syncglance.util.Log2;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 通知监听：整个 app 的音乐/导航数据入口。
 *
 * 两条职责：
 *   1. 【调试】把所有通知原样全量 dump 到日志——阶段 1 的核心任务，
 *      用来抓出高德/百度/网易云通知的真实格式，然后才写解析规则。
 *   2. 【生产】从中等取媒体会话，更新 NowPlaying。
 *
 * 只需一个权限：通知使用权（用户在系统设置里手动开）。
 * 不需要签名级的 MEDIA_CONTENT_CONTROL —— 通过通知里的
 * EXTRA_MEDIA_SESSION 拿 MediaSession.Token 就够了。
 */
public class NotificationCatcher extends NotificationListenerService {

    private static final String TAG = "Notif";

    /** 已知的音乐 app 包名（用于日志归类，不作为过滤条件） */
    private static final String[] KNOWN_MUSIC = {
            "com.netease.cloudmusic",           // 网易云音乐
            "com.tencent.qqmusic",              // QQ 音乐
            "com.kugou.android",                // 酷狗
            "com.spotify.music",
            "com.google.android.apps.youtube.music",
    };

    /** 已知的导航 app 包名 */
    private static final String[] KNOWN_NAV = {
            "com.autonavi.minimap",             // 高德地图
            "com.baidu.BaiduMap",               // 百度地图
            "com.baidu.naviauto",               // 百度地图车机版
            "com.tencent.map",                  // 腾讯地图
            "com.google.android.apps.maps",
    };

    public interface MusicListener {
        void onNowPlaying(NowPlaying np);

        /** 音乐通知消失（播放器退出 / 媒体控件被划掉） */
        void onMusicGone();
    }

    private static volatile NotificationCatcher instance;
    private static MusicListener musicListener;

    /** 最近一次抓到的播放状态（供外部判断是否真需要发播放键） */
    private static volatile boolean lastPlaying = false;
    private static volatile long lastPlayingUpdateAt = 0;
    private static volatile String lastTitle = null;

    public static NotificationCatcher getInstance() { return instance; }

    public static void setMusicListener(MusicListener l) { musicListener = l; }

    // ---------------- MediaSession 主线（2026-11-29）----------------

    /*
     * 为什么要有这条主线：
     *   以前只从通知 extras 里掏 EXTRA_MEDIA_SESSION 再读 session —— 绕了一圈，
     *   而且 **Android 15 会把「被判为敏感」的通知内容对我们打码**（实测网易云某首歌
     *   title 变成应用名、text 变成「已隐藏敏感通知内容」），连带 token 也拿不到，
     *   于是歌名没了、歌词也就上不了屏。
     *
     *   官方姿势是直接盯 MediaSession：
     *     MediaSessionManager.addOnActiveSessionsChangedListener()  → 会话出现/消失
     *     MediaController.Callback                                  → 换歌/播放态变化
     *   这条通道不受通知打码影响，而且换歌是推送而不是等通知。
     */

    private MediaSessionManager sessionMgr;
    private MediaSessionManager.OnActiveSessionsChangedListener sessionsListener;
    private volatile MediaController boundController;
    private volatile MediaSession.Token displayedToken;
    private String displayedNotificationKey;
    private MediaController.Callback controllerCallback;
    /** 「暂无活跃媒体会话」只报一次，别每轮都刷 */
    private boolean warnedNoSession = false;
    /** 会话通道的异常也只报一次（真出问题时要能看见，但不能刷屏） */
    private String lastSessionError;

    /**
     * 播放位置插值的上限（毫秒）。
     *
     * <p>位置快照要按「距上次更新过了多久」往前推，但前提是那个时间戳<b>可信</b>。
     * 切歌瞬间 {@code onMetadataChanged} 先到、{@code PlaybackState} 还是上一首的旧快照，
     * 此时时间戳可能是几十秒前的，直接相加会算出荒谬的位置（实车抓到「十分十二寸」
     * 刚开始就显示 1:32）。超过这个值就当作时间戳陈旧，不插值、只用原始 position。</p>
     *
     * <p>取值依据：正常轮询间隔 900ms（{@code StateRenderer.POSITION_POLL_MS}），
     * 2 秒已经足够宽松，不会误伤正常推进。</p>
     */
    private static final long MAX_INTERP_MS = 2_000;

    /**
     * 主动刷新一次播放状态。
     *
     * 通知只在内容变化时才会发，播放中的歌曲位置不会每秒推送，
     * 所以需要这个方法来按需拉取最新的 positionMs。
     *
     * @return 最新状态；拿不到返回 null
     */
    public NowPlaying pollNowPlaying() {
        // ① 主路：已绑定的 session —— 官方数据源，不受通知打码影响，也不用枚举
        NowPlaying np = nowPlayingFrom(boundController);
        if (np != null) return np;

        // ② 缓存失效（会话重建/刚启动）：重新枚举一次并绑定
        try {
            MediaSessionManager mgr =
                    (MediaSessionManager) getSystemService(MEDIA_SESSION_SERVICE);
            if (mgr != null) {
                MediaController picked = pickController(mgr.getActiveSessions(listenerComponent()));
                if (picked != null) {
                    bindController(picked);
                    np = nowPlayingFrom(picked);
                    if (np != null) return np;
                }
            }
        } catch (Exception e) {
            warnSessionError("poll", e);
        }

        // ③ 最后回落：通知 extras 里的 token（老路。Android 15 打码时会失败，普通场景仍有效）
        try {
            StatusBarNotification[] list = getActiveNotifications();
            if (list == null) return null;
            return nowPlayingFrom(pickNotification(list, null, null));
        } catch (Exception e) {
            warnSessionError("poll(notif)", e);
        }
        return null;
    }

    public enum Playback { PLAYING, PAUSED, UNKNOWN }

    static Playback resolvePlayback(Integer state, boolean cachedPlaying, long ageMs) {
        if (state == null) {
            if (ageMs < 0 || ageMs > 30_000) return Playback.UNKNOWN;
            return cachedPlaying ? Playback.PLAYING : Playback.PAUSED;
        }
        switch (state) {
            case PlaybackState.STATE_PLAYING: return Playback.PLAYING;
            case PlaybackState.STATE_PAUSED:
            case PlaybackState.STATE_STOPPED: return Playback.PAUSED;
            default: return Playback.UNKNOWN;
        }
    }

    /** 播放器可能整首歌都不推新状态。优先读取按键所控制的会话。 */
    public static Playback playbackOf(MediaController controller) {
        if (controller == null) return Playback.UNKNOWN;
        PlaybackState state = null;
        try {
            state = controller.getPlaybackState();
        } catch (RuntimeException e) {
            Log2.w(TAG, "读取播放状态失败，检查同一会话的最近缓存");
        }
        NotificationCatcher listener = instance;
        if (listener == null || controller != listener.boundController) return Playback.UNKNOWN;
        long age = controller.getSessionToken().equals(listener.displayedToken)
                ? android.os.SystemClock.elapsedRealtime() - lastPlayingUpdateAt : -1;
        return resolvePlayback(state == null ? null : state.getState(), lastPlaying, age);
    }

    public static boolean isCurrentlyPlaying() {
        return playbackOf(getBoundController()) == Playback.PLAYING;
    }

    /** 最近一首歌的名字，用于日志 */
    public static String getLastTitle() { return lastTitle; }

    /**
     * 当前绑定的媒体控制器（可能为 null）。
     *
     * <p>★ 为什么要把这个交给外部：车机软键的播放/暂停<b>不能再走
     * {@code dispatchMediaKeyEvent}</b> —— 系统是把媒体键投给「media button session」的，
     * 而该会话只在某个播放器<b>以 PLAYING 状态被系统记录过</b>之后才存在。暂停态下
     * 它是 {@code null}，按键被直接丢弃（2026-11-30 实车取证：{@code Media button
     * session is null} → 按键无效）。直接调 {@link MediaController.TransportControls}
     * 不经过那条路由，暂停态也能把歌放起来。</p>
     */
    public static MediaController getBoundController() {
        NotificationCatcher c = instance;
        return c == null ? null : c.boundController;
    }

    /** 通知权限是否已授予 */
    public static boolean isEnabled(Context ctx) {
        String flat = android.provider.Settings.Secure.getString(
                ctx.getContentResolver(), "enabled_notification_listeners");
        if (flat == null) return false;
        String me = new ComponentName(ctx, NotificationCatcher.class).flattenToString();
        String meShort = new ComponentName(ctx, NotificationCatcher.class).flattenToShortString();
        return flat.contains(me) || flat.contains(meShort);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        Log2.init(this);
        Log2.i(TAG, "通知监听服务已启动");
        // 把已有的通知也 dump 一遍
        dumpActive("启动时已有通知");
    }

    @Override
    public void onDestroy() {
        instance = null;
        stopSessionTracking();
        Log2.i(TAG, "通知监听服务已停止");
        super.onDestroy();
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        Log2.i(TAG, "已连通知服务");
        dumpActive("连接后已有通知");
        // 有通知使用权之后，才能调 MediaSessionManager 的 API
        startSessionTracking();
    }

    @Override
    public void onListenerDisconnected() {
        Log2.w(TAG, "通知服务断开，尝试重连");
        stopSessionTracking();
        try { requestRebind(new ComponentName(this, NotificationCatcher.class)); }
        catch (Exception ignored) { }
        super.onListenerDisconnected();
    }

    // ---------------- MediaSession 跟踪实现 ----------------

    private ComponentName listenerComponent() {
        return new ComponentName(this, NotificationCatcher.class);
    }

    /** 开始跟踪活跃媒体会话。必须在「通知使用权已授予」之后调用。 */
    private void startSessionTracking() {
        if (sessionsListener != null) return;
        try {
            if (sessionMgr == null) {
                sessionMgr = (MediaSessionManager) getSystemService(MEDIA_SESSION_SERVICE);
            }
            if (sessionMgr == null) {
                Log2.w(TAG, "拿不到 MediaSessionManager，媒体会话通道不可用");
                return;
            }
            sessionsListener = list -> onActiveSessionsChanged(list);
            sessionMgr.addOnActiveSessionsChangedListener(sessionsListener, listenerComponent());
            // 注册后主动拉一次：很多 ROM 不会立刻回调当前列表
            onActiveSessionsChanged(sessionMgr.getActiveSessions(listenerComponent()));
            Log2.i(TAG, "开始跟踪媒体会话");
        } catch (Exception e) {
            // 权限被撤销 / 个别 ROM 限制 —— 明确记下来，别静默
            Log2.w(TAG, "跟踪媒体会话失败（通知使用权是否被撤销？）: "
                    + e.getClass().getSimpleName() + " " + e.getMessage());
            sessionsListener = null;
        }
    }

    private void stopSessionTracking() {
        if (sessionsListener != null && sessionMgr != null) {
            try { sessionMgr.removeOnActiveSessionsChangedListener(sessionsListener); }
            catch (Exception ignored) { }
        }
        sessionsListener = null;
        unbindController();
    }

    /** 会话列表变化（官方已按优先级排序，index 0 最重要） */
    private void onActiveSessionsChanged(List<MediaController> list) {
        try {
            MediaController picked = pickController(list);
            if (picked == null) {
                if (!warnedNoSession) {
                    warnedNoSession = true;
                    Log2.i(TAG, "暂无活跃媒体会话");
                }
                unbindController();
                restoreFromNotifications(null, null);
                return;
            }
            warnedNoSession = false;
            bindController(picked);
        } catch (Exception e) {
            warnSessionError("onActiveSessionsChanged", e);
        }
    }

    /** 正在播放优先，同状态优先已知播放器，再保留当前会话；其余沿用系统次序。 */
    private MediaController pickController(List<MediaController> list) {
        MediaController best = null;
        int bestRank = -1;
        if (list == null) return null;
        for (MediaController c : list) {
            if (c == null) continue;
            PlaybackState state = c.getPlaybackState();
            boolean playing = state != null && state.getState() == PlaybackState.STATE_PLAYING;
            int rank = sessionRank(playing, matches(c.getPackageName(), KNOWN_MUSIC),
                    c.getSessionToken().equals(displayedToken));
            if (rank > bestRank) {
                best = c;
                bestRank = rank;
            }
        }
        return best;
    }

    static int sessionRank(boolean playing, boolean known, boolean current) {
        return (playing ? 4 : 0) + (known ? 2 : 0) + (current ? 1 : 0);
    }

    /** 绑定控制器并挂回调；同一对象重复绑定只补一次推送 */
    private void bindController(MediaController c) {
        if (c == null) return;
        if (boundController != null && c.getSessionToken().equals(boundController.getSessionToken())) {
            emit(boundController, "session", null);
            return;
        }
        unbindController();
        boundController = c;

        final MediaController target = c;   // 回调里用捕获的实例，避免重绑后指向错的对象
        controllerCallback = new MediaController.Callback() {
            @Override
            public void onMetadataChanged(MediaMetadata metadata) {
                if (target == boundController) emit(target, "session", null);
            }

            @Override
            public void onPlaybackStateChanged(PlaybackState state) {
                if (target != boundController) return;
                if (lastPlaying && state != null && state.getState() != PlaybackState.STATE_PLAYING) {
                    reconcileMedia(null, null);
                } else {
                    emit(target, "session", null);
                }
            }

            @Override
            public void onSessionDestroyed() {
                if (target != boundController) return;
                unbindController();
                reconcileMedia(null, target.getSessionToken());
            }
        };

        try {
            c.registerCallback(controllerCallback,
                    new android.os.Handler(android.os.Looper.getMainLooper()));
            Log2.i(TAG, "绑定媒体会话: " + c.getPackageName());
        } catch (Exception e) {
            warnSessionError("registerCallback", e);
            controllerCallback = null;
            boundController = null;
            emit(c, "session", null);
            return;
        }
        emit(c, "session", null);
    }

    private void unbindController() {
        if (boundController != null && controllerCallback != null) {
            try { boundController.unregisterCallback(controllerCallback); }
            catch (Exception ignored) { }
        }
        boundController = null;
        controllerCallback = null;
    }

    /** 会话相关异常只报一次，但必须报出来（以前是 `catch (Exception ignored)`） */
    private void warnSessionError(String where, Exception e) {
        String key = where + "|" + e.getClass().getSimpleName();
        if (key.equals(lastSessionError)) return;
        lastSessionError = key;
        Log2.w(TAG, "媒体会话异常(" + where + "): "
                + e.getClass().getSimpleName() + " " + e.getMessage());
    }

    /**
     * 把一个 controller 的当前状态组装成 {@link NowPlaying}；没有有效数据返回 null。
     * 会话通道和通知通道共用这一处，避免两套解析逻辑跑偏。
     */
    private NowPlaying nowPlayingFrom(MediaController c) {
        if (c == null) return null;
        try {
            MediaMetadata md = c.getMetadata();
            if (md == null) return null;

            NowPlaying np = new NowPlaying();
            np.title = str(md, MediaMetadata.METADATA_KEY_TITLE);
            np.artist = str(md, MediaMetadata.METADATA_KEY_ARTIST);
            np.album = str(md, MediaMetadata.METADATA_KEY_ALBUM);
            np.durationMs = md.getLong(MediaMetadata.METADATA_KEY_DURATION);
            np.mediaId = str(md, MediaMetadata.METADATA_KEY_MEDIA_ID);
            np.sourcePackage = c.getPackageName();

            PlaybackState ps = c.getPlaybackState();
            if (ps != null) {
                /*
                 * 位置是「某一时刻的快照」，正在播放时要按流逝时间插值。
                 *
                 * ★ 但这里有两个必须挡住的情况（2026-11-30 实车日志抓到）：
                 *
                 *   切歌瞬间，onMetadataChanged 先到（歌名已换成新歌），
                 *   而 PlaybackState 还是**上一首的旧快照** ——
                 *   getPosition() / getLastPositionUpdateTime() 都还没刷新。
                 *   于是 since = 现在 - 很旧的时间戳 = 一个很大的值，
                 *   插值后算出荒谬的位置。
                 *
                 *   实车证据（十分十二寸 刚开始放就显示 1:32）：
                 *     21:22:29.655  媒体(session): 十分十二寸 [播放] 586s
                 *     21:22:29.809  [Render] 时钟 → 播放时间 01:32 / 总长 09:46
                 *   1:32 既不是新歌位置(应为 0)，也不是上一首"霞光"(2:37)的位置。
                 *
                 *   两道闸：
                 *     ① 插值上限 MAX_INTERP_MS —— 正常轮询间隔是 900ms，
                 *        时间戳超过 2 秒就很可能是陈旧的，不能信
                 *     ② 位置不得超过总时长 —— 兜住任何算飞的数
                 */
                long base = Math.max(0, ps.getPosition());
                long since = android.os.SystemClock.elapsedRealtime()
                        - ps.getLastPositionUpdateTime();
                if (ps.getState() == PlaybackState.STATE_PLAYING
                        && since > 0 && since < MAX_INTERP_MS) {
                    base += since;
                }
                long dur = np.durationMs;
                if (dur > 0 && base > dur) base = dur;
                np.positionMs = base;
                np.playing = ps.getState() == PlaybackState.STATE_PLAYING;
            }
            if (!np.hasData()) return null;
            suppressStalePositionOnSwitch(np);
            return np;
        } catch (Exception e) {
            return null;
        }
    }

    /** 上一次采样看到的歌（title + mediaId），用于判定「换歌了」 */
    private String lastSeenSongKey;
    /** 判定换歌后，还要再忽略位置的采样次数 */
    private int stalePositionSkipLeft = 0;

    /**
     * 换歌瞬间的 position 不可信，强制归零（2026-11-30 实车日志抓到）。
     *
     * <h3>现象</h3>
     * 切到新歌时，车机时钟从一个**残留值**起表。实车证据：
     * <pre>
     *   21:44:05  ラブ・ストーリー [播放]  → 时钟 00:00   ✅
     *   21:44:21  プラスティック・ラヴ [播放] → 时钟 00:15   ❌ 新歌应为 0
     * </pre>
     * 这个 15 秒正是上一首歌「ラブ・ストーリー」播过的时长 ——
     * 说明切歌瞬间 {@code PlaybackState} 里装的还是**上一首的 position**，
     * 而 {@code MediaMetadata} 已经是新歌（{@code onMetadataChanged} 先到）。
     *
     * <p>靠 {@link #MAX_INTERP_MS} 那道闸挡不住它：那挡的是「时间戳陈旧」，
     * 这里 position 本身就是旧值、时间戳却是新的。</p>
     *
     * <h3>做法</h3>
     * 用「歌名 + mediaId」识别换歌。发现换歌后：
     * <ol>
     *   <li>本次采样位置归 0</li>
     *   <li>再忽略 {@link #STALE_SKIP_SAMPLES} 次采样的位置（等网易云把
     *       PlaybackState 真正切到新歌）</li>
     * </ol>
     * 之后恢复正常，位置由心跳接管 —— 用户拖到中间也能正确读到。
     *
     * <p>⚠️ 代价：点「上一曲」回到一首**记住过位置**的歌时，开头会短暂显示 00:00，
     * 约 2 秒后心跳读到真实位置再纠正。可接受（总比显示错误值强）。</p>
     */
    private void suppressStalePositionOnSwitch(NowPlaying np) {
        String key = (np.title == null ? "" : np.title) + "\u0001"
                + (np.mediaId == null ? "" : np.mediaId);

        if (lastSeenSongKey == null) {
            lastSeenSongKey = key;          // 首次采样，没有「上一次」可比
            return;
        }
        if (!key.equals(lastSeenSongKey)) {
            lastSeenSongKey = key;
            stalePositionSkipLeft = STALE_SKIP_SAMPLES;
            Log2.i(TAG, "检测到换歌 → 忽略 " + STALE_SKIP_SAMPLES
                    + " 次位置采样（切歌瞬间的 PlaybackState 还是上一首的）: "
                    + (np.title == null ? "?" : np.title));
        }
        if (stalePositionSkipLeft > 0) {
            stalePositionSkipLeft--;
            np.positionMs = 0;
        }
    }

    /** 换歌后忽略位置采样的次数（每次采样约 900ms，2 次 ≈ 1.8 秒） */
    private static final int STALE_SKIP_SAMPLES = 2;

    /** 把状态推给上层（缓存 + 日志降噪 + 回调） */
    private void emit(MediaController c, String source, Bundle notifExtras) {
        NowPlaying np = nowPlayingFrom(c);
        if (np == null) return;

        if (!c.getSessionToken().equals(displayedToken)) displayedNotificationKey = null;
        displayedToken = c.getSessionToken();
        lastPlaying = np.playing;
        lastPlayingUpdateAt = android.os.SystemClock.elapsedRealtime();
        lastTitle = np.title;

        String sig = np.title + "|" + np.artist + "|" + np.playing
                + "|" + (np.positionMs / 10_000);
        if (!sig.equals(lastSessionLog)) {
            lastSessionLog = sig;
            Log2.i(TAG, "媒体(" + source + "): " + np);
        }

        MusicListener l = musicListener;
        if (l != null) l.onNowPlaying(np);

        try {
            MediaMetadata md = c.getMetadata();
            if (md != null) dumpMetadataKeys(md, notifExtras);
        } catch (Exception ignored) { }
    }

    // ---------------- 通知到达 ----------------

    /** 上次每个包的通知内容指纹，用来去重 */
    private final java.util.Map<String, String> lastFingerprint = new java.util.HashMap<>();

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null) return;

        String pkg = sbn.getPackageName();
        boolean isMusic = matches(pkg, KNOWN_MUSIC);
        boolean isNav = matches(pkg, KNOWN_NAV);

        if (isMusic || isNav) {
            logOneLine(sbn, isNav ? "导航" : "音乐");
        }

        // ★ 高德发通知 = 它活着并在工作 —— 顺手探一下连接是否还有效
        //
        //   为什么不只依赖回调：高德被 force-stop 时系统不保证回调
        //   onServiceDisconnected/onBindingDied，registered 会"假活"，
        //   界面就会一直显示已连接、按钮也不肯重连。
        //   这里用 binder 主动探活（isBinderAlive 零 IPC + pingBinder 更严格），
        //   发现已死就重建。见 docs/development.md 8.28。
        //
        //   只在「收到高德通知」这个事件上做，不做轮询。
        if ("com.autonavi.minimap".equals(pkg)) {
            try {
                com.xigaigai.syncglance.nav.AmapLinkClient amap =
                        com.xigaigai.syncglance.nav.AmapLinkClient.get(this);
                if (amap.isRegistered()) {
                    amap.probe(true);      // 探活；死了他自己会重绑
                } else {
                    amap.wakeUp();         // 没连上：这次通知就是"高德启动了"的信号
                }
            } catch (Exception e) {
                Log2.w(TAG, "触发 AmapLink 失败: " + e.getMessage());
            }
        }

        // 从通知里取媒体会话
        tryExtractMedia(sbn);
    }

    /**
     * 一行式通知日志。
     * 内容没变就不打——网易云/高德每隔几秒刷一次，去重能省掉大量重复。
     */
    /** Android 15 对 listener 打码时，text 会被换成这个占位串 */
    private static final String REDACTED_TEXT = "已隐藏敏感通知内容";

    private void logOneLine(StatusBarNotification sbn, String kind) {
        String pkg = sbn.getPackageName();
        Notification n = sbn.getNotification();
        if (n == null) return;

        Bundle ex = n.extras;
        String title = ex == null ? "" : str(ex.getCharSequence(Notification.EXTRA_TITLE));
        String text = ex == null ? "" : str(ex.getCharSequence(Notification.EXTRA_TEXT));
        String sub = ex == null ? "" : str(ex.getCharSequence(Notification.EXTRA_SUB_TEXT));

        /*
         * Android 15：被判为「敏感」的通知内容不会发给 listener，
         * title 变成应用名、text 变成占位串（实测网易云某首歌就会这样）。
         * 这时别把它当正常内容记 —— 明确写出来，否则排查时一头雾水。
         */
        if (REDACTED_TEXT.equals(text) || REDACTED_TEXT.equals(title)) {
            Log2.i(TAG, "[" + kind + "] ⚠ 通知被系统打码（Android 15 敏感通知），改走 MediaSession");
            return;
        }

        String fp = title + "|" + text + "|" + sub;
        if (fp.equals(lastFingerprint.get(pkg))) return;   // 没变，不打
        lastFingerprint.put(pkg, fp);

        StringBuilder sb = new StringBuilder();
        sb.append("[").append(kind).append("] ");
        if (!title.isEmpty()) sb.append(title);
        if (!text.isEmpty()) {
            if (sb.charAt(sb.length() - 1) != ' ') sb.append(" / ");
            sb.append(text);
        }
        if (!sub.isEmpty()) sb.append(" | ").append(sub);

        Log2.i(TAG, sb.toString());
    }

    private static String str(CharSequence cs) {
        if (cs == null) return "";
        String s = cs.toString().trim();
        return s.length() > 60 ? s.substring(0, 60) + "…" : s;
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        if (sbn == null) return;
        String pkg = sbn.getPackageName();
        if (matches(pkg, KNOWN_NAV) || matches(pkg, KNOWN_MUSIC)) {
            boolean music = matches(pkg, KNOWN_MUSIC);
            Log2.i(TAG, "[" + (music ? "音乐" : "导航") + "] 通知移除");
            lastFingerprint.remove(pkg);

        }
        MediaSession.Token token = notificationToken(sbn);
        if ((token != null && token.equals(displayedToken))
                || sbn.getKey().equals(displayedNotificationKey)) {
            reconcileMedia(sbn.getKey(), null);
        }
    }

    // ---------------- 全量 dump（阶段 1 核心）----------------

    private void dumpActive(String why) {
        StatusBarNotification[] list;
        try { list = getActiveNotifications(); }
        catch (Exception e) { return; }
        if (list == null || list.length == 0) {
            Log2.i(TAG, why + "：没有");
            return;
        }
        int known = 0;
        for (StatusBarNotification sbn : list) {
            String pkg = sbn.getPackageName();
            if (matches(pkg, KNOWN_MUSIC) || matches(pkg, KNOWN_NAV)) known++;
        }
        if (known == 0) {
            Log2.i(TAG, why + "：" + list.length + " 条，无音乐/导航通知");
            return;
        }
        for (StatusBarNotification sbn : list) {
            String pkg = sbn.getPackageName();
            if (matches(pkg, KNOWN_MUSIC) || matches(pkg, KNOWN_NAV)) {
                logOneLine(sbn, matches(pkg, KNOWN_NAV) ? "导航" : "音乐");
            }
        }
    }

    /**
     * 把一个 extras 值描述成可读文本。
     * Bundle 递归展开 —— 高德可能把导航数据塞在自定义 Bundle 里。
     */
    private static String describe(Object v) {
        if (v == null) return "null";

        if (v instanceof CharSequence) {
            String s = v.toString();
            return s.length() > 300 ? s.substring(0, 300) + "…" : s;
        }
        if (v instanceof Bundle) {
            Bundle b = (Bundle) v;
            StringBuilder sb = new StringBuilder("{");
            Set<String> ks = b.keySet();
            if (ks.isEmpty()) return "{}（空 Bundle）";
            for (String k : ks) {
                Object sub;
                try { sub = b.get(k); } catch (Exception e) { sub = "?"; }
                sb.append(k).append("=").append(describe(sub)).append("; ");
            }
            return sb.append("}").toString();
        }
        if (v instanceof Object[]) {
            Object[] arr = (Object[]) v;
            StringBuilder sb = new StringBuilder("[");
            for (Object o : arr) sb.append(describe(o)).append(" | ");
            return sb.append("]").toString();
        }
        if (v instanceof int[]) {
            return java.util.Arrays.toString((int[]) v);
        }
        if (v instanceof byte[]) {
            byte[] b = (byte[]) v;
            return "byte[" + b.length + "]";
        }
        if (v instanceof android.graphics.Bitmap) {
            android.graphics.Bitmap bm = (android.graphics.Bitmap) v;
            return "Bitmap " + bm.getWidth() + "x" + bm.getHeight();
        }
        if (v instanceof android.app.PendingIntent) {
            return "PendingIntent";
        }
        if (v instanceof android.widget.RemoteViews) {
            return "RemoteViews（自定义布局，内容读不到）";
        }
        String s = String.valueOf(v);
        return s.length() > 300 ? s.substring(0, 300) + "…" : s;
    }

    // ---------------- 媒体会话 ----------------

    /**
     * 通知通道（补充路）：从通知 extras 里拿 MediaSession.Token 读元数据。
     *
     * <p>2026-11-29 起这是**兜底**：主路是 {@code MediaSessionManager} 的会话监听。
     * 两种情况需要它：</p>
     * <ul>
     *   <li>会话监听还没就绪（刚连上通知服务、播放器还没注册会话）</li>
     *   <li>个别 ROM 里 getActiveSessions 拿不到东西</li>
     * </ul>
     *
     * <p>⚠ Android 15 会把「被判为敏感」的通知内容打码（title 变应用名、
     * text 变「已隐藏敏感通知内容」，token 也一并没了），这时本方法拿不到任何东西
     * —— 那种情况只能靠会话主路。</p>
     */
    private void tryExtractMedia(StatusBarNotification sbn) {
        MediaSession.Token token = notificationToken(sbn);
        if (token == null) return;
        if (boundController != null && token.equals(boundController.getSessionToken())) {
            displayedNotificationKey = sbn.getKey();
            return;
        }
        try {
            if (sessionMgr != null) {
                MediaController best = pickController(sessionMgr.getActiveSessions(listenerComponent()));
                if (best != null) {
                    bindController(best);
                    if (token.equals(displayedToken)) displayedNotificationKey = sbn.getKey();
                    return;
                }
            }
        } catch (Exception e) {
            warnSessionError("getActiveSessions(notif)", e);
        }
        try {
            restoreFromNotifications(null, null);
        } catch (Exception e) {
            Log2.w(TAG, "读媒体会话失败: " + e.getMessage());
        }

    }

    private static MediaSession.Token notificationToken(StatusBarNotification sbn) {
        Notification n = sbn.getNotification();
        if (n == null || n.extras == null) return null;
        try {
            Object token = n.extras.getParcelable(Notification.EXTRA_MEDIA_SESSION);
            return token instanceof MediaSession.Token ? (MediaSession.Token) token : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private void reconcileMedia(String removedKey, MediaSession.Token destroyed) {
        try {
            if (sessionMgr != null) {
                List<MediaController> sessions = new ArrayList<>(sessionMgr.getActiveSessions(listenerComponent()));
                if (destroyed != null) sessions.removeIf(c -> destroyed.equals(c.getSessionToken()));
                MediaController best = pickController(sessions);
                if (best != null) {
                    bindController(best);
                    return;
                }
            }
            unbindController();
            restoreFromNotifications(removedKey, destroyed);
        } catch (RuntimeException e) {
            warnSessionError("reconcile", e);
        }
    }

    /** 会话列表为空时重查剩余媒体通知；普通通知不会成为歌曲来源。 */
    private void restoreFromNotifications(String removedKey, MediaSession.Token destroyed) {
        StatusBarNotification[] active = getActiveNotifications();
        if (active == null) return;
        MediaController best = pickNotification(active, removedKey, destroyed);
        if (best != null) {
            bindController(best);
            for (StatusBarNotification item : active) {
                if (!item.getKey().equals(removedKey) && best.getSessionToken().equals(notificationToken(item))) {
                    displayedNotificationKey = item.getKey();
                    break;
                }
            }
        } else if (displayedToken != null) {
            displayedToken = null;
            displayedNotificationKey = null;
            lastPlaying = false;
            lastPlayingUpdateAt = 0;
            lastTitle = null;
            if (musicListener != null) musicListener.onMusicGone();
        }
    }

    private boolean dumpedMetadataOnce = false;

    private MediaController pickNotification(StatusBarNotification[] active, String removedKey,
                                            MediaSession.Token destroyed) {
        List<MediaController> candidates = new ArrayList<>();
        for (StatusBarNotification item : active) {
            MediaSession.Token token = notificationToken(item);
            if (token == null || token.equals(destroyed) || item.getKey().equals(removedKey)) continue;
            candidates.add(new MediaController(this, token));
        }
        return pickController(candidates);
    }

    /** 上一次记进日志的媒体会话指纹（仅用于日志降噪） */
    private String lastSessionLog;

    /** metadata 里有没有藏歌词？各家做法不统一，把已知 key 都列出来看 */
    private void dumpMetadataKeys(MediaMetadata md, Bundle notifExtras) {
        if (dumpedMetadataOnce) return;
        dumpedMetadataOnce = true;

        String[] keys = {
                MediaMetadata.METADATA_KEY_TITLE,
                MediaMetadata.METADATA_KEY_ARTIST,
                MediaMetadata.METADATA_KEY_ALBUM,
                MediaMetadata.METADATA_KEY_ALBUM_ARTIST,
                MediaMetadata.METADATA_KEY_DISPLAY_TITLE,
                MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE,
                MediaMetadata.METADATA_KEY_DISPLAY_DESCRIPTION,
                MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI,
                MediaMetadata.METADATA_KEY_ART_URI,
                MediaMetadata.METADATA_KEY_ALBUM_ART_URI,
                MediaMetadata.METADATA_KEY_TRACK_NUMBER,
                MediaMetadata.METADATA_KEY_NUM_TRACKS,
                MediaMetadata.METADATA_KEY_GENRE,
                MediaMetadata.METADATA_KEY_MEDIA_ID,
                MediaMetadata.METADATA_KEY_MEDIA_URI,
        };

        StringBuilder sb = new StringBuilder("MediaMetadata 已知字段:\n");
        for (String k : keys) {
            CharSequence cs = md.getText(k);
            if (cs != null && cs.length() > 0) {
                sb.append("  ").append(k).append(" = ").append(cs).append('\n');
            }
        }
        sb.append("  DURATION = ").append(md.getLong(MediaMetadata.METADATA_KEY_DURATION)).append('\n');
        Log2.i(TAG, sb.toString());

        // 在 extras 里找像歌词的东西
        try {
            if (notifExtras != null) {
                for (String k : notifExtras.keySet()) {
                    String lk = k.toLowerCase(java.util.Locale.US);
                    if (lk.contains("lyric") || lk.contains("lrc")) {
                        Log2.i(TAG, "★ 发现疑似歌词字段: " + k + " = "
                                + notifExtras.get(k));
                    }
                }
            }
        } catch (Exception ignored) { }
    }

    private static String str(MediaMetadata md, String key) {
        CharSequence cs = md.getText(key);
        return cs == null ? null : cs.toString();
    }

    private static boolean matches(String pkg, String[] list) {
        if (pkg == null) return false;
        for (String p : list) if (p.equals(pkg)) return true;
        return false;
    }
}

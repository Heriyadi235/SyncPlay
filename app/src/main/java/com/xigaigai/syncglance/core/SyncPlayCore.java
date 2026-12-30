package com.xigaigai.syncglance.core;

import android.content.Context;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.xigaigai.syncglance.display.ClockState;
import com.xigaigai.syncglance.display.ClockDispatcher;
import com.xigaigai.syncglance.display.StateRenderer;
import com.xigaigai.syncglance.display.SyncLifecycle;
import com.xigaigai.syncglance.lyric.Lrc;
import com.xigaigai.syncglance.lyric.LyricManager;
import com.xigaigai.syncglance.model.Navigation;
import com.xigaigai.syncglance.model.NowPlaying;
import com.xigaigai.syncglance.nav.AmapLinkClient;
import com.xigaigai.syncglance.service.NotificationCatcher;
import com.xigaigai.syncglance.util.Log2;

import java.io.File;
import java.util.List;

/**
 * 应用级中枢：**数据采集 + 渲染状态 + 歌词**，与 SDL 连接完全解耦。
 *
 * <h3>为什么要拆出这一层</h3>
 * 之前 {@code StateRenderer} / {@code LyricManager} 都活在 {@code SdlService} 里，
 * 一旦服务因为「没连车机」而退出（SDL 5.x 的正常语义），
 * 界面上的车机预览就拿不到任何状态，永远是空画布。
 *
 * 现在：数据从哪里来（通知、高德 AIDL）和「场景长什么样」（StateRenderer）
 * 都归这里管；{@link com.xigaigai.syncglance.service.SdlService} 退化成一个
 * 「连接 + 发送」的薄层，通过 {@link #attachSender} 挂上来。
 * 服务不在时，预览仍然实时反映手机上的歌曲/导航。
 *
 * <h3>为将来抽成独立库做准备</h3>
 * 这里刻意不依赖任何 SDL 具体实现，只依赖：
 *   - 数据源：{@link NotificationCatcher}（通知）、{@link AmapLinkClient}（高德）
 *   - 出口：{@link StateRenderer.Sender}（把一条 RPC 交出去）
 * 换车机 / 换 AppLink 应用时，替换数据源与 Sender 即可，渲染逻辑可整体搬走。
 */
public final class SyncPlayCore {

    private static final String TAG = "Core";

    private static volatile SyncPlayCore instance;

    public static SyncPlayCore get() {
        if (instance == null) {
            synchronized (SyncPlayCore.class) {
                if (instance == null) instance = new SyncPlayCore();
            }
        }
        return instance;
    }

    // ---------------- 核心状态 ----------------

    private final ClockState clock = new ClockState();
    private final StateRenderer renderer = new StateRenderer(clock);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final SyncLifecycle lifecycle = new SyncLifecycle();

    private LyricManager lyricManager;
    private volatile boolean inited;

    /**
     * 当前真正能把 RPC 送出去的人（SdlService 挂上来的）。
     * 服务不在时为 null —— 渲染器照常算，只是发不出去。
     */
    private volatile StateRenderer.Sender sender;

    /**
     * 时钟指令的<b>唯一</b>发送队列。
     *
     * <p>所有 {@code SetMediaClockTimer} 都从这里出去：单 in-flight、严格按序、
     * 新批次覆盖排队中的旧批次。没有它，两次独立的两步法可能交错成
     * {@code COUNTUP(ETA) → COUNTUP(timer) → PAUSE → PAUSE}，定格读数就错了。
     * 见 {@link ClockDispatcher}。</p>
     */
    private ClockDispatcher clockDispatcher;
    private boolean testing;

    public synchronized ClockDispatcher beginTest() {
        if (testing || clock.active() || !canSend() || clockDispatcher == null) return null;
        testing = true;
        renderer.setTesting(true);
        return clockDispatcher;
    }

    public synchronized void endTest() {
        if (!testing) return;
        testing = false;
        renderer.setTesting(false);
        pushClock();
    }

    /** 数据变化通知（服务用它刷新通知栏，界面不需要订阅） */
    private volatile Runnable dataChangedListener;

    private SyncPlayCore() { }

    // ---------------- 初始化 ----------------

    /**
     * 幂等初始化。由 {@code SyncGlanceApp.onCreate()} 调用，
     * 之后任何组件都可以直接 {@link #get()} 拿状态。
     */
    public void init(Context ctx) {
        synchronized (this) {
            if (inited) return;
            inited = true;

            Context app = ctx.getApplicationContext();
            Log2.init(app);
            renderer.setTrackUnits(app.getResources().getInteger(
                    com.xigaigai.syncglance.R.integer.mfd4_track_units));
            // 空闲界面第 2~4 行的自定义文本（StateRenderer 在 A_EMPTY 时读）
            com.xigaigai.syncglance.util.IdleTextStore.init(app);

            lyricManager = new LyricManager(new File(app.getCacheDir(), "lyrics"));

            renderer.setLifecycle(lifecycle);
            /*
             * 播放时间的正计时带 endTime = 歌曲总时长。
             *
             * 这样车机知道"这块表走到哪算完"，不再是一块没有终点的表。
             * ⚠ 车机若不接受 endTime 会整条 REJECTED（连播放时间都不显示），
             *   所以 SdlService 收到拒绝时会调 {@link #disableSongEndTime()}
             *   自动降级重推 —— 不要假设它一定被接受。
             */
            renderer.setSongEndTimeEnabled(true);
            // 渲染器的所有出站 RPC 都先到这里，再转发给当前挂着的发送者
            renderer.setSender(new StateRenderer.Sender() {
                @Override
                public void send(com.smartdevicelink.proxy.RPCMessage msg) {
                    StateRenderer.Sender s = sender;
                    if (s != null) s.send(msg);
                }

                @Override
                public void sendShow(com.smartdevicelink.proxy.rpc.Show show,
                                     java.util.function.Consumer<Boolean> done) {
                    StateRenderer.Sender s = sender;
                    if (s != null) s.sendShow(show, done);
                    else done.accept(false);
                }

                @Override
                public void sendWithAck(com.smartdevicelink.proxy.RPCMessage msg, Runnable onDone) {
                    StateRenderer.Sender s = sender;
                    if (s != null) s.sendWithAck(msg, onDone);
                    else onDone.run();
                }

                @Override
                public boolean canSend(String rpc) {
                    StateRenderer.Sender s = sender;
                    return s != null && s.canSend(rpc);
                }
            });

            /*
             * 导航过期是渲染器内部定时器发现的（staleWatchdog），不经过
             * setNavigation()，所以要让它反过来通知我们推一次时钟 ——
             * 否则导航结束降级到空闲后，车机上那个 ETA 读数会一直停着。
             */
            renderer.setClockRefreshListener(this::pushClock);

            // 导航数据过期时顺手探一次 AmapLink：binder 死了就重绑
            // （高德被关闭时系统不保证回调，只能靠这里兜住）
            renderer.setAmapProbeListener(() -> com.xigaigai.syncglance.nav.AmapLinkClient.probeAndReconnect());


            // 数据源：音乐通知 + 高德导航
            NotificationCatcher.setMusicListener(musicListener);
            AmapLinkClient.setNavListener(navListener);
            AmapLinkClient.get(app).start();

            Log2.i(TAG, "Core 初始化");
        }
    }

    /**
     * 倒计时到期：在车机上弹一条 Alert。
     *
     * <h3>为什么用 Alert 而不是 Speak</h3>
     * Alert 自带系统提示音（{@code playTone} 默认 true），比语音播报短促、
     * 不打断音乐，开车时更容易被注意到（用户 2026-11-30 决定）。
     *
     * <h3>不受「屏幕提示」开关控制</h3>
     * 那个开关管的是「操作确认提示」，而到期提醒是用户明确要求的独立行为，
     * 两者性质不同（用户明确要求不受开关控制）。
     *
     * <h3>车机没连怎么办</h3>
     * 按车机实际下发的权限快照判断：当前 HMI 等级下
     * {@code check("Alert", hmi)} 为 ALLOWED 时就发（非 FULL 也可能有 BACKGROUND/LIMITED 权限），
     * 未连接或未授权时不发。
     */
    private void onTimerExpired() {
        StateRenderer.Sender s = sender;
        if (s == null || !s.canSend("Alert")) {
            Log2.i(TAG, "倒计时到期，当前不可发 Alert（未连接或权限不足）");
            return;
        }
        com.smartdevicelink.proxy.rpc.Alert a = new com.smartdevicelink.proxy.rpc.Alert();
        a.setAlertText1("倒计时结束");
        a.setDuration(5000);        // 文档 §6.9：3000~10000ms，省略默认 5000
        /*
         * playTone = true（显式设置，不靠默认值）。
         *
         * 两种 Alert 的提示音要求不同：
         *   倒计时到期   → 要提示音（开车时眼睛未必在屏上，得"叮"一声）
         *   语音命令反馈 → 不要提示音（见 SdlService.doAlert，那里是 false）
         */
        a.setPlayTone(true);
        Log2.i(TAG, "倒计时到期 → Alert「倒计时结束」（带提示音）");
        s.send(a);
    }

    // ---------------- 连接层挂钩 ----------------

    /** SdlService 连上时把发送通道挂上来 */
    public synchronized void attachSender(StateRenderer.Sender s) {
        sender = s;
        renderer.onLifecycleChanged();
        Log2.i(TAG, "发送通道挂载");
    }

    /** 连接结束时摘掉发送通道；渲染与数据采集不受影响 */
    public synchronized void detachSender() {
        endClockSession();
        sender = null;
        renderer.onDisconnected();
        Log2.i(TAG, "发送通道摘除");
    }

    public boolean canSend() {
        return sender != null && lifecycle.canSendRpc();
    }

    public void setOnDataChanged(Runnable r) { this.dataChangedListener = r; }

    private void notifyDataChanged() {
        Runnable r = dataChangedListener;
        if (r != null) {
            try { r.run(); } catch (Exception ignored) { }
        }
    }

    // ---------------- 对外只读状态（界面/预览用） ----------------

    public StateRenderer renderer() { return renderer; }

    public SyncLifecycle lifecycle() { return lifecycle; }

    public List<Lrc.Line> lyrics() {
        return lyricManager == null ? null : lyricManager.getCurrent();
    }

    public NowPlaying song() { return renderer.getSong(); }

    public Navigation navigation() { return renderer.getNavigation(); }

    // ---------------- 动作 ----------------

    /** 更新本地计时状态。离线时预览照常走表，回到 FULL 后按当前读数投送。 */
    public synchronized void doTimer(int h, int m, int s, String mode) {
        if (testing) return;
        if (!clock.change(h, m, s, mode, SystemClock.elapsedRealtime())) return;
        main.removeCallbacks(expiryCheck);
        if (clock.awaitingExpiry()) main.post(expiryCheck);
        renderer.markDirty("timerState");
        pushClock();
    }

    private final Runnable expiryCheck = new Runnable() {
        @Override
        public void run() {
            synchronized (SyncPlayCore.this) {
                if (clock.takeExpiry(SystemClock.elapsedRealtime())) onTimerExpired();
                else if (clock.awaitingExpiry()) main.postDelayed(this, 500);
            }
        }
    };

    public synchronized void endClockSession() {
        if (testing) {
            testing = false;
            renderer.setTesting(false);
        }
        if (clockDispatcher != null) clockDispatcher.close();
        clockDispatcher = null;
    }


    /** 「显示歌词」：重新走一遍加载（内存缓存命中会立刻回调，不联网） */
    public void reloadLyrics() {
        if (lyricManager == null) return;
        NowPlaying np = renderer.getSong();
        if (np == null) return;
        lyricManager.load(np, (song, lines) -> renderer.setLyrics(lines));
    }

    public void setNavigation(Navigation nav) {
        renderer.setNavigation(nav);
        // ★ 导航一变，ETA 可能也变了 —— 必须顺手推一次时钟，
        //   否则车机上那个到达时刻只会在换歌的瞬间刷新（历史 bug）。
        pushClock();
    }

    /**
     * 清空歌词缓存并强制重新查一次当前这首歌。
     *
     * @return 删掉的文件个数
     */
    public int clearLyricCache() {
        int removed = lyricManager == null ? 0 : lyricManager.clearCache();
        // 屏上的旧歌词也要清掉，否则看起来像"没反应"
        renderer.setLyrics(null);
        reloadLyrics();
        return removed;
    }

    private synchronized void pushClock() {
        if (!testing && clockDispatcher != null && canSend()) clockDispatcher.submit(renderer.clockPlan());
    }

    /**
     * 回到 HMI_FULL / 重连后调用：按当前状态<b>强制</b>重推一次时钟。
     *
     * <p>覆盖这些情况：</p>
     * <ul>
     *   <li>计时器在跑 → 按本地记录的起始值重算读数，重投（车机那边已经丢了）</li>
     *   <li>计时器暂停 → 两步法重投定格读数（绝不能单条 PAUSE + startTime）</li>
     *   <li>倒计时已经走完 → 仍然显示 00:00（不自动清除，等用户手动清零）</li>
     *   <li>没计时器 → 重投 ETA / 播放时间 / CLEAR</li>
     * </ul>
     */
    public synchronized void pushClockForce() {
        if (testing) return;
        Log2.i(TAG, "强制重推时钟（回到 FULL / 重连）");
        /*
         * ★ 先判计时器是否「过期」。
         *
         *   本方法的语义是「跨失焦存活」：车机在 HMI 掉级时会丢掉那块表，
         *   回到 FULL 时按本地状态重投。但 App 进程可能一活好几天
         *   （前台服务 + 通知常驻），于是「昨晚随手按了一下的正计时」也一直算「有效」。
         *
         *   实车踩过（2026-11-30）：昨晚 23:00:49 按了一次「计时」键，之后没清零；
         *   今天 20:13 连车机 → 这里重投 → 读数已经 21:13:00
         *   （还被 ClockRpc 夹成 9:59:59），车机上凭空冒出一块表。
         *
         *   超过保鲜期（12 小时）就当作早已作废：清掉本地状态、不恢复，
         *   让时钟格正常回落 ETA / 播放时间。
         */
        endClockSession();
        if (!canSend()) return;
        if (clock.discardIfStale(SystemClock.elapsedRealtime())) {
            main.removeCallbacks(expiryCheck);
            renderer.markDirty("timerStale");
        }
        refreshPositionBeforeClock();
        StateRenderer.Sender current = sender;
        clockDispatcher = new ClockDispatcher(current::sendWithAck);
        pushClock();
    }

    /**
     * 推时钟之前先把播放位置拉到最新（2026-11-30）。
     *
     * <h3>为什么必须做</h3>
     * 位置心跳（{@code StateRenderer.positionTicker}）只在「有人在看」时跑 ——
     * 也就是车机连着或预览页开着。没连车机的那段时间里它<b>根本不跑</b>，
     * 于是 {@code song.positionMs} 会停在最后一次采样上，可能是几分钟前。
     *
     * 一进 FULL 就 {@code pushClockForce()} 的话，推给车机的就是这个陈旧值。
     * 实车日志：
     * <pre>
     *   21:54:04.794  OnHMIStatus: LIMITED → FULL
     *   21:54:04.856  时钟 → 播放时间 02:39            ← 推的是陈旧值
     *   21:54:05.705  心跳: 当前=159s | 拉取=193s      ← 真值 3:13，差 34 秒
     * </pre>
     * 900ms 后心跳才发现并纠正，但车机上已经先显示了一个错的读数。
     *
     * <p>所以这里同步拉一次，让第一帧就用真值。拉不到（会话没就绪）就什么都不做，
     * 保持原行为，反正心跳随后会纠正。</p>
     */
    private void refreshPositionBeforeClock() {
        try {
            com.xigaigai.syncglance.service.NotificationCatcher nc =
                    com.xigaigai.syncglance.service.NotificationCatcher.getInstance();
            if (nc == null) return;
            NowPlaying latest = nc.pollNowPlaying();
            if (latest == null || latest.title == null) return;
            NowPlaying cur = renderer.getSong();
            if (cur == null || cur.title == null) return;
            // 只在「同一首歌」时才刷位置：换歌由 setSong 整首替换负责
            if (!latest.sameSong(cur)) return;
            long delta = latest.positionMs - cur.positionMs;
            if (Math.abs(delta) < 400) return;       // 差异太小，不值得动
            Log2.i(TAG, "推时钟前刷新位置: " + (cur.positionMs / 1000) + "s → "
                    + (latest.positionMs / 1000) + "s（差 " + (delta / 1000) + " 秒）");
            renderer.updatePlaybackPosition(latest.positionMs, latest.playing);
        } catch (Exception e) {
            Log2.w(TAG, "推时钟前刷新位置失败: " + e.getMessage());
        }
    }

    /**
     * 车机不接受 {@code endTime} 时由连接层调用：关掉「歌曲总时长」并重推一次。
     *
     * <p>不降级的话，那条带 endTime 的 COUNTUP 会被整条拒掉 —— 播放时间干脆不显示了。</p>
     */
    public void disableSongEndTime() {
        renderer.setSongEndTimeEnabled(false);
        pushClock();
    }

    // ---------------- 数据源回调 ----------------

    private final NotificationCatcher.MusicListener musicListener = new NotificationCatcher.MusicListener() {
        @Override
        public void onNowPlaying(NowPlaying np) {
            if (np == null) return;

            NowPlaying cur = renderer.getSong();
            boolean songChanged = cur == null || !np.sameSong(cur);

            renderer.setSong(np);

            // 换歌了，重新拉歌词
            if (songChanged && lyricManager != null) {
                // 先把上一首的歌词清掉：新歌词要查网络时可能要等几秒，
                // 不清会拿新歌的播放进度去切旧歌的时间轴，显示出一段「时间错位」的歌词。
                renderer.setLyrics(null);
                lyricManager.load(np, (song, lines) -> {
                    renderer.setLyrics(lines);
                    notifyDataChanged();
                });
            }

            pushClock();
            notifyDataChanged();
        }

        @Override
        public void onMusicGone() {
            Log2.i(TAG, "音乐通知消失 → 清空歌曲");
            renderer.clearSong();
            notifyDataChanged();
        }
    };

    private final AmapLinkClient.NavListener navListener = nav -> {
        if (nav == null) return;
        if (nav.hasData()) {
            setNavigation(nav);

            /*
             * 2026-11-26：删掉了原来的 `导航数据: nav[...]` 日志 ——
             * 它与 AmapLink 那条「导航 type4 左转 段316m 全程…」完全重复，
             * 同一份数据每变化一次打两遍。导航侧要看字段变化看 AmapLink 那条即可。
             */
        } else {
            // 空对象 = 导航结束/到达/高德退出，必须立刻降级
            Log2.i(TAG, "导航结束 → 降级");
            renderer.clearNavigation();
        }
        notifyDataChanged();
    };
}

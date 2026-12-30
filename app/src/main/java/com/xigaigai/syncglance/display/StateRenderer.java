package com.xigaigai.syncglance.display;

import android.os.Handler;
import android.os.Looper;

import com.smartdevicelink.proxy.RPCMessage;
import com.smartdevicelink.proxy.rpc.Show;
import com.xigaigai.syncglance.lyric.Lrc;
import com.xigaigai.syncglance.lyric.Romaji;
import com.xigaigai.syncglance.lyric.SyncLyric;
import com.xigaigai.syncglance.model.Navigation;
import com.xigaigai.syncglance.model.NowPlaying;
import com.xigaigai.syncglance.util.Log2;

import java.util.List;

/**
 * 屏幕渲染器 —— 四状态的核心。
 *
 * 状态矩阵：
 *           无歌曲        有歌曲
 *   无导航    A 欢迎语     C 歌名/歌手 + 歌词
 *   有导航    B 导航+ETA   D 导航 + 歌曲
 *
 * 两个约束：
 *   1. 同时只等待一条 Show 的响应，之后按最新画面补差异。
 *   2. **只有 HMI_FULL 能发 RPC** —— 见 {@link SyncLifecycle}，
 *      非 FULL 时只记 dirty，不真发，避免刷 `no valid connection` 错误
 */
public class StateRenderer {
    private volatile com.xigaigai.syncglance.activity.DashboardController dashboards;
    private volatile long nextDashShow;

    public void attachDashboards(android.content.Context app) {
        if (dashboards == null) dashboards = new com.xigaigai.syncglance.activity.DashboardController(
                app.getApplicationContext(), this::changedPage, () -> {
                    com.xigaigai.syncglance.dashboard.Dashboards.Face current = face();
                    if (trackScrolling && current != null && current.scroll) trackStep++;
                    markDirty("仪表采样");
                });
    }

    private void changedPage() {
        nextDashShow = 0;
        trackStep = 0;
        markDirty("切换显示面");
        refreshClock();
    }

    private com.xigaigai.syncglance.dashboard.Dashboards.Face face() {
        return dashboards == null ? null : dashboards.face();
    }

    public boolean selectDashboard(int key) {
        return dashboards != null && dashboards.selectKey(key);
    }

    public void swapPage() {
        if (face() != null) dashboards.swap();
        else if (isMixedState()) setNavPriority(!navPriority);

    }

    private static final String TAG = "Render";
    /** 非 FULL 状态下的重试间隔 */
    private static final long RETRY_WHEN_NOT_FULL_MS = 1500;

    /**
     * 歌词时间轴提前量。
     *
     * 车机屏幕最快 1 秒刷一次，而我们计算歌词时拿到的是「当前这一刻」的播放位置，
     * 等 Show 真的送到车机、车机再画出来，已经过去了几百毫秒。
     * 所以查歌词时把播放位置往后拨 0.5 秒，
     * 让新的一句在它该唱的那一刻之前就送到，看起来才跟得上。
     */
    static final long LYRIC_LEAD_MS = 500;


    private final Handler main = new Handler(Looper.getMainLooper());

    /**
     * 发送出口。
     *
     * ★ 迁移 SDL 5.x 后不再直接持有 proxy 对象 —— 4.x 的 {@code SdlProxyALM}
     *   在 5.x 已被移除。这里只保留"把一条 RPC 交出去"的能力，
     *   真正的发送（HMI 门控、日志、响应回调）仍然在 {@code SdlService.sendRpc()} 里，
     *   这样"看到真正发出去的载荷"这个调试能力不会丢。
     */
    public interface Sender {
        /** 发一条普通 RPC（Show 等），不等响应 */
        void send(RPCMessage msg);
        void sendShow(Show show, java.util.function.Consumer<Boolean> done);

        /** 当前车机等级与权限快照下，rpc 现在能否发送（按车机实际授权，不只看 FULL） */
        boolean canSend(String rpc);

        /**
         * 发一条，并在「车机响应回来（成功/失败都算）」之后回调 {@code onDone}。
         *
         * <p>由 {@link ClockDispatcher} 用来把<b>所有</b>时钟指令排成一条队列 ——
         * 两步法（`COUNTUP` 起表 → `PAUSE` 停住）必须严格按序，而且不能被
         * 别的时钟指令插队。实现方必须保证 {@code onDone} 最多被调用一次；
         * 没连车机时立即回调。</p>
         *
         * <p>2026-11-27：原来的 {@code sendSequential} 已删除 —— 它只保证「一次调用内」
         * 有序，两次调用之间仍会交错，正是「定格读数错乱」的根源；现在统一走
         * {@link ClockDispatcher}。</p>
         */
        void sendWithAck(RPCMessage msg, Runnable onDone);
    }

    private Sender sender;
    private SyncLifecycle lifecycle;

    // ---- 数据源 ----
    private NowPlaying song;
    private List<Lrc.Line> lyrics;
    private Navigation nav = new Navigation();

    /** 最近一次确认"正在播放"的时刻；切歌瞬间播放器会误报 paused，用它兜住。 */
    private volatile long lastPlayingTrueAt;
    private static final long PLAYING_GRACE_MS = 3000;

    /**
     * 「刚连上车机时歌是暂停的」→ 这段时间先不显示歌曲页。
     *
     * <p>只在 {@link #onLifecycleChanged()} 识别到「刚进入 FULL」时置位，
     * 一旦歌曲真的开始播放（或换了首歌在播）立刻解除；断开连接也会清掉。</p>
     */
    private volatile boolean suppressPausedSong;
    /** 上一次看到的连接等级是不是 FULL，用来识别「刚刚进入 FULL」 */
    private volatile boolean wasFull;

    /** 第 1 格是「播放/暂停」键（下标 0）。暂停态时高亮 */
    public static final int PLAY_KEY_INDEX = 0;

    /** 第 3 格固定是「计时」键（下标 2） */
    public static final int TIMER_KEY_INDEX = 2;

    /** 第 2 格是「导航」优先开关（下标 1）。仅在混合模式下才显示为「导航」 */
    public static final int NAV_KEY_INDEX = 1;

    /**
     * 导航优先开关（只在混合模式 {@link State#D_BOTH} 下有意义）。
     *
     * <pre>
     *   开（默认） f1/f2 = 导航（指令 / 路名）   f3/f4 = 歌词（无歌词时歌名 / 歌手）
     *   关         f1/f2 = 歌词（无歌词时歌名 / 歌手） f3/f4 = 导航（指令 / 路名）
     * </pre>
     *
     * ★ 默认 <b>true</b>：等于改动之前混合模式的排法，
     *   升级后不会突然把导航挤到第 2 屏。
     *
     * <p>⚠️ 关闭时导航退到第 2 屏，而车机在第 2 屏停留一会儿后会自己跳回第 1 屏
     * （实车行为，见 AGENTS.md 6.7）—— 也就是说关闭态的转向提示会被车机跳走。
     * 这是用户明确接受的行为，不是 bug。</p>
     */
    private volatile boolean navPriority = true;

    public boolean isNavPriority() { return navPriority; }

    /** 设置导航优先；变化时重画（软键文案与两屏内容都可能变） */
    public void setNavPriority(boolean on) {
        if (this.navPriority == on) return;
        this.navPriority = on;
        Log2.i(TAG, "导航优先: " + (on ? "开" : "关"));
        markDirty("navPriority");
    }

    /**
     * 当前是否处于混合模式（导航 + 歌曲同时有）。
     *
     * <p>「导航」软键只在这时候出现；其他状态下第 2 格退回占位 {@code -}，
     * 因为那会儿没有"谁优先"的问题，摆一个点了没反应的键只会让人困惑。</p>
     */
    public boolean isMixedState() {
        return currentState() == State.D_BOTH;
    }

    /**
     * 第 1 个软键（最左格）上显示的文本。
     *
     * ★ 按当前播放状态实时算，<b>不</b>依赖 doShow() 是否执行过。
     *   以前这里读的是一个只在 doShow 里赋值的字段，结果没连车机时
     *   永远是 null，预览里那一格就显示成「—」。
     */
    public String getSoftKey1() {
        // 车机字库不认 ▶/⏸，关掉符号时退回汉字「播放 / 暂停」
        return Glyphs.playKey(playingNow());
    }

    /**
     * 底栏要显示的全部软键文本（预览用）。
     *
     * 固定布局（共 4 格，第 4 格「更多…」由车机自带）：
     * <pre>
     *   格1 播放/暂停   格2 导航/占位   格3 计时
     *   9001           9002            9003
     * </pre>
     * 格 2 的文案随状态变：
     * <ul>
     *   <li>混合模式（{@link State#D_BOTH}）→ 「导航」，按压切换导航优先</li>
     *   <li>其他状态 → 「-」纯占位（那会儿没有谁优先的问题）</li>
     * </ul>
     */
    public java.util.List<String> getSoftKeyTexts() {
        com.xigaigai.syncglance.dashboard.Dashboards.Face current = face();
        return java.util.Arrays.asList(getSoftKey1(), current != null ? (dashboards.canSwap() ? current.button : "-") : isMixedState() ? "导航" : "-", "计时");
    }

    /** 软键 ID：第 1 格固定 9001，依次 +1（计时键 = 9003，导航键 = 9002） */
    public static final int SOFT_BUTTON_ID = 9001;

    /**
     * 每个软键是否高亮（长度 = 实际软键个数）。
     *
     * <h3>为什么是数组而不是单个下标</h3>
     * SDL 的 {@code isHighlighted} 是 {@code SoftButton} 结构体<b>内部</b>的布尔字段
     * （见 rpc_spec 的 MOBILE_API.xml：{@code <param name="isHighlighted" type="Boolean">}），
     * 8 个按钮就是 8 个独立开关，规格里<b>没有</b>"全局只能亮一个"或互斥的约束。
     * 所以两个键同时高亮是允许的 —— 本车机是否这样渲染，需要实车确认。
     *
     * <h3>谁该亮</h3>
     * <ul>
     *   <li>格 1「播放/暂停」：<b>歌曲处于暂停态</b>时亮 ——
     *       用高亮提示"这一格现在按下去是继续播放"</li>
     *   <li>格 3「计时」：时钟格此刻显示的就是计时器时间（见 {@link #isTimerOccupyingClock()}）</li>
     *   <li>格 2「导航」：<b>混合模式 + 导航优先开</b> 时才亮。
     *       非混合模式该格是占位 {@code -}，不亮。</li>
     * </ul>
     *
     * <p>三格有可能同时亮（暂停 + 导航优先 + 计时器），规格上允许，实车会怎样待验证。</p>
     */
    public boolean[] softKeyHighlights() {
        com.xigaigai.syncglance.dashboard.Dashboards.Face current = face();
        return new boolean[]{isSongPaused(), current != null ? dashboards.canSwap() && current.highlight : isMixedState() && navPriority, isTimerOccupyingClock()};
    }

    // ---- 节流 ----
    private boolean dirty = true;
    private ScreenFrame confirmedFrame;
    private ScreenFrame pendingFrame;
    private boolean retriedShow;
    private final Runnable showTimeout = () -> finishShow(pendingFrame, false);
    /** 避免反复打印同一条"不能发送"日志 */
    private boolean warnedNotFull = false;

    private final Runnable flush = new Runnable() {
        @Override
        public void run() {
            if (!dirty) return;

            // ★ 生命周期检查：非 FULL 一律不发送
            if (sender == null || lifecycle == null || !lifecycle.canSendRpc()) {
                /*
                 * ★ 即使不能发，也要把「意图帧」算出来。
                 *
                 *   预览器吃的是 lastFrame；如果这里直接 return，
                 *   没连车机时 lastFrame 永远是初始空帧，预览就是一片空白。
                 *   这也正是文档 §8.14 的老坑（预览不能依赖"真正发出去过"）。
                 */
                refreshFrameOnly();

                if (!warnedNotFull) {
                    warnedNotFull = true;
                    Log2.i(TAG, "暂不刷新（" +
                            (lifecycle == null ? "未连接" : lifecycle.describe()) + "）");
                }

                /*
                 * ★ 不再自己续期（曾经的 `postDelayed(flush, 1500)` 已删）。
                 *
                 *   旧写法在这个分支里从不清 dirty，于是每 1.5 秒就会重新跑一遍
                 *   buildFrame()（新建 ScreenFrame、拼字符串、日文转写）——
                 *   而「没连车机」恰恰是最常见的状态，等于进程活着就永不停止地
                 *   每 1.5 秒醒一次。这是本应用最大的一处空转耗电。
                 *
                 *   去掉是安全的：数据变化有 markDirty() → schedule() 重新调度；
                 *   进入 FULL 时 onHmiStatus 会调 onLifecycleChanged() → markDirty()，
                 *   那时自然会再刷一次并真正发出去。
                 */
                return;
            }
            warnedNotFull = false;

            doShow();
        }
    };

    private final ClockState clock;

    public StateRenderer(ClockState clock) {
        this.clock = clock;
        /*
         * ★ 不在这里启动轮询。
         *
         *   StateRenderer 由 SyncPlayCore 在 Application.onCreate 里创建，
         *   构造函数里 postDelayed 等于「进程活着就一直跑」——
         *   没连车机、没放音乐也每 900ms / 2s 醒一次，白耗电。
         *
         *   改成按需：{@link #ensureTickers()} 在歌曲/导航变化时启停。
         */
    }

    /**
     * 定时检查导航数据是否过期。每 {@link #STALE_CHECK_MS} 跑一次。
     *
     * <h3>★ 为什么不能只看「多久没数据」（2026-11-28 修正）</h3>
     * 高德的 1 秒一次是<b>最大刷新率</b>，不是心跳。车停着不动、或长时间匀速直行时，
     * 剩余距离和转向都没变化，高德<b>根本不发数据</b>。早先按「8 秒没数据就降级」，
     * 结果是停个红灯屏幕就闪回空闲，用户会以为导航自己退出了。
     *
     * <h3>现在的判定：探活 + 两段阈值</h3>
     * <pre>
     *   数据停 10 秒（STALE_MS）？
     *     ├─ 否 → 什么都不做
     *     └─ 是 → 探活 AmapLinkClient.isLinkAliveNow()
     *              ├─ binder 已死（高德没了）    → 立即降级
     *              ├─ 活着 + 已停 &lt; 180 秒       → 保持导航画面（停车/直行）
     *              └─ 活着 + 已停 ≥ 180 秒       → 降级（导航真结束了但高德没退）
     * </pre>
     *
     * <p>探活只在数据已经超时之后做，不是每次轮询都探；且
     * {@code isBinderAlive()} 是纯本地查询，不唤醒高德、不产生 IPC。</p>
     *
     * <p>探活日志只在真正降级时打一条，保持画面时不打 —— 否则停车时每 2 秒一条。</p>
     */
    private static final long STALE_CHECK_MS = 2000;
    private final Runnable staleWatchdog = new Runnable() {
        @Override
        public void run() {
            try {
                if (nav != null && nav.hasData()) {
                    long age = nav.staleAge();
                    if (age > 0) {
                        /*
                         * 数据停了 10 秒 —— 先问一句「高德你还在吗」。
                         *
                         * ★ 只探活、不重连：这里要的是判断，不是修复。
                         *   真正的重连由下面的 amapProbe 在降级分支里负责。
                         */
                        boolean alive = com.xigaigai.syncglance.nav.AmapLinkClient
                                .isLinkAliveNow();

                        boolean giveUp;
                        String why;
                        if (!alive) {
                            giveUp = true;
                            why = "高德进程已不在（binder 已死）";
                        } else if (age >= com.xigaigai.syncglance.model.Navigation.LONG_STALE_MS) {
                            giveUp = true;
                            why = "高德还活着，但数据已停 "
                                    + (com.xigaigai.syncglance.model.Navigation.LONG_STALE_MS / 1000)
                                    + " 秒，判定导航已结束";
                        } else {
                            // 高德活着、停得还不算久 —— 大概率只是车没动，保持画面
                            giveUp = false;
                            why = null;
                        }

                        if (giveUp) {
                            Log2.w(TAG, "导航数据已过期 " + (age / 1000)
                                    + " 秒（" + why + "），自动降级到空闲/歌曲模式");
                            clearNavigation();
                            /*
                             * ★ 事件②：导航数据过期时顺手探一次 AmapLink。
                             *
                             *   数据断了有两种可能：
                             *     a) 高德还在，只是导航结束/退出了  → binder 活着
                             *     b) 高德进程被关掉了                → binder 已死
                             *   后者不做任何事的话就再也回不来了（系统不一定回调）。
                             *
                             *   这里只探一次、死了才重绑 —— 不引入任何定时器，
                             *   因为 staleWatchdog 本来就在跑（且只在有导航数据时跑）。
                             */
                            if (amapProbe != null) {
                                try { amapProbe.run(); } catch (Exception ignored) { }
                            }
                            // 强制重绘 —— 不能依赖下次事件
                            dirty = true;
                            schedule();
                        }
                        // giveUp == false：高德还活着但数据没变，屏幕保持原样，什么都不做
                    }
                }
            } catch (Exception ignored) { }
            main.postDelayed(this, STALE_CHECK_MS);
        }
    };

    public void setSender(Sender s) {
        this.sender = s;
        dirty = true;
        schedule();
    }

    public void setLifecycle(SyncLifecycle lc) {
        this.lifecycle = lc;
        dirty = true;
        schedule();
    }

    /** 连接状态变了，立刻尝试刷新 */
    public void onLifecycleChanged() {
        if (Looper.myLooper()!=main.getLooper()) {
            main.post(this::onLifecycleChanged);
            return;
        }
        warnedNotFull = false;

        /*
         * 刚连上车机、歌却是暂停的 → 先给欢迎页。
         *
         * 实车场景：车一上电就自动连上，播放器还停在昨天那首的暂停态。
         * 以前这种时候车机上直接摆出一屏歌名+歌词，看着像「它自己在放」。
         * 现在只在「刚进入 FULL」这一刻判断，真正开始播放就立刻解除；
         * 暂停超过 60 秒退回欢迎页的老规则（tickPosition）不受影响。
         */
        boolean nowFull = lifecycle != null && lifecycle.canSendRpc();
        if (dashboards != null && nowFull != wasFull) dashboards.focus(nowFull, false);
        if (nowFull && !wasFull) {
            trackStep = 0;
            suppressPausedSong = song != null && song.hasData() && !song.playing;
            if (suppressPausedSong) {
                Log2.i(TAG, "刚连接，歌曲是暂停态 → 先显示欢迎页");
            }
        }
        wasFull = nowFull;

        dirty = true;
        // 车机连上/断开会影响「有没有人在看」，位置心跳要重新评估
        ensureTickers();
        schedule();
    }

    /**
     * 「时钟格该重新推一遍了」的回调，由 {@code SyncPlayCore} 注入（内部会调用
     * {@code pushClock()}）。
     *
     * <p>为什么需要它：时钟格是<b>车机自己维护</b>的 —— 不发新指令它就停在那儿。
     * 而导航过期是<b>内部定时器</b>发现（{@link #staleWatchdog}），不经过
     * {@code SyncPlayCore.setNavigation()}，所以得反过来主动通知一次。</p>
     */
    private Runnable clockNeedsRefresh;

    public void setClockRefreshListener(Runnable r) {
        this.clockNeedsRefresh = r;
    }

    /**
     * 「导航数据过期了，顺手探一下 AmapLink」的回调，由 {@code SyncPlayCore} 注入。
     *
     * <p>导航断流有两种：导航正常结束（binder 还活着）、高德被关掉（binder 已死）。
     * 后者如果不处理就再也回不来了 —— 系统不保证回调 onServiceDisconnected。
     * 这里挂一个探活 + 必要时的重绑，复用本类已有的 staleWatchdog，
     * **不新增任何定时器**。</p>
     */
    private Runnable amapProbe;

    public void setAmapProbeListener(Runnable r) {
        this.amapProbe = r;
    }

    public void setNavigation(Navigation n) {
        this.nav = n == null ? new Navigation() : n;
        ensureTickers();
        markDirty("nav");
    }

    /** 清空导航数据（高德退出/导航结束时调用） */
    public void clearNavigation() {
        if (nav != null) nav.clear();
        refreshClock();
        ensureTickers();
        markDirty("navClear");
    }

    /**
     * 整首替换歌曲（换歌 / 通知推送 / 连接建立时补数据都走这里）。
     *
     * <h3>★ 2026-11-30：这里也要做位置跳变检测</h3>
     * 拖进度条时网易云会推 {@code [暂停]} → {@code [播放]} 两条通知，
     * 走的是 {@code emit() → musicListener → 本方法}，是<b>整首替换</b>，
     * 不经过 {@link #updatePlaybackPosition}。于是：
     * <pre>
     *   21:50:33  心跳: 当前=17s  | 拉取=18s
     *   21:50:36  媒体: [暂停] → [播放]        ← 拖动
     *   21:50:37  心跳: 当前=112s | 拉取=113s  ← 位置已变，但没有「位置跳变」日志
     * </pre>
     * 位置悄悄被改成 112 秒，时钟指纹却没变（歌名/总长都没变）→ 不重推 → 车机不动。
     * 所以同一首歌换了位置时，这里也要推进世代。
     */
    public void setSong(NowPlaying np) {
        if (np == null || !np.sameSong(song)) trackStep = 0;
        // 同一首歌、位置大幅跳变 → 视为拖动，推进世代让时钟重推
        if (np != null && this.song != null
                && this.song.title != null && this.song.title.equals(np.title)
                && Math.abs(np.positionMs - this.song.positionMs) >= SEEK_JUMP_MS) {
            seekEpoch++;
            Log2.i(TAG, "setSong 检测到位置跳变 " + ((np.positionMs - this.song.positionMs) / 1000)
                    + " 秒 → 重推时钟（世代 " + seekEpoch + "）");
        }

        /*
         * ★ 2026-11-30：播放/暂停翻转必须立刻重推时钟。
         *
         *   实车 bug：按暂停后车机时钟**继续走表**。
         *   日志：22:00:03.800 收到 [暂停]，之后没有任何 SetMediaClockTimer。
         *
         *   原因是三重叠加：
         *     ① 时钟指纹靠 in.songPlaying 区分 play/pause，而它有 3 秒宽限
         *        （PLAYING_GRACE_MS，防切歌瞬间误判暂停）→ 暂停后 3 秒内指纹还是 play
         *     ② 3 秒后宽限过期，但没有任何事件触发重算 ——
         *        positionTicker 在 !song.playing 时直接 return，压根不跑
         *     ③ 于是时钟永远停在「播放中」，车机继续走表
         *
         *   修法：翻转瞬间把宽限清零（暂停无需宽限保护），并主动重算一次。
         */
        boolean playingFlipped = np != null && this.song != null
                && np.playing != this.song.playing;
        if (playingFlipped && !np.playing) {
            lastPlayingTrueAt = 0;      // 立刻让 3 秒宽限失效
        }

        this.song = np;
        if (np != null && np.playing) {
            lastPlayingTrueAt = System.currentTimeMillis();
            clearPauseSuppression();
        }
        ensureTickers();
        markDirty("song");

        if (playingFlipped) {
            /*
             * ★ 防抖 200ms 再推（2026-11-30）。
             *
             *   网易云在「软键切换播放状态」和「拖进度条」时，会连着推几次
             *   [播放] / [暂停] / [播放]，每次翻转都强制重推的话，一次按键
             *   会产生 2~3 组时钟指令（实车：21:52:14 那次 #7/#8/#10 三组）。
             *
             *   延迟 200ms 让抖动先结束，只按最终稳定态推一次。
             *   200ms 远小于人眼能感知的延迟，也远小于 PLAYING_GRACE_MS(3s)。
             */
            main.removeCallbacks(pendingFlipRefresh);
            main.postDelayed(pendingFlipRefresh, FLIP_DEBOUNCE_MS);
            Log2.i(TAG, "播放状态翻转 → " + (np.playing ? "播放" : "暂停")
                    + "，待防抖后重推时钟");
        }
    }

    /** 播放状态翻转后的待推时钟（可被后续翻转取消重排） */
    private final Runnable pendingFlipRefresh = new Runnable() {
        @Override
        public void run() {
            Log2.i(TAG, "播放状态翻转（防抖后）→ 重推时钟");
            if (clockNeedsRefresh != null) {
                try { clockNeedsRefresh.run(); } catch (Exception ignored) { }
            }
        }
    };

    /** 播放状态翻转的防抖窗口 */
    private static final long FLIP_DEBOUNCE_MS = 200;

    /**
     * 歌真的开始放了 → 解除「刚连接时是暂停的」抑制，让歌曲页出现。
     *
     * <p>只置位期间有效：{@link #songVisible()} 会因此从 false 变 true，
     * 必须主动重绘一次，不能等下一次事件。</p>
     */
    private void clearPauseSuppression() {
        if (!suppressPausedSong) return;
        suppressPausedSong = false;
        Log2.i(TAG, "开始播放 → 解除欢迎页，切回歌曲页");
        dirty = true;
        schedule();
    }

    /**
     * 清空歌曲状态 —— 播放器退出 / 媒体控件被划掉时调用。
     *
     * 和 setSong(null) 的区别：这里同时清掉歌词，并让 four-state 立刻
     * 从 C/D 退回 B/A，不等下一次通知。
     */
    public void clearSong() {
        this.song = null;
        this.lyrics = null;
        refreshClock();
        ensureTickers();
        markDirty("songGone");
    }

    /**
     * 按需启停后台轮询 —— <b>省电的关键</b>。
     *
     * <pre>
     *   positionTicker（900ms）：前提是「有歌」<b>且「有人在看」</b>。
     *       它做三件事：拉播放位置（歌词滚动的心跳）、判断暂停超时退回欢迎页、
     *       以及触发 markDirty 让 Show/预览更新。
     *       ★ 条件必须是「有歌」而不是「在播」—— 暂停超时那段逻辑也要靠它。
     *       ★ 还必须「有人在看」：既没连车机、信息页也没打开时，歌词滚给谁看？
     *         这种情况（听歌但没上车）是最常见的闲置态，让它零轮询。
     *
     *   staleWatchdog（2s）：前提是「有导航数据」。
     *       它负责在高德闪退/退出导航后把界面降级，
     *       没有导航数据时它什么都不做，纯属空转。
     * </pre>
     *
     * 以前这两条是在构造函数里无条件启动的，而 {@code StateRenderer} 由
     * {@code SyncPlayCore} 在 {@code Application.onCreate} 就创建 ——
     * 于是不管有没有音乐/导航，整个进程生命周期都在每 900ms / 2s 醒一次。
     *
     * <p>公开是因为「有人在看」这个条件会变（信息页开关、车机连上/断开），
     * 外部需要在那些时机调用一次。</p>
     */
    public void ensureTickers() {
        // ① 播放位置心跳：有歌 + 有人在看
        if (song != null && anyoneWatching()) {
            if (!positionScheduled) {
                positionScheduled = true;
                main.postDelayed(positionTicker, POSITION_POLL_MS);
            }
        } else {
            main.removeCallbacks(positionTicker);
            positionScheduled = false;
        }

        // ② 导航过期看门狗：有导航数据才跑
        main.removeCallbacks(staleWatchdog);
        if (nav != null && nav.hasData()) {
            main.postDelayed(staleWatchdog, STALE_CHECK_MS);
        }

    }

    /**
     * 有人在看吗 —— 车机正在显示，或者信息页的预览可见。
     *
     * 都不成立时，位置心跳纯属空转（拉到的位置没人用）。
     */
    private boolean anyoneWatching() {
        if (lifecycle != null && lifecycle.canDisplay()) return true;
        return com.xigaigai.syncglance.nav.AmapLinkClient.isPreviewVisible();
    }

    /**
     * 只更新播放位置和播放状态，不改歌曲身份。
     *
     * ★ 这个方法是歌词滚动的心跳。
     *
     * 通知只在内容变化时才推，播放中的 positionMs 不会每秒主动送达，
     * 所以必须由 {@link #positionTicker} 定期拉取。
     *
     * 历史 bug：这个方法以前只在 LogActivity 的预览刷新里被调用，
     * 结果就是不打开预览页时 song.positionMs 永远停在最后一次通知的值上，
     * 歌词根本不滚动 —— 一打开预览页才「突然」跟上。
     *
     * <h3>★ 2026-11-30：跳变检测（修「拖进度条车机时钟不动」）</h3>
     * 位置跳变（用户拖动进度条）必须触发重绘，否则车机时钟会停在旧读数上。
     * 原来的判据是 {@code |新 - 旧| >= 400ms}，看起来够用，但漏在了时钟指纹那一层 ——
     * 见 {@link #seekEpoch}。
     */
    public void updatePlaybackPosition(long positionMs, boolean playing) {
        if (song == null) return;
        boolean moved = Math.abs(positionMs - song.positionMs) >= 400;
        boolean flipped = playing != song.playing;

        /*
         * 跳变检测：正常播放时心跳每 900ms 前进约 1 秒；
         * 一次前进超过 3 秒必然是拖动（或系统纠正）。
         *
         * ★ 为什么用「前进量」而不是绝对差：
         *   拖动可能往前也可能往后，两者都算跳变，所以取绝对值。
         *   但阈值要大于正常推进量，否则每次心跳都会误判。
         */
        long delta = positionMs - song.positionMs;
        boolean jumped = Math.abs(delta) >= SEEK_JUMP_MS;

        song.positionMs = positionMs;
        song.playing = playing;
        if (playing) {
            lastPlayingTrueAt = System.currentTimeMillis();
            clearPauseSuppression();
        } else if (flipped) {
            lastPlayingTrueAt = 0;
        }

        if (jumped) {
            // 跳变进一个「世代」，时钟指纹带它 → 指纹变化 → 必然重推
            seekEpoch++;
            Log2.i(TAG, "位置跳变 " + (delta / 1000) + " 秒 → 重推时钟（世代 " + seekEpoch + "）");
        }

        if (jumped || flipped) refreshClock();
        // 位置没怎么变就别重绘，省得白刷 Show
        if (moved || flipped) markDirty("position");
    }

    /**
     * 拖动世代号：每次位置跳变 +1。
     *
     * <h3>为什么需要它</h3>
     * 时钟指令有指纹去重（{@code ClockPlanner.Plan.fingerprint}），
     * 播放态的指纹是 {@code "song|play|<歌名>|<歌手>|end=<总长>"} ——
     * <b>不含播放位置</b>。这是有意的：否则每秒都要发一条 SetMediaClockTimer。
     *
     * 但它带来一个漏洞：<b>同一首歌内拖动进度条</b>时，歌名/歌手/总长都没变，
     * 指纹相同 → 判定"时钟没变化" → 不重发指令 → 车机时钟停在旧读数上。
     * 实车日志证实：心跳里位置从 26s 跳到 157s，却一条 SetMediaClockTimer 都没发。
     *
     * 所以拖一次给指纹掺一个新值，强制重推一次。
     */
    private volatile long seekEpoch = 0;

    /** 位置跳变阈值：正常心跳每 900ms 前进约 1 秒，超过 3 秒必定是拖动 */
    private static final long SEEK_JUMP_MS = 3_000;

    public void setLyrics(List<Lrc.Line> lines) {
        this.lyrics = lines;
        markDirty("lyrics");
    }

    // ---------------- 播放位置心跳 ----------------

    /**
     * 每次 Show 最快 1 秒，所以按 900ms 轮询足够跟上，
     * 也不会因为太密而白白唤醒 CPU（开车时费电）。
     */
    private static final long POSITION_POLL_MS = 900;

    private boolean positionScheduled;
    private volatile int trackUnits;
    private int trackStep;
    private boolean trackScrolling;

    /** 供初始化及注册后按屏幕型号设置实际可见宽度。 */
    public void setTrackUnits(int units) {
        if (units <= 0 || units == trackUnits) return;
        trackUnits = units;
        trackStep = 0;
        markDirty("trackWidth");
    }

    private final Runnable positionTicker = new Runnable() {
        @Override
        public void run() {
            try {
                tickPosition();
            } catch (Exception ignored) { }
            if (song != null && song.playing && face() == null && trackScrolling && currentState() == State.C_MUSIC_ONLY) {
                trackStep++;
                markDirty("trackScroll");
            }
            if (positionScheduled) main.postDelayed(this, POSITION_POLL_MS);
        }
    };

    /**
     * 暂停多久之后判定「用户不听了」，退回导航 / 欢迎页。
     *
     * 60 秒是折中：短到不会让一屏歌词一直干挂着，
     * 长到不会因为接个电话、等个红灯就闪回欢迎页。
     */
    private static final long LONG_PAUSE_MS = 60_000;
    /** 从什么时候开始一直暂停 */
    private long pausedSince = 0;

    private void tickPosition() {
        if (song == null) {
            pausedSince = 0;
            return;
        }

        /*
         * ★ 暂停态也要拉数据（2026-11-30 改）。
         *
         *   以前这里是 `if (!song.playing) { 计时; return; }` —— 暂停后心跳彻底停摆，
         *   后果不只是「暂停超时」：
         *     · 暂停状态下拖进度条，位置根本读不到（屏幕和车机都不动）
         *     · 在手机上点「继续播放」，也要等 setSong 通知才恢复
         *   现在改成：暂停时照样拉位置，只是顺便计「暂停了多久」，超时才退歌曲页。
         */
        if (!song.playing) {
            if (pausedSince == 0) pausedSince = System.currentTimeMillis();
            if (System.currentTimeMillis() - pausedSince >= LONG_PAUSE_MS) {
                Log2.i(TAG, "暂停超过 " + (LONG_PAUSE_MS / 1000) + " 秒，退出歌曲界面");
                pausedSince = 0;
                clearSong();
                return;
            }
        } else {
            pausedSince = 0;
        }

        com.xigaigai.syncglance.service.NotificationCatcher nc =
                com.xigaigai.syncglance.service.NotificationCatcher.getInstance();
        if (nc == null) return;
        com.xigaigai.syncglance.model.NowPlaying latest = nc.pollNowPlaying();

        if (latest != null && latest.sameSong(song)) {
            // 不在这里打日志：这是 900ms 一次的心跳，记下来纯噪音。
            // 真要确认位置在推进，看 Show 里歌词的变化即可。
            // （2026-11-30 排查切歌/拖动问题时曾临时加过心跳日志，已清理；
            //   保留的都是事件驱动的：换歌、位置跳变、播放状态翻转。）
            updatePlaybackPosition(latest.positionMs, latest.playing);
        }
    }

    public NowPlaying getSong() { return song; }
    public Navigation getNavigation() { return nav; }

    public void markDirty(String why) {
        dirty = true;
        schedule();
    }

    private void schedule() {
        main.removeCallbacks(flush);
        main.postDelayed(flush, 20);
    }

    /** 断开连接时清掉上次的显示缓存，重连后强制重绘 */
    public synchronized void onDisconnected() {
        resetDisplay(true);
    }

    public synchronized void resetDisplay(boolean disconnected) {
        if (dashboards != null) dashboards.focus(false, disconnected);
        nextDashShow = 0;
        confirmedFrame = null;
        pendingFrame = null;
        retriedShow = false;
        main.removeCallbacks(showTimeout);
        warnedNotFull = false;
        // 下次连上要重新判断「歌是不是暂停的」，不能沿用上一轮的结论
        suppressPausedSong = false;
        wasFull = false;
        dirty = true;
    }

    // ---------------- 状态判定 ----------------

    public enum State { A_EMPTY, B_NAV_ONLY, C_MUSIC_ONLY, D_BOTH }

    /**
     * 歌曲页该不该出现。
     *
     * <p>除了「有数据」，还要躲开「刚连上车机但歌是暂停的」那段抑制期
     * （{@link #suppressPausedSong}）—— 那种时候给欢迎页。</p>
     */
    private boolean songVisible() {
        return song != null && song.hasData() && !suppressPausedSong;
    }

    public State currentState() {
        // ★ 用 isFresh 而不是 hasData：
        //   高德闪退/导航结束但没发结束信号时，数据会变成"过期"，
        //   此时必须当作没有导航，否则车机会卡在最后一条指令上。
        boolean hasNav = nav != null && nav.isFresh();
        boolean hasSong = songVisible();
        if (hasNav && hasSong) return State.D_BOTH;
        if (hasNav) return State.B_NAV_ONLY;
        if (hasSong) return State.C_MUSIC_ONLY;
        return State.A_EMPTY;
    }

    // ---------------- 真正发 Show ----------------

    /**
     * 最近一帧「如果现在发会发什么」—— 预览器从这里取。
     *
     * ★ 即使没连车机（sender == null）、甚至 Show 根本发不出去，
     *   这一帧也会被算出来并更新，预览不会卡在上一次真正发送的快照上
     *   （这就是文档 §8.14 反复踩的那个坑）。
     */
    private volatile ScreenFrame lastFrame = new ScreenFrame();

    /** 预览用：取最近一帧 */
    public ScreenFrame getLastFrame() { return lastFrame; }

    /**
     * 只更新预览帧，不发任何 RPC。
     * 用于「当前等级不能发 Show」的时候（未连车机 / 非 HMI_FULL）。
     */
    private void refreshFrameOnly() {
        ScreenFrame frame = buildFrame();
        lastFrame = frame;
        trackPage1 = frame.mediaTrack;
        trackPage2 = frame.mediaTrack;
    }

    /** 上一次用于预览的计时器指令（用来沿用 issuedAtMs，避免每次都把走表起点重置） */
    private volatile ClockInstruction lastClock = ClockInstruction.none();


    private boolean testing;

    public synchronized boolean hasPendingShow() { return pendingFrame != null; }

    public synchronized void setTesting(boolean value) {
        testing = value;
        if (!value) {
            confirmedFrame = null;
            pendingFrame = null;
            main.removeCallbacks(showTimeout);
            retriedShow = false;
            markDirty("结束诊断");
        }
    }

    private synchronized void doShow() {
        if (testing) return;
        // ① 先把「这一帧是什么」算出来 —— 无论能不能发
        ScreenFrame frame = buildFrame();
        lastFrame = frame;
        trackPage1 = frame.mediaTrack;
        trackPage2 = frame.mediaTrack;

        if (sender == null) {
            dirty = true;
            return;
        }

        // 等待响应时仍刷新手机预览。车机只需追到最新一帧。
        if (pendingFrame != null) return;
        dirty = false;
        Show show = ShowBuilder.changes(confirmedFrame, frame);
        if (show == null) return;
        if (face() != null) {
            long now = android.os.SystemClock.elapsedRealtime();
            if (now < nextDashShow) {
                dirty = true;
                main.removeCallbacks(flush);
                main.postDelayed(flush, nextDashShow - now);
                return;
            }
            nextDashShow = now + 500;
        }
        pendingFrame = frame;
        main.postDelayed(showTimeout, 2500);
        sender.sendShow(show, ok -> main.post(() -> finishShow(frame, ok)));
    }

    private synchronized void finishShow(ScreenFrame frame, boolean success) {
        if (frame == null || pendingFrame != frame) return;
        main.removeCallbacks(showTimeout);
        pendingFrame = null;
        confirmedFrame = success ? frame : null;
        if (!success && !retriedShow) {
            Log2.w(TAG, "Show 未确认，重发完整画面");
            retriedShow = true;
            dirty = true;
        } else if (success) {
            retriedShow = false;
        }
        if (dirty) schedule();
    }

    /**
     * 计算当前这一帧。只读状态，不发任何 RPC。
     *
     * 这里集中了「屏幕上每个位置放什么」的唯一实现：
     * 四状态决策、歌词分行、track 前缀、假名转写、底栏软键。
     * 实车发送与屏幕预览都消费同一个结果，所以不可能不一致。
     */
    private ScreenFrame buildFrame() {
        ScreenFrame f = new ScreenFrame();
        State st = currentState();
        f.stateLabel = stateLabel(st);
        f.connected = lifecycle != null && lifecycle.canSendRpc();
        f.title = f.connected ? "SyncPlay" : "SyncPlay (未连接)";

        switch (st) {
            case A_EMPTY: {
                /*
                 * 第 1 行固定是时段问候语，第 2~4 行由用户在设置里自定义
                 * （见 IdleTextStore）。留空就真的空，不回落默认值 ——
                 * 只有「从没设置过」时第 2 行才是「SyncPlay」。
                 */
                f.f1 = greeting();
                String[] idle = com.xigaigai.syncglance.util.IdleTextStore.lines();
                f.f2 = idle[0];
                f.f3 = idle[1];
                f.f4 = idle[2];
                f.mediaTrack = "";
                break;
            }

            case B_NAV_ONLY:
                // 第 1 屏：转向+距离 / 路名
                f.f1 = nz(nav.instruction);
                f.f2 = nz(nav.road);
                // 第 2 屏：ETA 文字 / 剩余距离
                f.f3 = nz(nav.etaText());
                f.f4 = nz(nav.remainDistance);
                // mediaTrack：剩余距离
                f.mediaTrack = nz(nav.remainDistance);
                break;

            case C_MUSIC_ONLY: {
                /*
                 * ★ 车机会在第 2 屏停留一会儿后自己跳回第 1 屏（实车行为，见 AGENTS.md 6.7）。
                 *
                 *   所以第 1 屏放「必须一直看」的歌词，歌名/歌手退到第 2 屏；
                 *   反过来做的话，歌词刚出来就被跳走，屏幕上只剩歌名歌手。
                 *
                 *   没歌词时没有"要一直看"的东西，就保持歌名歌手在第 1 屏、
                 *   第 3 行给一句提示。
                 */
                if (lyrics != null && !lyrics.isEmpty()) {
                    // 第 1 屏：两行全给歌词
                    String[] fl = lyricLines(song.positionMs);
                    f.f1 = fl[0];
                    f.f2 = fl[1];
                    // 第 2 屏：歌名 + 歌手
                    f.f3 = nz(song.title);
                    f.f4 = nz(song.artist);
                } else {
                    // 第 1 屏：歌名 + 歌手
                    f.f1 = nz(song.title);
                    f.f2 = nz(song.artist);
                    // 第 2 屏：提示
                    f.f3 = "无歌词信息";
                    f.f4 = "";
                }
                // 先取干净歌名，转写和清洗后再按屏幕宽度截取。
                f.mediaTrack = nz(trackTitle(song.title));
                break;
            }

            case D_BOTH:
            default: {
                /*
                 * ★ 混合模式：导航与歌曲争第 1 屏，由「导航优先」开关决定，可用车机第 2 个软键切换。
                 *
                 *   开（默认）  f1/f2 = 导航（指令 / 路名）     f3/f4 = 歌曲
                 *   关          f1/f2 = 歌曲                     f3/f4 = 导航（指令 / 路名）
                 *
                 *   ⚠️ 关闭态下导航退到第 2 屏，而车机在第 2 屏停留一会儿后会自己
                 *   跳回第 1 屏（AGENTS.md 6.7）—— 转向提示会被跳走。这是用户明确
                 *   接受的行为，不是 bug，不要"修"。
                 *
                 *   歌曲那两行：有歌词给歌词（跟随时间轴），没歌词退化成歌名 / 歌手。
                 *   以前没歌词时第 2 屏只有一句「无歌词信息」+ 空行，白占一格。
                 */
                boolean hasLyric = lyrics != null && !lyrics.isEmpty();
                String[] songTwo;
                if (hasLyric) {
                    songTwo = lyricLines(song.positionMs);
                } else {
                    songTwo = new String[]{nz(song.title), nz(song.artist)};
                }

                if (navPriority) {
                    // 第 1 屏：导航指令 / 路名
                    f.f1 = nz(nav.instruction);
                    f.f2 = nz(nav.road);
                    // 第 2 屏：歌词 / 歌名+歌手
                    f.f3 = songTwo[0];
                    f.f4 = songTwo[1];
                } else {
                    // 第 1 屏：歌词 / 歌名+歌手
                    f.f1 = songTwo[0];
                    f.f2 = songTwo[1];
                    // 第 2 屏：导航指令 / 路名
                    f.f3 = nz(nav.instruction);
                    f.f4 = nz(nav.road);
                }
                // mediaTrack：两种模式下都保持导航剩余距离（ETA 走时钟格，不占主文本）
                f.mediaTrack = nz(nav.remainDistance);
                break;
            }
        }

        // ETA 时刻每帧重算（不走 60 秒缓存），供时钟指令与预览使用

        // ★ 所有要发出去的字符串统一做日文转写（规则见 Romaji / docs/design.md）
        if (face() != null) {
            com.xigaigai.syncglance.dashboard.DashboardRenderer d = dashboards.data;
            d.title = song == null ? "" : nz(song.title);
            d.artist = song == null ? "" : nz(song.artist);
            d.lyrics = song != null && lyrics != null && !lyrics.isEmpty()
                    ? lyricLines(song.positionMs) : new String[]{"--", ""};
            boolean navigating = nav != null && nav.hasData();
            d.turn = navigating ? nav.instruction : "";
            d.road = navigating ? nav.road : "";
            d.distance = navigating ? nav.remainDistance : "";
            d.remaining = navigating ? nav.remainSeconds : -1;
            d.eta = navigating ? nav.etaText() : "";
            String[] primary = d.lines(face()), secondary = d.lines(dashboards.other());
            f.f1 = primary[0]; f.f2 = primary[1];
            f.omitSecondary = !dashboards.canSwap();
            f.f3 = f.omitSecondary ? "" : secondary[0];
            f.f4 = f.omitSecondary ? "" : secondary[1];
            f.mediaTrack = d.track(face());
            f.stateLabel = dashboards.name();
        }
        f.f1 = Romaji.convert(f.f1);
        f.f2 = Romaji.convert(f.f2);
        f.f3 = Romaji.convert(f.f3);
        f.f4 = Romaji.convert(f.f4);
        f.mediaTrack = Romaji.convert(f.mediaTrack);

        /*
         * ⚠ 这里曾经有一段「ETA 被拒 → 改放 mediaTrack 显示 13:58到」的兜底。
         *    那是基于错误归因加的（以为是"分钟位有上限"）。
         *    真实原因是「单步 PAUSE + startTime」这个写法无效，
         *    改成两步法（COUNTUP 起表 + PAUSE 停住）就能正常显示，兜底已删除。
         */

        /*
         * ★ track 行不再加任何状态指示符。
         *
         *   以前计时器占用时钟格时会在 track 前加一个 `§`（见下文 statusPrefix 的
         *   注释），用来让用户判断"那一格现在显示的是计时器还是别的东西"。
         *   但自从底栏第 3 格做成「计时」键、并且**计时激活时该键会高亮**之后，
         *   这个信息已经由软键高亮表达出来了 —— 两个信号重复，还白占 track 的
         *   8 字符宽度。所以移除。
         *
         *   ⚠ 不要因为"看着空"又把符号加回来：车机字库对箭头/三角/播放符
         *     一律渲染成圆点（AGENTS.md 6.8），加了反而是噪点。
         */

        // ★ 第 3 行右侧：计时器「指令」，不是算好的读数
        f.clock = currentClockInstruction();

        /*
         * ★ 发往车机前的最后一道清洗（2026-11-30 实车）。
         *
         *   车机字库没有「全角空格 U+3000」这类空白字符，原样发过去那一格会渲染异常。
         *   日文歌词里几乎每句都有它（「冬を愛する人は　心広き人」中间的停顿），
         *   而 Romaji 规则 R1 是「标点原样保留」、trim() 又只吃 ASCII 空白，
         *   于是它一路穿到了 Show 里。
         *
         *   ⚠ 放在这里（而不是各个取文本的地方）：本方法产出的 frame 同时喂给
         *     实车发送和屏幕预览，清洗放在出口才能保证两边完全一致。
         */
        f.f1 = com.xigaigai.syncglance.util.CarText.normalize(f.f1);
        f.f2 = com.xigaigai.syncglance.util.CarText.normalize(f.f2);
        f.f3 = com.xigaigai.syncglance.util.CarText.normalize(f.f3);
        f.f4 = com.xigaigai.syncglance.util.CarText.normalize(f.f4);
        f.mediaTrack = com.xigaigai.syncglance.util.CarText.normalize(f.mediaTrack);
        f.trackUnits = trackUnits;
        trackScrolling = (face() != null || st == State.C_MUSIC_ONLY) && f.trackUnits > 0
                && Lrc.widthOf(f.mediaTrack) > f.trackUnits;
        if (trackScrolling) {
            f.mediaTrack = trackWindow(f.mediaTrack, f.trackUnits, trackStep);
        } else {
            trackStep = 0;
        }

        // 底栏依次为播放、导航或占位、计时。
        java.util.List<String> keys = getSoftKeyTexts();
        f.softKeys = keys.toArray(new String[0]);
        // ★ 每格一个布尔：格2 导航优先（仅混合模式）、格3 计时，可同时高亮
        f.softKeyHighlighted = softKeyHighlights();

        return f;
    }

    private static String stateLabel(State st) {
        switch (st) {
            case A_EMPTY: return "空闲";
            case B_NAV_ONLY: return "仅导航";
            case C_MUSIC_ONLY: return "仅歌曲";
            case D_BOTH:
            default: return "导航+歌曲";
        }
    }

    /** 每轮首帧停两个心跳，之后每个心跳左移两个完整字符，末尾留两个半角空格。 */
    static String trackWindow(String title, int units, int step) {
        if (Lrc.widthOf(title) <= units) return title;
        String loop = title + "  ";
        int frames = (loop.codePointCount(0, loop.length()) + 1) / 2;
        int phase = Math.floorMod(step, frames + 1);
        int start = loop.offsetByCodePoints(0, Math.max(0, phase - 1) * 2);
        String text = loop + title;
        int end = start;
        while (end < text.length()) {
            int count = Character.charCount(text.codePointAt(end));
            int width = count == 2 ? 2 : Lrc.widthOfChar(text.charAt(end));
            if (width > units) break;
            units -= width;
            end += count;
        }
        return text.substring(start, end);
    }

    /**
     * mediaTrack 在歌曲模式下显示歌名。
     *
     * 所以显示「最干净的歌名」—— 就是查询歌词时送给 lrclib 的那个名字：
     * 剥掉译名 / 出处这类括号（A 类），保留 Live / Remix / 伴奏这类版本标签（B 类）。
     * 规则见 {@link com.xigaigai.syncglance.lyric.TitleNorm#queryTitle}。
     */
    private static String trackTitle(String title) {
        if (title == null || title.trim().isEmpty()) return "";
        return com.xigaigai.syncglance.lyric.TitleNorm.queryTitle(title);
    }

    /**
     * 当前应该显示的计时器指令（预览用）。
     *
     * 与车机共用同一个规划入口。
     */
    private ClockInstruction currentClockInstruction() {
        ClockInstruction p = clockPlan().preview;
        return reuseClock(p.mode, p.h, p.m, p.s, p.issuedAtMs);
    }

    public ClockPlanner.Plan clockPlan() {
        long nowMs = android.os.SystemClock.elapsedRealtime();
        ClockPlanner.Input in = clock.snapshot(nowMs);

        Navigation n = nav;
        in.etaText = (n != null && n.hasData()) ? n.etaClockNow() : null;

        in.songPresent = songVisible();
        if (in.songPresent) {
            /*
             * playing 抖动保护（2026-11-29）。
             *
             * 实车问题：切歌 / 刚重连的瞬间，PlaybackState 可能还停在 PAUSED，
             * 于时钟被规划成「暂停定格 00:01」并就此停在那一格。
             * 这里给 3 秒宽限：最近 3 秒内出现过 playing=true 就仍按播放处理。
             *
             * 代价：用户真的暂停后，时钟可能多跑最多 3 秒才定格 —— 肉眼基本看不出。
             * 注意这只影响「时钟怎么规划」，不影响软键的播放/暂停文字（那个看 song.playing）。
             */
            in.songPlaying = song.playing
                    || (System.currentTimeMillis() - lastPlayingTrueAt < PLAYING_GRACE_MS);
            in.songPosMs = song.positionMs;
            in.songDurationMs = song.durationMs;
            in.songTitle = nz(song.title);
            in.songArtist = nz(song.artist);
            // 拖动世代：混进指纹，让「同一首歌内拖动」也能触发重推（见 seekEpoch 注释）
            in.songSeekEpoch = seekEpoch;
        }
        in.songEndTimeEnabled = songEndTimeEnabled;
        com.xigaigai.syncglance.dashboard.Dashboards.Face selected = face();
        if (selected != null) {
            com.xigaigai.syncglance.dashboard.Dashboards.Clock policy = selected.clock;
            switch (policy) {
                case NONE: in.timerActive = false; in.songPresent = false; in.etaText = null; break;
                case TIMER: in.songPresent = false; in.etaText = null; break;
                case ETA: in.timerActive = false; in.songPresent = false; break;
                case SONG: in.timerActive = false; in.etaText = null; break;
                default: break;
            }
        }
        return ClockPlanner.plan(in);
    }

    /**
     * 歌曲正计时是否带 {@code endTime = 歌曲总时长}。
     *
     * <p>默认关，第 3 批接上 UI 后打开。车机若不接受 {@code endTime} 会整条被拒，
     * 所以 {@code SdlService} 收到拒绝时会调用 {@link #setSongEndTimeEnabled(false)}
     * 并重推一次 —— 这条特性不允许"赌一把失败就什么都不显示"。</p>
     */
    private volatile boolean songEndTimeEnabled = false;

    /** 打开 / 关闭「歌曲正计时带 endTime = 总时长」 */
    public void setSongEndTimeEnabled(boolean on) {
        if (songEndTimeEnabled == on) return;
        songEndTimeEnabled = on;
        Log2.i(TAG, "歌曲 endTime（总时长）" + (on ? "已启用" : "已禁用"));
    }

    /**
     * 同一条指令就沿用原来的 issuedAtMs —— 否则每次重建帧都会把走表起点重置到 0，
     * 预览里的秒数就不动了。
     *
     * <p>★ {@code anchor} 也要参与比较：计时器「暂停 → 继续」时
     * {@code timerStartMillis} 会整体平移（把暂停时长补回去），
     * 此时 mode/h/m/s 都没变，但走表起点变了。只看前四个字段就会沿用旧对象，
     * 预览会把暂停那段时长也算进去，读数凭空多出一截。</p>
     */
    private ClockInstruction reuseClock(ClockInstruction.Mode mode, int h, int m, int s, long anchor) {
        ClockInstruction last = lastClock;
        if (last != null && last.mode == mode && last.h == h && last.m == m
                && last.s == s && last.issuedAtMs == anchor) {
            return last;
        }
        ClockInstruction c = ClockInstruction.of(mode, h, m, s, anchor);
        lastClock = c;
        return c;
    }


    /** 第 1 屏和第 2 屏的 track 值（可能不同，预览要用） */
    private volatile String trackPage1 = "";
    private volatile String trackPage2 = "";

    /** 预览用：取第 1 屏的 track */
    public String getTrackPage1() { return trackPage1; }

    /** 预览用：取第 2 屏的 track */
    public String getTrackPage2() { return trackPage2; }

    // ---------------- 问候语 / 时间槽 ----------------

    /** 按时间段返回问候语 */
    private static String greeting() {
        int hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        if (hour >= 5 && hour < 9) return "早上好";
        if (hour >= 9 && hour < 12) return "上午好";
        if (hour >= 12 && hour < 18) return "下午好";
        return "晚上好";
    }

    /**
     * track 行显示什么时间。
     *
     * 优先级：
     *   1. 用户计时器在跑 → 让给计时器（返回 null）
     *   2. 当前页是导航信息 → 显示预计到达时间
     *   3. 当前页是歌曲/歌词 → 显示播放进度
     *
     * @param navPage 这一屏显示的是不是导航内容
     */
    private static String nz(String s) { return s == null ? "" : s; }

    /** 当前是否在播放（软键文字用） */
    private boolean playingNow() {
        return song != null && song.playing;
    }

    /**
     * 歌曲是否处于<b>暂停</b>态（软键高亮用）。
     *
     * <p>要求「有歌」且「没在播」—— 没有歌的时候不算暂停，
     * 否则欢迎页上第 1 格会莫名其妙一直亮着。</p>
     *
     * <p>⚠️ 只看 {@code song.playing}，<b>不</b>看 {@code songVisible()} 的抑制标记：
     * 刚连上车机时车机会先显示欢迎页（见 {@code suppressPausedSong}），
     * 可底栏那格软键的文字仍会显示「播放」，高亮逻辑要和文字保持一致。</p>
     */
    private boolean isSongPaused() {
        return song != null && song.hasData() && !song.playing;
    }

    private void refreshClock() {
        if (clockNeedsRefresh != null) clockNeedsRefresh.run();
    }

    public boolean isTimerActive() { return clock.active(); }
    public boolean isTimerOccupyingClock() { return clock.active(); }
    public boolean isTimerRunning() { return clock.running(); }
    public boolean isTimerCountdown() { return clock.countdown(); }
    public boolean isTimerExpired() { return clock.expired(android.os.SystemClock.elapsedRealtime()); }

    public String timerDisplayText() {
        if (!clock.active()) return "—";
        long v = clock.value(android.os.SystemClock.elapsedRealtime());
        return ClockPlanner.fmt(v / 3600, v / 60 % 60, v % 60);
    }

    /*
     * 这里曾有 songLabel() / playTimeText() / fmtTime() / notEmpty() 四个小工具：
     * 分别拼「歌名 - 歌手」、把播放进度塞进 track 行、格式化毫秒。
     * 2026-11-27 清理：都没有调用方了（track 行早已改放导航距离或最干净歌名，
     * 播放进度改由 SetMediaClockTimer 显示），删掉以免被误用。
     */

    // ---------------- track 状态指示符 ----------------

    /**
     * track 这一行当前装的是哪类信息。
     *
     * ★ 刻意<b>不</b>和 A/B/C/D 状态绑在一起。
     *   以后想加新布局（比如导航占满、歌词单独一屏），
     *   只要在填 track 的时候标一下它装的是什么，指示符就自动对了。
     */
    public enum TrackKind {
        /** 空 —— 什么都不显示，指示符也为空 */
        NONE,
        /** 歌曲信息（歌名），指示符 = 播放/暂停 */
        SONG,
        /** 导航信息（剩余距离），指示符 = 方位箭头 */
        NAV
    }

    /**
     * track 这一行<b>当前</b>装的是哪类信息。
     *
     * ★ 按现在的状态实时推导，<b>不</b>依赖 doShow() 是否执行过。
     *   以前它是一个只在 doShow 里赋值的字段，没连车机时永远是 NONE，
     *   于是预览里的指示符全都不见了。
     *
     * ★ 也刻意不和 A/B/C/D 硬绑定 —— 这里只是给出「当前布局下 track 装什么」，
     *   以后加新布局，改这一个方法即可，指示符逻辑不用动。
     */
    public TrackKind getTrackKind() {
        switch (currentState()) {
            case A_EMPTY:
                return TrackKind.NONE;          // 欢迎页 track 是空的
            case B_NAV_ONLY:
                return TrackKind.NAV;           // 装剩余距离
            case C_MUSIC_ONLY:
                return TrackKind.SONG;          // 装歌名
            case D_BOTH:
            default:
                return TrackKind.NAV;           // 导航优先，track 给剩余距离
        }
    }

    /*
     * 这里曾经有 statusPrefix()：计时器占用时钟格时在 track 前加 `§`（U+00A7），
     * 让用户能判断那一格现在显示的是计时器还是别的东西。
     *
     * 已移除。原因：底栏第 3 格「计时」键在计时激活时会**高亮**
     * （SoftButton.setIsHighlighted），那个信号更直观，也已经在两屏都可见；
     * 再挂一个 § 属于重复表达，还白占 track 的 8 字符宽度。
     *
     * 注意：Glyphs.ENABLED 仍然是 false，箭头/沙漏那套符号不要重新打开 ——
     * 车机对它们一律渲染成圆点（AGENTS.md 6.8）。
     */
    /**
     * 计时器激活时的符号：沙漏。
     *
     * 用 U+29D7 ⧗ —— 数学符号集里的黑白几何沙漏。
     * <b>实测车机不认识</b>，会渲染成一个圆点，所以现在由 {@link Glyphs} 统一关闭。
     * 字符本身移到了 {@link Glyphs#clock()}。
     */

    /**
     * 八方向箭头：终点相对当前朝向的方位。
     *
     * 高德只给「转向指令 + 剩余距离」，没有方位角，所以用指令文本近似。
     * 全部用单字符箭头（U+2190~U+2199），比 ▲▼◀▶ 更省宽度。
     */
    private String bearingArrow() {
        if (nav == null) return "\u2191";                    // ↑
        String ins = nav.instruction == null ? "" : nav.instruction;

        boolean left = ins.contains("\u5de6");
        boolean right = ins.contains("\u53f3");
        boolean rear = ins.contains("\u540e")
                || ins.contains("\u6389\u5934") || ins.contains("\u8c03\u5934");

        if (rear && left) return "\u2199";                   // ↙ 左后
        if (rear && right) return "\u2198";                  // ↘ 右后
        if (rear) return "\u2193";                           // ↓ 掉头/后方
        if (left && ins.contains("\u524d")) return "\u2196";  // ↖ 左前
        if (right && ins.contains("\u524d")) return "\u2197"; // ↗ 右前
        if (left) return "\u2190";                           // ←
        if (right) return "\u2192";                          // →
        return "\u2191";                                     // ↑ 直行 / 兜底
    }

    // ---------------- 歌词分行 ----------------

    /**
     * 一行能放的<b>半角宽度</b>（= 7 个汉字，或 14 个英文字母）。
     *
     * 车机一行 7 汉字是实车照片测出来的；英文字母占半格，
     * 所以统一换算成半角单位来算，中文和德语都能正确处理。
     *
     * ★ 真正的值定义在 {@link SyncLyric#LINE_UNITS}，这里只是别名：
     *   sync 缓存的文件名与签名里也写着这两个数，必须只有一个来源，
     *   否则改了这边、旧缓存还能命中，显示就会错位。
     */
    private static final int LYRIC_LINE_UNITS = SyncLyric.LINE_UNITS;
    /** 一屏给歌词几行 */
    private static final int LYRIC_PAGES = SyncLyric.PAGES;

    /**
     * 算出此刻两行歌词该显示什么。<b>实例方法</b>，用当前持有的歌词。
     */
    private String[] lyricLines(long pos) {
        return computeLyricLines(lyrics, pos);
    }

    /**
     * 歌词分行<b>唯一实现</b>，实车与预览共用。
     *
     * 两条路径：
     *   ① <b>成品歌词</b>（{@link SyncLyric} 预生成的 sync 缓存）：
     *      每行已经是一屏两行（U+0001 分隔），这里只做「按时间取行 + 拆两行」，
     *      不再分词、不再转写、不再翻页 —— 这是省算力的关键。
     *   ② 没有成品缓存（首次播放 / 生成失败）：现场走旧路径
     *      {@link Lrc#paged} → 转写 → 折行。
     *
     * @param positionMs 原始播放位置，内部会自动加 {@link #LYRIC_LEAD_MS}
     */
    public static String[] computeLyricLines(List<Lrc.Line> lyrics, long positionMs) {
        String[] out = new String[]{"", ""};
        if (lyrics == null || lyrics.isEmpty()) return out;

        long pos = positionMs + LYRIC_LEAD_MS;

        // ① 成品歌词：直接拆屏
        String[] ready = SyncLyric.pageAt(lyrics, pos);
        if (ready != null) {
            out[0] = ready[0];
            out[1] = ready[1];
            return out;
        }

        // ② 降级路径：先转写再分行，否则分行按假名算、显示却是罗马音，长度对不上
        String[] page = Lrc.paged(lyrics, pos, LYRIC_LINE_UNITS, LYRIC_PAGES);
        String cur = Romaji.convert(nz(page[0])).trim();
        if (cur.isEmpty()) return out;

        String[] two = SyncLyric.splitTwo(cur);
        out[0] = two[0];
        out[1] = two[1];
        return out;
    }

    // ---------------- 字符工具 ----------------

    // 字符宽度统计已移除：唯一使用者是上面的 charCount()（无人调用）。
    // 需要"半角单位"宽度时用 SyncLyric / ScreenPreviewView 里那份实现。
}

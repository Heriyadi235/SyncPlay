package com.xigaigai.syncglance.display;

import com.smartdevicelink.proxy.rpc.SetMediaClockTimer;
import com.smartdevicelink.proxy.rpc.StartTime;
import com.smartdevicelink.proxy.rpc.enums.AudioStreamingIndicator;
import com.xigaigai.syncglance.util.Log2;

/**
 * {@code SetMediaClockTimer} 的<b>唯一</b>构造入口。
 *
 * <h3>三条铁律（都是实车踩出来的）</h3>
 * <ol>
 *   <li><b>{@code PAUSE} / {@code RESUME} / {@code CLEAR} 绝不能带 {@code startTime}
 *       或 {@code endTime}</b> —— 车机会直接拒绝（用户 2026-11-27 再次确认）。
 *       只有 {@code COUNTUP} / {@code COUNTDOWN} 才接受时间参数。</li>
 *   <li><b>把那一格定在某个读数必须两步法</b>：{@code COUNTUP(startTime)} 起表
 *       再 {@code PAUSE} 停住。单条 {@code PAUSE + startTime} 是无效的 ——
 *       车机会忽略时间参数，没有表在跑时还会直接 {@code REJECTED}
 *       （见 docs/design.md §2.8.1）。</li>
 *   <li><b>{@code hours} 不再夹成 0</b>：车机时钟格实测支持小时位
 *       （2026-11-27），{@code 1:23:45} 能正常渲染；但<b>只到 9</b>，见下。</li>
 * </ol>
 *
 * <h3>时钟格的真实上限：{@code 9:59:59}</h3>
 *
 * 2026-11-27 台架实测（`syncplay.log` 17:04~17:06 连续六条 COUNTDOWN）：
 *
 * <pre>
 *   {59, 5, 0}   → ABORTED      {1, 5, 0}    → SUCCESS
 *   {10, 5, 0}   → ABORTED      {2, 0, 0}    → SUCCESS
 *                               {5, 5, 0}    → SUCCESS
 *                               {9, 59, 59}  → SUCCESS   ← 天花板
 * </pre>
 *
 * 即 <b>{@code hours} 是单字符 0~9</b>（`10` 起直接被车机 ABORTED，不是显示截断），
 * 所以最大时长 = {@code 9:59:59}。
 * 协议本身允许 {@code hours} 到 59（{@code StartTime.hours} 0~59），但**车机不收**。
 *
 * <h3>为什么要有这个类</h3>
 * 以前「两步法」在 5 个地方各写一遍（计时器定格、ETA 定格、暂停定格……），
 * 任何一处忘了「PAUSE 不带时间」就会在实车上被拒，而且很难看出是谁发的。
 * 现在所有时钟 RPC 都必须从这里出去，规则只需要守住这一个文件。
 */
public final class ClockRpc {

    /**
     * 小时位上限 = <b>9</b>（车机实测，不是协议上限 59）。
     *
     * <p>2026-11-27 台架：`{9,59,59}` SUCCESS、`{10,5,0}` ABORTED。
     * 车机时钟格的小时位只有一个字符位。</p>
     */
    public static final int HOURS_MAX = 9;

    /** 车机能显示的最大时长秒数：{@code 9:59:59} = 35999 */
    public static final long MAX_TOTAL_SECONDS = HOURS_MAX * 3600L + 59 * 60 + 59;

    private ClockRpc() { }

    // ---------------- 时间 ----------------

    /**
     * 把「h 时 m 分 s 秒」规范化成 {@link StartTime}。
     *
     * <p>分 / 秒一律 0~59；小时保留真实值（不再夹 0），但**总时长夹到 {@code 9:59:59}**
     * —— 车机上限，超了会被 ABORTED（见类注释的实测表）。
     * 负数按 0 处理。</p>
     *
     * <p>⚠ 注意是夹**总秒数**而不是只夹小时：只夹 `hh` 的话，
     * {@code 10:00:00} 会变成 {@code 9:00:00}（小时被夹住、分钟还被 3600 整除归零），
     * 显示出来完全不是用户设的时长。</p>
     */
    public static StartTime time(int h, int m, int s) {
        long total = h * 3600L + m * 60L + s;
        if (total < 0) total = 0;
        if (total > MAX_TOTAL_SECONDS) {
            // 只在真的超限时打一次，不会刷屏（正常路径永远不会进来）
            Log2.w("ClockRpc", "⚠ 时长超过车机上限 9:59:59（请求 "
                    + h + ":" + m + ":" + s + "），已夹到 9:59:59");
            total = MAX_TOTAL_SECONDS;
        }
        return new StartTime((int) (total / 3600),
                (int) ((total / 60) % 60),
                (int) (total % 60));
    }

    /** 毫秒 → {@link StartTime}（歌曲总时长这类来源用它） */
    public static StartTime fromMillis(long ms) {
        long sec = Math.max(0, ms) / 1000;
        return time((int) (sec / 3600), (int) ((sec / 60) % 60), (int) (sec % 60));
    }

    // ---------------- 单条指令 ----------------

    /** 正计时。{@code endTime} 可为 null */
    public static SetMediaClockTimer countUp(int h, int m, int s, StartTime endTime) {
        return SetMediaClockTimer.countUpFromStartTime(
                time(h, m, s), endTime, AudioStreamingIndicator.PLAY);
    }

    /** 倒计时。{@code endTime} 可为 null */
    public static SetMediaClockTimer countDown(int h, int m, int s, StartTime endTime) {
        return SetMediaClockTimer.countDownFromStartTime(
                time(h, m, s), endTime, AudioStreamingIndicator.PLAY);
    }

    /** 仅供诊断，对照显式终点和省略播放标志两种情况。 */
    public static SetMediaClockTimer testCountdown(int seconds, boolean end, boolean indicator) {
        SetMediaClockTimer rpc = countDown(0, 0, seconds, end ? time(0, 0, 0) : null);
        if (!indicator) rpc.setAudioStreamingIndicator(null);
        return rpc;
    }

    /** 暂停当前那块表 —— <b>不带任何时间参数</b> */
    public static SetMediaClockTimer pause() {
        return SetMediaClockTimer.pauseWithPlayPauseIndicator(AudioStreamingIndicator.PAUSE);
    }

    /** 继续当前那块表 —— <b>不带任何时间参数</b> */
    public static SetMediaClockTimer resume() {
        return SetMediaClockTimer.resumeWithPlayPauseIndicator(AudioStreamingIndicator.PLAY);
    }

    /** 清空那一格 —— <b>不带任何时间参数</b> */
    public static SetMediaClockTimer clear() {
        return SetMediaClockTimer.clearWithPlayPauseIndicator(AudioStreamingIndicator.PAUSE);
    }

    // ---------------- 两步法定格 ----------------

    /**
     * 把时钟格定死在某个<b>时长读数</b>（如「计时器走了 1:23:45」）。
     *
     * <pre>
     *   [0] COUNTUP(startTime=读数)   起一块表
     *   [1] PAUSE                     停住
     * </pre>
     * 两条必须按顺序发（见 {@link ClockDispatcher}）。
     *
     * @return 长度固定为 2 的数组
     */
    public static SetMediaClockTimer[] freezeDuration(int h, int m, int s) {
        return new SetMediaClockTimer[]{ countUp(h, m, s, null), pause() };
    }

    /**
     * 把时钟格定死在某个<b>字面时刻</b>（ETA 借位用）。
     *
     * <p>车机那格是 {@code mm:ss} 语义，但 ETA 要显示 {@code 18:11}：
     * 填 {@code (minutes=18, seconds=11)} 就渲染成 {@code 18:11}。
     * 所以这里<b>不能</b>走 {@link #time} 的时长换算（18:11 会被算成 65460 秒）。</p>
     *
     * @param hh 要显示在「分钟」位置的数（0~59）
     * @param mm 要显示在「秒」位置的数（0~59）
     */
    public static SetMediaClockTimer[] freezeLiteral(int hh, int mm) {
        int a = Math.max(0, Math.min(59, hh));
        int b = Math.max(0, Math.min(59, mm));
        SetMediaClockTimer up = SetMediaClockTimer.countUpFromStartTime(
                new StartTime(0, a, b), null, AudioStreamingIndicator.PLAY);
        return new SetMediaClockTimer[]{ up, pause() };
    }

    /** 把当前显示目标翻译成车机接受的有序指令。 */
    static java.util.List<SetMediaClockTimer> commands(ClockPlanner.Plan plan) {
        long v = plan.startSeconds;
        int h = (int) (v / 3600), m = (int) (v / 60 % 60), s = (int) (v % 60);
        switch (plan.preview.mode) {
            case COUNTUP:
                return java.util.Collections.singletonList(countUp(h, m, s,
                        plan.endMillis > 0 ? fromMillis(plan.endMillis) : null));
            case COUNTDOWN:
                return java.util.Collections.singletonList(countDown(h, m, s, null));
            case PAUSE:
                return java.util.Arrays.asList(plan.source == ClockPlanner.Source.ETA
                        ? freezeLiteral(m, s) : freezeDuration(h, m, s));
            default:
                return java.util.Collections.singletonList(clear());
        }
    }
}

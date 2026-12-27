package com.xigaigai.syncglance.nav;

/** 只在主线程修改，时间基准为 elapsedRealtime。 */
final class AmapRetryWindow {
    enum Trigger { START, FOREGROUND, NOTIFICATION, USER }
    private long foregroundAfter;
    private long cooldownUntil;
    private boolean accelerated;
    private boolean reported;
    private boolean waiting;

    boolean wake(Trigger trigger, long now) {
        if (waiting) {
            // 一轮内只让首条通知提前唤醒，后续通知不能耗尽退避预算。
            if (trigger != Trigger.USER && (trigger != Trigger.NOTIFICATION || accelerated)) return false;
            accelerated = true;
            waiting = false;
            return true;
        }
        if (trigger == Trigger.FOREGROUND && now < foregroundAfter) return false;
        if ((trigger == Trigger.START || trigger == Trigger.FOREGROUND) && now < cooldownUntil) return false;
        foregroundAfter = now + 60000;
        accelerated = trigger == Trigger.NOTIFICATION;
        return true;
    }

    void schedule() { waiting = true; }
    boolean waiting() { return waiting; }

    boolean consume() {
        if (!waiting) return false;
        waiting = false;
        return true;
    }

    boolean exhausted(long now) {
        waiting = false;
        cooldownUntil = now + 300000;
        boolean first = !reported;
        reported = true;
        return first;
    }

    void reset() {
        waiting = accelerated = reported = false;
        cooldownUntil = foregroundAfter = 0;
    }
}

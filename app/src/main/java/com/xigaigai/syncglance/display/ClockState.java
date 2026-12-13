package com.xigaigai.syncglance.display;

/** 应用级计时器。连接和页面可以更换，计时起点、方向与暂停读数保留。 */
public final class ClockState {
    private static final long FRESH_MS = 12 * 60 * 60 * 1000L;
    private boolean active, running, countdown, notified;
    private int hours, minutes, seconds;
    private long start, paused, lastTouched;

    public synchronized boolean change(int h, int m, int s, String mode, long now) {
        switch (mode) {
            case "COUNTUP":
            case "COUNTDOWN":
                hours = h;
                minutes = m;
                seconds = s;
                countdown = "COUNTDOWN".equals(mode);
                active = running = true;
                notified = false;
                start = now;
                paused = 0;
                break;
            case "PAUSE":
                if (!running) return false;
                paused = now;
                running = false;
                break;
            case "RESUME":
                if (!active || running) return false;
                start += now - paused;
                paused = 0;
                running = true;
                break;
            case "CLEAR":
                active = running = countdown = notified = false;
                break;
            default:
                return false;
        }
        lastTouched = now;
        return true;
    }

    public synchronized boolean discardIfStale(long now) {
        return active && now - lastTouched > FRESH_MS && change(0, 0, 0, "CLEAR", now);
    }

    synchronized ClockPlanner.Input snapshot(long now) {
        ClockPlanner.Input in = new ClockPlanner.Input();
        in.nowMs = now;
        in.timerActive = active;
        in.timerRunning = running;
        in.timerCountdown = countdown;
        in.timerH = hours;
        in.timerM = minutes;
        in.timerS = seconds;
        in.timerStartMs = start;
        in.timerPausedMs = paused;
        return in;
    }

    public synchronized boolean active() { return active; }
    public synchronized boolean running() { return running; }
    public synchronized boolean countdown() { return countdown; }
    public synchronized long value(long now) { return ClockPlanner.timerValueSeconds(snapshot(now)); }
    public synchronized boolean expired(long now) { return active && countdown && value(now) == 0; }

    public synchronized boolean awaitingExpiry() { return running && countdown && !notified; }

    public synchronized boolean takeExpiry(long now) {
        if (!awaitingExpiry() || !expired(now)) return false;
        notified = true;
        return true;
    }
}

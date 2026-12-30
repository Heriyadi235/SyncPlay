package com.xigaigai.syncglance.sdl;

/** 每次构建管理器时创建，权限通知可能早于注册回复。 */
public final class RegistrationSession {
    public enum State { STARTING, REGISTERED, FULL, SUSPENDED, UNREGISTERED, CLOSED }
    private volatile String hmi = "CONNECTING";
    private volatile boolean registered;
    public String hmi() { return hmi; }
    public boolean vehiclesReady() { return registered && live() && PermissionProfile.vehicleLevel(hmi); }

    private volatile State state = State.STARTING;
    public final long generation;
    public final SessionTrace trace;
    private volatile HeadUnitProfile headUnit = HeadUnitProfile.UNKNOWN;
    private volatile PermissionProfile permissions = PermissionProfile.UNKNOWN;
    private volatile String result, language, displayLanguage, exitReason;
    private volatile boolean hashSeen;

    public RegistrationSession(long generation, long start) {
        this.generation = generation;
        trace = new SessionTrace(generation, start);
    }

    public State state() { return state; }

    public boolean live() {
        return state != State.UNREGISTERED && state != State.CLOSED && trace.active();
    }

    public synchronized boolean managerStarted(long now) {
        if (!live()) return false;
        if (state == State.STARTING) state = State.REGISTERED;
        trace.registered(now);
        registered = true;
        return true;
    }

    /** 允许 FULL 先于管理器回调。后到的注册信息只补充能力，不回退焦点。 */
    public synchronized void focus(String level, long now) {
        if (!live()) return;
        hmi = level;
        focus("FULL".equals(level),now);
    }

    public synchronized void focus(boolean full, long now) {
        if (!live()) return;
        if (full) {
            state = State.FULL;
            trace.full(now);
        } else if (state == State.FULL) {
            state = State.SUSPENDED;
        }
    }

    public synchronized String close(long now) {
        state = State.CLOSED;
        return trace.close(now);
    }

    public HeadUnitProfile headUnit() { return headUnit; }
    public PermissionProfile permissions() { return permissions; }
    public String result() { return result; }
    public String language() { return language; }
    public String displayLanguage() { return displayLanguage; }
    public String exitReason() { return exitReason; }
    public boolean hashSeen() { return hashSeen; }

    public synchronized void registered(String code, String voice, String screen, HeadUnitProfile profile) {
        if (!live()) return;
        if (result == null) {
            if (language == null) language = voice;
            if (displayLanguage == null) displayLanguage = screen;
        }
        result = code;
        headUnit = profile;
    }

    public synchronized void languageChanged(String voice, String screen) {
        if (!live()) return;
        if (voice != null) language = voice;
        if (screen != null) displayLanguage = screen;
    }

    public synchronized void permissionsChanged(PermissionProfile snapshot) {
        if (live()) permissions = snapshot;
    }

    public synchronized void hashChanged(boolean present) { if (live()) hashSeen = present; }
    public synchronized void unregistered(String reason) {
        if (!live()) return;
        exitReason = reason;
        state = State.UNREGISTERED;
    }
}

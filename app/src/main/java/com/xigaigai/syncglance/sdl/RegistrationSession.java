package com.xigaigai.syncglance.sdl;

/** 每次构建管理器时创建，权限通知可能早于注册回复。 */
public final class RegistrationSession {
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

    public HeadUnitProfile headUnit() { return headUnit; }
    public PermissionProfile permissions() { return permissions; }
    public String result() { return result; }
    public String language() { return language; }
    public String displayLanguage() { return displayLanguage; }
    public String exitReason() { return exitReason; }
    public boolean hashSeen() { return hashSeen; }

    public synchronized void registered(String code, String voice, String screen, HeadUnitProfile profile) {
        if (!trace.active()) return;
        if (result == null) {
            if (language == null) language = voice;
            if (displayLanguage == null) displayLanguage = screen;
        }
        result = code;
        headUnit = profile;
    }

    public synchronized void languageChanged(String voice, String screen) {
        if (!trace.active()) return;
        if (voice != null) language = voice;
        if (screen != null) displayLanguage = screen;
    }

    public void permissionsChanged(PermissionProfile snapshot) {
        if (trace.active()) permissions = snapshot;
    }

    public void hashChanged(boolean present) { if (trace.active()) hashSeen = present; }
    public void unregistered(String reason) { if (trace.active()) exitReason = reason; }
}

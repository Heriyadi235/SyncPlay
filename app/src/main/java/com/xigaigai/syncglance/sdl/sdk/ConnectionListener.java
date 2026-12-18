package com.xigaigai.syncglance.sdl.sdk;

/** 由服务维护会话和界面，SDK 负责转译生命周期事件。 */
public interface ConnectionListener {
    void registered();
    void closed();
    void error(String info, Exception error);
    void languageMismatch(String voice, String screen);
}

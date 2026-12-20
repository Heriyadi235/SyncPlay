package com.xigaigai.syncglance.media;

/** 仅根据 MediaController 的包名识别来源。未知会话可以展示，但不向歌词服务发送数据。 */
public enum MediaSource {
    NETEASE, OTHER_MUSIC, UNKNOWN;

    public static MediaSource fromPackage(String packageName) {
        if (packageName == null) return UNKNOWN;
        switch (packageName) {
            case NeteaseControl.PKG:
                return NETEASE;
            case "com.tencent.qqmusic":
            case "com.kugou.android":
            case "com.spotify.music":
            case "com.google.android.apps.youtube.music":
                return OTHER_MUSIC;
            default:
                return UNKNOWN;
        }
    }
}

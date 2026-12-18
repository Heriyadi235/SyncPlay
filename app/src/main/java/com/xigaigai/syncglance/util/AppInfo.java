package com.xigaigai.syncglance.util;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;

/**
 * 应用身份信息 —— 版本 / 作者 / 开源地址 / 开源协议。
 *
 * <p>手机端「关于」页和车机端「关于」子菜单都从这里取，避免两边写岔。</p>
 *
 * <p>版本号不写死：从 {@link android.content.pm.PackageManager} 读，
 * 跟着 {@code build.gradle.kts} 的 {@code versionName} / {@code versionCode} 走。
 * （项目没开 {@code buildFeatures.buildConfig}，所以不用 BuildConfig。）</p>
 */
public final class AppInfo {
    /** 打包时固定的北京时间和源码提交号，重装同一 APK 不改变。 */
    public static final String BUILD_TIME = BuildInfo.TIME;
    public static final String GIT_REVISION = BuildInfo.REVISION;

    /** 车机标题栏 / 应用列表里显示的名字，与 {@code SdlService.APP_NAME} 保持一致 */
    public static final String APP_NAME = "SyncPlay NXT";

    public static final String AUTHOR = "西改改 by DeepSeek";

    /** 给人看的短地址（车机菜单 / Alert 用，不含 scheme） */
    public static final String SOURCE = "github.com/Heriyadi235/SyncPlay";
    /** 可点击打开的完整地址（手机端用） */
    public static final String SOURCE_URL = "https://github.com/Heriyadi235/SyncPlay";

    /** 开源协议（GPL-3.0，见仓库 LICENSE / NOTICE） */
    public static final String LICENSE = "GNU GPL v3.0";

    private static final String TAG = "AppInfo";

    private AppInfo() { }

    /** 版本名，如 "2.0"；读不到时返回 "?" */
    public static String versionName(Context ctx) {
        try {
            return ctx.getPackageManager()
                    .getPackageInfo(ctx.getPackageName(), 0).versionName;
        } catch (Exception e) {
            Log2.w(TAG, "读 versionName 失败: " + e.getClass().getSimpleName());
            return "?";
        }
    }

    /**
     * 构建号（versionCode）。
     *
     * <p>API 28+ 用 {@code getLongVersionCode()}（老字段被拆成 major/minor 两部分），
     * 低版本只有一个 int 字段。</p>
     */
    @SuppressWarnings("deprecation")
    public static int versionCode(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager()
                    .getPackageInfo(ctx.getPackageName(), 0);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                return (int) pi.getLongVersionCode();
            }
            return pi.versionCode;
        } catch (Exception e) {
            Log2.w(TAG, "读 versionCode 失败: " + e.getClass().getSimpleName());
            return 0;
        }
    }
}

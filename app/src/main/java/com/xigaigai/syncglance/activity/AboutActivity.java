package com.xigaigai.syncglance.activity;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Button;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.xigaigai.syncglance.R;
import com.xigaigai.syncglance.util.AppInfo;
import com.xigaigai.syncglance.util.Log2;

/**
 * 关于页。
 *
 * <h3>为什么是一列字段，而不是一大段文本</h3>
 * 车机自带的关于页就是「一列菜单项，点进去看某一条」的形式，
 * 车机端我们也把「关于」做成了父菜单 + 子项（见 {@code SdlService.buildMenus()}）。
 * 手机端保持同样的结构，两边看起来才是一套东西。
 *
 * <h3>彩蛋</h3>
 * 1.5 秒内连点「版本」三次 → 弹「喵喵喵？」。
 * 车机端同一个彩蛋在 {@code CommandRouter.showVersion()}。
 */
public class AboutActivity extends AppCompatActivity {

    private static final String TAG = "About";

    /**
     * 彩蛋连点窗口，与车机端保持一致。
     *
     * <p>手机端每点一次都要先关掉对话框才能点下一行，所以窗口不能太短；
     * 车机那边更慢（Alert 模态、4 秒自动关），两边统一按 10 秒算。</p>
     */
    private static final long EGG_WINDOW_MS = 10_000;

    private int versionTapCount = 0;
    private long lastVersionTapAt = 0;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_about);

        final String ver = AppInfo.versionName(this);
        final int code = AppInfo.versionCode(this);

        Button bVersion = findViewById(R.id.btnAboutVersion);
        bVersion.setText("版本 " + ver);
        bVersion.setOnClickListener(v -> onVersionTap(ver, code));

        Button bAuthor = findViewById(R.id.btnAboutAuthor);
        bAuthor.setText("作者 " + AppInfo.AUTHOR);
        bAuthor.setOnClickListener(v -> dialog("作者", AppInfo.AUTHOR));

        Button bSource = findViewById(R.id.btnAboutSource);
        bSource.setText("开源地址 " + AppInfo.SOURCE);
        bSource.setOnClickListener(v -> showSource());

        Button bLicense = findViewById(R.id.btnAboutLicense);
        bLicense.setText("开源协议 " + AppInfo.LICENSE);
        bLicense.setOnClickListener(v -> dialog("开源协议",
                AppInfo.LICENSE + "\n\n"
                        + "可以自由使用、修改、再分发；\n"
                        + "分发修改版或原版时，必须同样以 GPL 开放源代码。"));
    }

    // ---------------- 版本 / 彩蛋 ----------------

    private void onVersionTap(String ver, int code) {
        long now = System.currentTimeMillis();
        if (now - lastVersionTapAt > EGG_WINDOW_MS) versionTapCount = 0;
        lastVersionTapAt = now;

        if (++versionTapCount >= 3) {
            versionTapCount = 0;
            Log2.i(TAG, "版本号连点三次，彩蛋触发");
            new AlertDialog.Builder(this)
                    .setTitle("喵喵喵？")
                    .setMessage("被你发现了。")
                    .setPositiveButton("好", null)
                    .show();
            return;
        }

        Log2.i(TAG, "版本（第 " + versionTapCount + " 次点击）");
        new AlertDialog.Builder(this)
                .setTitle(AppInfo.APP_NAME + " " + ver)
                .setMessage("版本名：" + ver + "\n构建号：" + code + "\n\n"
                        + "车机端同一份信息在：菜单 → 关于 → 版本")
                .setPositiveButton("好", null)
                .show();
    }

    // ---------------- 开源地址 ----------------

    private void showSource() {
        new AlertDialog.Builder(this)
                .setTitle("开源地址")
                .setMessage(AppInfo.SOURCE_URL)
                .setPositiveButton("打开浏览器", (d, w) -> {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW,
                                Uri.parse(AppInfo.SOURCE_URL)));
                    } catch (Exception e) {
                        Toast.makeText(this, "没有可用的浏览器", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void dialog(String title, String message) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("好", null)
                .show();
    }
}

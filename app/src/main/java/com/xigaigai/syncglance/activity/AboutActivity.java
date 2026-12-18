package com.xigaigai.syncglance.activity;

import android.os.Bundle;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.xigaigai.syncglance.R;
import com.xigaigai.syncglance.util.AppInfo;

/**
 * 关于页 —— 纯展示。
 *
 * <p>没有菜单项、没有点击弹窗、没有彩蛋（用户 2026-11-30 要求）：
 * 版本 / 作者 / 开源地址 / 开源协议 直接摆在一屏上，一眼看完。</p>
 *
 * <p>车机那边对应的是「关于」父菜单里的子菜单项 —— 同样用菜单项本身
 * 承载信息，点上去不发任何 RPC（Alert 只留给版本号那个彩蛋）。</p>
 */
public class AboutActivity extends AppCompatActivity {

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_about);

        String ver = AppInfo.versionName(this);
        int code = AppInfo.versionCode(this);

        setLine(R.id.tvAboutVersion, "版本", ver + "（构建 " + code + "）");
        setLine(R.id.tvAboutBuildTime, "编译时间（北京）", AppInfo.BUILD_TIME);
        setLine(R.id.tvAboutRevision, "Git 提交", AppInfo.GIT_REVISION);
        setLine(R.id.tvAboutAuthor, "作者", AppInfo.AUTHOR);
        setLine(R.id.tvAboutSource, "开源地址", AppInfo.SOURCE);
        setLine(R.id.tvAboutLicense, "开源协议", AppInfo.LICENSE);
    }

    /** 一行「字段名  值」 */
    private void setLine(int id, String label, String value) {
        TextView tv = findViewById(id);
        if (tv != null) tv.setText(label + "　" + value);
    }
}

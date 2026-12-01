package com.xigaigai.syncglance.activity;

import android.os.Bundle;
import android.text.InputFilter;
import android.widget.EditText;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.xigaigai.syncglance.R;
import com.xigaigai.syncglance.core.SyncPlayCore;
import com.xigaigai.syncglance.display.StateRenderer;
import com.xigaigai.syncglance.util.IdleTextStore;
import com.xigaigai.syncglance.util.Log2;

/**
 * 空闲界面编辑页。
 *
 * <p>车机没有歌曲、没有导航时显示的那一屏：第 1 行是时段问候语（固定），
 * 第 2~4 行由这里编辑，存在 {@link IdleTextStore} 里。</p>
 *
 * <p>为什么单独一页而不是塞进设置页：设置页是「维护/调试」的地方，
 * 这是<B>日常会改</B>的内容，混在一起找起来费劲（用户 2026-11-30 要求拆开）。</p>
 */
public class IdleTextActivity extends AppCompatActivity {

    private static final String TAG = "IdleText";

    /** 一行最多 14 个半角单位 = 7 个汉字（车机屏幕容量，见 AGENTS.md 6.2） */
    private static final int LINE_HALF_WIDTH = 14;

    private EditText et2, et3, et4;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_idle_text);

        et2 = findViewById(R.id.etIdle2);
        et3 = findViewById(R.id.etIdle3);
        et4 = findViewById(R.id.etIdle4);
        applyInputLimit(et2);
        applyInputLimit(et3);
        applyInputLimit(et4);
        load();

        findViewById(R.id.btnSaveIdle).setOnClickListener(v -> {
            IdleTextStore.save(new String[]{textOf(et2), textOf(et3), textOf(et4)});
            refreshIdleOnCar();
            Log2.i(TAG, "空闲界面已保存");
            toast("已保存，车机空闲界面会立即刷新");
        });

        findViewById(R.id.btnResetIdle).setOnClickListener(v -> {
            IdleTextStore.reset();
            load();
            refreshIdleOnCar();
            toast("已恢复默认文字");
        });
    }

    private void load() {
        String[] lines = IdleTextStore.lines();
        et2.setText(lines[0]);
        et3.setText(lines[1]);
        et4.setText(lines[2]);
    }

    private static String textOf(EditText et) {
        return et == null || et.getText() == null ? "" : et.getText().toString();
    }

    /**
     * 让车机立刻重画一遍。
     *
     * <p>只在空闲（没有歌、没有导航）时看得出来变化；有歌/导航时这一帧本来就是别人的。
     * markDirty 本身无害，所以不做状态判断。</p>
     */
    private void refreshIdleOnCar() {
        StateRenderer r = SyncPlayCore.get().renderer();
        if (r != null) r.markDirty("idleText");
    }

    // ---------------- 按半角宽度限制输入 ----------------

    private static void applyInputLimit(EditText et) {
        if (et == null) return;
        et.setFilters(new InputFilter[]{widthFilter(LINE_HALF_WIDTH)});
    }

    /**
     * 按半角宽度限制输入的过滤器。
     *
     * <p>为什么不用 {@code android:maxLength}：那个数的是<b>字符数</b>，
     * 7 个汉字和 7 个字母占的屏幕宽度差一倍 —— 汉字那行会被车机截掉一半。</p>
     *
     * <p>半角判定沿用全项目的口径：ASCII 记 1，其余（汉字/假名/全角标点）记 2。</p>
     */
    private static InputFilter widthFilter(final int maxHalfWidth) {
        return (source, start, end, dest, dstart, dend) -> {
            if (source == null) return null;

            int used = halfWidth(dest.subSequence(0, Math.min(dstart, dest.length())).toString())
                    + halfWidth(dest.subSequence(Math.min(dend, dest.length()), dest.length()).toString());
            int room = maxHalfWidth - used;
            if (room <= 0) return "";

            StringBuilder sb = new StringBuilder();
            int w = 0;
            for (int i = start; i < end; i++) {
                char c = source.charAt(i);
                int cw = halfWidthOf(c);
                if (w + cw > room) break;
                sb.append(c);
                w += cw;
            }
            return sb.toString();
        };
    }

    private static int halfWidth(String s) {
        int w = 0;
        for (int i = 0; i < s.length(); i++) w += halfWidthOf(s.charAt(i));
        return w;
    }

    private static int halfWidthOf(char c) {
        return c < 0x80 ? 1 : 2;
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}

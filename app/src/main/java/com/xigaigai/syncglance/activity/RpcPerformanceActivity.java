package com.xigaigai.syncglance.activity;

import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import com.xigaigai.syncglance.R;
import com.xigaigai.syncglance.sdl.SessionTrace;
import com.xigaigai.syncglance.service.SdlService;
import java.util.Locale;

/** 仅在页面可见时读取统计，不发 RPC。 */
public final class RpcPerformanceActivity extends AppCompatActivity {
    private TextView status, timeline;
    private LinearLayout rows;
    private final Runnable update = new Runnable() {
        @Override public void run() {
            render(SdlService.rpcPerformance());
            rows.postDelayed(this, 1000);
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_rpc_performance);
        status = findViewById(R.id.rpcStatus);
        timeline = findViewById(R.id.rpcTimeline);
        rows = findViewById(R.id.rpcRows);
        findViewById(R.id.rpcBack).setOnClickListener(v -> finish());
    }

    @Override protected void onStart() {
        super.onStart();
        update.run();
    }

    @Override protected void onStop() {
        rows.removeCallbacks(update);
        super.onStop();
    }

    private static String ms(long value) { return value < 0 ? "—" : value + " ms"; }

    private void render(SessionTrace.Snapshot s) {
        if (s == null) {
            status.setText("暂无会话");
            timeline.setText("连接车机后，这里会自动显示统计。");
            return;
        }
        status.setText((s.closed ? "最近会话 · 已结束" : "当前会话 · 每秒更新")
                + "    #" + s.generation + "    " + s.elapsedMs / 1000 + " 秒");
        timeline.setText("注册确认　" + ms(s.registrationMs) + "\n首次 FULL　" + ms(s.fullMs)
                + "\n首次 Show 确认　" + ms(s.showMs));
        bind(0, s.total);
        int index = 1;
        for (SessionTrace.Row row : s.rows) bind(index++, row);
        while (rows.getChildCount() > index) rows.removeViewAt(rows.getChildCount() - 1);
    }

    private void bind(int index, SessionTrace.Row row) {
        if (index == rows.getChildCount()) {
            TextView view = new TextView(this);
            view.setTextSize(15);
            view.setLineSpacing(4 * getResources().getDisplayMetrics().density, 1);
            view.setPadding(0, Math.round(18 * getResources().getDisplayMetrics().density), 0, 0);
            rows.addView(view);
        }
        TextView view = (TextView) rows.getChildAt(index);
        int finished = row.success + row.failed;
        String rate = finished == 0 ? "—" : String.format(Locale.ROOT, "%.1f%%", 100.0 * row.success / finished);
        String label = row.name + "    ·    成功率 " + rate
                + "\n发送 " + row.sent + "    成功 " + row.success + "    失败 " + row.failed + "    未确认 " + row.pending
                + "\n平均 " + ms(row.averageMs) + "    最长 " + ms(row.maxMs);
        if (!label.contentEquals(view.getText())) {
            view.setTextColor(getColor(index == 0 ? R.color.accent : R.color.text_primary));
            view.setText(label);
        }
    }
}

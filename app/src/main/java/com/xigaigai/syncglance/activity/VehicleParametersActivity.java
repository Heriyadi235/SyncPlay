package com.xigaigai.syncglance.activity;

import android.graphics.Typeface;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.*;
import androidx.appcompat.app.AppCompatActivity;
import com.xigaigai.syncglance.R;
import com.xigaigai.syncglance.vehicle.VehicleData;
import com.xigaigai.syncglance.vehicle.api.VehicleDataProvider.*;
import java.text.SimpleDateFormat;
import java.util.*;

/** 只读快照，不持有采集需求。 */
public final class VehicleParametersActivity extends AppCompatActivity {
    private final VehicleData data = VehicleData.instance();
    private final Map<String,TextView> rows = new LinkedHashMap<>();
    private final SimpleDateFormat clock = new SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT);
    private Map<String,VehicleData.Parameter> parameters;
    private LinearLayout list;
    private TextView status;
    private String query = "";
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            render();
            status.postDelayed(this, 1000);
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_vehicle_parameters);
        findViewById(R.id.parametersBack).setOnClickListener(v -> finish());
        status = findViewById(R.id.parametersStatus);
        list = findViewById(R.id.parameterRows);
        EditText search = findViewById(R.id.parameterSearch);
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void afterTextChanged(Editable s) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                query = s.toString().trim().toLowerCase(Locale.ROOT);
                parameters = null;
                render();
            }
        });
    }

    @Override protected void onStart() {
        super.onStart();
        refresh.run();
    }
    @Override protected void onStop() {
        status.removeCallbacks(refresh);
        super.onStop();
    }

    private int dp(int size) { return Math.round(size * getResources().getDisplayMetrics().density); }

    private TextView line(LinearLayout parent, String text, int color, int size, boolean bold) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextColor(getColor(color));
        v.setTextSize(size);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setLineSpacing(dp(2),1);
        v.setPadding(0,dp(3),0,dp(3));
        parent.addView(v,-1,-2);
        return v;
    }

    private void build(Snapshot snapshot) {
        list.removeAllViews();
        rows.clear();
        for (Group group : Group.values()) {
            boolean heading = true;
            for (FieldSpec field : snapshot.catalog.values()) {
                VehicleData.Parameter p = parameters.get(field.id);
                if (p == null || field.group != group) continue;
                String label = field.name + (field.unit.isEmpty() ? "" : " · " + field.unit);
                if (!(label+" "+field.id+" "+p.path).toLowerCase(Locale.ROOT).contains(query)) continue;
                if (heading) {
                    line(list,group == Group.INFO ? "车辆信息" : group == Group.STATUS ? "车辆状态" : "动力与行驶",
                            R.color.accent,15,true).setPadding(0,dp(10),0,dp(8));
                    heading = false;
                }
                LinearLayout card = new LinearLayout(this);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setBackgroundResource(R.drawable.home_tile);
                card.setPadding(dp(14),dp(10),dp(14),dp(10));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1,-2);
                lp.bottomMargin = dp(10);
                list.addView(card,lp);
                line(card,label,R.color.text_primary,17,true);
                line(card,field.id+"  ·  "+(p.periodMs > 0 ? "默认 "+p.periodMs+" ms" : "按需读取"),
                        R.color.text_secondary,13,false);
                line(card,p.path,R.color.accent,14,false);
                rows.put(field.id,line(card,"",R.color.text_secondary,14,false));
            }
        }
        if (rows.isEmpty()) line(list,query.isEmpty() ? "暂无参数配置" : "未找到匹配的参数",
                R.color.text_secondary,15,false);
    }

    private void render() {
        Snapshot snapshot = VehicleData.get().snapshot();
        Session session = snapshot.session;
        boolean offline = session.connection == Connection.DISCONNECTED;
        Map<String,VehicleData.Parameter> current = data.parameters(offline);
        if (parameters != current) {
            parameters = current;
            build(snapshot);
        }
        String problem = VehicleStatus.problem(session,data.simulated());
        String title = offline ? "离线配置" : session.hmi + " · " + (problem.isEmpty() ? "已连接" : problem);
        status.setText(title+"  ·  "+rows.size()+" / "+current.size()+" 项");
        for (Map.Entry<String,TextView> row : rows.entrySet()) {
            String id = row.getKey();
            FieldState state = snapshot.fields.get(id);
            String path = data.routes(id);
            String text = offline ? "连接后核对权限" : "当前授权  "+(path == null ? "暂无可用路径" : path);
            if (!offline) {
                long target = data.requestedMs(id);
                if (target > 0) text += "\n请求周期  "+target+" ms";
                String issue = VehicleStatus.missing(state);
                if (state.quality != Quality.VALID && !"—".equals(issue)) text += "  ·  "+issue;
            }
            Sample sample = offline ? null : state.last;
            if (sample != null) {
                String source = sample.source == Source.NOTIFICATION ? "OnVehicleData" :
                        sample.source == Source.QUERY ? "GetVehicleData" : "ReadDID";
                long utc = session.anchorUtcMillis + (sample.elapsedNanos-session.anchorElapsedNanos)/1000000L;
                text += "\n最近更新  "+clock.format(new Date(utc))+" · "+source;
                long gap = data.spacingNanos(sample);
                if (gap >= 0) text += "\n相邻样本间隔  "+gap/1000000L+" ms";
            } else if (!offline) text += "\n本次连接暂无样本";
            if (!text.contentEquals(row.getValue().getText())) row.getValue().setText(text);
        }
    }
}

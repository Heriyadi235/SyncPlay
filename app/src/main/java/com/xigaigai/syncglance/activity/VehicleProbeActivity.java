package com.xigaigai.syncglance.activity;

import android.os.Bundle;
import android.os.SystemClock;
import android.widget.*;
import android.view.WindowManager;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AlertDialog;
import com.xigaigai.syncglance.R;
import com.xigaigai.syncglance.sdl.VehicleProbe;
import com.xigaigai.syncglance.service.SdlService;
import java.util.EnumMap;

public final class VehicleProbeActivity extends AppCompatActivity {
    private final EnumMap<VehicleProbe, Button> buttons = new EnumMap<>(VehicleProbe.class);
    private LinearLayout rows;
    private TextView status;
    private EditText ecu, did;
    private final java.util.List<TextView> results = new java.util.ArrayList<>();
    private Object sessionKey;
    private int ticket;
    private boolean busy;
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            update();
            status.postDelayed(this, 750);
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        setContentView(R.layout.activity_vehicle_probe);
        findViewById(R.id.probeBack).setOnClickListener(v -> finish());
        rows = findViewById(R.id.probeRows);
        status = findViewById(R.id.probeStatus);
        note("仅限停车或台架使用。每次点击只发一条请求，结果仅在本页展示。", false);
        for (VehicleProbe probe : VehicleProbe.values()) {
            if (probe == VehicleProbe.RPM) note("车辆数据 · 单项读取", true);
            if (probe == VehicleProbe.DID) {
                note("ReadDID · 只读", true);
                note("仅输入已核实的模块和标识符。返回原始数据，可能包含车辆标识。", false);
                ecu = input("ECU 名称（十六进制）");
                did = input("DID（十六进制）");
            }
            if (probe == VehicleProbe.SHOW) {
                note("TBT · 逐向导航", true);
                note("模拟指令会影响车机显示或声音。请观察实际效果，完成标记仅用于结束转向提醒。", false);
            }
            Button button = new Button(this);
            button.setAllCaps(false);
            button.setTextColor(getColorStateList(R.color.text_primary));
            button.setBackgroundResource(R.drawable.home_tile);
            button.setMinimumHeight(Math.round(52 * getResources().getDisplayMetrics().density));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
            params.topMargin = Math.round(8 * getResources().getDisplayMetrics().density);
            rows.addView(button, params);
            buttons.put(probe, button);
            TextView result = note("", false);
            results.add(result);
            button.setOnClickListener(v -> {
                String module = ecu.getText().toString().trim();
                String location = did.getText().toString().trim();
                if (probe == VehicleProbe.DID) {
                    new AlertDialog.Builder(this).setTitle("确认单次只读请求")
                            .setMessage("ECU " + module + "  /  DID " + location + "（十六进制）")
                            .setNegativeButton("取消", null)
                            .setPositiveButton("读取", (dialog, which) -> run(probe, result, module, location)).show();
                } else run(probe, result, "", "");
            });
        }
    }

    private TextView note(String text, boolean heading) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(getColor(heading ? R.color.text_primary : R.color.text_secondary));
        view.setTextSize(heading ? 18 : 14);
        int pad = Math.round(8 * getResources().getDisplayMetrics().density);
        view.setPadding(0, heading ? pad : 0, 0, pad);
        view.setMinHeight(0);
        if (text.isEmpty()) view.setVisibility(android.view.View.GONE);
        rows.addView(view);
        return view;
    }

    private EditText input(String hint) {
        EditText edit = new EditText(this);
        edit.setHint(hint);
        edit.setSingleLine();
        edit.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        edit.setTextColor(getColor(R.color.text_primary));
        edit.setHintTextColor(getColor(R.color.text_secondary));
        rows.addView(edit);
        return edit;
    }

    private void update() {
        SdlService service = SdlService.getInstance();
        Object current = service == null ? null : service.probeSessionKey();
        if (sessionKey != current) {
            sessionKey = current;
            ticket++;
            busy = false;
            for (TextView result : results) {
                result.setText("");
                result.setVisibility(android.view.View.GONE);
            }
        }
        status.setText(service == null ? "未连接" : service.currentPermissions().summary(service.currentLevel()));
        buttons.forEach((probe, button) -> {
            String reason = service == null ? "未连接" : service.probeBlock(probe);
            button.setEnabled(reason == null && !busy);
            button.setAlpha(button.isEnabled() ? 1f : 0.55f);
            String label = probe.label + (reason == null ? "" : " · " + reason);
            if (!label.contentEquals(button.getText())) button.setText(label);
        });
    }

    private void run(VehicleProbe probe, TextView result, String module, String location) {
        SdlService service = SdlService.getInstance();
        if (busy || service == null || sessionKey == null || sessionKey != service.probeSessionKey()) {
            update();
            return;
        }
        int id = ++ticket;
        busy = true;
        update();
        long start = SystemClock.elapsedRealtime();
        result.setVisibility(android.view.View.VISIBLE);
        result.setText(probe.rpc + " · 等待响应…");
        try {
            service.runProbe(probe, module, location, reply -> runOnUiThread(() ->
                    complete(id, result, probe.rpc + " · " + (SystemClock.elapsedRealtime()-start) + " ms\n" + reply)));
            result.postDelayed(() -> complete(id, result, probe.rpc + " · 15 秒内未收到响应，未重试"), 15000);
        } catch (IllegalArgumentException e) {
            complete(id, result, e.getMessage());
        }
    }

    private void complete(int id, TextView result, String text) {
        if (ticket != id || !busy || isDestroyed()) return;
        busy = false;
        result.setText(text);
        update();
    }

    @Override protected void onStart() { super.onStart(); refresh.run(); }
    @Override protected void onStop() { status.removeCallbacks(refresh); super.onStop(); }
}

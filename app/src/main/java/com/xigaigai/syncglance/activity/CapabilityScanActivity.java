package com.xigaigai.syncglance.activity;

import android.os.*;
import android.widget.*;
import androidx.appcompat.app.AppCompatActivity;
import com.xigaigai.syncglance.R;
import com.xigaigai.syncglance.vehicle.*;
import com.xigaigai.syncglance.vehicle.api.VehicleDataProvider.Connection;
import java.util.*;

public final class CapabilityScanActivity extends AppCompatActivity {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final VehicleData data = VehicleData.instance();
    private Spinner state;
    private TextView output, header;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        setContentView(R.layout.activity_capability_scan);
        state = findViewById(R.id.scanState);
        header = findViewById(R.id.scanHeader);
        output = findViewById(R.id.scanOutput);
        List<String> options = new ArrayList<>();
        for (PowerState s : PowerState.values()) options.add(s.label);
        state.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,options));
        findViewById(R.id.scanBack).setOnClickListener(v -> finish());
        findViewById(R.id.scanCancel).setOnClickListener(v -> data.cancelScan());
        findViewById(R.id.scanReport).setOnClickListener(v -> {
            String report = data.lastReport();
            if (report == null) return;
            new androidx.appcompat.app.AlertDialog.Builder(this)
                    .setTitle("探测报告 · 仅本轮")
                    .setMessage("包含原始报文，可能含 VIN、位置与车辆状态。确认后打开邮件草稿，由你决定是否发送。\n\n" + report)
                    .setNegativeButton("关闭",null)
                    .setPositiveButton("撰写邮件",(dialog,which) -> BugReport.shareScan(this,report)).show();
        });
        findViewById(R.id.scanBatch).setOnClickListener(v -> batchDialog());
        bind(R.id.scanGet,VehicleData.ScanMode.GET);
        bind(R.id.scanSub,VehicleData.ScanMode.SUBSCRIBE);
        bind(R.id.scanDid,VehicleData.ScanMode.DID);
    }
    private void batchDialog() {
        Map<String,String> options = data.didOptions();
        if (options.isEmpty()) {
            Toast.makeText(this,"当前车型没有 DID 配置",Toast.LENGTH_LONG).show();
            return;
        }
        List<String> ids = new ArrayList<>(options.keySet());
        Set<String> selected = new LinkedHashSet<>();
        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("同一 ECU 选 2～5 项 · 按勾选顺序组包")
                .setMultiChoiceItems(options.values().toArray(new String[0]),null,(dialog,i,checked) -> {
                    if (checked) selected.add(ids.get(i)); else selected.remove(ids.get(i));
                })
                .setNegativeButton("取消",null)
                .setPositiveButton("选择轮数",(dialog,which) -> {
                    int[] rounds = {1,3,5,10};
                    new androidx.appcompat.app.AlertDialog.Builder(this)
                            .setTitle("每轮先逐个读取，再从 2 项增至全组")
                            .setItems(new String[]{"1 轮","3 轮","5 轮","10 轮"},(picker,i) ->
                                    data.startScan(VehicleData.ScanMode.BATCH,
                                            PowerState.values()[state.getSelectedItemPosition()],selected,rounds[i]))
                            .setNegativeButton("取消",null).show();
                }).show();
    }
    private void bind(int id, VehicleData.ScanMode mode) {
        findViewById(id).setOnClickListener(v ->
                data.startScan(mode,PowerState.values()[state.getSelectedItemPosition()]));
    }
    private final Runnable refresh = new Runnable() {
        public void run() {
            boolean busy = data.scanning();
            boolean ready = VehicleData.get().snapshot().session.connection == Connection.READY;
            header.setText(data.profileName() + " · " + (ready ? "FULL" : "等待进入 FULL")
                    + "\n自动观察  " + data.power().label);
            for (int id : new int[]{R.id.scanGet,R.id.scanSub,R.id.scanDid,R.id.scanBatch})
                findViewById(id).setEnabled(!busy && ready);
            state.setEnabled(!busy);
            findViewById(R.id.scanReport).setEnabled(!busy && data.lastReport() != null);
            findViewById(R.id.scanCancel).setEnabled(busy);
            String text = data.scanText();
            if (!text.contentEquals(output.getText())) output.setText(text);
            ui.postDelayed(this,350);
        }
    };
    @Override protected void onStart() { super.onStart(); refresh.run(); }
    @Override protected void onStop() {
        ui.removeCallbacks(refresh);
        if (!isChangingConfigurations()) data.cancelScan();
        super.onStop();
    }
}

package com.xigaigai.syncglance.activity;

import android.os.*;
import android.widget.*;
import androidx.appcompat.app.AppCompatActivity;
import com.xigaigai.syncglance.R;
import com.xigaigai.syncglance.vehicle.*;
import com.xigaigai.syncglance.vehicle.api.VehicleDataProvider.Connection;
import com.xigaigai.syncglance.vehicle.api.VehicleDataProvider.Session;
import java.util.*;

public final class CapabilityScanActivity extends AppCompatActivity {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final VehicleData data = VehicleData.instance();
    private Spinner state, ecu;
    private String displayed;
    private final List<String> models = Arrays.asList("","focus","mondeo","kuga");
    private final String[] names = {"自动识别","福克斯 · C346A","蒙迪欧","翼虎"};

    private void displayModels() {
        String token = data.manualModel() + "/" + data.database();
        if (token.equals(displayed)) return;
        displayed = token;
        ((Button)findViewById(R.id.scanModel)).setText("车型 · " +
                (data.manualModel().isEmpty() ? "自动识别 · " : "") + data.modelName() + "  ▾");
        Set<String> modules = new TreeSet<>();
        for (String label : data.didOptions().values()) modules.add(label.substring(0,3));
        List<String> items = new ArrayList<>(Collections.singletonList("全部模块"));
        for (String module : modules) {
            String title;
            switch (module) {
                case "7E4": title = "动力电池（混动车型）"; break;
                case "7E0": title = "动力系统"; break;
                case "726": title = "车身控制"; break;
                case "760": title = "防抱死制动"; break;
                case "730": title = "转向系统"; break;
                case "720": title = "仪表"; break;
                default: title = "其他";
            }
            items.add(module + " · " + title);
        }
        ecu.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,items));
    }

    private Map<String,String> options() {
        Map<String,String> items = data.didOptions();
        if (ecu.getSelectedItemPosition() > 0) {
            String prefix = ecu.getSelectedItem().toString().substring(0,3);
            items.values().removeIf(label -> !label.startsWith(prefix));
        }
        return items;
    }

    private void confirm(boolean restore) {
        String scope = VehicleData.get().snapshot().session.vehicleKey == null
                ? "未获得 VIN，按手选车型保存。同款车将共用此配置。"
                : "绑定本车，保存在本机。";
        StringBuilder message = new StringBuilder(scope);
        if (!restore) {
            message.append("\n仅追加本轮有效参数，请核对读数。");
            Map<String,String> items = data.didOptions();
            for (String id : data.applicable()) message.append("\n").append(items.get(id));
        }
        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle(restore ? "清除本车和该车型手动配置？" : "应用到 " + data.modelName() + "？")
                .setMessage(message).setNegativeButton("取消",null)
                .setPositiveButton("确认",(d,i) -> data.applyScan(restore)).show();
    }
    private TextView output, header;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        setContentView(R.layout.activity_capability_scan);
        ecu = findViewById(R.id.scanEcu);
        findViewById(R.id.scanModel).setOnClickListener(v ->
                new androidx.appcompat.app.AlertDialog.Builder(this)
                        .setTitle("选择日常采集和探测使用的车型")
                        .setSingleChoiceItems(names,models.indexOf(data.manualModel()),(dialog,i) -> {
                            data.selectModel(models.get(i));
                            dialog.dismiss();
                        }).show());
        findViewById(R.id.scanApply).setOnClickListener(v -> confirm(false));
        findViewById(R.id.scanRestore).setOnClickListener(v -> confirm(true));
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
        findViewById(R.id.scanDid).setOnClickListener(v -> {
            Map<String,String> entries = options();
            if (entries.isEmpty()) return;
            new androidx.appcompat.app.AlertDialog.Builder(this)
                    .setTitle("逐项读取 " + entries.size() + " 个候选地址")
                    .setMessage("请保持停车、发动机运转。候选项未经本车验证，读取成功后仍需核对单位和含义。")
                    .setPositiveButton("开始",(d,i) -> data.startScan(VehicleData.ScanMode.DID,
                            PowerState.ENGINE_RUNNING,entries.keySet(),1))
                    .setNegativeButton("取消",null).show();
        });
    }
    private void batchDialog() {
        Map<String,String> options = options();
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
            Session session = VehicleData.get().snapshot().session;
            boolean ready = session.connection == Connection.READY;
            header.setText(data.profileName() + " · " + session.hmi
                    + "\n自动观察  " + data.power().label);
            for (int id : new int[]{R.id.scanGet,R.id.scanSub,R.id.scanDid,R.id.scanBatch})
                findViewById(id).setEnabled(!busy && ready);
            displayModels();
            state.setEnabled(!busy);
            ecu.setEnabled(!busy);
            findViewById(R.id.scanModel).setEnabled(!busy);
            findViewById(R.id.scanApply).setEnabled(!busy && ready && !data.applicable().isEmpty());
            findViewById(R.id.scanRestore).setEnabled(!busy && ready && !data.database().isEmpty());
            if (data.database().isEmpty()) {
                findViewById(R.id.scanDid).setEnabled(false);
                findViewById(R.id.scanBatch).setEnabled(false);
            }
            findViewById(R.id.scanReport).setEnabled(!busy && data.lastReport() != null);
            findViewById(R.id.scanCancel).setEnabled(busy);
            String text = data.scanText();
            if (!text.contentEquals(output.getText())) output.setText(text);
            ui.postDelayed(this,350);
        }
    };
    @Override protected void onStart() { super.onStart(); data.prepareScan(); refresh.run(); }
    @Override protected void onStop() {
        ui.removeCallbacks(refresh);
        if (!isChangingConfigurations()) data.cancelScan();
        super.onStop();
    }
}

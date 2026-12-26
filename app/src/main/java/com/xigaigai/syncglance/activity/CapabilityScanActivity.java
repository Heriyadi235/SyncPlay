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
        bind(R.id.scanGet,VehicleData.ScanMode.GET);
        bind(R.id.scanSub,VehicleData.ScanMode.SUBSCRIBE);
        bind(R.id.scanDid,VehicleData.ScanMode.DID);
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
            for (int id : new int[]{R.id.scanGet,R.id.scanSub,R.id.scanDid})
                findViewById(id).setEnabled(!busy && ready);
            state.setEnabled(!busy);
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

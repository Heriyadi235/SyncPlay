package com.xigaigai.syncglance.vehicle.api;

import java.util.*;
import static com.xigaigai.syncglance.vehicle.api.VehicleDataProvider.*;
import static com.xigaigai.syncglance.vehicle.api.VehicleDataProvider.Group.*;

public final class Catalog {
    private Catalog() {}
    public static final long TELEMETRY_MS = 500;
    private static final Map<String, FieldSpec> specs = new LinkedHashMap<>();
    public static final Map<String, FieldSpec> FIELDS;
    static {
        add("vin", "车辆标识", "", INFO, 0);
        add("odometer", "累计里程", "km", INFO, 60000);
        add("externalTemperature", "车外温度", "°C", STATUS, 30000);
        add("fuelLevel", "剩余油量", "%", STATUS, 30000);
        add("rangeRemaining", "预计续航", "km", STATUS, 60000);
        add("batteryVoltage", "蓄电池电压", "V", STATUS, 10000);
        String[] wheels = {"fl","fr","rl","rr"}, labels = {"左前","右前","左后","右后"};
        for (int i = 0; i < wheels.length; i++)
            add("tirePressure." + wheels[i], labels[i] + "胎压", "kPa", STATUS, 30000);
        for (int i = 0; i < wheels.length; i++)
            add("tireStatus." + wheels[i], labels[i] + "轮胎状态", "", STATUS, 30000, "NORMAL","LOW","FAULT","ALERT");
        add("ignitionState", "点火状态", "", STATUS, 10000, "OFF","ACCESSORY","RUN","START");
        add("averageFuelConsumption", "平均油耗", "L/100 km", STATUS, 60000);
        add("speed", "车速", "km/h", TELEMETRY, TELEMETRY_MS);
        add("rpm", "发动机转速", "rpm", TELEMETRY, TELEMETRY_MS);
        add("engineLoad", "发动机负荷", "%", TELEMETRY, TELEMETRY_MS);
        add("intakeTemperature", "进气温度", "°C", TELEMETRY, TELEMETRY_MS);
        add("manifoldPressure", "进气歧管绝对压力", "kPa", TELEMETRY, TELEMETRY_MS);
        add("fuelRate", "燃油消耗速率", "L/h", TELEMETRY, TELEMETRY_MS);
        add("engineTorquePercent", "发动机实际扭矩百分比", "%", TELEMETRY, TELEMETRY_MS);
        add("gear", "实际挡位", "挡", TELEMETRY, TELEMETRY_MS);
        add("prndl", "换挡杆位置", "", TELEMETRY, TELEMETRY_MS, "PARK","REVERSE","NEUTRAL","DRIVE","SPORT",
                "LOWGEAR","FIRST","SECOND","THIRD","FOURTH","FIFTH","SIXTH","SEVENTH","EIGHTH","NINTH","TENTH");
        add("coolantTemperature", "冷却液温度", "°C", TELEMETRY, TELEMETRY_MS);
        add("engineOilTemperature", "发动机油温", "°C", TELEMETRY, TELEMETRY_MS);
        add("accPedalPosition", "加速踏板", "%", TELEMETRY, TELEMETRY_MS);
        add("throttleAngle", "节气门实际角度", "°", TELEMETRY, TELEMETRY_MS);
        FIELDS = Collections.unmodifiableMap(specs);
    }
    private static void add(String id, String label, String unit, Group group, long period, String... codes) {
        specs.put(id, new FieldSpec(id, label, unit, group, period, group == TELEMETRY ? 5000 : period * 3, codes));
    }
}

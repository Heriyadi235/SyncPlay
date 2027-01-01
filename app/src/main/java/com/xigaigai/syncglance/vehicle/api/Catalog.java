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
        add("shortTrim", "短期燃油修正", "%", STATUS, TELEMETRY_MS);
        add("longTrim", "长期燃油修正", "%", STATUS, TELEMETRY_MS);
        add("catalyst", "催化器温度", "°C", STATUS, 2000);
        add("absoluteLoad", "绝对发动机负荷", "%", STATUS, TELEMETRY_MS);
        add("lambdaB1", "氧传感器当量比", "λ", STATUS, TELEMETRY_MS);
        add("moduleVoltage", "控制模块电压", "V", STATUS, 5000);
        add("pedalD", "加速踏板D", "%", STATUS, TELEMETRY_MS);
        add("oilTempObd", "机油温度（OBD）", "°C", STATUS, 2000);
        add("coolantObd", "水温（OBD）", "°C", STATUS, 2000);
        add("maf", "空气质量流量", "g/s", STATUS, TELEMETRY_MS);
        add("throttlePct", "节气门位置", "%", STATUS, TELEMETRY_MS);
        add("runTime", "发动机运行时间", "s", STATUS, 30000);
        add("milDistance", "故障灯点亮里程", "km", STATUS, 30000);
        add("warmups", "清码后暖机次数", "次", STATUS, 30000);
        add("clearDistance", "清码后行驶里程", "km", STATUS, 30000);
        add("baro", "大气压力", "kPa", STATUS, 30000);
        add("relativeThrottle", "相对节气门位置", "%", STATUS, TELEMETRY_MS);
        add("pedalE", "加速踏板E", "%", STATUS, 30000);
        add("oilLife", "机油剩余寿命", "%", STATUS, 30000);
        add("referenceTorque", "参考扭矩", "N·m", STATUS, 30000);
        add("batterySoc", "蓄电池电量", "%", STATUS, 30000);
        add("batteryTemp", "蓄电池温度", "°C", STATUS, 30000);
        add("steerTorque", "转向轴扭矩", "N·m", STATUS, TELEMETRY_MS);
        add("steerAngle", "转向角", "°", STATUS, TELEMETRY_MS);
        add("steerActual", "实际转向角", "°", STATUS, TELEMETRY_MS);
        add("cabinTemp", "车内温度", "°C", STATUS, 30000);
        add("bcmVoltage", "蓄电池电压（BCM）", "V", STATUS, 10000);
        add("batteryCurrent", "蓄电池电流", "A", STATUS, 10000);
        add("pedal032b", "加速踏板（032B）", "%", TELEMETRY, TELEMETRY_MS);
        add("fanTarget", "散热风扇目标转速比", "%", STATUS, 30000);
        add("fanRpm", "散热风扇实际转速", "rpm", TELEMETRY, TELEMETRY_MS);
        add("grillePosition", "主动进气格栅位置", "%", STATUS, 30000);
        add("baro0353", "大气压力（0353）", "kPa", STATUS, 30000);
        add("exhaustTemp", "排气温度", "°C", STATUS, 30000);
        add("fuelTemp", "燃油温度", "°C", STATUS, 30000);
        add("oilDistance", "换油后里程", "km", STATUS, 30000);
        add("hybridSoc", "动力电池电量", "%", STATUS, 30000);
        add("boosterPressure", "制动助力压力", "kPa", STATUS, 30000);
        FIELDS = Collections.unmodifiableMap(specs);
    }
    private static void add(String id, String label, String unit, Group group, long period, String... codes) {
        // 快采字段保持原有界面分组，过期窗口与同周期遥测一致，避免串行读取时短暂闪空。
        long expires = group == TELEMETRY || period == TELEMETRY_MS ? 5000 : period * 3;
        specs.put(id, new FieldSpec(id, label, unit, group, period, expires, codes));
    }
}

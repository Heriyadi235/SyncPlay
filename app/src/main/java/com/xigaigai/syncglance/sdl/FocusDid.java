package com.xigaigai.syncglance.sdl;

/**
 * 福克斯候选项，依据 https://github.com/OBDb/Ford-Focus/blob/main/signalsets/v3/default.json
 * 胎压使用 BCM，其余使用 PCM。诊断请求地址到 SDL ecuName 的映射仍待实车验证。
 */
public enum FocusDid {
    RPM("发动机转速", "F40C"),
    SPEED("车速", "F40D"),
    COOLANT("冷却液温度", "038F"),
    FUEL("燃油余量比例", "F42F"),
    RANGE("预计续航里程", "4194"),
    LOAD("发动机负荷", "F404"),
    AIR("进气温度", "F40F"),
    PRESSURE("进气歧管绝对压力", "F40B"),
    OUTSIDE("环境温度", "F446"),
    FLOW("燃油消耗速率", "F45E"),
    TORQUE("发动机实际扭矩百分比", "F462"),
    GEAR("当前挡位", "1E12"),
    SELECTOR("换挡杆位置", "1E23"),
    FRONT_LEFT("左前胎压", "2813", "BCM", "726"),
    FRONT_RIGHT("右前胎压", "2814", "BCM", "726"),
    REAR_RIGHT("右后胎压", "2815", "BCM", "726"),
    REAR_LEFT("左后胎压", "2816", "BCM", "726");

    public final String module, ecu;
    public final String label, did;

    FocusDid(String label, String did) {
        this(label, did, "PCM", "7E0");
    }

    FocusDid(String label, String did, String module, String ecu) {
        this.module = module;
        this.ecu = ecu;
        this.label = label;
        this.did = did;
    }

    @Override public String toString() { return label + "  ·  " + did; }
}

package com.xigaigai.syncglance.sdl;

/**
 * 福克斯候选项，依据 https://github.com/OBDb/Ford-Focus/blob/main/signalsets/v3/default.json
 * 仅选 hdr=7E0 的 22 服务。诊断请求地址到 SDL ecuName 的映射仍待实车验证。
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
    SELECTOR("换挡杆位置", "1E23");

    public final String ecu = "7E0";
    public final String label, did;

    FocusDid(String label, String did) {
        this.label = label;
        this.did = did;
    }

    @Override public String toString() { return label + "  ·  " + did; }
}

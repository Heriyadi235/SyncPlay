package com.xigaigai.syncglance.vehicle;

/** 仅使用已有样本。零转速本身不能证明处于 ACC 或点火 ON。 */
public enum PowerState {
    UNKNOWN("未知"), ACCESSORY("附件通电"), IGNITION_ON("点火 ON，发动机未运行"),
    ENGINE_RUNNING("发动机运转"), ENGINE_STOPPED("观察到停转");

    public final String label;
    PowerState(String label) { this.label = label; }

    PowerState observe(String id, Object value) {
        if ("rpm".equals(id)) {
            if ((Double)value > 200) return ENGINE_RUNNING;
            if (this == ENGINE_RUNNING) return ENGINE_STOPPED;
        }
        if ("ignitionState".equals(id)) {
            if ("ACCESSORY".equals(value)) return ACCESSORY;
            if ("OFF".equals(value)) return ENGINE_STOPPED;
            if ("RUN".equals(value) && this != ENGINE_RUNNING) return UNKNOWN;
        }
        return this;
    }
}

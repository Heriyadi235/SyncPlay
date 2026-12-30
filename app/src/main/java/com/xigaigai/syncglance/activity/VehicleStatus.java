package com.xigaigai.syncglance.activity;

import com.xigaigai.syncglance.vehicle.api.VehicleDataProvider.*;
import java.util.Collection;

/** 仅解释快照。空字符串表示可以按需采集，具体字段仍需检查授权和质量。 */
final class VehicleStatus {
    private VehicleStatus() {}

    static String problem(Session s, boolean simulated) {
        if (simulated) return "虚拟模式，真实采集已暂停";
        if (s.connection == Connection.DISCONNECTED) return "车辆未连接";
        if (s.connection == Connection.CONNECTING) return "正在连接车辆";
        switch (s.preflight) {
            case OK: case WAITING: break;
            case PREFLIGHT_RUNNING: return "正在检查车辆转速…";
            case DATA_UNAVAILABLE: return "车辆数据不可用，本次连接已暂停采集";
            case PERMISSION: return "转速预检未获授权，请检查车机 RPC 权限后重新连接";
            case TIMEOUT: return "转速预检超时，请重新连接";
            case MISSING: return "车机未返回转速，请重新连接";
            case INVALID_VALUE: return "车机返回的转速无效，请重新连接";
            default: return "转速预检失败，请重新连接";
        }
        switch (s.reason) {
            case PERMISSION: return "车辆数据未获授权，请检查车机 RPC 权限";
            case FOCUS: return "当前车机状态限制读取，请在车机上打开 SyncPlay";
            case RELEASED: return "车辆采集已暂停";
            case OK:
                if (s.connection == Connection.READY && s.preflight == Reason.OK) return "";
                break;
            default: break;
        }
        return "等待车机授权或转速预检";
    }

    static String missing(FieldState f) {
        if (f == null) return "—";
        if (f.reason == Reason.FOCUS) return "状态受限";
        if (f.reason == Reason.NO_ROUTE) return "暂不支持";
        if (f.capability == Capability.DENIED) return "未授权";
        switch (f.reason) {
            case PERMISSION: return "未授权";
            case TIMEOUT: return "读取超时";
            case EXPIRED: return "已过期";
            case INVALID_VALUE: return "读数无效";
            case MISSING: case DATA_UNAVAILABLE: return "暂无数据";
            case REJECTED: return "请求失败";
            default: return "—";
        }
    }

    static String fields(Snapshot snapshot, Collection<String> ids) {
        int denied = 0, restricted = 0, unsupported = 0;
        String first = "";
        for (String id : ids) {
            FieldState f = snapshot.fields.get(id);
            if (f == null) continue;
            if (f.reason == Reason.FOCUS) restricted++;
            else if (f.reason == Reason.NO_ROUTE) unsupported++;
            else if (f.reason == Reason.PERMISSION || f.capability == Capability.DENIED) {
                FieldSpec spec = snapshot.catalog.get(id);
                if (denied++ == 0) first = spec == null ? id : spec.name;
            }
        }
        String message = denied == 0 ? "" : "车机未授权读取" + first
                + (denied > 1 ? "等 " + denied + " 项数据" : "") + "，请检查车机 RPC 权限。";
        if (restricted > 0) message += restricted + " 项受当前车机状态限制。";
        if (unsupported > 0) message += unsupported + " 项暂无可用数据源。";
        return message;
    }
}

package com.xigaigai.syncglance.sdl;

import com.smartdevicelink.proxy.RPCRequest;
import com.smartdevicelink.proxy.RPCResponse;
import com.smartdevicelink.proxy.rpc.*;
import com.xigaigai.syncglance.sdl.feature.VoiceFeature;
import java.util.*;

public enum VehicleProbe {
    RPM("发动机转速 · RPM", "rpm"), SPEED("车速 · SPEED", "speed"),
    ODOMETER("累计里程 · ODOMETER", "odometer"),
    TEMPERATURE("车外温度 · EXTERNALTEMPERATURE", "externalTemperature"),
    VIN("车架号 · VIN（仅显示末四位）", "vin"),
    DID("读取单个 DID", "ReadDID"),
    SHOW("显示转向提示", "ShowConstantTBT"),
    LIST("更新两条转向列表", "UpdateTurnList"),
    ALERT("播报测试转向", "AlertManeuver"),
    COMPLETE("标记转向完成", "ShowConstantTBT");

    public final String label, rpc, field;
    VehicleProbe(String label, String name) {
        this.label = label;
        field = Character.isLowerCase(name.charAt(0)) ? name : null;
        rpc = field == null ? name : "GetVehicleData";
    }

    public boolean allowed(PermissionProfile profile) {
        return field == null ? profile.permits(rpc, false) : profile.permits(rpc, false, field);
    }

    static int hex(String input) {
        String value = input.trim().replaceFirst("^0[xX]", "");
        if (!value.matches("[0-9a-fA-F]{1,4}")) throw new IllegalArgumentException("ECU 和 DID 均需 1～4 位十六进制数");
        return Integer.parseInt(value, 16);
    }

    public RPCRequest request(String ecu, String did) {
        switch (this) {
            case RPM: return new GetVehicleData().setRpm(true);
            case SPEED: return new GetVehicleData().setSpeed(true);
            case ODOMETER: return new GetVehicleData().setOdometer(true);
            case TEMPERATURE: return new GetVehicleData().setExternalTemperature(true);
            case VIN: return new GetVehicleData().setVin(true);
            case DID: return new ReadDID().setEcuName(hex(ecu)).setDidLocation(Collections.singletonList(hex(did)));
            case SHOW: return new ShowConstantTbt().setNavigationText1("测试·前方右转")
                    .setNavigationText2("测试路").setEta("16:25").setTimeToDestination("10分钟").setTotalDistance("5 km");
            case LIST: return new UpdateTurnList().setTurnList(Arrays.asList(
                    new Turn().setNavigationText("测试·前方右转"), new Turn().setNavigationText("测试·直行两公里")));
            case ALERT: return new AlertManeuver().setTtsChunks(Collections.singletonList(VoiceFeature.tts("测试，前方右转")));
            case COMPLETE: return new ShowConstantTbt().setManeuverComplete(true);
            default: throw new AssertionError();
        }
    }

    public String describe(RPCResponse response) {
        if (response == null) return "请求未发出或连接已断开";
        String status = response.getResultCode() + (Boolean.TRUE.equals(response.getSuccess()) ? " · 成功" : " · 失败");
        if (response instanceof ReadDIDResponse) {
            List<DIDResult> items = ((ReadDIDResponse) response).getDidResult();
            if (items == null || items.isEmpty()) return status + "\n未返回 DID 结果";
            StringBuilder out = new StringBuilder(status);
            for (DIDResult item : items) {
                if (item == null) continue;
                out.append(String.format(Locale.ROOT, "\nDID %04X · %s\n%s", item.getDidLocation(),
                        item.getResultCode(), Objects.toString(item.getData(), "无数据")));
            }
            return out.toString();
        }
        if (response instanceof GetVehicleDataResponse) {
            GetVehicleDataResponse r = (GetVehicleDataResponse) response;
            Object value;
            switch (this) {
                case RPM: value = r.getRpm(); break;
                case SPEED: value = r.getSpeed(); break;
                case ODOMETER: value = r.getOdometer(); break;
                case TEMPERATURE: value = r.getExternalTemperature(); break;
                case VIN:
                    String vin = r.getVin();
                    value = vin == null || vin.isEmpty() ? null : "••••" + vin.substring(Math.max(0, vin.length()-4));
                    break;
                default: return status;
            }
            return status + "\n" + field + " = " + Objects.toString(value, "未返回");
        }
        return status + (response.getInfo() == null ? "" : "\n" + response.getInfo());
    }
}

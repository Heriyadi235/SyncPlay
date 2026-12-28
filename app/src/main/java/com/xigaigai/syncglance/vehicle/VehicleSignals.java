package com.xigaigai.syncglance.vehicle;

import com.smartdevicelink.proxy.RPCMessage;
import com.smartdevicelink.proxy.rpc.*;
import com.xigaigai.syncglance.vehicle.api.Catalog;
import com.xigaigai.syncglance.vehicle.api.VehicleDataProvider.FieldSpec;
import java.util.*;

final class VehicleSignals {
    private VehicleSignals() {}
    static String parameter(String id) {
        switch (id) {
            case "speed": case "rpm": case "externalTemperature": case "vin":
            case "odometer": case "fuelLevel": case "accPedalPosition": case "prndl": return id;
            case "ignitionState": return "bodyInformation";
            default: return id.startsWith("tireStatus.") ? "tirePressure" : null;
        }
    }

    static Object read(RPCMessage message, String id) {
        String param = parameter(id);
        if (param == null || message.getParameters(param) == null) return null;
        if (id.startsWith("tireStatus.")) {
            TireStatus tire = (TireStatus) message.getObject(TireStatus.class, param);
            if (tire == null) return null;
            SingleTireStatus wheel;
            switch (id) {
                case "tireStatus.fl": wheel = tire.getLeftFront(); break;
                case "tireStatus.fr": wheel = tire.getRightFront(); break;
                case "tireStatus.rl": wheel = tire.getLeftRear(); break;
                default: wheel = tire.getRightRear();
            }
            return wheel == null ? null : Objects.toString(wheel.getStatus(), null);
        }
        if (id.equals("ignitionState")) {
            BodyInformation body = (BodyInformation) message.getObject(BodyInformation.class, param);
            return body == null ? null : Objects.toString(body.getIgnitionStatus(), null);
        }
        Object value = message.getParameters(param);
        if (value instanceof Number) return ((Number)value).doubleValue();
        return value.toString().trim();
    }

    static boolean valid(String id, Object value) {
        FieldSpec spec = Catalog.FIELDS.get(id);
        if (!spec.type.isInstance(value)) return false;
        if (spec.sensitive) return value.toString().matches("[A-HJ-NPR-Z0-9]{17}");
        if (!spec.codes.isEmpty()) return spec.codes.contains(value);
        double n = (Double)value;
        if (!Double.isFinite(n)) return false;
        switch (id) {
            case "speed": return n >= 0 && n <= 700;
            case "rpm": return n >= 0 && n <= 20000;
            case "odometer": return n >= 0 && n <= 17000000;
            case "externalTemperature": return n >= -40 && n <= 100;
            case "engineOilTemperature": case "coolantTemperature": return n >= -50 && n <= 210;
            case "gear": return n >= 1 && n <= 10 && n == Math.rint(n);
            case "batteryVoltage": return n > 0 && n <= 32;
            case "throttleAngle": return n >= 0 && n <= 128;
            case "rangeRemaining": return n >= 0 && n <= 6553.5;
            case "intakeTemperature": return n >= -40 && n <= 215;
            case "manifoldPressure": return n >= 0 && n <= 255;
            case "fuelRate": return n >= 0 && n <= 3276.75;
            case "engineTorquePercent": return n >= -125 && n <= 100;
            case "engineLoad": case "fuelLevel": case "accPedalPosition": return n >= 0 && n <= 100;
            case "exhaustTemp": return n >= 0 && n <= 1275;
            case "fuelTemp": return n >= -50 && n <= 180;
            case "cabinTemp": return n >= 0 && n < 31.875;
            case "bcmVoltage": return n >= 6 && n <= 18.75;
            case "batteryCurrent": return n >= -511.7 && n <= 3584.2375;
            case "pedal032b": case "grillePosition": return n >= 0 && n <= 100;
            // 半量程的整数编码 0x8000 约为 100.0015%。
            case "fanTarget": return n >= 0 && n <= 32768d * 40 / 13107;
            case "fanRpm": return n >= 0 && n <= 16383.75;
            case "baro0353": return n >= 8 * 6.894757293 && n <= 20 * 6.894757293;
            case "oilDistance": return n >= 0 && n <= 65535;
            case "hybridSoc": return n >= 0 && n <= 100;
            case "boosterPressure": return Math.abs(n) <= 327;
            case "moduleVoltage": return n > 0 && n <= 32;
            case "oilTempObd": case "coolantObd": return n >= -40 && n <= 210;
            case "oilLife": case "batterySoc": return n >= 0 && n <= 100;
            case "batteryTemp": return n >= -40 && n <= 100;
            case "steerActual": case "steerAngle": return Math.abs(n) <= 790;
            case "baro": return n >= 30 && n <= 120;
            case "shortTrim": case "longTrim": case "catalyst": case "absoluteLoad":
            case "lambdaB1": case "pedalD": case "pedalE": case "maf": case "throttlePct":
            case "runTime": case "milDistance": case "warmups": case "clearDistance":
            case "relativeThrottle": case "referenceTorque": case "steerTorque": return true;
            default: return id.startsWith("tirePressure.") && n >= 0 && n < 1034.22;
        }
    }
}

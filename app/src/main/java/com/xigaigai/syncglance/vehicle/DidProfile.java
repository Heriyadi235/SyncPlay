package com.xigaigai.syncglance.vehicle;

import com.google.gson.JsonObject;
import com.smartdevicelink.proxy.rpc.*;
import com.smartdevicelink.proxy.rpc.enums.VehicleDataResultCode;
import java.util.Collections;

/** 定长十六进制载荷。构造单项 ReadDID，不执行配置提供的表达式。 */
final class DidProfile {
    final int ecu, did, bytes, shift;
    final double mul, div, add;
    final boolean signed, littleEndian, allowAllOnes;
    DidProfile(JsonObject row) {
        ecu = hex(row.get("ecu").getAsString());
        did = hex(row.get("did").getAsString());
        bytes = row.get("bytes").getAsInt();
        shift = row.has("shift") ? row.get("shift").getAsInt() : 0;
        if (shift < 0 || shift >= bytes * 8) throw new IllegalArgumentException("shift");
        mul = row.has("mul") ? row.get("mul").getAsDouble() : 1;
        div = row.has("div") ? row.get("div").getAsDouble() : 1;
        add = row.has("add") ? row.get("add").getAsDouble() : 0;
        signed = row.has("signed") && row.get("signed").getAsBoolean();
        littleEndian = row.has("littleEndian") && row.get("littleEndian").getAsBoolean();
        allowAllOnes = row.has("allowAllOnes") && row.get("allowAllOnes").getAsBoolean();
        if (bytes < 1 || bytes > 4 || div == 0 || !Double.isFinite(mul + div + add))
            throw new IllegalArgumentException("DID 格式无效");
    }
    private static int hex(String value) {
        if (!value.matches("[0-9a-fA-F]{1,4}")) throw new IllegalArgumentException("地址无效");
        return Integer.parseInt(value,16);
    }
    ReadDID request() {
        return new ReadDID().setEcuName(ecu).setDidLocation(Collections.singletonList(did));
    }
    Double decode(DIDResult result) {
        if (result == null || !Integer.valueOf(did).equals(result.getDidLocation())
                || result.getResultCode() != VehicleDataResultCode.SUCCESS) return null;
        String hex = result.getData();
        if (hex == null || hex.length() != bytes * 2 || !hex.matches("[a-fA-F0-9]+")) return null;
        long n = 0;
        for (int i=0; i<bytes; i++) {
            int offset = 2 * (littleEndian ? bytes - 1 - i : i);
            n = n * 256 + Integer.parseInt(hex.substring(offset,offset+2),16);
        }
        long modulus = 1L << (bytes * 8);
        if (!allowAllOnes && n == modulus - 1) return null;
        if (signed && n >= modulus / 2) n -= modulus;
        if (shift > 0) n >>>= shift;
        return n * mul / div + add;
    }
}

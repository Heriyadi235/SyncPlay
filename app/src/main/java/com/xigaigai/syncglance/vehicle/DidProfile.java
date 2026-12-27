package com.xigaigai.syncglance.vehicle;

import com.google.gson.JsonObject;
import com.smartdevicelink.proxy.rpc.*;
import com.smartdevicelink.proxy.rpc.enums.VehicleDataResultCode;
import java.util.Collections;
import java.util.List;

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
    /** 按地址匹配，重复项即使其中一条可解码也不采用。 */
    static final class Item {
        String status = "MISSING", code, hex;
        Double value;
    }

    Item match(String id, List<DIDResult> results) {
        Item out = new Item();
        DIDResult found = null;
        if (results != null) for (DIDResult item : results) {
            if (item == null) continue;
            try {
                if (!Integer.valueOf(did).equals(item.getDidLocation())) continue;
            } catch (RuntimeException malformedAddress) { continue; }
            if (found != null) {
                out.status = "DUPLICATE";
                return out;
            }
            found = item;
        }
        if (found == null) return out;
        out.status = "INVALID";
        try {
            out.code = String.valueOf(found.getResultCode());
            out.hex = found.getData();
            if (found.getResultCode() != VehicleDataResultCode.SUCCESS) {
                if (found.getResultCode() != null) out.status = out.code;
            } else {
                Double decoded = decode(found);
                if (VehicleSignals.valid(id,decoded)) {
                    out.value = decoded;
                    out.status = "VALID";
                }
            }
        } catch (RuntimeException malformedItem) { /* 仅当前项无效 */ }
        return out;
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

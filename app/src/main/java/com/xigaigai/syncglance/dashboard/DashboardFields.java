package com.xigaigai.syncglance.dashboard;

import android.content.Context;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** 编辑、台架模拟及车机显示共用一份字段定义。 */
public final class DashboardFields {
    String label, singleAbbr, abbr;

    String singleName() {
        return singleAbbr == null || singleAbbr.trim().isEmpty() ? abbr : singleAbbr;
    }
    int detail, compact;
    public double sample;
    private static volatile Map<String,DashboardFields> fields;

    public static synchronized void init(Context context) {
        if (fields!=null) return;
        try (InputStream input=context.getAssets().open("dashboard_fields.json")) {
            read(input);
        } catch (IOException e) {
            throw new IllegalStateException("无法读取仪表字段",e);
        }
    }
    static void read(InputStream input) {
        fields=new Gson().fromJson(new InputStreamReader(input,StandardCharsets.UTF_8),
                new TypeToken<Map<String,DashboardFields>>(){}.getType());
    }
    public static DashboardFields get(String id) { return fields.get(id); }
}

package com.xigaigai.syncglance.util;

import java.util.LinkedHashMap;

/** 每类只留最近一次变化。原始报文和重试过程不进入连接详情。 */
final class ConnectionSummary {
    private final LinkedHashMap<String, String> events = new LinkedHashMap<>();

    void add(String tag, String message, String line) {
        String key;
        boolean issue = message.startsWith("⚠") || message.startsWith("✗")
                || message.contains("失败") || message.contains("超时") || message.contains("拒绝");
        if (message.startsWith("OnHMIStatus")) key = "hmi";
        else if (message.startsWith("RAI 成功") || message.startsWith("连接结束")
                || message.startsWith("注销原因") || message.startsWith("发送通道")) key = "link";
        else if ("AmapLink".equals(tag)) {
            if (message.contains("导航开始") || message.contains("导航结束")) key = "nav";
            else if (message.startsWith("高德导航服务已连接") || issue) key = "amap";
            else return;
        } else if ("Notif".equals(tag) && (message.contains("绑定媒体会话")
                || message.contains("暂无活跃媒体会话") || issue)) key = "media";
        else if (issue && "Vehicle".equals(tag)) key = "vehicle";
        else if (issue && ("SyncPlay".equals(tag) || tag.contains("RPC") || tag.contains("Rpc") || "ClockQ".equals(tag)
                || message.contains("RPC") || message.contains("发送失败"))) key = "rpc";
        else return;
        events.remove(key);
        int end = line.indexOf('\n');
        String first = end < 0 ? line : line.substring(0, end);
        events.put(key, first.length() > 72 ? first.substring(0, 71) + "…" : first);
        if (events.size() > 3) events.remove(events.keySet().iterator().next());
    }

    String text() {
        StringBuilder out = new StringBuilder();
        for (String line : events.values()) {
            if (out.length() > 0) out.append('\n');
            out.append(line);
        }
        return out.length() == 0 ? "暂无连接事件" : out.toString();
    }

    void clear() { events.clear(); }
}

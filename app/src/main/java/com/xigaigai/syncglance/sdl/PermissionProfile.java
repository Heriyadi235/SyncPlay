package com.xigaigai.syncglance.sdl;

import java.util.*;

/** 整份权限通知的不可变快照。参数未列出不代表用户拒绝，也不构成车辆数据授权。 */
public final class PermissionProfile {
    public enum Decision { UNKNOWN, ALLOWED, USER_DISALLOWED, POLICY_DISALLOWED, HMI_RESTRICTED }

    public static final PermissionProfile UNKNOWN = new PermissionProfile(Collections.emptyMap());
    private final Map<String, Rule> rules;

    public static final class Rule {
        private final Set<String> levels, deniedLevels, parameters, deniedParameters;
        private final boolean hasLevels;

        public Rule(Collection<String> allowed, Collection<String> denied,
                    Collection<String> parameters, Collection<String> deniedParameters) {
            this.hasLevels = allowed != null;
            this.levels = copy(allowed);
            this.deniedLevels = copy(denied);
            this.parameters = copy(parameters);
            this.deniedParameters = copy(deniedParameters);
        }

        private static Set<String> copy(Collection<String> values) {
            return values == null ? Collections.emptySet() : Collections.unmodifiableSet(new TreeSet<>(values));
        }

        /** 展示授权时排除明确拒绝项，不把缺失的字段推断成拒绝。 */
        public Set<String> allowedLevels() { return except(levels, deniedLevels); }
        public Set<String> allowedParameters() { return except(parameters, deniedParameters); }
        public Set<String> deniedLevels() { return deniedLevels; }
        public Set<String> deniedParameters() { return deniedParameters; }

        private static Set<String> except(Set<String> items, Set<String> excluded) {
            if (excluded.isEmpty()) return items;
            Set<String> result = new TreeSet<>(items);
            result.removeAll(excluded);
            return Collections.unmodifiableSet(result);
        }

        private Decision check(String level, String[] required) {
            if (deniedLevels.contains(level)) return Decision.USER_DISALLOWED;
            for (String p : required) if (deniedParameters.contains(p)) return Decision.USER_DISALLOWED;
            if (!hasLevels) return Decision.UNKNOWN;
            if (levels.isEmpty()) return Decision.POLICY_DISALLOWED;
            if (!levels.contains(level)) return Decision.HMI_RESTRICTED;
            if (required.length == 0) return Decision.ALLOWED;
            if (parameters.isEmpty()) return Decision.UNKNOWN;
            for (String p : required) if (!parameters.contains(p)) return Decision.POLICY_DISALLOWED;
            return Decision.ALLOWED;
        }
    }

    public PermissionProfile(Map<String, Rule> items) {
        rules = Collections.unmodifiableMap(new TreeMap<>(items));
    }

    public Decision check(String rpc, String level, String... required) {
        Rule rule = rules.get(rpc);
        return rule == null ? Decision.UNKNOWN : rule.check(level, required);
    }

    public static boolean vehicleLevel(String hmi) {
        return "FULL".equals(hmi) || "LIMITED".equals(hmi) || "BACKGROUND".equals(hmi);
    }

    /** 车辆专用入口，未知授权一律不放行。显示与初始化仍走原来的 FULL 规则。 */
    public Decision vehicle(String rpc, String hmi, String param) {
        if (!vehicleLevel(hmi)) return Decision.HMI_RESTRICTED;
        if ("ReadDID".equals(rpc)) {
            Rule rule = rules.get(rpc);
            if (rule != null && (!rule.deniedParameters.isEmpty() || !rule.parameters.isEmpty()))
                return check(rpc,hmi,"ecuName","didLocation");
            return check(rpc,hmi);
        }
        if (param == null) return Decision.UNKNOWN;
        switch (rpc) {
            case "GetVehicleData":
            case "OnVehicleData":
            case "UnsubscribeVehicleData":
                return check(rpc,hmi,param);
            case "SubscribeVehicleData":
                for (String name : new String[]{rpc,"OnVehicleData","UnsubscribeVehicleData"}) {
                    Decision allowed = check(name,hmi,param);
                    if (allowed != Decision.ALLOWED) return allowed;
                }
                return Decision.ALLOWED;
            default: return Decision.POLICY_DISALLOWED;
        }
    }

    public boolean permits(String rpc, boolean allowUnknown, String... required) {
        Decision decision = check(rpc, "FULL", required);
        return decision == Decision.ALLOWED || (allowUnknown && decision == Decision.UNKNOWN);
    }

    /** 按 RPC 名称排序的只读快照。 */
    public Map<String, Rule> rules() { return rules; }

    public String summary(String level) {
        if (this == UNKNOWN) return "等待车机下发权限";
        int allowed = 0;
        boolean empty = true;
        for (Rule rule : rules.values()) {
            if (rule.check(level, new String[0]) == Decision.ALLOWED) allowed++;
            if (!rule.levels.isEmpty()) empty = false;
        }
        return level + " · 允许 " + allowed + " / " + size() + " 项"
                + (empty ? "\n暂无可用权限，请检查车机授权" : "");
    }

    public String describeRules() {
        StringBuilder out = new StringBuilder();
        for (Map.Entry<String, Rule> entry : rules.entrySet()) {
            Rule r = entry.getValue();
            if (out.length() > 0) out.append("\n\n");
            out.append(entry.getKey()).append("\n允许等级  ")
                    .append(!r.hasLevels ? "未知" : r.levels.isEmpty() ? "无" : r.levels);
            if (!r.deniedLevels.isEmpty()) out.append("\n用户拒绝等级  ").append(r.deniedLevels);
            if (!r.parameters.isEmpty()) out.append("\n允许参数  ").append(r.parameters);
            if (!r.deniedParameters.isEmpty()) out.append("\n用户拒绝参数  ").append(r.deniedParameters);
        }
        return out.toString();
    }
    public int size() { return rules.size(); }
}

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
            return values == null ? Collections.emptySet() : new HashSet<>(values);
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
        rules = Collections.unmodifiableMap(new HashMap<>(items));
    }

    public Decision check(String rpc, String level, String... required) {
        Rule rule = rules.get(rpc);
        return rule == null ? Decision.UNKNOWN : rule.check(level, required);
    }

    public boolean permits(String rpc, boolean allowUnknown, String... required) {
        Decision decision = check(rpc, "FULL", required);
        return decision == Decision.ALLOWED || (allowUnknown && decision == Decision.UNKNOWN);
    }

    public int size() { return rules.size(); }
}

package com.xigaigai.syncglance.sdl;

import com.smartdevicelink.proxy.rpc.*;
import com.smartdevicelink.proxy.rpc.enums.HMILevel;
import com.smartdevicelink.proxy.rpc.enums.MediaClockFormat;

import java.util.*;

/** SDL 5.8 数据转换边界，业务模型不持有 SDK 对象。 */
public final class SdlProfiles {
    private SdlProfiles() {}

    private static List<String> levels(List<HMILevel> levels) {
        if (levels == null) return null;
        List<String> names = new ArrayList<>();
        for (HMILevel level : levels) {
            if (level != null) names.add(level.name().replaceFirst("^HMI_", ""));
        }
        return names;
    }

    public static PermissionProfile permissions(OnPermissionsChange update) {
        Map<String, PermissionProfile.Rule> rules = new HashMap<>();
        if (update.getPermissionItem() == null) return PermissionProfile.UNKNOWN;
        for (PermissionItem item : update.getPermissionItem()) {
            if (item == null || item.getRpcName() == null) continue;
            HMIPermissions h = item.getHMIPermissions();
            ParameterPermissions p = item.getParameterPermissions();
            rules.put(item.getRpcName(), new PermissionProfile.Rule(
                    h == null ? null : levels(h.getAllowed()),
                    h == null ? null : levels(h.getUserDisallowed()),
                    p == null ? null : p.getAllowed(), p == null ? null : p.getUserDisallowed()));
        }
        return new PermissionProfile(rules);
    }

    public static HeadUnitProfile headUnit(RegisterAppInterfaceResponse rai) {
        Set<String> buttons = new HashSet<>();
        Set<String> formats = new HashSet<>();
        Map<String, Integer> widths = new HashMap<>();
        if (rai.getButtonCapabilities() != null) {
            for (ButtonCapabilities c : rai.getButtonCapabilities()) {
                if (c != null && c.getName() != null) buttons.add(c.getName().name());
            }
        }
        SdlMsgVersion version = rai.getSdlMsgVersion();
        String protocol = version == null ? null : version.getMajorVersion() + "." + version.getMinorVersion();
        DisplayCapabilities dc = rai.getDisplayCapabilities();
        if (dc != null && dc.getTextFields() != null) {
            for (TextField field : dc.getTextFields()) {
                if (field != null && field.getName() != null && field.getWidth() != null)
                    widths.put(field.getName().toString(), field.getWidth());
            }
        }
        if (dc != null && dc.getMediaClockFormats() != null) {
            for (MediaClockFormat f : dc.getMediaClockFormats()) if (f != null) formats.add(f.name());
        }
        return new HeadUnitProfile(protocol, dc == null ? null : Objects.toString(dc.getDisplayType(), null),
                dc == null ? null : dc.getGraphicSupported(), buttons, widths, formats);
    }
}

package com.xigaigai.syncglance.activity;

import android.graphics.Typeface;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.xigaigai.syncglance.R;
import com.xigaigai.syncglance.sdl.PermissionProfile;
import com.xigaigai.syncglance.sdl.PermissionProfile.Decision;
import com.xigaigai.syncglance.sdl.PermissionProfile.Rule;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** 只观察当前会话的权限快照，不向车机发起查询。 */
final class RpcPermissionDialog {
    private final AppCompatActivity host;
    private final Button button;
    private AlertDialog dialog;
    private PermissionProfile profile;
    private String level;
    private String summary;

    RpcPermissionDialog(AppCompatActivity host, Button button) {
        this.host = host;
        this.button = button;
        button.setOnClickListener(v -> show());
    }

    void update(String currentLevel, PermissionProfile current) {
        if (current == profile && currentLevel.equals(level)) return;
        profile = current;
        level = currentLevel;
        summary = "DISCONNECTED".equals(level) ? "未连接"
                : "CONNECTING".equals(level) ? "正在连接车机" : profile.summary(level);
        String title = "车机 RPC 权限   ›\n";
        SpannableString label = new SpannableString(title + summary);
        label.setSpan(new RelativeSizeSpan(0.88f), title.length(), label.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        label.setSpan(new ForegroundColorSpan(host.getColor(R.color.text_secondary)),
                title.length(), label.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        button.setText(label);
        if (dialog != null) render();
    }

    private void show() {
        if (dialog != null) return;
        dialog = new AlertDialog.Builder(host)
                .setTitle("车机 RPC 权限")
                .setView(R.layout.dialog_rpc_permissions)
                .setPositiveButton("关闭", null)
                .create();
        dialog.setOnDismissListener(d -> dialog = null);
        dialog.show();
        render();
    }

    void dismiss() {
        if (dialog != null) dialog.dismiss();
    }

    private enum Group {
        VEHICLE("车辆数据与诊断"), DISPLAY("显示与交互"), MENU("按键与菜单"),
        SESSION("注册与会话"), OTHER("其他权限"), INACTIVE("当前状态不可用"),
        DENIED("未获授权"), UNKNOWN("授权状态未知");

        final String title;
        Group(String title) { this.title = title; }
    }

    private Group group(String name, Rule rule) {
        Decision status = profile.check(name, level);
        if (status == Decision.UNKNOWN) return Group.UNKNOWN;
        if (status != Decision.ALLOWED)
            return rule.allowedLevels().isEmpty() ? Group.DENIED : Group.INACTIVE;
        if (name.contains("VehicleData") || name.contains("DID") || name.contains("DTC")
                || name.contains("Diagnostic")) return Group.VEHICLE;
        if (name.contains("Button") || name.contains("Command") || name.contains("Menu"))
            return Group.MENU;
        if (name.contains("Register") || name.contains("Registration") || name.startsWith("OnHMI")
                || name.contains("Permission") || name.contains("AppInterface")
                || name.contains("SystemCapability")) return Group.SESSION;
        if (name.startsWith("Show") || name.contains("Alert") || name.contains("Speak")
                || name.contains("Interaction") || name.contains("Display")
                || name.contains("Clock") || name.contains("Audio") || name.contains("Slider")
                || name.contains("ScrollableMessage")) return Group.DISPLAY;
        return Group.OTHER;
    }

    private void render() {
        TextView status = dialog.findViewById(R.id.rpcStatus);
        LinearLayout list = dialog.findViewById(R.id.rpcList);
        list.removeAllViews();
        if ("DISCONNECTED".equals(level)) {
            status.setText("未连接车机。请在车机上打开 SyncPlay，连接后会自动显示本次授权。");
            return;
        }
        status.setText(summary);
        if ("CONNECTING".equals(level)) return;
        Map<Group, List<String>> groups = new EnumMap<>(Group.class);
        for (Map.Entry<String, Rule> item : profile.rules().entrySet()) {
            Group group = group(item.getKey(), item.getValue());
            groups.computeIfAbsent(group, k -> new ArrayList<>()).add(item.getKey());
        }
        for (Map.Entry<Group, List<String>> entry : groups.entrySet()) {
            TextView heading = row(list, entry.getKey().title + "  ·  " + entry.getValue().size() + " 项",
                    14, R.color.accent, true);
            heading.setBackgroundResource(R.color.tile_action);
            heading.setPadding(dp(10), dp(7), dp(10), dp(7));
            for (String name : entry.getValue()) {
                Rule rule = profile.rules().get(name);
                row(list, name, 16, R.color.text_primary, true);
                StringBuilder detail = new StringBuilder();
                if (!rule.allowedLevels().isEmpty())
                    detail.append(profile.check(name, level) == Decision.ALLOWED ? "当前可用  ·  " : "允许等级  ")
                            .append(TextUtils.join(" · ", rule.allowedLevels()));
                else detail.append(entry.getKey() == Group.UNKNOWN ? "未说明允许等级" : "无可用等级");
                if (!rule.allowedParameters().isEmpty())
                    detail.append("\n允许参数  ").append(TextUtils.join("、", rule.allowedParameters()));
                if (!rule.deniedLevels().isEmpty())
                    detail.append("\n用户拒绝等级  ").append(TextUtils.join(" · ", rule.deniedLevels()));
                if (!rule.deniedParameters().isEmpty())
                    detail.append("\n用户拒绝参数  ").append(TextUtils.join("、", rule.deniedParameters()));
                row(list, detail, 13, R.color.text_secondary, false);
            }
        }
    }

    private TextView row(LinearLayout list, CharSequence text, int size, int color, boolean bold) {
        TextView view = new TextView(host);
        view.setText(text);
        view.setTextColor(host.getColor(color));
        view.setTextSize(size);
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setPadding(0, dp(bold ? 10 : 2), 0, dp(bold ? 0 : 10));
        list.addView(view);
        return view;
    }

    private int dp(int value) {
        return Math.round(value * host.getResources().getDisplayMetrics().density);
    }
}

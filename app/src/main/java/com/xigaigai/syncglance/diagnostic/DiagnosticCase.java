package com.xigaigai.syncglance.diagnostic;

import com.smartdevicelink.proxy.RPCRequest;
import com.smartdevicelink.proxy.rpc.*;
import com.smartdevicelink.proxy.rpc.enums.SoftButtonType;
import com.smartdevicelink.proxy.rpc.enums.SystemAction;
import com.xigaigai.syncglance.display.ClockRpc;
import java.util.ArrayList;
import java.util.List;

import static com.xigaigai.syncglance.diagnostic.DiagnosticCase.Step.*;

/** 测试步骤只使用固定文案和合成时间，不读取导航、媒体或手机通知。 */
public enum DiagnosticCase {
    T01("清空时钟", "时钟格为空", CLEAR),
    T02("正计时", "从零递增", UP),
    T03("暂停", "数字停止", PAUSE),
    T04("继续", "恢复递增", RESUME),
    T05("小时位", "看1:23:45", HOURS),
    T06("清空后倒数", "从30秒递减", CLEAR, DOWN),
    T07("正转倒", "从30秒递减", UP, DOWN),
    T08("暂停转倒", "从30秒递减", ETA, PAUSE, DOWN),
    T09("暂停清空", "从30秒递减", ETA, PAUSE, CLEAR, DOWN),
    T10("指定终点", "从30秒递减", CLEAR, END_ZERO),
    T11("无播放标志", "从30秒递减", CLEAR, NO_INDICATOR),
    T12("刷新倒数", "刷新仍递减", CLEAR, DOWN),
    T13("无声弹窗", "弹窗无声音", CLEAR, ALERT),
    T14("有声弹窗", "弹窗有提示音", ALERT),
    T15("双行弹窗", "看到两行字", ALERT),
    T16("刷新弹窗", "刷新仍弹窗", ALERT),
    T17("到期提醒", "倒完后有弹窗", CLEAR, SHORT_DOWN, ALERT);

    public final String title, expected;
    enum Step { CLEAR, UP, PAUSE, RESUME, HOURS, ETA, DOWN, END_ZERO, NO_INDICATOR, SHORT_DOWN, ALERT }
    private final Step[] steps;
    int size() { return steps.length; }
    DiagnosticCase(String title, String expected, Step... steps) {
        this.title = title;
        this.expected = expected;
        this.steps = steps;
    }

    RPCRequest request(int index) {
        switch (steps[index]) {
            case CLEAR: return ClockRpc.clear();
            case UP: return ClockRpc.countUp(0, 0, 0, null);
            case HOURS: return ClockRpc.countUp(1, 23, 45, null);
            case ETA: return ClockRpc.countUp(0, 12, 34, null);
            case PAUSE: return ClockRpc.pause();
            case RESUME: return ClockRpc.resume();
            case DOWN: return ClockRpc.countDown(0, 0, 30, null);
            case END_ZERO: return ClockRpc.testCountdown(30, true, true);
            case NO_INDICATOR: return ClockRpc.testCountdown(30, false, false);
            case SHORT_DOWN: return ClockRpc.countDown(0, 0, 10, null);
            case ALERT:
                Alert a = new Alert();
                a.setDuration(5000);
                a.setPlayTone(this != T13);
                a.setAlertText1(this == T17 ? "倒计时结束" : "测试模式");
                if (this == T15) a.setAlertText2("第二行");
                return a;
            default: throw new IllegalStateException(name());
        }
    }

    int firstKey() { return 12000 + ordinal() * 3; }

    Show screen(boolean review) {
        Show show = new Show();
        show.setMainField1("测试模式 " + name());
        show.setMainField2(review ? "请评价弹窗" : expected);
        show.setMainField3(review ? expected : title);
        show.setMainField4("请按下方软键");
        show.setMediaTrack(name());
        List<SoftButton> buttons = new ArrayList<>();
        for (String label : new String[]{"正常", "异常", "跳过"}) {
            SoftButton key = new SoftButton();
            key.setType(SoftButtonType.SBT_TEXT);
            key.setSoftButtonID(firstKey() + buttons.size());
            key.setSystemAction(SystemAction.DEFAULT_ACTION);
            key.setText(label);
            buttons.add(key);
        }
        show.setSoftButtons(buttons);
        return show;
    }
}

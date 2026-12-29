package com.xigaigai.syncglance.display;

import com.smartdevicelink.proxy.rpc.Show;
import com.smartdevicelink.proxy.rpc.SoftButton;
import com.smartdevicelink.proxy.rpc.enums.SoftButtonType;
import com.smartdevicelink.proxy.rpc.enums.SystemAction;
import com.smartdevicelink.proxy.rpc.enums.TextAlignment;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** MFD4 保留省略字段，清空文字时必须显式发送空串。 */
final class ShowBuilder {
    private ShowBuilder() { }

    static Show changes(ScreenFrame previous, ScreenFrame frame) {
        boolean first = previous == null;
        boolean line1 = first || !text(frame.f1).equals(text(previous.f1));
        boolean line2 = first || !text(frame.f2).equals(text(previous.f2));
        // 单面仪表首次显示省略辅助区。从双面切入时仍按差异发送空串清除旧内容。
        boolean line3 = first ? !frame.omitSecondary : !text(frame.f3).equals(text(previous.f3));
        boolean line4 = first ? !frame.omitSecondary : !text(frame.f4).equals(text(previous.f4));
        boolean track = first || !text(frame.mediaTrack).equals(text(previous.mediaTrack));
        boolean buttons = first || !Arrays.equals(frame.softKeys, previous.softKeys)
                || !Arrays.equals(frame.softKeyHighlighted, previous.softKeyHighlighted);
        if (!line1 && !line2 && !line3 && !line4 && !track && !buttons) return null;

        Show show = new Show();
        if (first) show.setAlignment(TextAlignment.LEFT_ALIGNED);
        if (line1) show.setMainField1(text(frame.f1));
        if (line2) show.setMainField2(text(frame.f2));
        if (line3) show.setMainField3(text(frame.f3));
        if (line4) show.setMainField4(text(frame.f4));
        if (track) show.setMediaTrack(text(frame.mediaTrack));
        if (buttons) {
            List<SoftButton> keys = new ArrayList<>();
            for (int i = 0; i < frame.softKeys.length; i++) {
                SoftButton key = new SoftButton();
                key.setType(SoftButtonType.SBT_TEXT);
                key.setText(frame.softKeys[i]);
                key.setSoftButtonID(StateRenderer.SOFT_BUTTON_ID + i);
                key.setSystemAction(SystemAction.DEFAULT_ACTION);
                key.setIsHighlighted(i < frame.softKeyHighlighted.length && frame.softKeyHighlighted[i]);
                keys.add(key);
            }
            show.setSoftButtons(keys);
        }
        return show;
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }
}

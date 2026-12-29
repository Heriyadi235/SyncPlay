package com.xigaigai.syncglance.display;

import com.smartdevicelink.proxy.rpc.Show;
import org.junit.Test;
import static org.junit.Assert.*;

public class ShowBuilderTest {
    @Test public void trackScrollHoldsFirstFrameAndWraps() {
        String title = "爱在深秋";
        assertEquals("爱在深", StateRenderer.trackWindow(title, 6, 0));
        assertEquals("爱在深", StateRenderer.trackWindow(title, 6, 1));
        assertEquals("深秋  ", StateRenderer.trackWindow(title, 6, 2));
        assertEquals("  爱在", StateRenderer.trackWindow(title, 6, 3));
        assertEquals("爱在深", StateRenderer.trackWindow(title, 6, 4));
    }

    @Test public void oddLengthTrackShowsLastCharacterBeforeWrapping() {
        assertEquals("人  最", StateRenderer.trackWindow("最熟悉的人", 6, 3));
        assertEquals("最熟悉", StateRenderer.trackWindow("最熟悉的人", 6, 5));
    }

    @Test public void trackWidthCanChangeWithoutChangingTitle() {
        assertEquals("ABC中", StateRenderer.trackWindow("ABC中文", 6, 0));
        assertEquals("ABC中文", StateRenderer.trackWindow("ABC中文", 8, 3));
        assertEquals("CDEF", StateRenderer.trackWindow("ABCDEFG", 4, 2));
        ScreenFrame next = frame();
        next.mediaTrack = StateRenderer.trackWindow("ABCDEFG", 6, 2);
        Show show = ShowBuilder.changes(frame(), next);
        assertEquals("CDEFG ", show.getMediaTrack());
        assertNull(show.getMainField1());
        assertNull(show.getSoftButtons());
    }

    private ScreenFrame frame() {
        ScreenFrame f = new ScreenFrame();
        f.softKeys = new String[]{"暂停", "导航", "计时"};
        f.softKeyHighlighted = new boolean[]{false, true, false};
        f.f1 = "下一路口";
        f.mediaTrack = "2 km";
        return f;
    }

    @Test public void singleFaceOmitsSecondaryUnlessClearingPreviousContent() {
        ScreenFrame single = frame();
        single.omitSecondary = true;
        Show first = ShowBuilder.changes(null, single);
        assertNull(first.getMainField3());
        assertNull(first.getMainField4());
        ScreenFrame previous = frame();
        previous.f3 = "FL";
        previous.f4 = "RL";
        Show clear = ShowBuilder.changes(previous, single);
        assertEquals("", clear.getMainField3());
        assertEquals("", clear.getMainField4());
        assertNull(ShowBuilder.changes(single, single));
    }

    @Test public void fullFrameIncludesEmptyFieldsAndKeys() {
        Show show = ShowBuilder.changes(null, frame());
        assertEquals("", show.getMainField4());
        assertEquals("2 km", show.getMediaTrack());
        assertEquals(3, show.getSoftButtons().size());
        assertNotNull(show.getAlignment());
    }

    @Test public void skipUnchangedFieldsAndClearExplicitly() {
        ScreenFrame next = frame();
        assertNull(ShowBuilder.changes(frame(), next));
        next.f1 = "";
        next.mediaTrack = null;
        Show show = ShowBuilder.changes(frame(), next);
        assertEquals("", show.getMainField1());
        assertEquals("", show.getMediaTrack());
        assertNull(show.getMainField2());
        assertNull(show.getAlignment());
        assertNull(show.getSoftButtons());
    }

    @Test public void highlightAloneReplacesWholeButtonList() {
        ScreenFrame next = frame();
        next.softKeyHighlighted[2] = true;
        Show show = ShowBuilder.changes(frame(), next);
        assertNull(show.getMainField1());
        assertNull(show.getMediaTrack());
        assertTrue(show.getSoftButtons().get(1).getIsHighlighted());
        assertTrue(show.getSoftButtons().get(2).getIsHighlighted());
    }
}

package com.xigaigai.syncglance.vehicle;

import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class DidTimingTest {
    @Test public void batchIsIndependentOfOrderAndSingleCosts() {
        DidTiming timing = new DidTiming();
        timing.record(Collections.singletonList("a"),100);
        timing.record(Arrays.asList("a","b"),250);
        assertTrue(timing.record(Arrays.asList("b","a"),300).contains("2 次"));
        assertEquals(100,timing.cost("a"));
        assertEquals(Long.MAX_VALUE,timing.cost("b"));
        timing.clear();
        assertEquals(Long.MAX_VALUE,timing.cost("a"));
    }
}

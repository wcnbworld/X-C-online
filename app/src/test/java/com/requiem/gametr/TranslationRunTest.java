package com.requiem.gametr;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class TranslationRunTest {
    @Test public void rateUsesCompletedDecodeSteps() {
        assertEquals("", TranslationRun.formatRate(1, 10, false));
        assertEquals("", TranslationRun.formatRate(3, 0, true));
        assertEquals(" · 20.0 Token/s", TranslationRun.formatRate(11, 500, false));
        assertEquals(" · 22.0 Token/s", TranslationRun.formatRate(11, 500, true));
    }

    @Test public void ignoresOneAbnormalCpuSample() {
        assertEquals(15f, CpuTuner.median(120f, 15f, 14f), 0f);
        assertEquals(14f, CpuTuner.median(14f, 15f, 2f), 0f);
    }
}

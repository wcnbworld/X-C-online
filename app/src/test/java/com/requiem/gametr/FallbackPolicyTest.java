package com.requiem.gametr;

import org.junit.Test;
import static org.junit.Assert.*;

public class FallbackPolicyTest {
    private static final String SOURCE = "We accidentally made pancakes so stiff.";

    @Test public void defaultsToOfflineAndNeverRequestsFallback() {
        assertSame(FallbackPolicy.OFFLINE, FallbackPolicy.parse(""));
        assertSame(FallbackPolicy.OFFLINE, FallbackPolicy.parse("unknown"));
        assertNull(FallbackPolicy.OFFLINE.reason(SOURCE, null, true));
        assertNull(FallbackPolicy.OFFLINE.reason(SOURCE, "", false));
        assertNull(FallbackPolicy.OFFLINE.reason(SOURCE, "翻译器\uFFFD", false));
    }

    @Test public void smartOnlyEscalatesSevereFailures() {
        assertNotNull(FallbackPolicy.SMART.reason(SOURCE, null, true));
        assertNotNull(FallbackPolicy.SMART.reason(SOURCE, " ", false));
        assertNotNull(FallbackPolicy.SMART.reason(SOURCE, "翻译器", false));
        assertNotNull(FallbackPolicy.SMART.reason(SOURCE, "煎饼煎饼煎饼煎饼", false));
        assertNull(FallbackPolicy.SMART.reason(SOURCE, "咖啡 Café", false));
        assertNotNull(FallbackPolicy.STRICT.reason(SOURCE, "咖啡 Café", false));
        assertNull(FallbackPolicy.STRICT.reason(SOURCE, "我们把煎饼做得太硬了。", false));
    }

    @Test public void recognizesQuotedEndAndKeepsFoodTranslatable() {
        assertTrue(GameTrOfflineText.hasSentenceEnd("snack on them.\""));
        assertTrue(GameTrOfflineText.hasSentenceEnd("them!”"));
        assertFalse(GameTrOfflineText.hasSentenceEnd("snack on"));
        assertFalse(GameTrOfflineText.extractProperNouns("We made Pancakes today.").contains("Pancakes"));
    }
}

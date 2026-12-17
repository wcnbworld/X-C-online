package com.requiem.gametr;

import org.junit.Test;
import java.util.Arrays;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class GameTrHotZoneTest {
    @Test
    public void learnsDialogueZoneAfterThreeHits() {
        GameTrHotZone zone = new GameTrHotZone("");
        assertFalse(zone.hasActiveZone());
        zone.recordHit(120, 500, 1100, 620, 1280, 720);
        zone.recordHit(140, 510, 1080, 630, 1280, 720);
        assertFalse(zone.hasActiveZone());
        zone.recordHit(130, 505, 1120, 625, 1280, 720);
        assertTrue(zone.hasActiveZone());
        GameTrHotZone.NormRect r = zone.activeZone();
        assertNotNull(r);
        assertTrue(r.top > 0.50f);
        assertTrue(r.bottom <= 1.0f);
        assertTrue(r.area() < 0.65f);
    }

    @Test
    public void expandsTextHitInsideUniformDialogueBox() {
        int w = 64, h = 36;
        int[] px = new int[w * h];
        Arrays.fill(px, 0xFF88CCFF); // bright game sky background
        // Dark dialogue box in bottom area: x=[8..56), y=[20..34)
        for (int y = 20; y < 34; y++) {
            for (int x = 8; x < 56; x++) {
                px[y * w + x] = 0xFF141824;
            }
        }
        int[] expanded = GameTrHotZone.expandToColorBlock(px, w, h, 16, 24, 46, 30);
        assertTrue(expanded[0] <= 10);
        assertTrue(expanded[1] <= 21);
        assertTrue(expanded[2] >= 54);
        assertTrue(expanded[3] >= 33);
    }
}

package com.requiem.gametr;

import org.junit.Test;
import java.util.Arrays;
import java.util.List;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class GameTrRegionFilterTest {

    @Test
    public void dropsUnchangedTopHudClusterWhenBottomDialogueChanges() {
        int w = 1280, h = 720;
        boolean[] changed = new boolean[GameTrRegionFilter.GRID_COLS * GameTrRegionFilter.GRID_ROWS];
        // Mark bottom dialogue region (rows 34..42, cols 4..26) as changed; top rows stay false.
        for (int r = 34; r <= 42; r++) {
            for (int c = 4; c <= 26; c++) {
                changed[r * GameTrRegionFilter.GRID_COLS + c] = true;
            }
        }

        GameTrTextLayout.Line topHud = new GameTrTextLayout.Line("Chapter 2 - Misty Forest", 80, 48, 520, 82);
        GameTrTextLayout.Line dlg1 = new GameTrTextLayout.Line("Welcome back, traveler.", 120, 520, 920, 558);
        GameTrTextLayout.Line dlg2 = new GameTrTextLayout.Line("The gate is finally open.", 120, 566, 900, 604);

        List<GameTrTextLayout.Line> out = GameTrRegionFilter.filterByChangedCells(
            Arrays.asList(topHud, dlg1, dlg2), changed, w, h
        );
        assertEquals(2, out.size());
        assertEquals("Welcome back, traveler.", out.get(0).text);
        assertEquals("The gate is finally open.", out.get(1).text);
    }

    @Test
    public void keepsNewTopBannerWhenTopRegionActuallyChanged() {
        int w = 1280, h = 720;
        boolean[] changed = new boolean[GameTrRegionFilter.GRID_COLS * GameTrRegionFilter.GRID_ROWS];
        // Mark top banner rows 3..6 as changed
        for (int r = 3; r <= 6; r++) {
            for (int c = 6; c <= 20; c++) {
                changed[r * GameTrRegionFilter.GRID_COLS + c] = true;
            }
        }
        GameTrTextLayout.Line topBanner = new GameTrTextLayout.Line("Quest Completed!", 240, 50, 760, 90);
        GameTrTextLayout.Line bottomStatic = new GameTrTextLayout.Line("Press A to continue", 200, 620, 680, 650);

        List<GameTrTextLayout.Line> out = GameTrRegionFilter.filterByChangedCells(
            Arrays.asList(topBanner, bottomStatic), changed, w, h
        );
        assertEquals(1, out.size());
        assertEquals("Quest Completed!", out.get(0).text);
    }

    @Test
    public void stripsPersistentTopHudEvenAcrossSceneCuts() {
        int w = 1280, h = 720;
        GameTrRegionFilter filter = new GameTrRegionFilter();

        GameTrTextLayout.Line topHud = new GameTrTextLayout.Line("Misty Forest", 60, 52, 320, 84);
        GameTrTextLayout.Line dlgA = new GameTrTextLayout.Line("Where did everyone go?", 120, 540, 840, 580);
        GameTrTextLayout.Line dlgB = new GameTrTextLayout.Line("Look over there by the bridge.", 120, 540, 920, 580);

        // Frame 1 (initial scene cut)
        List<GameTrTextLayout.Line> f1 = filter.filterFrame(Arrays.asList(topHud, dlgA), null, true, false, w, h);
        assertEquals(2, f1.size());

        // Frame 2 (scene cut where top HUD persisted verbatim at top < 20%, dialogue changed)
        List<GameTrTextLayout.Line> f2 = filter.filterFrame(Arrays.asList(topHud, dlgB), null, true, false, w, h);
        assertEquals(1, f2.size());
        assertEquals("Look over there by the bridge.", f2.get(0).text);
    }

    @Test
    public void gridDiffReportsChangedCellsAccurately() {
        int n = GameTrRegionFilter.GRID_COLS * GameTrRegionFilter.GRID_ROWS;
        byte[] prev = new byte[n];
        byte[] curr = new byte[n];
        // Change 20 cells in bottom area
        for (int c = 2; c < 22; c++) {
            curr[38 * GameTrRegionFilter.GRID_COLS + c] = 12;
        }
        GameTrRegionFilter.GridDiff gd = GameTrRegionFilter.diff(prev, curr, null);
        assertEquals(1, gd.state);
        assertEquals(20, gd.changedCount);
        assertFalse(gd.changedCells[3 * GameTrRegionFilter.GRID_COLS + 5]);
        assertTrue(gd.changedCells[38 * GameTrRegionFilter.GRID_COLS + 5]);
    }
}

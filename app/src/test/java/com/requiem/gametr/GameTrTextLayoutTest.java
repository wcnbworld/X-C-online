package com.requiem.gametr;

import org.junit.Test;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import static org.junit.Assert.*;

public class GameTrTextLayoutTest {
    private static GameTrTextLayout.Line line(String text, int left, int top, int width) {
        return new GameTrTextLayout.Line(text, left, top, left + width, top + 24);
    }

    @Test
    public void mergesWrappedSentenceAndKeepsButtonsApart() {
        GameTrTextLayout.Line l1 = line("Press E to open", 200, 600, 240);
        GameTrTextLayout.Line l2 = line("the locked door.", 220, 632, 200);
        assertEquals("Press E to open the locked door.",
            GameTrTextLayout.mergeBlocks(Collections.singletonList(Arrays.asList(l1, l2))));

        GameTrTextLayout.Line b1 = line("Start", 100, 100, 80);
        GameTrTextLayout.Line b2 = line("Options", 100, 145, 100);
        GameTrTextLayout.Line b3 = line("Exit", 100, 190, 60);
        assertEquals("Start\nOptions\nExit",
            GameTrTextLayout.mergeBlocks(Collections.singletonList(Arrays.asList(b1, b2, b3))));
    }

    @Test
    public void fusesTwoOcrPassesByRowKeepingCleanerAndMissingMenuLines() {
        List<GameTrTextLayout.Line> rawPass = Arrays.asList(
            line("EncO ur aging", 90, 75, 180),
            line("Hevermind", 100, 195, 150),
            line("EASES YOUR HORRIES", 50, 245, 240)
        );
        List<GameTrTextLayout.Line> squeezedPass = Arrays.asList(
            line("Encouraging", 90, 76, 175),
            line("Comforting", 95, 155, 165),
            line("Nevermind", 100, 194, 150),
            line("EASES YOUR WORRIES", 50, 246, 240)
        );
        List<GameTrTextLayout.Line> fused = GameTrTextLayout.fuseLines(rawPass, squeezedPass);
        assertEquals("Encouraging\nComforting\nNevermind\nEASES YOUR WORRIES",
            GameTrTextLayout.mergeBlocks(Collections.singletonList(fused)));
    }

    @Test
    public void mergesWrappedAllCapsDialogueLines() {
        GameTrTextLayout.Line l1 = line("EASES YOUR", 60, 240, 160);
        GameTrTextLayout.Line l2 = line("WORRIES", 60, 270, 120);
        assertEquals("EASES YOUR WORRIES",
            GameTrTextLayout.mergeBlocks(Collections.singletonList(Arrays.asList(l1, l2))));
    }
}

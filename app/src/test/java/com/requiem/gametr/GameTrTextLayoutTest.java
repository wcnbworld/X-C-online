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

    @Test
    public void mergesWideSpacedPixelRpgParagraphAndQuotedLines() {
        // Gap = 38px on 24px line height (1.58x) — typical retro pixel RPG dialogue
        GameTrTextLayout.Line a1 = line("\"Afterwards, he made it", 100, 100, 320);
        GameTrTextLayout.Line a2 = line("punishable by death to", 100, 162, 300);
        GameTrTextLayout.Line a3 = line("classify or name groups", 100, 224, 310);
        GameTrTextLayout.Line a4 = line("of", 100, 286, 40);
        assertEquals("\"Afterwards, he made it punishable by death to classify or name groups of",
            GameTrTextLayout.mergeBlocks(Collections.singletonList(Arrays.asList(a1, a2, a3, a4))));

        GameTrTextLayout.Line q1 = line("\"Chainsaw Woodcarving", 100, 100, 280);
        GameTrTextLayout.Line q2 = line("WHILE Juggling: A Dying", 100, 162, 300);
        GameTrTextLayout.Line q3 = line("Art\"", 100, 224, 60);
        assertEquals("\"Chainsaw Woodcarving WHILE Juggling: A Dying Art\"",
            GameTrTextLayout.mergeBlocks(Collections.singletonList(Arrays.asList(q1, q2, q3))));
    }

    @Test
    public void keepsQuotedDialogueAcrossBlocksAndInternalColon() {
        List<List<GameTrTextLayout.Line>> rows = Arrays.asList(
            Collections.singletonList(line("\"Sometime in the past,", 90, 400, 350)),
            Collections.singletonList(line("Kin seemed to diverge in", 90, 437, 380)),
            Collections.singletonList(line("a lot of these", 90, 474, 220)),
            Collections.singletonList(line("characteristics: ears,", 90, 511, 350)),
            Collections.singletonList(line("tails, etc.\"", 90, 548, 195)));
        assertEquals("\"Sometime in the past, Kin seemed to diverge in a lot of these characteristics: ears, tails, etc.\"",
            GameTrTextLayout.mergeBlocks(rows));
    }

    @Test
    public void recoversOnlyNearbyDigitPrefixesWithDictionaryMatch() {
        List<GameTrTextLayout.Line> digits = Collections.singletonList(line("50", 10, 42, 30));
        assertEquals("Sometime in the past,", GameTrTextLayout.recoverPrefix(
            line("metime in the past,", 42, 42, 190), digits).text);
        assertEquals("HP", GameTrTextLayout.recoverPrefix(line("HP", 42, 42, 25), digits).text);
        assertEquals("metime", GameTrTextLayout.recoverPrefix(line("metime", 120, 42, 80), digits).text);
    }
}

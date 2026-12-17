package com.requiem.gametr;

import org.junit.Test;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class GameTrOfflineTextTest {
    @Test
    public void treatsMinorHudNoiseAsSameScreenText() {
        String a = "I am sorry to bother you at this late hour";
        String b = "I am sorry to bother you at this late hour HP";
        assertTrue(GameTrOfflineText.isSameScreenText(a, b));
    }

    @Test
    public void distinguishesDifferentDialogueLines() {
        String a = "Please open the iron door on your left";
        String b = "Welcome to the tavern traveler rest here";
        assertFalse(GameTrOfflineText.isSameScreenText(a, b));
    }
}

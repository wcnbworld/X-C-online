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

    @Test
    public void detectsTypewriterPrefixExtension() {
        assertTrue(GameTrOfflineText.isPrefixExtension("good", "good to see you again"));
        assertTrue(GameTrOfflineText.isPrefixExtension("good to see", "good to see you again."));
        assertFalse(GameTrOfflineText.isPrefixExtension("good to see you", "good to see you"));
        assertFalse(GameTrOfflineText.isPrefixExtension("hello", "goodbye"));
    }

    @Test
    public void detectsSentenceEndPunctuation() {
        assertTrue(GameTrOfflineText.hasSentenceEnd("Good to see you again."));
        assertTrue(GameTrOfflineText.hasSentenceEnd("Watch out!"));
        assertFalse(GameTrOfflineText.hasSentenceEnd("Good to see"));
    }
}

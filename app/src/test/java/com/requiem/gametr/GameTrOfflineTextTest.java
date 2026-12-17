package com.requiem.gametr;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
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

    @Test
    public void blocksLeakedPromptAndStripsChatLabels() {
        assertEquals("", GameTrOfflineText.cleanLlmOutput("你是游戏英译中翻译器。自动修正OCR错字和断行，只输出自然简体中文译文。"));
        assertEquals("", GameTrOfflineText.cleanLlmOutput("请提供需要翻译的英文内容。"));
        assertEquals("很高兴再次见到你。", GameTrOfflineText.cleanLlmOutput("译文：很高兴再次见到你。<|im_end|>"));
        assertEquals("打开宝箱", GameTrOfflineText.cleanLlmOutput("<|im_start|>assistant\n打开宝箱<|im_start|>user\nnext"));
    }
}

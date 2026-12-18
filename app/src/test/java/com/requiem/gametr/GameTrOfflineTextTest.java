package com.requiem.gametr;

import org.junit.Test;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class GameTrOfflineTextTest {
    @Test public void distinguishesWrappedNameFromCommonWords() {
        GameTrOfflineText.MaskedText masked = GameTrOfflineText.maskProperNouns(
            "Sometime in the past,\nKin seemed different from my kin. We made Pancakes today.", null);
        assertEquals("Sometime in the past,\nXNAME0X seemed different from my kin. We made Pancakes today.", masked.text);
        assertEquals("Kin", GameTrOfflineText.unmaskProperNouns("XNAME0X", masked.tokens));
    }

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
        assertEquals("", GameTrOfflineText.cleanLlmOutput("将以下文本翻译为中文，注意只需要输出翻译后的结果，不要额外解释："));
        assertEquals("很高兴再次见到你。", GameTrOfflineText.cleanLlmOutput("译文：很高兴再次见到你。<|im_end|>"));
        assertEquals("打开宝箱", GameTrOfflineText.cleanLlmOutput("<|im_start|>assistant\n打开宝箱<|im_start|>user\nnext"));
    }

    @Test
    public void extractsMidSentenceProperNounsAndSkipsCommonWords() {
        List<String> names = GameTrOfflineText.extractProperNouns(
            "Hello, I'm going to meet Aerith near Black Spire on Monday."
        );
        assertTrue(names.contains("Aerith"));
        assertTrue(names.contains("Black Spire"));
        assertFalse(names.contains("Hello"));
        assertFalse(names.contains("Monday"));
        assertFalse(names.contains("I'm"));
    }

    @Test
    public void skipsAllCapsAndTitleCaseMenusForProperNouns() {
        assertTrue(GameTrOfflineText.extractProperNouns("SAVE GAME").isEmpty());
        assertTrue(GameTrOfflineText.extractProperNouns("Return To Title").isEmpty());
    }

    @Test
    public void masksAndUnmasksProperNounsForMlKit() {
        GameTrOfflineText.MaskedText masked = GameTrOfflineText.maskProperNouns(
            "Talk to Aerith in Midgar.", Collections.emptyMap()
        );
        assertFalse(masked.text.contains("Aerith"));
        assertFalse(masked.text.contains("Midgar"));
        String restored = GameTrOfflineText.unmaskProperNouns(
            "在 " + masked.tokens.keySet().toArray()[0] + " 和 " + masked.tokens.keySet().toArray()[1] + " 交谈。",
            masked.tokens
        );
        assertTrue(restored.contains("Aerith"));
        assertTrue(restored.contains("Midgar"));
    }

    @Test
    public void buildsHyMtTerminologyPromptWithProperNouns() {
        Map<String, String> eff = GameTrOfflineText.buildEffectiveGlossary(
            "Give this sword to Sephiroth.", Collections.singletonMap("sword", "大剑"), true
        );
        String prompt = HyMtTranslator.buildHyMtPrompt("Give this sword to Sephiroth.", eff);
        assertTrue(prompt.contains("参考下面的翻译："));
        assertTrue(prompt.contains("sword 翻译成 大剑"));
        assertTrue(prompt.contains("Sephiroth 翻译成 Sephiroth"));
    }

    @Test
    public void repairsMultiDigitPixelOcrConfusions() {
        assertEquals("\"Sometime in the past,", GameTrOfflineText.fixOcrNoise("\"50metime in the past,"));
        assertEquals("\"Sometime in the past,", GameTrOfflineText.fixOcrNoise("\"50 metime in the past,"));
        assertEquals("a lot of these", GameTrOfflineText.fixOcrNoise("a 10t of these"));
        assertEquals("Something strange", GameTrOfflineText.fixOcrNoise("50mething strange"));
        assertEquals("see something strange", GameTrOfflineText.fixOcrNoise("see 50mething strange"));
        assertEquals("Deal 50hp damage on 1st turn", GameTrOfflineText.fixOcrNoise("Deal 50hp damage on 1st turn"));
        assertTrue(GameTrOfflineText.needsPixelRetry("50metime in the past"));
    }

    @Test
    public void unescapesLiteralNewlinesAndStripsMixedPromptLeakLines() {
        assertEquals("第一行\n第二行", GameTrOfflineText.cleanLlmOutput("第一行\\n第二行"));
        assertEquals("很久以前，族人开始分化。", GameTrOfflineText.cleanLlmOutput("将以下游戏英文译为简体中文，仅输出译文：\\n很久以前，族人开始分化。"));
        assertEquals("很久以前", HyMtTranslator.cleanHyMtOutput("将以下文本翻译为中文，只输出译文：\\n很久以前"));
    }

    @Test
    public void detectsGarbledOfflineTranslationsAndJoinsSingleParagraph() {
        assertTrue(GameTrOfflineText.isGarbledTranslation(
            "Chainsaw Woodcarving WHILE Juggling: A Dying Art",
            "“吱吱呜呜 Wo 0day\u0120\u00e8\u00ae\uFFFD划中的\nWHIL”"
        ));
        assertTrue(GameTrOfflineText.isGarbledTranslation(
            "Afterwards, he made it punishable by death to classify or name groups",
            "然后这个——\nPrthig——\n横跨了mo\nNao the S1TomehR%, H3FR"
        ));
        assertFalse(GameTrOfflineText.isGarbledTranslation(
            "Hello Aerith, let's go.",
            "你好 Aerith，我们走吧。"
        ));
        assertEquals(
            "之后，他规定对群体进行分类或命名都将处以死刑。",
            GameTrOfflineText.joinSingleParagraphTranslation(
                "Afterwards, he made it punishable by death to classify or name groups.",
                "之后，他规定\n对群体进行分类或命名\n都将处以死刑。"
            )
        );
    }
}

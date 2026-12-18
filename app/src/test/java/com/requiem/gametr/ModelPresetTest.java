package com.requiem.gametr;

import org.junit.Test;
import static org.junit.Assert.*;

public class ModelPresetTest {
    @Test public void eachLibraryModelHasAnIndependentSelection() {
        for (ModelPreset model : ModelPreset.MODEL_PRESETS) {
            assertSame(model, ModelPreset.find(model.id));
            assertEquals(model.isGguf, TrSettings.isGgufPath(model.filename));
            assertEquals(model.shortName, ScreenTrService.engineShortName(model.id));
        }
        assertNull(ModelPreset.find(TrSettings.ENGINE_CUSTOM));
        assertNull(ModelPreset.find(TrSettings.ENGINE_ONLINE));
    }

    @Test public void routesGgufPromptsByModelFamily() {
        for (String key : new String[]{"qwen2.5-1.5b-gguf", "sakura-1.5b-gguf"}) {
            String prompt = HyMtTranslator.formatPrompt(ModelPreset.find(key).filename, "test");
            assertTrue(prompt.contains("<|im_start|>assistant"));
            assertFalse(prompt.contains("hy_User"));
        }
        for (String key : new String[]{"hymt3-1.25bit", "hy-mt15-1.8b-gguf"}) {
            assertTrue(HyMtTranslator.formatPrompt(ModelPreset.find(key).filename, "test").contains("hy_User"));
        }
    }
}

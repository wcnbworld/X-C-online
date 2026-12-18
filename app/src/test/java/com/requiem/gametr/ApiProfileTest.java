package com.requiem.gametr;

import java.util.HashMap;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;

public class ApiProfileTest {
    @Test public void legacyProviderKeepsCustomPathAndModel() {
        Map<String, String> data = new HashMap<>();
        data.put("api_endpoint", "https://open.bigmodel.cn/custom");
        data.put("api_model", "my-model");
        data.put("api_key", "test");
        assertEquals(ApiProfile.ZHIPU, ApiProfile.active(data));
        assertEquals("my-model", ApiProfile.ZHIPU.read(data).model);
        assertEquals("https://open.bigmodel.cn/custom", ApiProfile.ZHIPU.read(data).endpoint);
        assertEquals("", ApiProfile.DEEPSEEK.read(data).key);
        data.put("api_endpoint", "https://proxy.example.com/v1");
        assertEquals(ApiProfile.CUSTOM, ApiProfile.active(data));
        assertEquals("test", ApiProfile.CUSTOM.read(data).key);
    }

    @Test public void providerSwitchPreservesSavedAndClearedFields() {
        Map<String, String> data = new HashMap<>();
        data.put("api_profile", "DEEPSEEK");
        data.put("api.DEEPSEEK.model", "deepseek-reasoner");
        data.put("api.DEEPSEEK.key", "test-a");
        data.put("api.ZHIPU.key", "test-b");
        data.put("api.ZHIPU.model", "");
        for (ApiProfile profile : ApiProfile.values()) {
            data.put("api_profile", profile.name());
            assertEquals(profile, ApiProfile.active(data));
            assertEquals("test-a", ApiProfile.DEEPSEEK.read(data).key);
            assertEquals("deepseek-reasoner", ApiProfile.DEEPSEEK.read(data).model);
            assertEquals("test-b", ApiProfile.ZHIPU.read(data).key);
            assertEquals("", ApiProfile.ZHIPU.read(data).model);
            assertFalse(ApiProfile.FREE.read(data).ready());
        }
    }
}

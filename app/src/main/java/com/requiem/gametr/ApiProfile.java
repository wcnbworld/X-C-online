package com.requiem.gametr;

import java.net.URI;
import java.util.Map;

enum ApiProfile {
    FREE("免 Key", "", ""),
    ZHIPU("智谱", "https://open.bigmodel.cn/api/paas/v4/chat/completions", "glm-4-flash"),
    DEEPSEEK("DeepSeek", "https://api.deepseek.com/v1/chat/completions", "deepseek-chat"),
    DOUBAO("豆包", "https://ark.cn-beijing.volces.com/api/v3/chat/completions", "doubao-seed-1-6-flash"),
    CUSTOM("自定义", "", "");

    final String label;
    final String endpoint;
    final String model;

    ApiProfile(String label, String endpoint, String model) {
        this.label = label;
        this.endpoint = endpoint;
        this.model = model;
    }

    static ApiProfile active(Map<String, ?> data) {
        for (ApiProfile profile : values()) {
            if (profile.name().equals(data.get("api_profile"))) return profile;
        }
        String url = value(data, "api_endpoint", DEEPSEEK.endpoint);
        if (url.isEmpty()) {
            return value(data, "api_key", "").isEmpty() && value(data, "api_model", "").isEmpty()
                ? FREE : CUSTOM;
        }
        try {
            String host = URI.create(url).getHost();
            for (ApiProfile profile : values()) {
                if (!profile.endpoint.isEmpty() && URI.create(profile.endpoint).getHost().equalsIgnoreCase(host)) {
                    return profile;
                }
            }
        } catch (IllegalArgumentException ignored) {
            // Preserve partially entered legacy addresses.
        }
        return CUSTOM;
    }

    String prefix() {
        return "api." + name() + ".";
    }

    Config read(Map<String, ?> data) {
        if (this == FREE) return new Config("", "", "");
        boolean legacy = !data.containsKey("api_profile") && this == active(data);
        String prefix = legacy ? "api_" : prefix();
        return new Config(value(data, prefix + "endpoint", endpoint),
            value(data, prefix + "model", model), value(data, prefix + "key", ""));
    }

    private static String value(Map<String, ?> data, String key, String fallback) {
        Object value = data.get(key);
        return value instanceof String ? ((String) value).trim() : fallback;
    }

    static final class Config {
        final String endpoint, model, key;

        Config(String endpoint, String model, String key) {
            this.endpoint = endpoint;
            this.model = model;
            this.key = key;
        }

        boolean ready() {
            return !endpoint.isEmpty() && !model.isEmpty() && !key.isEmpty();
        }
    }
}

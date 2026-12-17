package com.requiem.gametr;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Persistent settings for X-C GameTR standalone translator. */
final class TrSettings {
    static final String ENGINE_QWEN = "qwen";
    static final String ENGINE_MLKIT = "mlkit";
    static final String ENGINE_ONLINE = "online";

    static final String POS_AUTO = "auto";
    static final String POS_TOP = "top";
    static final String POS_BOTTOM = "bottom";

    private static final String PREFS = "xc_gametr_settings";
    private final SharedPreferences prefs;

    TrSettings(Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    String engine() {
        String v = prefs.getString("engine", ENGINE_MLKIT);
        if (ENGINE_QWEN.equals(v) || ENGINE_ONLINE.equals(v)) return v;
        return ENGINE_MLKIT;
    }

    void setEngine(String v) { prefs.edit().putString("engine", v).apply(); }

    String subtitlePosition() {
        String v = prefs.getString("pos", POS_AUTO);
        if (POS_TOP.equals(v) || POS_BOTTOM.equals(v)) return v;
        return POS_AUTO;
    }

    void setSubtitlePosition(String v) { prefs.edit().putString("pos", v).apply(); }

    boolean showSource() { return prefs.getBoolean("show_source", false); }
    void setShowSource(boolean v) { prefs.edit().putBoolean("show_source", v).apply(); }

    String apiEndpoint() { return prefs.getString("api_endpoint", "https://api.deepseek.com/v1/chat/completions").trim(); }
    void setApiEndpoint(String v) { prefs.edit().putString("api_endpoint", v == null ? "" : v.trim()).apply(); }

    String apiKey() { return prefs.getString("api_key", "").trim(); }
    void setApiKey(String v) { prefs.edit().putString("api_key", v == null ? "" : v.trim()).apply(); }

    String apiModel() { return prefs.getString("api_model", "deepseek-chat").trim(); }
    void setApiModel(String v) { prefs.edit().putString("api_model", v == null ? "" : v.trim()).apply(); }

    boolean hasOnlineConfig() {
        return !apiEndpoint().isEmpty() && !apiKey().isEmpty() && !apiModel().isEmpty();
    }

    String customModelPath() { return prefs.getString("custom_model_path", "").trim(); }
    void setCustomModelPath(String v) { prefs.edit().putString("custom_model_path", v == null ? "" : v.trim()).apply(); }

    String glossaryRaw() { return prefs.getString("glossary", ""); }
    void setGlossaryRaw(String v) { prefs.edit().putString("glossary", v == null ? "" : v).apply(); }

    Map<String, String> glossaryMap() {
        Map<String, String> map = new LinkedHashMap<>();
        String raw = glossaryRaw();
        if (raw == null || raw.trim().isEmpty()) return map;
        for (String line : raw.replace("\r\n", "\n").split("\n")) {
            int eq = line.indexOf('=');
            if (eq <= 0 || eq >= line.length() - 1) continue;
            String k = line.substring(0, eq).trim().toLowerCase(Locale.ROOT);
            String v = line.substring(eq + 1).trim();
            if (!k.isEmpty() && !v.isEmpty()) map.put(k, v);
        }
        return map;
    }
}

package com.requiem.gametr;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Persistent settings for X-C GameTR standalone translator (v0.5.2). */
final class TrSettings {
    static final String ENGINE_HYMT = "hymt";
    static final String ENGINE_QWEN = "qwen";
    static final String ENGINE_CUSTOM = "custom";
    static final String ENGINE_ONLINE = "online";

    static final String POS_AUTO = "auto";
    static final String POS_TOP = "top";
    static final String POS_BOTTOM = "bottom";
    static final String POS_CUSTOM = "custom";

    static final String THEME_DARK = "dark";
    static final String THEME_LIGHT = "light";
    static final String THEME_SYSTEM = "system";

    static final String SUB_THEME_FOLLOW = "follow";
    static final String SUB_THEME_DARK = "dark";
    static final String SUB_THEME_LIGHT = "light";

    private static final String PREFS = "xc_gametr_settings";
    private final SharedPreferences prefs;
    private final java.io.File modelRoot;

    TrSettings(Context context) {
        modelRoot = context.getNoBackupFilesDir();
        this.prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    String engine() {
        String v = prefs.getString("engine", ENGINE_QWEN);
        if (ModelPreset.find(v) != null || ENGINE_CUSTOM.equals(v) || ENGINE_ONLINE.equals(v)) return v;
        if (ENGINE_HYMT.equals(v)) {
            return customGgufPath().isEmpty() ? "hymt3-1.25bit" : ENGINE_HYMT;
        }
        if (!customModelPath().isEmpty() || LocalLlmTranslator.usesLegacyFile(modelRoot)) return ENGINE_QWEN;
        return "qwen2.5-1.5b-task";
    }

    java.util.List<String> legacyEngines() {
        java.util.List<String> keys = new java.util.ArrayList<>();
        if (new java.io.File(customModelPath()).isFile() || LocalLlmTranslator.usesLegacyFile(modelRoot)) {
            keys.add(ENGINE_QWEN);
        }
        if (new java.io.File(customGgufPath()).isFile()) keys.add(ENGINE_HYMT);
        return keys;
    }

    void setEngine(String v) { prefs.edit().putString("engine", v).apply(); }

    static boolean isGgufPath(String path) {
        return path != null && path.trim().toLowerCase(Locale.ROOT).endsWith(".gguf");
    }

    String appTheme() {
        String v = prefs.getString("app_theme", THEME_SYSTEM);
        if (THEME_DARK.equals(v) || THEME_LIGHT.equals(v) || THEME_SYSTEM.equals(v)) return v;
        return THEME_SYSTEM;
    }

    void setAppTheme(String v) { prefs.edit().putString("app_theme", v).apply(); }

    String subtitleTheme() {
        String v = prefs.getString("sub_theme", SUB_THEME_FOLLOW);
        if (SUB_THEME_DARK.equals(v) || SUB_THEME_LIGHT.equals(v) || SUB_THEME_FOLLOW.equals(v)) return v;
        return SUB_THEME_FOLLOW;
    }

    void setSubtitleTheme(String v) { prefs.edit().putString("sub_theme", v).apply(); }

    boolean isAppLight(Context ctx) {
        String mode = appTheme();
        if (THEME_LIGHT.equals(mode)) return true;
        if (THEME_DARK.equals(mode)) return false;
        if (ctx == null || ctx.getResources() == null) return false;
        int uiMode = ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return uiMode != Configuration.UI_MODE_NIGHT_YES;
    }

    boolean isSubtitleLight(Context ctx) {
        String st = subtitleTheme();
        if (SUB_THEME_LIGHT.equals(st)) return true;
        if (SUB_THEME_DARK.equals(st)) return false;
        return isAppLight(ctx);
    }

    boolean preserveProperNouns() { return prefs.getBoolean("preserve_proper_nouns", true); }
    void setPreserveProperNouns(boolean v) { prefs.edit().putBoolean("preserve_proper_nouns", v).apply(); }

    boolean adaptiveHotZone() { return prefs.getBoolean("adaptive_hotzone", true); }
    void setAdaptiveHotZone(boolean v) { prefs.edit().putBoolean("adaptive_hotzone", v).apply(); }

    String hotZoneForPkg(String pkg) {
        String key = "hz_" + (pkg == null || pkg.isEmpty() ? "_global" : pkg);
        return prefs.getString(key, "");
    }

    void setHotZoneForPkg(String pkg, String serialized) {
        String key = "hz_" + (pkg == null || pkg.isEmpty() ? "_global" : pkg);
        if (serialized == null || serialized.isEmpty()) {
            prefs.edit().remove(key).apply();
        } else {
            prefs.edit().putString(key, serialized).apply();
        }
    }

    int learnedHotZoneCount() {
        int count = 0;
        for (Map.Entry<String, ?> e : prefs.getAll().entrySet()) {
            if (e.getKey() != null && e.getKey().startsWith("hz_")
                    && e.getValue() instanceof String && !((String) e.getValue()).isEmpty()) {
                count++;
            }
        }
        return count;
    }

    void clearAllHotZones() {
        SharedPreferences.Editor ed = prefs.edit();
        for (String k : prefs.getAll().keySet()) {
            if (k != null && k.startsWith("hz_")) ed.remove(k);
        }
        ed.apply();
    }

    String manualRegionForPkg(String pkg) {
        String key = "mr_" + (pkg == null || pkg.isEmpty() ? "_global" : pkg);
        return prefs.getString(key, "");
    }

    void setManualRegionForPkg(String pkg, String serialized) {
        String key = "mr_" + (pkg == null || pkg.isEmpty() ? "_global" : pkg);
        if (serialized == null || serialized.isEmpty()) {
            prefs.edit().remove(key).apply();
        } else {
            prefs.edit().putString(key, serialized).apply();
        }
    }

    void clearManualRegionForPkg(String pkg) {
        setManualRegionForPkg(pkg, "");
    }

    /** One-time v0.3.2 migration: clears legacy hot-zones that may have included static top HUD strips. */
    void migrateHotZoneV2() {
        if (prefs.getBoolean("hz_v2_migrated", false)) return;
        clearAllHotZones();
        prefs.edit().putBoolean("hz_v2_migrated", true).apply();
    }

    String subtitlePosition() {
        String v = prefs.getString("pos", POS_AUTO);
        if (POS_TOP.equals(v) || POS_BOTTOM.equals(v) || POS_CUSTOM.equals(v)) return v;
        return POS_AUTO;
    }

    void setSubtitlePosition(String v) { prefs.edit().putString("pos", v).apply(); }

    int subtitleYPercent() {
        return clamp(prefs.getInt("sub_y_pct", 76), 5, 90);
    }

    void setSubtitleYPercent(int pct) {
        prefs.edit().putInt("sub_y_pct", clamp(pct, 5, 90)).apply();
    }

    int subtitleMaxHeightDp() {
        return clamp(prefs.getInt("sub_max_h_dp", 160), 80, 360);
    }

    void setSubtitleMaxHeightDp(int dp) {
        prefs.edit().putInt("sub_max_h_dp", clamp(dp, 80, 360)).apply();
    }

    int subtitleWidthPercent() {
        return clamp(prefs.getInt("sub_width_pct", 90), 55, 100);
    }

    void setSubtitleWidthPercent(int pct) {
        prefs.edit().putInt("sub_width_pct", clamp(pct, 55, 100)).apply();
    }

    int subtitleTextSizeSp() {
        return clamp(prefs.getInt("sub_text_sp", 15), 11, 24);
    }

    void setSubtitleTextSizeSp(int sp) {
        prefs.edit().putInt("sub_text_sp", clamp(sp, 11, 24)).apply();
    }

    int subtitleBgAlphaPercent() {
        return clamp(prefs.getInt("sub_bg_alpha", 86), 30, 100);
    }

    void setSubtitleBgAlphaPercent(int pct) {
        prefs.edit().putInt("sub_bg_alpha", clamp(pct, 30, 100)).apply();
    }

    FallbackPolicy fallbackPolicy() {
        return FallbackPolicy.parse(prefs.getString("fallback_policy", ""));
    }

    void setFallbackPolicy(FallbackPolicy policy) {
        prefs.edit().putString("fallback_policy", policy.name()).apply();
    }

    boolean streaming() { return prefs.getBoolean("streaming", false); }
    void setStreaming(boolean value) { prefs.edit().putBoolean("streaming", value).apply(); }
    boolean showTiming() { return prefs.getBoolean("show_timing", false); }
    void setShowTiming(boolean value) { prefs.edit().putBoolean("show_timing", value).apply(); }

    boolean subtitleLocked() { return prefs.getBoolean("sub_locked", false); }
    void setSubtitleLocked(boolean v) { prefs.edit().putBoolean("sub_locked", v).apply(); }

    boolean showSource() { return prefs.getBoolean("show_source", false); }
    void setShowSource(boolean v) { prefs.edit().putBoolean("show_source", v).apply(); }

    ApiProfile activeProfile() {
        return ApiProfile.active(prefs.getAll());
    }

    ApiProfile.Config apiConfig() {
        Map<String, ?> data = prefs.getAll();
        return ApiProfile.active(data).read(data);
    }

    void saveApiProfile(ApiProfile current, String endpoint, String model, String key, ApiProfile next) {
        SharedPreferences.Editor edit = prefs.edit();
        if (current != ApiProfile.FREE) {
            String prefix = current.prefix();
            edit.putString(prefix + "endpoint", endpoint.trim())
                .putString(prefix + "model", model.trim())
                .putString(prefix + "key", key.trim());
        }
        edit.remove("api_endpoint").remove("api_model").remove("api_key")
            .putString("api_profile", next.name()).apply();
    }

    boolean hasOnlineConfig() {
        return apiConfig().ready();
    }

    String customModelPath() { return prefs.getString("custom_model_path", "").trim(); }
    void setCustomModelPath(String v) { prefs.edit().putString("custom_model_path", v == null ? "" : v.trim()).apply(); }

    String customGgufPath() { return prefs.getString("custom_gguf_path", "").trim(); }
    void setCustomGgufPath(String v) { prefs.edit().putString("custom_gguf_path", v == null ? "" : v.trim()).apply(); }

    String customImportedPath() { return prefs.getString("custom_imported_path", "").trim(); }
    void setCustomImportedPath(String v) { prefs.edit().putString("custom_imported_path", v == null ? "" : v.trim()).apply(); }

    String selectedPresetId() { return prefs.getString("selected_preset_id", "hymt3-1.25bit").trim(); }
    void setSelectedPresetId(String v) { prefs.edit().putString("selected_preset_id", v == null ? "" : v.trim()).apply(); }

    Set<String> whitelistPackages() {
        Set<String> saved = prefs.getStringSet("whitelist_pkgs", Collections.emptySet());
        return saved == null ? new LinkedHashSet<>() : new LinkedHashSet<>(saved);
    }

    void setWhitelistPackages(Set<String> pkgs) {
        Set<String> copy = pkgs == null ? new LinkedHashSet<>() : new LinkedHashSet<>(pkgs);
        prefs.edit().putStringSet("whitelist_pkgs", copy).apply();
    }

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

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}

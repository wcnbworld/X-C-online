package com.requiem.gametr;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;

/**
 * Tier-3 low-latency online translator (v0.3.4):
 * - Uses user-configured OpenAI-compatible LLM API (DeepSeek/OpenAI/Doubao) when configured.
 * - Provides zero-config free online fallback (Google gtx -> MyMemory) when used as fallback
 *   for offline engines (Hy-MT3 / Qwen) without an API key, with proper-noun preservation.
 */
final class OnlineTranslator {
    private volatile HttpURLConnection activeConn;

    void cancel() {
        HttpURLConnection c = activeConn;
        if (c != null) {
            try { c.disconnect(); } catch (Exception ignored) { }
        }
    }

    /**
     * Fallback entry used when an offline engine (Hy-MT3 / Qwen) fails or returns empty:
     * prioritizes the user's configured online LLM API, then falls back to free online endpoints.
     */
    String translateFallback(
            String english, TrSettings settings, Map<String, String> glossary, boolean keepNames) throws Exception {
        if (english == null || english.trim().isEmpty()) return "";
        if (settings != null && settings.hasOnlineConfig()) {
            return translate(english, settings, glossary);
        }
        return translateFreeOnline(english, glossary, keepNames);
    }

    String translate(String english, TrSettings settings, Map<String, String> glossary) throws Exception {
        return translate(english, settings, glossary, null);
    }

    String translate(String english, TrSettings settings, Map<String, String> glossary,
                     TranslationRun run) throws Exception {
        if (english == null || english.trim().isEmpty()) return "";
        ApiProfile.Config config = settings.apiConfig();
        if (!config.ready()) {
            return translateFreeOnline(english, glossary, settings.preserveProperNouns());
        }
        String cleaned = GameTrOfflineText.fixOcrNoise(english.replace("\r\n", "\n").replace('\r', '\n'));
        String system = "游戏英译中，自动修正OCR错字和断行，同一句话连贯译成一段不要逐行拆断，菜单选项保持分行。只输出自然简体中文译文，无有效英文输出[SILENT]。";
        Map<String, String> effectiveGlossary =
            GameTrOfflineText.buildEffectiveGlossary(cleaned, glossary, settings.preserveProperNouns());
        if (!effectiveGlossary.isEmpty()) {
            StringBuilder hint = new StringBuilder();
            String lo = cleaned.toLowerCase(Locale.ROOT);
            for (Map.Entry<String, String> e : effectiveGlossary.entrySet()) {
                if (lo.contains(e.getKey().toLowerCase(Locale.ROOT))) {
                    if (hint.length() == 0) hint.append("术语参考：");
                    else hint.append("；");
                    hint.append(e.getKey()).append("=").append(e.getValue());
                }
            }
            if (hint.length() > 0) system = system + hint;
        }
        String model = config.model;
        JSONArray messages = new JSONArray()
            .put(new JSONObject().put("role", "system").put("content", system))
            .put(new JSONObject().put("role", "user").put("content", cleaned));
        JSONObject body = new JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("stream", run != null && run.stream)
            .put("temperature", 0.1)
            .put(model.startsWith("gpt-5") || model.matches("o[134].*") ? "max_completion_tokens" : "max_tokens", 200);
        if (model.startsWith("doubao-seed-") || model.startsWith("deepseek-")) {
            body.put("thinking", new JSONObject().put("type", "disabled"));
        }

        HttpURLConnection conn = (HttpURLConnection) new URL(config.endpoint).openConnection();
        activeConn = conn;
        try {
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(10000);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Authorization", "Bearer " + config.key);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(payload.length);
            try (OutputStream out = conn.getOutputStream()) { out.write(payload); }
            int status = conn.getResponseCode();
            if (run != null && run.stream && (status == 400 || status == 422)) {
                conn.disconnect();
                return translate(english, settings, glossary, null);
            }
            if (status < 200 || status >= 300) {
                throw new IllegalStateException("在线接口返回 HTTP " + status);
            }
            if (run != null && run.stream && conn.getContentType() != null
                    && conn.getContentType().contains("text/event-stream")) {
                StringBuilder content = new StringBuilder();
                try (java.io.BufferedReader reader = new java.io.BufferedReader(
                        new java.io.InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (!line.startsWith("data:")) continue;
                        String data = line.substring(5).trim();
                        if (data.equals("[DONE]")) return clean(content.toString());
                        if (data.isEmpty()) continue;
                        JSONObject choice = new JSONObject(data).getJSONArray("choices").optJSONObject(0);
                        if (choice == null) continue;
                        JSONObject delta = choice.optJSONObject("delta");
                        if (delta != null && !delta.isNull("content")) {
                            content.append(delta.optString("content", ""));
                            run.update(clean(content.toString()));
                        }
                        if ("stop".equals(choice.optString("finish_reason"))) return clean(content.toString());
                    }
                    throw new java.io.IOException("在线翻译流中断");
                }
            }
            try (InputStream in = conn.getInputStream(); ByteArrayOutputStream data = new ByteArrayOutputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) data.write(buf, 0, n);
                JSONObject resp = new JSONObject(data.toString(StandardCharsets.UTF_8.name()));
                String content = resp.getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content", "");
                return clean(content);
            }
        } finally {
            activeConn = null;
            conn.disconnect();
        }
    }

    /** Zero-config free online translation: tries Google gtx first, then MyMemory (works in China without VPN). */
    private String translateFreeOnline(String english, Map<String, String> glossary, boolean keepNames) throws Exception {
        String cleaned = GameTrOfflineText.fixOcrNoise(english.replace("\r\n", "\n").replace('\r', '\n')).trim();
        if (cleaned.isEmpty()) return "";
        if (cleaned.length() > 500) cleaned = cleaned.substring(0, 500).trim();

        GameTrOfflineText.MaskedText masked = keepNames
            ? GameTrOfflineText.maskProperNouns(cleaned, glossary)
            : new GameTrOfflineText.MaskedText(cleaned, java.util.Collections.emptyMap());
        String toSend = masked.text;

        String raw = null;
        Exception lastErr = null;
        try {
            raw = fetchGoogleGtx(toSend);
        } catch (Exception ex) {
            lastErr = ex;
        }
        if (raw == null || raw.trim().isEmpty()) {
            try {
                raw = fetchMyMemory(toSend);
            } catch (Exception ex) {
                lastErr = ex;
            }
        }
        if (raw == null || raw.trim().isEmpty()) {
            throw lastErr != null ? lastErr : new IllegalStateException("免费在线翻译无响应");
        }
        String restored = GameTrOfflineText.unmaskProperNouns(raw, masked.tokens);
        return clean(restored);
    }

    private String fetchGoogleGtx(String text) throws Exception {
        String q = URLEncoder.encode(text, "UTF-8");
        String url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=en&tl=zh-CN&dt=t&q=" + q;
        String body = httpGet(url, 3000, 5000);
        JSONArray root = new JSONArray(body);
        JSONArray segs = root.optJSONArray(0);
        if (segs == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < segs.length(); i++) {
            JSONArray part = segs.optJSONArray(i);
            if (part != null && !part.isNull(0)) {
                sb.append(part.optString(0, ""));
            }
        }
        return sb.toString().trim();
    }

    private String fetchMyMemory(String text) throws Exception {
        String q = URLEncoder.encode(text, "UTF-8");
        String url = "https://api.mymemory.translated.net/get?langpair=en%7Czh-CN&q=" + q;
        String body = httpGet(url, 3500, 6000);
        JSONObject root = new JSONObject(body);
        JSONObject rd = root.optJSONObject("responseData");
        if (rd == null) return "";
        return rd.optString("translatedText", "").trim();
    }

    private String httpGet(String urlStr, int connectMs, int readMs) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        activeConn = conn;
        try {
            conn.setConnectTimeout(connectMs);
            conn.setReadTimeout(readMs);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", "Mozilla/5.0");
            int status = conn.getResponseCode();
            if (status < 200 || status >= 300) {
                throw new IllegalStateException("在线兜底 HTTP " + status);
            }
            try (InputStream in = conn.getInputStream(); ByteArrayOutputStream data = new ByteArrayOutputStream()) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) != -1) data.write(buf, 0, n);
                return data.toString(StandardCharsets.UTF_8.name());
            }
        } finally {
            activeConn = null;
            conn.disconnect();
        }
    }

    private static String clean(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.startsWith("```")) {
            s = s.replaceAll("^```[a-zA-Z]*\\s*", "").replaceAll("\\s*```$", "").trim();
        }
        if (s.contains("[SILENT]") || s.equalsIgnoreCase("SILENT") || s.equalsIgnoreCase("NONE")) return "";
        if (s.length() > 420) s = s.substring(0, 419).trim() + "…";
        return s;
    }
}

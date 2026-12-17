package com.requiem.gametr;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;

/** Tier-3 low-latency online text-only translator with strict 5s connect / 10s read anti-stall timeouts. */
final class OnlineTranslator {
    private volatile HttpURLConnection activeConn;

    void cancel() {
        HttpURLConnection c = activeConn;
        if (c != null) {
            try { c.disconnect(); } catch (Exception ignored) { }
        }
    }

    String translate(String english, TrSettings settings, Map<String, String> glossary) throws Exception {
        if (english == null || english.trim().isEmpty()) return "";
        if (!settings.hasOnlineConfig()) {
            throw new IllegalStateException("请先在主页填写在线接口地址、API Key 和模型名");
        }
        String cleaned = GameTrOfflineText.fixOcrNoise(english.replace("\r\n", "\n").replace('\r', '\n'));
        String system = "游戏英译中，自动修正OCR错字和断行，选项分行。只输出自然简体中文译文，无有效英文输出[SILENT]。";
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
        String model = settings.apiModel();
        JSONArray messages = new JSONArray()
            .put(new JSONObject().put("role", "system").put("content", system))
            .put(new JSONObject().put("role", "user").put("content", cleaned));
        JSONObject body = new JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("stream", false)
            .put("temperature", 0.1)
            .put(model.startsWith("gpt-5") || model.matches("o[134].*") ? "max_completion_tokens" : "max_tokens", 200);
        if (model.startsWith("doubao-seed-") || model.startsWith("deepseek-")) {
            body.put("thinking", new JSONObject().put("type", "disabled"));
        }

        HttpURLConnection conn = (HttpURLConnection) new URL(settings.apiEndpoint()).openConnection();
        activeConn = conn;
        try {
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(10000);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Authorization", "Bearer " + settings.apiKey());
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(payload.length);
            try (OutputStream out = conn.getOutputStream()) { out.write(payload); }
            int status = conn.getResponseCode();
            if (status < 200 || status >= 300) {
                throw new IllegalStateException("在线接口返回 HTTP " + status);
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

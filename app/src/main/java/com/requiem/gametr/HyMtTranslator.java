package com.requiem.gametr;

import android.content.Context;
import android.os.SystemClock;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Dedicated offline translation engine running Tencent Hunyuan Hy-MT3-1.8B-1.25bit (STQ1_0 GGUF, ~440 MB)
 * via our NDK-compiled llama.cpp (PR #22836 ARM NEON kernel) with idle & trim release and exact error reporting.
 */
final class HyMtTranslator {
    private static final String MODEL_FILENAME = "Hy-MT3-1.8B-1.25bit.gguf";
    private static final long MIN_MODEL_BYTES = 200_000_000L;
    private static final long MIN_CUSTOM_GGUF_BYTES = 20_000_000L;
    private static final String[] DOWNLOAD_URLS = new String[] {
        "https://hf-mirror.com/AngelSlim/Hy-MT3-1.8B-1.25bit-GGUF/resolve/main/" + MODEL_FILENAME,
        "https://huggingface.co/AngelSlim/Hy-MT3-1.8B-1.25bit-GGUF/resolve/main/" + MODEL_FILENAME
    };

    private final File modelDir;
    private final File defaultModelFile;
    private final ExecutorService dlExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "xc-hymt-download");
        t.setDaemon(true);
        return t;
    });
    private final AtomicBoolean downloading = new AtomicBoolean(false);
    private volatile String status = "";
    private volatile String loadedPath = "";
    private volatile long lastUsedAt = 0L;
    private volatile long lastLoadMs = 0L;
    private volatile int lastPrefillMs = 0;
    private volatile int lastDecodeMs = 0;
    private volatile String activeDlLabel = "Hy-MT3-1.25bit";
    private long modelHandle = 0L;

    private final android.content.SharedPreferences tuning;
    private CpuTuner tuner;

    HyMtTranslator(Context context) {
        tuning = context.getSharedPreferences("decode_rates", Context.MODE_PRIVATE);
        Context appContext = context.getApplicationContext();
        this.modelDir = new File(appContext.getNoBackupFilesDir(), "gguf-models");
        this.defaultModelFile = new File(modelDir, MODEL_FILENAME);
        refreshStatus("");
    }

    File activeModelFile(String customPath) {
        if (customPath != null && !customPath.trim().isEmpty()) {
            File f = new File(customPath.trim());
            if (f.isFile() && f.length() >= MIN_CUSTOM_GGUF_BYTES) return f;
        }
        return defaultModelFile;
    }

    boolean ready(String customPath) {
        if (customPath != null && !customPath.trim().isEmpty()) {
            File f = new File(customPath.trim());
            if (f.isFile() && f.length() >= MIN_CUSTOM_GGUF_BYTES) return true;
        }
        return defaultModelFile.isFile() && defaultModelFile.length() >= MIN_MODEL_BYTES;
    }

    boolean downloading() { return downloading.get(); }
    String status() { return status; }

    void refreshStatus(String customPath) {
        if (downloading.get()) return;
        if (!XcLlamaJni.isAvailable()) {
            status = "Hy-MT3 底层库未加载：" + XcLlamaJni.getLoadError();
            return;
        }
        File f = activeModelFile(customPath);
        if (ready(customPath)) {
            long mb = f.length() / (1024L * 1024L);
            status = "Hy-MT3 已就绪：" + f.getName() + "（" + mb + " MB · STQ1_0 NEON）";
        } else {
            File part = new File(modelDir, MODEL_FILENAME + ".part");
            if (part.isFile() && part.length() > 0L) {
                long pmb = part.length() / (1024L * 1024L);
                status = "Hy-MT3 已缓存 " + pmb + " MB（点「下载 440M」可断点续传）";
            } else {
                status = "未下载 Hy-MT3-1.8B-1.25bit（约 440 MB · 支持断点续传）";
            }
        }
    }

    File presetFile(String filename) {
        return new File(modelDir, filename);
    }

    long presetPartBytes(String filename) {
        File p = new File(modelDir, filename + ".part");
        return p.isFile() ? p.length() : 0L;
    }

    boolean isPresetReady(String filename, long minBytes) {
        File f = presetFile(filename);
        return f.isFile() && f.length() >= minBytes;
    }

    void removePresetFile(String filename, Runnable onUpdate) {
        if (downloading.get()) return;
        File f = presetFile(filename);
        if (f.getAbsolutePath().equals(loadedPath)) close();
        if (f.isFile()) f.delete();
        File part = new File(modelDir, filename + ".part");
        if (part.isFile()) part.delete();
        refreshStatus("");
        if (onUpdate != null) onUpdate.run();
    }

    void startDownload(Runnable onUpdate) {
        startDownloadPreset(DOWNLOAD_URLS, MODEL_FILENAME, MIN_MODEL_BYTES, "Hy-MT3-1.25bit", onUpdate);
    }

    void startDownloadPreset(String[] urls, String filename, long minBytes, String label, Runnable onUpdate) {
        File dst = new File(modelDir, filename);
        if (dst.isFile() && dst.length() >= minBytes) {
            refreshStatus(dst.getAbsolutePath());
            if (onUpdate != null) onUpdate.run();
            return;
        }
        if (!downloading.compareAndSet(false, true)) return;
        activeDlLabel = (label == null || label.isEmpty()) ? filename : label;
        status = "正在连接镜像下载 " + activeDlLabel + "…";
        if (onUpdate != null) onUpdate.run();
        dlExecutor.execute(() -> {
            File tmp = new File(modelDir, filename + ".part");
            try {
                if (!modelDir.isDirectory()) modelDir.mkdirs();
                Exception lastErr = null;
                boolean ok = false;
                for (String urlStr : urls) {
                    try {
                        long expected = downloadFileResumable(urlStr, tmp, activeDlLabel, message -> {
                            status = message;
                            if (onUpdate != null) onUpdate.run();
                        });
                        if (tmp.isFile() && tmp.length() >= minBytes
                                && (expected <= 0L || tmp.length() == expected)) {
                            if (dst.exists()) dst.delete();
                            if (!tmp.renameTo(dst)) {
                                throw new IllegalStateException("模型文件落盘失败");
                            }
                            ok = true;
                            break;
                        }
                        if (expected > 0L && tmp.isFile() && tmp.length() > expected) {
                            tmp.delete();
                        }
                        throw new IllegalStateException("文件未下完（已下 " + (tmp.length() / (1024L * 1024L)) + " MB，可再次点击续传）");
                    } catch (Exception ex) {
                        lastErr = ex;
                        if (tmp.isFile() && tmp.length() == 0L) tmp.delete();
                    }
                }
                if (!ok) {
                    throw lastErr != null ? lastErr : new IllegalStateException("下载未完成");
                }
                downloading.set(false);
                refreshStatus(dst.getAbsolutePath());
            } catch (Exception ex) {
                downloading.set(false);
                status = activeDlLabel + " 下载失败：" + (ex.getMessage() == null ? "请检查网络或手动导入 .gguf 文件" : ex.getMessage());
            }
            if (onUpdate != null) onUpdate.run();
        });
    }

    private static long parseContentRangeTotal(String contentRange) {
        if (contentRange == null) return -1L;
        int slash = contentRange.lastIndexOf('/');
        if (slash < 0 || slash >= contentRange.length() - 1) return -1L;
        String tail = contentRange.substring(slash + 1).trim();
        if (tail.isEmpty() || "*".equals(tail)) return -1L;
        try { return Long.parseLong(tail); } catch (Exception ignored) { return -1L; }
    }

    static long downloadFileResumable(String urlStr, File target, String label, java.util.function.Consumer<String> progress) throws Exception {
        long existing = target.isFile() ? target.length() : 0L;
        URL curUrl = new URL(urlStr);
        HttpURLConnection conn = null;
        try {
            int code = -1;
            for (int hop = 0; hop < 6; hop++) {
                conn = (HttpURLConnection) curUrl.openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(30000);
                conn.setRequestProperty("User-Agent", "XC-GameTR/0.4");
                if (existing > 0L) {
                    conn.setRequestProperty("Range", "bytes=" + existing + "-");
                }
                code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    conn.disconnect();
                    conn = null;
                    if (loc == null || loc.trim().isEmpty()) throw new IllegalStateException("重定向缺少地址");
                    curUrl = new URL(curUrl, loc.trim());
                    continue;
                }
                break;
            }
            if (conn == null) throw new IllegalStateException("重定向次数过多");
            if (code == 416) {
                long total = parseContentRangeTotal(conn.getHeaderField("Content-Range"));
                if (total > 0L && existing == total) return total;
                if (target.exists()) target.delete();
                throw new IllegalStateException("续传偏移不匹配，已重置缓存，请重试");
            }
            boolean append = (code == 206 && existing > 0L);
            if (code != 200 && !append) throw new IllegalStateException("HTTP " + code);
            long total;
            long done;
            if (append) {
                long crTotal = parseContentRangeTotal(conn.getHeaderField("Content-Range"));
                long cl = conn.getContentLengthLong();
                total = crTotal > 0L ? crTotal : (cl > 0L ? existing + cl : -1L);
                done = existing;
            } else {
                total = conn.getContentLengthLong();
                done = 0L;
            }
            String prefix = (append ? "正在续传 " : "正在下载 ") + label + "：";
            long lastUi = 0L;
            try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(target, append)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                    done += n;
                    long now = System.currentTimeMillis();
                    if (now - lastUi >= 350) {
                        lastUi = now;
                        String message;
                        long mb = done / (1024L * 1024L);
                        if (total > 0) {
                            int pct = (int) Math.min(100, (done * 100L) / total);
                            message = prefix + mb + " MB / " + (total / (1024L * 1024L)) + " MB（" + pct + "%）";
                        } else {
                            message = prefix + mb + " MB…";
                        }
                        progress.accept(message);
                    }
                }
            }
            return total;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    void remove(String customPath, Runnable onUpdate) {
        if (downloading.get()) return;
        close();
        if (defaultModelFile.isFile()) defaultModelFile.delete();
        // Also clean up legacy 1.3 GB Q4 file if present
        File oldQ4 = new File(modelDir, "Hy-MT3-1.8B-Q4_K_M.gguf");
        if (oldQ4.isFile()) oldQ4.delete();
        File part = new File(modelDir, MODEL_FILENAME + ".part");
        if (part.isFile()) part.delete();
        refreshStatus(customPath);
        if (onUpdate != null) onUpdate.run();
    }

    synchronized void releaseIfIdle(long idleMs) {
        if (modelHandle != 0L && lastUsedAt > 0 && SystemClock.uptimeMillis() - lastUsedAt >= idleMs) {
            close();
        }
    }

    synchronized void close() {
        if (modelHandle != 0L) {
            try {
                XcLlamaJni.nativeReleaseModel(modelHandle);
            } catch (Throwable ignored) { }
            modelHandle = 0L;
            loadedPath = "";
            lastUsedAt = 0L;
        }
    }

    private synchronized long ensureModel(String customPath) {
        if (!XcLlamaJni.isAvailable()) {
            throw new IllegalStateException("底层库未加载：" + XcLlamaJni.getLoadError());
        }
        File f = activeModelFile(customPath);
        if (!f.isFile() || f.length() < MIN_CUSTOM_GGUF_BYTES) {
            throw new IllegalStateException("请先下载或导入 .gguf 模型");
        }
        String path = f.getAbsolutePath();
        if (modelHandle != 0L && path.equals(loadedPath)) {
            lastLoadMs = 0L;
            return modelHandle;
        }
        close();
        int cores = Runtime.getRuntime().availableProcessors();
        tuner = new CpuTuner(tuning, path + "/" + f.lastModified(), cores);
        int threads = tuner.select();
        long tLoad = SystemClock.uptimeMillis();
        long handle = XcLlamaJni.nativeLoadModel(path, 768, threads);
        if (handle == 0L) {
            String detail = "";
            try { detail = XcLlamaJni.nativeGetLastError(); } catch (Throwable ignored) { }
            if (detail != null) detail = detail.trim();
            long mb = f.length() / (1024L * 1024L);
            throw new IllegalStateException(
                "GGUF 加载失败（" + mb + "MB）" + (detail == null || detail.isEmpty() ? "：无底层日志" : "：" + detail)
            );
        }
        lastLoadMs = Math.max(0L, SystemClock.uptimeMillis() - tLoad);
        modelHandle = handle;
        loadedPath = path;
        lastUsedAt = SystemClock.uptimeMillis();
        return modelHandle;
    }

    /** Quick self-test runnable from the dashboard without launching a game. */
    void runSelfTest(String customPath, java.util.function.Consumer<String> onResult) {
        dlExecutor.execute(() -> {
            long t0 = SystemClock.uptimeMillis();
            try {
                String res = translate("Hello Aerith, let's go.", customPath, java.util.Collections.emptyMap(), true);
                long totalMs = Math.max(0L, SystemClock.uptimeMillis() - t0);
                long loadMs = Math.min(totalMs, lastLoadMs);
                long inferMs = Math.max(0L, totalMs - loadMs);
                String timing = "加载 " + loadMs + " ms + 推理 " + inferMs + " ms";
                if (lastPrefillMs > 0 || lastDecodeMs > 0) {
                    timing += " | prefill " + lastPrefillMs + " / decode " + lastDecodeMs;
                }
                onResult.accept("测试成功（" + timing + "）：" + (res.isEmpty() ? "[空输出]" : res));
            } catch (Throwable t) {
                onResult.accept("测试失败：" + (t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage()));
            }
        });
    }

    synchronized String translate(
            String english, String customPath, Map<String, String> glossary, boolean preserveProperNouns) throws Exception {
        return translate(english, customPath, glossary, preserveProperNouns, null);
    }

    synchronized String translate(
            String english, String customPath, Map<String, String> glossary, boolean preserveProperNouns,
            TranslationRun run) throws Exception {
        if (english == null || english.trim().isEmpty()) return "";
        String cleaned = GameTrOfflineText.fixOcrNoise(english.replace("\r\n", "\n").replace('\r', '\n')).trim();
        if (cleaned.length() > 600) cleaned = cleaned.substring(0, 600).trim();
        String instant = lookupAllInstant(cleaned, glossary);
        if (instant != null) return instant;

        Map<String, String> effectiveGlossary =
            GameTrOfflineText.buildEffectiveGlossary(cleaned, glossary, preserveProperNouns);
        String userPrompt = buildHyMtPrompt(cleaned, effectiveGlossary);
        String formatted = formatPrompt(activeModelFile(customPath).getName(), userPrompt);

        int maxTokens = Math.max(64, Math.min(200, cleaned.length() + 32));
        long handle = ensureModel(customPath);
        if (run != null && !run.current.getAsBoolean()) return "";
        lastUsedAt = SystemClock.uptimeMillis();
        int threads = tuner.select();
        String json = XcLlamaJni.nativeComplete(handle, formatted, maxTokens, threads, run);
        lastUsedAt = SystemClock.uptimeMillis();

        if (json == null || json.trim().isEmpty()) return "";
        JSONObject obj = new JSONObject(json);
        String err = obj.optString("error", "");
        if (err != null && !err.isEmpty()) {
            throw new IllegalStateException("Hy-MT3 推理异常：" + err);
        }
        lastPrefillMs = obj.optInt("promptEvalTimeMs", 0);
        lastDecodeMs = obj.optInt("generateTimeMs", 0);
        int tokens = obj.optInt("tokensGenerated", 0);
        boolean incomplete = obj.optBoolean("incomplete", false);
        if (!incomplete) tuner.record(threads, tokens, lastDecodeMs);
        if (run != null) {
            run.incomplete = incomplete;
            run.threads = threads;
            run.loadMs = lastLoadMs;
            run.prefillMs = lastPrefillMs;
            run.decodeMs = lastDecodeMs;
            run.generated = tokens;
        }
        String raw = obj.optString("text", "");
        return cleanHyMtOutput(raw);
    }

    static String formatPrompt(String filename, String userPrompt) {
        String lower = filename.toLowerCase(Locale.ROOT);
        if (lower.contains("qwen") || lower.contains("sakura")) {
            String system = lower.contains("sakura")
                ? "你是轻小说翻译家，将日文翻译成简体中文，只输出译文。"
                : "你是游戏翻译助手，只输出简体中文译文。";
            return "<|im_start|>system\n" + system + "<|im_end|>\n<|im_start|>user\n"
                + userPrompt + "<|im_end|>\n<|im_start|>assistant\n";
        }
        return "<｜hy_begin▁of▁sentence｜><｜hy_User｜>" + userPrompt + "<｜hy_Assistant｜>";
    }

    /** Official Tencent Hy-MT3 terminology + translation prompt format. */
    static String buildHyMtPrompt(String cleaned, Map<String, String> effectiveGlossary) {
        StringBuilder terms = new StringBuilder();
        if (effectiveGlossary != null && !effectiveGlossary.isEmpty()) {
            String lowerAll = cleaned.toLowerCase(Locale.ROOT);
            int count = 0;
            for (Map.Entry<String, String> e : effectiveGlossary.entrySet()) {
                String k = e.getKey();
                String v = e.getValue();
                if (k == null || v == null || k.isEmpty() || v.isEmpty()) continue;
                if (lowerAll.contains(k.toLowerCase(Locale.ROOT))) {
                    terms.append(k).append(" 翻译成 ").append(v).append('\n');
                    count++;
                    if (count >= 12) break;
                }
            }
        }
        StringBuilder prompt = new StringBuilder();
        if (terms.length() > 0) {
            prompt.append("参考下面的翻译：\n");
            prompt.append(terms);
            prompt.append('\n');
        }
        prompt.append("将以下文本翻译为中文，只输出译文：\n");
        prompt.append(cleaned);
        return prompt.toString();
    }

    /** Cleans Hy-MT3 output without discarding the whole translation if a prompt line was echoed. */
    static String cleanHyMtOutput(String raw) {
        if (raw == null || raw.trim().isEmpty()) return "";
        String s = raw
            .replace("<｜hy_place▁holder▁no▁2｜>", "")
            .replace("<｜hy_begin▁of▁sentence｜>", "")
            .replace("<｜hy_User｜>", "")
            .replace("<｜hy_Assistant｜>", "")
            .replace("\\r\\n", "\n")
            .replace("\\n", "\n")
            .replace("\\t", " ")
            .trim();
        if (GameTrOfflineText.isPromptLeak(s)) {
            StringBuilder kept = new StringBuilder();
            for (String line : s.replace("\r\n", "\n").replace('\r', '\n').split("\n")) {
                String t = line.trim();
                if (t.isEmpty() || GameTrOfflineText.isPromptLeak(t)) continue;
                if (kept.length() > 0) kept.append('\n');
                kept.append(t);
            }
            s = kept.toString().trim();
        }
        return GameTrOfflineText.cleanLlmOutput(s);
    }

    static String lookupAllInstant(String text, Map<String, String> glossary) {
        StringBuilder out = new StringBuilder();
        for (String raw : text.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            String hit = glossary != null ? glossary.get(line.toLowerCase(Locale.ROOT)) : null;
            if (hit == null) hit = GameTrOfflineText.lookupUiTerm(line);
            if (hit == null) return null;
            if (out.length() > 0) out.append('\n');
            out.append(hit);
        }
        return out.length() == 0 ? null : out.toString();
    }
}

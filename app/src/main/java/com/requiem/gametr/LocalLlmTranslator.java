package com.requiem.gametr;

import android.content.Context;
import android.os.SystemClock;
import com.google.mediapipe.tasks.genai.llminference.LlmInference;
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
 * Tier-2 high-accuracy on-device offline LLM translator backed by MediaPipe GenAI (tasks-genai 0.10.35)
 * running Qwen2.5-1.5B-Instruct Q8 (.task, ~1.5 GB) with backward-compatible fallback to existing 0.5B.
 */
final class LocalLlmTranslator {
    private static final String MODEL_FILENAME = "Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv1280.task";
    private static final String LEGACY_MODEL_FILENAME = "Qwen2.5-0.5B-Instruct_multi-prefill-seq_q8_ekv1280.task";
    private static final long MIN_15B_BYTES = 1_000_000_000L;
    private static final long MIN_ANY_MODEL_BYTES = 20_000_000L;
    private static final String[] DOWNLOAD_URLS = new String[] {
        "https://hf-mirror.com/litert-community/Qwen2.5-1.5B-Instruct/resolve/main/" + MODEL_FILENAME,
        "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct/resolve/main/" + MODEL_FILENAME
    };

    private final Context appContext;
    private final File modelDir;
    private final File defaultModelFile;
    private final File legacyModelFile;
    private final ExecutorService dlExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "xc-qwen-download");
        t.setDaemon(true);
        return t;
    });
    private final AtomicBoolean downloading = new AtomicBoolean(false);
    private volatile String status = "";
    private volatile String loadedPath = "";
    private volatile long lastUsedAt = 0L;
    private volatile long lastLoadMs = 0L;
    private volatile String backendLabel = "CPU";
    private LlmInference engine;

    LocalLlmTranslator(Context context) {
        this.appContext = context.getApplicationContext();
        this.modelDir = new File(appContext.getNoBackupFilesDir(), "litert-models");
        this.defaultModelFile = new File(modelDir, MODEL_FILENAME);
        this.legacyModelFile = new File(modelDir, LEGACY_MODEL_FILENAME);
        refreshStatus("");
    }

    static boolean usesLegacyFile(File root) {
        File dir = new File(root, "litert-models");
        return new File(dir, MODEL_FILENAME).length() < MIN_15B_BYTES
            && new File(dir, LEGACY_MODEL_FILENAME).length() > MIN_ANY_MODEL_BYTES;
    }

    File activeModelFile(String customPath) {
        if (customPath != null && !customPath.trim().isEmpty()) {
            File f = new File(customPath.trim());
            if (f.isFile() && f.length() > MIN_ANY_MODEL_BYTES) return f;
        }
        if (defaultModelFile.isFile() && defaultModelFile.length() >= MIN_15B_BYTES) {
            return defaultModelFile;
        }
        if (legacyModelFile.isFile() && legacyModelFile.length() > MIN_ANY_MODEL_BYTES) {
            return legacyModelFile;
        }
        return defaultModelFile;
    }

    boolean ready(String customPath) {
        File f = activeModelFile(customPath);
        return f.isFile() && f.length() > MIN_ANY_MODEL_BYTES;
    }

    boolean hasDefault15B() {
        return defaultModelFile.isFile() && defaultModelFile.length() >= MIN_15B_BYTES;
    }

    boolean downloading() { return downloading.get(); }
    String status() { return status; }

    void refreshStatus(String customPath) {
        if (downloading.get()) return;
        File f = activeModelFile(customPath);
        if (f.isFile() && f.length() > MIN_ANY_MODEL_BYTES) {
            long mb = f.length() / (1024L * 1024L);
            if (f.equals(defaultModelFile)) {
                status = "Qwen2.5-1.5B 已就绪：" + f.getName() + "（" + mb + " MB · 离线精翻）";
            } else if (f.equals(legacyModelFile)) {
                status = "当前使用旧版 0.5B（" + mb + " MB），点「下载 1.5B」可升级更高精度";
            } else {
                status = "Qwen2.5 已就绪：" + f.getName() + "（" + mb + " MB · 自定义）";
            }
        } else {
            File part = new File(modelDir, MODEL_FILENAME + ".part");
            if (part.isFile() && part.length() > 0L) {
                long pmb = part.length() / (1024L * 1024L);
                status = "Qwen2.5-1.5B 已缓存 " + pmb + " MB（点「下载 1.5B」可断点续传）";
            } else {
                status = "未下载 Qwen2.5-1.5B 精翻模型（约 1.5 GB · 支持断点续传）";
            }
        }
    }

    void startDownload(Runnable onUpdate) {
        if (hasDefault15B()) {
            refreshStatus("");
            if (onUpdate != null) onUpdate.run();
            return;
        }
        if (!downloading.compareAndSet(false, true)) return;
        status = "正在连接镜像下载 Qwen2.5-1.5B（约 1.5 GB）…";
        if (onUpdate != null) onUpdate.run();
        dlExecutor.execute(() -> {
            File tmp = new File(modelDir, MODEL_FILENAME + ".part");
            try {
                if (!modelDir.isDirectory()) modelDir.mkdirs();
                Exception lastErr = null;
                boolean ok = false;
                for (String urlStr : DOWNLOAD_URLS) {
                    try {
                        long expected = downloadFileResumable(urlStr, tmp, onUpdate);
                        if (tmp.isFile() && tmp.length() >= MIN_15B_BYTES
                                && (expected <= 0L || tmp.length() == expected)) {
                            close();
                            if (defaultModelFile.exists()) defaultModelFile.delete();
                            if (!tmp.renameTo(defaultModelFile)) {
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
                        // Keep .part file for HTTP Range resume unless it is empty.
                        if (tmp.isFile() && tmp.length() == 0L) tmp.delete();
                    }
                }
                if (!ok) {
                    throw lastErr != null ? lastErr : new IllegalStateException("下载未完成");
                }
                downloading.set(false);
                refreshStatus("");
            } catch (Exception ex) {
                downloading.set(false);
                status = "Qwen2.5-1.5B 下载失败：" + (ex.getMessage() == null ? "请检查网络或手动导入 .task 文件" : ex.getMessage());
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

    private long downloadFileResumable(String urlStr, File target, Runnable onUpdate) throws Exception {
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
            String prefix = append ? "正在续传 Qwen2.5-1.5B：" : "正在下载 Qwen2.5-1.5B：";
            long lastUi = 0L;
            try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(target, append)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                    done += n;
                    long now = System.currentTimeMillis();
                    if (now - lastUi >= 400) {
                        lastUi = now;
                        long mb = done / (1024L * 1024L);
                        if (total > 0) {
                            int pct = (int) Math.min(100, (done * 100L) / total);
                            status = prefix + mb + " MB / " + (total / (1024L * 1024L)) + " MB（" + pct + "%）";
                        } else {
                            status = prefix + mb + " MB…";
                        }
                        if (onUpdate != null) onUpdate.run();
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
        File part = new File(modelDir, MODEL_FILENAME + ".part");
        if (part.isFile()) part.delete();
        refreshStatus(customPath);
        if (onUpdate != null) onUpdate.run();
    }

    synchronized void releaseIfIdle(long idleMs) {
        if (engine != null && lastUsedAt > 0 && SystemClock.uptimeMillis() - lastUsedAt >= idleMs) {
            close();
        }
    }

    synchronized void close() {
        if (engine != null) {
            try { engine.close(); } catch (Exception ignored) { }
            engine = null;
            loadedPath = "";
            lastUsedAt = 0L;
        }
    }

    /** Tries GPU backend first for faster inference, falling back automatically to CPU if unsupported. */
    private synchronized LlmInference ensureEngine(String customPath) {
        File f = activeModelFile(customPath);
        if (!f.isFile() || f.length() <= MIN_ANY_MODEL_BYTES) {
            throw new IllegalStateException("请先下载或导入 Qwen2.5 (.task) 模型");
        }
        String path = f.getAbsolutePath();
        if (engine != null && path.equals(loadedPath)) {
            lastLoadMs = 0L;
            return engine;
        }
        close();
        long tLoad = SystemClock.uptimeMillis();
        try {
            LlmInference.LlmInferenceOptions gpuOpts = LlmInference.LlmInferenceOptions.builder()
                .setModelPath(path)
                .setMaxTokens(256)
                .setPreferredBackend(LlmInference.Backend.GPU)
                .build();
            engine = LlmInference.createFromOptions(appContext, gpuOpts);
            backendLabel = "GPU";
        } catch (Throwable ignored) {
            LlmInference.LlmInferenceOptions cpuOpts = LlmInference.LlmInferenceOptions.builder()
                .setModelPath(path)
                .setMaxTokens(256)
                .setPreferredBackend(LlmInference.Backend.CPU)
                .build();
            engine = LlmInference.createFromOptions(appContext, cpuOpts);
            backendLabel = "CPU";
        }
        lastLoadMs = Math.max(0L, SystemClock.uptimeMillis() - tLoad);
        loadedPath = path;
        lastUsedAt = SystemClock.uptimeMillis();
        return engine;
    }

    void runSelfTest(String customPath, java.util.function.Consumer<String> onResult) {
        dlExecutor.execute(() -> {
            long t0 = SystemClock.uptimeMillis();
            try {
                String res = translate("Hello Aerith, let's go.", customPath, java.util.Collections.emptyMap(), true);
                long totalMs = Math.max(0L, SystemClock.uptimeMillis() - t0);
                long loadMs = Math.min(totalMs, lastLoadMs);
                long inferMs = Math.max(0L, totalMs - loadMs);
                onResult.accept("测试成功 [" + backendLabel + "]（加载 " + loadMs + " ms + 推理 " + inferMs + " ms）："
                    + (res == null || res.isEmpty() ? "[空输出]" : res));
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
        String cleaned = GameTrOfflineText.fixOcrNoise(english.replace("\r\n", "\n").replace('\r', '\n'));
        String instant = lookupAllInstant(cleaned, glossary);
        if (instant != null) return instant;

        Map<String, String> effectiveGlossary =
            GameTrOfflineText.buildEffectiveGlossary(cleaned, glossary, preserveProperNouns);
        StringBuilder glossaryHint = new StringBuilder();
        if (!effectiveGlossary.isEmpty()) {
            String lowerAll = cleaned.toLowerCase(Locale.ROOT);
            for (Map.Entry<String, String> e : effectiveGlossary.entrySet()) {
                if (lowerAll.contains(e.getKey().toLowerCase(Locale.ROOT))) {
                    if (glossaryHint.length() == 0) glossaryHint.append("术语参考：");
                    else glossaryHint.append("；");
                    glossaryHint.append(e.getKey()).append("=").append(e.getValue());
                }
            }
        }

        StringBuilder userMsg = new StringBuilder("将以下游戏英文译为简体中文，仅输出译文：\n");
        if (glossaryHint.length() > 0) userMsg.append(glossaryHint).append('\n');
        userMsg.append(cleaned);
        String prompt = "<|im_start|>user\n" + userMsg + "<|im_end|>\n<|im_start|>assistant\n";
        long loadStart = SystemClock.uptimeMillis();
        LlmInference llm = ensureEngine(customPath);
        if (run != null) {
            run.loadMs = SystemClock.uptimeMillis() - loadStart;
            run.backend = backendLabel;
            if (!run.current.getAsBoolean()) return "";
        }
        lastUsedAt = SystemClock.uptimeMillis();
        String raw;
        if (run != null && (run.stream || run.timing)) {
            StringBuilder partial = new StringBuilder();
            raw = llm.generateResponseAsync(prompt, (chunk, done) -> {
                partial.append(chunk);
                run.update(cleanOutput(partial.toString()));
            }).get();
        } else {
            raw = llm.generateResponse(prompt);
        }
        lastUsedAt = SystemClock.uptimeMillis();
        return cleanOutput(raw);
    }

    private static String lookupAllInstant(String text, Map<String, String> glossary) {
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

    private static String cleanOutput(String raw) {
        return GameTrOfflineText.cleanLlmOutput(raw);
    }
}

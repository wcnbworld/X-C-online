package com.requiem.gametr;

import android.content.Context;
import android.os.SystemClock;
import dev.ffmpegkit.llama.LlamaJNI;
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
 * Dedicated offline translation engine running Tencent Hunyuan Hy-MT3-1.8B (GGUF Q4_K_M, ~1.3 GB)
 * via prebuilt llama.cpp JNI (dev.ffmpegkit-maintained:llama-android) on CPU/NEON with idle & trim release.
 */
final class HyMtTranslator {
    private static final String MODEL_FILENAME = "Hy-MT3-1.8B-Q4_K_M.gguf";
    private static final long MIN_MODEL_BYTES = 200_000_000L;
    private static final String[] DOWNLOAD_URLS = new String[] {
        "https://hf-mirror.com/tencent/Hy-MT3-1.8B-GGUF/resolve/main/" + MODEL_FILENAME,
        "https://huggingface.co/tencent/Hy-MT3-1.8B-GGUF/resolve/main/" + MODEL_FILENAME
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
    private long modelHandle = 0L;

    HyMtTranslator(Context context) {
        Context appContext = context.getApplicationContext();
        this.modelDir = new File(appContext.getNoBackupFilesDir(), "gguf-models");
        this.defaultModelFile = new File(modelDir, MODEL_FILENAME);
        refreshStatus("");
    }

    File activeModelFile(String customPath) {
        if (customPath != null && !customPath.trim().isEmpty()) {
            File f = new File(customPath.trim());
            if (f.isFile() && f.length() >= MIN_MODEL_BYTES) return f;
        }
        return defaultModelFile;
    }

    boolean ready(String customPath) {
        File f = activeModelFile(customPath);
        return f.isFile() && f.length() >= MIN_MODEL_BYTES;
    }

    boolean downloading() { return downloading.get(); }
    String status() { return status; }

    void refreshStatus(String customPath) {
        if (downloading.get()) return;
        File f = activeModelFile(customPath);
        if (f.isFile() && f.length() >= MIN_MODEL_BYTES) {
            long mb = f.length() / (1024L * 1024L);
            status = "Hy-MT3 专精模型已就绪：" + f.getName() + "（" + mb + " MB · CPU NEON 闲置释放）";
        } else {
            status = "未下载腾讯混元 Hy-MT3-1.8B（约 1.3 GB · 专用翻译/原生术语与人名锁定）";
        }
    }

    void startDownload(Runnable onUpdate) {
        if (ready("")) {
            refreshStatus("");
            if (onUpdate != null) onUpdate.run();
            return;
        }
        if (!downloading.compareAndSet(false, true)) return;
        status = "正在连接镜像下载 Hy-MT3-1.8B（约 1.3 GB）…";
        if (onUpdate != null) onUpdate.run();
        dlExecutor.execute(() -> {
            File tmp = new File(modelDir, MODEL_FILENAME + ".part");
            try {
                if (!modelDir.isDirectory()) modelDir.mkdirs();
                Exception lastErr = null;
                boolean ok = false;
                for (String urlStr : DOWNLOAD_URLS) {
                    try {
                        downloadFile(urlStr, tmp, onUpdate);
                        if (tmp.isFile() && tmp.length() >= MIN_MODEL_BYTES) {
                            if (defaultModelFile.exists()) defaultModelFile.delete();
                            if (!tmp.renameTo(defaultModelFile)) {
                                throw new IllegalStateException("模型文件落盘失败");
                            }
                            ok = true;
                            break;
                        }
                    } catch (Exception ex) {
                        lastErr = ex;
                        if (tmp.exists()) tmp.delete();
                    }
                }
                if (!ok) {
                    throw lastErr != null ? lastErr : new IllegalStateException("下载未完成");
                }
                downloading.set(false);
                refreshStatus("");
            } catch (Exception ex) {
                downloading.set(false);
                status = "Hy-MT3 下载失败：" + (ex.getMessage() == null ? "请检查网络或手动导入 .gguf 文件" : ex.getMessage());
            }
            if (onUpdate != null) onUpdate.run();
        });
    }

    private void downloadFile(String urlStr, File target, Runnable onUpdate) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setInstanceFollowRedirects(true);
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        conn.setRequestProperty("User-Agent", "XC-GameTR/0.2");
        try {
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) throw new IllegalStateException("HTTP " + code);
            long total = conn.getContentLengthLong();
            long done = 0;
            long lastUi = 0;
            try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(target)) {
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
                            status = "正在下载 Hy-MT3-1.8B：" + mb + " MB / " + (total / (1024L * 1024L)) + " MB（" + pct + "%）";
                        } else {
                            status = "正在下载 Hy-MT3-1.8B：" + mb + " MB…";
                        }
                        if (onUpdate != null) onUpdate.run();
                    }
                }
            }
        } finally {
            conn.disconnect();
        }
    }

    void remove(String customPath, Runnable onUpdate) {
        if (downloading.get()) return;
        close();
        if (defaultModelFile.isFile()) defaultModelFile.delete();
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
                LlamaJNI.INSTANCE.nativeReleaseModel(modelHandle);
            } catch (Throwable ignored) { }
            modelHandle = 0L;
            loadedPath = "";
            lastUsedAt = 0L;
        }
    }

    private synchronized long ensureModel(String customPath) {
        File f = activeModelFile(customPath);
        if (!f.isFile() || f.length() < MIN_MODEL_BYTES) {
            throw new IllegalStateException("请先下载或导入 Hy-MT3-1.8B (.gguf) 模型");
        }
        String path = f.getAbsolutePath();
        if (modelHandle != 0L && path.equals(loadedPath)) return modelHandle;
        close();
        int cores = Runtime.getRuntime().availableProcessors();
        int threads = Math.max(2, Math.min(4, cores / 2));
        long handle = LlamaJNI.INSTANCE.nativeLoadModel(path, 512, threads, 0);
        if (handle <= 0L) {
            throw new IllegalStateException("Hy-MT3 模型加载失败，请确认 .gguf 文件完整");
        }
        modelHandle = handle;
        loadedPath = path;
        lastUsedAt = SystemClock.uptimeMillis();
        return modelHandle;
    }

    synchronized String translate(
            String english, String customPath, Map<String, String> glossary, boolean preserveProperNouns) throws Exception {
        if (english == null || english.trim().isEmpty()) return "";
        String cleaned = GameTrOfflineText.fixOcrNoise(english.replace("\r\n", "\n").replace('\r', '\n'));
        String instant = lookupAllInstant(cleaned, glossary);
        if (instant != null) return instant;

        Map<String, String> effectiveGlossary =
            GameTrOfflineText.buildEffectiveGlossary(cleaned, glossary, preserveProperNouns);
        String prompt = buildHyMtPrompt(cleaned, effectiveGlossary);

        long handle = ensureModel(customPath);
        lastUsedAt = SystemClock.uptimeMillis();
        String json = LlamaJNI.INSTANCE.nativeComplete(handle, prompt, "", 192, 0.1f, 0.9f, 20, -1);
        lastUsedAt = SystemClock.uptimeMillis();

        if (json == null || json.trim().isEmpty()) return "";
        JSONObject obj = new JSONObject(json);
        String err = obj.optString("error", "");
        if (err != null && !err.isEmpty()) {
            throw new IllegalStateException("Hy-MT3 推理异常：" + err);
        }
        String raw = obj.optString("text", "");
        return GameTrOfflineText.cleanLlmOutput(raw);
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
        prompt.append("将以下文本翻译为中文，注意只需要输出翻译后的结果，不要额外解释：\n");
        prompt.append(cleaned);
        return prompt.toString();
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
}

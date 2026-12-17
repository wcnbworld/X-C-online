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
 * running Qwen2.5-0.5B-Instruct Q8 (.task, ~500 MB) on memory-safe CPU backend with idle/low-memory release.
 */
final class LocalLlmTranslator {
    private static final String MODEL_FILENAME = "Qwen2.5-0.5B-Instruct_multi-prefill-seq_q8_ekv1280.task";
    private static final String[] DOWNLOAD_URLS = new String[] {
        "https://hf-mirror.com/litert-community/Qwen2.5-0.5B-Instruct/resolve/main/" + MODEL_FILENAME,
        "https://huggingface.co/litert-community/Qwen2.5-0.5B-Instruct/resolve/main/" + MODEL_FILENAME
    };

    private final Context appContext;
    private final File modelDir;
    private final File defaultModelFile;
    private final ExecutorService dlExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "xc-qwen-download");
        t.setDaemon(true);
        return t;
    });
    private final AtomicBoolean downloading = new AtomicBoolean(false);
    private volatile String status = "";
    private volatile String loadedPath = "";
    private volatile long lastUsedAt = 0L;
    private LlmInference engine;

    LocalLlmTranslator(Context context) {
        this.appContext = context.getApplicationContext();
        this.modelDir = new File(appContext.getNoBackupFilesDir(), "litert-models");
        this.defaultModelFile = new File(modelDir, MODEL_FILENAME);
        refreshStatus("");
    }

    File activeModelFile(String customPath) {
        if (customPath != null && !customPath.trim().isEmpty()) {
            File f = new File(customPath.trim());
            if (f.isFile() && f.length() > 50_000_000L) return f;
        }
        return defaultModelFile;
    }

    boolean ready(String customPath) {
        File f = activeModelFile(customPath);
        return f.isFile() && f.length() > 50_000_000L;
    }

    boolean downloading() { return downloading.get(); }
    String status() { return status; }

    void refreshStatus(String customPath) {
        if (downloading.get()) return;
        File f = activeModelFile(customPath);
        if (f.isFile() && f.length() > 50_000_000L) {
            long mb = f.length() / (1024L * 1024L);
            status = "高精离线模型已就绪：" + f.getName() + "（" + mb + " MB · 低内存 CPU 模式）";
        } else {
            status = "未下载 Qwen2.5-0.5B 高精离线模型（约 500 MB · 懂游戏语境与OCR纠错）";
        }
    }

    void startDownload(Runnable onUpdate) {
        if (ready("")) {
            refreshStatus("");
            if (onUpdate != null) onUpdate.run();
            return;
        }
        if (!downloading.compareAndSet(false, true)) return;
        status = "正在连接镜像下载 Qwen2.5-0.5B（约 500 MB）…";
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
                        if (tmp.isFile() && tmp.length() > 50_000_000L) {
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
                status = "高精模型下载失败：" + (ex.getMessage() == null ? "请检查网络或手动导入 .task 文件" : ex.getMessage());
            }
            if (onUpdate != null) onUpdate.run();
        });
    }

    private void downloadFile(String urlStr, File target, Runnable onUpdate) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setInstanceFollowRedirects(true);
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        conn.setRequestProperty("User-Agent", "XC-GameTR/0.1");
        try {
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) throw new IllegalStateException("HTTP " + code);
            long total = conn.getContentLengthLong();
            long done = 0;
            long lastUi = 0;
            try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(target)) {
                byte[] buf = new byte[32768];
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
                            status = "正在下载 Qwen2.5-0.5B：" + mb + " MB / " + (total / (1024L * 1024L)) + " MB（" + pct + "%）";
                        } else {
                            status = "正在下载 Qwen2.5-0.5B：" + mb + " MB…";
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

    /** Uses CPU backend with compact maxTokens (160) to avoid GPU shader/VRAM spikes and LMK kills in games. */
    private synchronized LlmInference ensureEngine(String customPath) {
        File f = activeModelFile(customPath);
        if (!f.isFile() || f.length() < 50_000_000L) {
            throw new IllegalStateException("请先下载或导入 Qwen2.5-0.5B (.task) 高精离线模型");
        }
        String path = f.getAbsolutePath();
        if (engine != null && path.equals(loadedPath)) return engine;
        close();
        LlmInference.LlmInferenceOptions cpuOpts = LlmInference.LlmInferenceOptions.builder()
            .setModelPath(path)
            .setMaxTokens(160)
            .setPreferredBackend(LlmInference.Backend.CPU)
            .build();
        engine = LlmInference.createFromOptions(appContext, cpuOpts);
        loadedPath = path;
        lastUsedAt = SystemClock.uptimeMillis();
        return engine;
    }

    synchronized String translate(String english, String customPath, Map<String, String> glossary) {
        if (english == null || english.trim().isEmpty()) return "";
        String cleaned = GameTrOfflineText.fixOcrNoise(english.replace("\r\n", "\n").replace('\r', '\n'));
        String instant = lookupAllInstant(cleaned, glossary);
        if (instant != null) return instant;

        StringBuilder glossaryHint = new StringBuilder();
        if (glossary != null && !glossary.isEmpty()) {
            String lowerAll = cleaned.toLowerCase(Locale.ROOT);
            for (Map.Entry<String, String> e : glossary.entrySet()) {
                if (lowerAll.contains(e.getKey())) {
                    if (glossaryHint.length() == 0) glossaryHint.append("术语参考：");
                    else glossaryHint.append("；");
                    glossaryHint.append(e.getKey()).append("=").append(e.getValue());
                }
            }
        }

        String system = "你是游戏英译中翻译器。自动修正OCR错字和断行，保留菜单选项分行，只输出自然简体中文译文，不要解释。";
        if (glossaryHint.length() > 0) system = system + glossaryHint;
        String prompt = "<|im_start|>system\n" + system + "<|im_end|>\n<|im_start|>user\n" + cleaned + "<|im_end|>\n<|im_start|>assistant\n";
        LlmInference llm = ensureEngine(customPath);
        lastUsedAt = SystemClock.uptimeMillis();
        String raw = llm.generateResponse(prompt);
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
        if (raw == null) return "";
        String s = raw.replace("<|im_end|>", "").replace("<|endoftext|>", "").trim();
        if (s.startsWith("```")) {
            s = s.replaceAll("^```[a-zA-Z]*\\s*", "").replaceAll("\\s*```$", "").trim();
        }
        if (s.length() > 420) s = s.substring(0, 419).trim() + "…";
        return s;
    }
}

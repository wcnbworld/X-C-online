package com.requiem.gametr;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.common.model.DownloadConditions;
import com.google.mlkit.common.model.RemoteModelManager;
import com.google.mlkit.nl.translate.TranslateLanguage;
import com.google.mlkit.nl.translate.TranslateRemoteModel;
import com.google.mlkit.nl.translate.Translation;
import com.google.mlkit.nl.translate.Translator;
import com.google.mlkit.nl.translate.TranslatorOptions;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Tier-1 fast offline translator backed by Google ML Kit Translate (~30 MB, ~30-80 ms/sentence). */
final class MlKitTranslator {
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "xc-mlkit-model");
        t.setDaemon(true);
        return t;
    });
    private final AtomicBoolean downloading = new AtomicBoolean(false);
    private volatile boolean modelReady = false;
    private volatile String status = "正在检查 ML Kit 极速离线包…";
    private Translator translator;

    MlKitTranslator() {
        executor.execute(this::checkDownloadedSync);
    }

    boolean ready() { return modelReady; }
    boolean downloading() { return downloading.get(); }
    String status() { return status; }

    private boolean checkDownloadedSync() {
        try {
            RemoteModelManager manager = RemoteModelManager.getInstance();
            TranslateRemoteModel zhModel = new TranslateRemoteModel.Builder(TranslateLanguage.CHINESE).build();
            boolean ok = Boolean.TRUE.equals(Tasks.await(manager.isModelDownloaded(zhModel), 5, TimeUnit.SECONDS));
            modelReady = ok;
            if (!downloading.get()) {
                status = ok ? "ML Kit 已就绪（约 30 MB · 30–80 ms）" : "未下载 ML Kit 离线包（约 30 MB）";
            }
            return ok;
        } catch (Exception ex) {
            if (!downloading.get()) {
                status = modelReady ? "ML Kit 已就绪（约 30 MB）" : "未下载 ML Kit 离线包（约 30 MB）";
            }
            return modelReady;
        }
    }

    void startDownload(Runnable onUpdate) {
        if (modelReady) {
            status = "ML Kit 已就绪（约 30 MB · 30–80 ms）";
            if (onUpdate != null) onUpdate.run();
            return;
        }
        if (!downloading.compareAndSet(false, true)) return;
        status = "正在下载 ML Kit 离线包（约 30 MB）…";
        if (onUpdate != null) onUpdate.run();
        executor.execute(() -> {
            try {
                Translator client = ensureClient();
                Tasks.await(client.downloadModelIfNeeded(new DownloadConditions.Builder().build()), 180, TimeUnit.SECONDS);
                modelReady = true;
                downloading.set(false);
                status = "ML Kit 已就绪（约 30 MB · 30–80 ms）";
            } catch (Exception ex) {
                downloading.set(false);
                status = "ML Kit 下载失败：" + (ex.getMessage() == null ? "请检查网络" : ex.getMessage());
            }
            if (onUpdate != null) onUpdate.run();
        });
    }

    void remove(Runnable onUpdate) {
        if (downloading.get()) return;
        close();
        modelReady = false;
        status = "正在卸载 ML Kit 离线包…";
        if (onUpdate != null) onUpdate.run();
        executor.execute(() -> {
            try {
                TranslateRemoteModel zhModel = new TranslateRemoteModel.Builder(TranslateLanguage.CHINESE).build();
                Tasks.await(RemoteModelManager.getInstance().deleteDownloadedModel(zhModel), 15, TimeUnit.SECONDS);
            } catch (Exception ignored) { }
            modelReady = false;
            status = "未下载 ML Kit 离线包（约 30 MB）";
            if (onUpdate != null) onUpdate.run();
        });
    }

    synchronized void close() {
        if (translator != null) {
            try { translator.close(); } catch (Exception ignored) { }
            translator = null;
        }
    }

    private synchronized Translator ensureClient() {
        if (translator == null) {
            TranslatorOptions opts = new TranslatorOptions.Builder()
                .setSourceLanguage(TranslateLanguage.ENGLISH)
                .setTargetLanguage(TranslateLanguage.CHINESE)
                .build();
            translator = Translation.getClient(opts);
        }
        return translator;
    }

    synchronized String translate(String english, Map<String, String> glossary, boolean preserveProperNouns) throws Exception {
        if (english == null || english.trim().isEmpty()) return "";
        String cleaned = GameTrOfflineText.fixOcrNoise(english.replace("\r\n", "\n").replace('\r', '\n'));
        if (!modelReady && !checkDownloadedSync()) {
            throw new IllegalStateException("请先在主页下载 ML Kit 离线包（约 30 MB）");
        }
        Translator client = ensureClient();
        StringBuilder out = new StringBuilder();
        for (String raw : cleaned.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            String hit = glossary != null ? glossary.get(line.toLowerCase(Locale.ROOT)) : null;
            if (hit == null) hit = GameTrOfflineText.lookupUiTerm(line);
            String zh;
            if (hit != null) {
                zh = hit;
            } else if (preserveProperNouns) {
                GameTrOfflineText.MaskedText masked = GameTrOfflineText.maskProperNouns(line, glossary);
                String rawZh = Tasks.await(client.translate(masked.text), 4, TimeUnit.SECONDS);
                zh = GameTrOfflineText.unmaskProperNouns(rawZh, masked.tokens);
            } else {
                zh = Tasks.await(client.translate(line), 4, TimeUnit.SECONDS);
            }
            if (zh != null && !zh.trim().isEmpty()) {
                if (out.length() > 0) out.append('\n');
                out.append(zh.trim());
            }
        }
        return out.toString().trim();
    }
}

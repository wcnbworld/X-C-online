package com.requiem.gametr;

import android.os.SystemClock;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.function.BiConsumer;

final class TranslationRun implements XcLlamaJni.Progress {
    final long started = SystemClock.uptimeMillis();
    final boolean stream;
    final boolean timing;
    final BiConsumer<String, String> preview;
    long loadMs, prefillMs, decodeMs, firstMs = -1;
    int threads, generated;
    private long lastUpdate;

    TranslationRun(TrSettings settings, BiConsumer<String, String> preview) {
        stream = settings.streaming();
        timing = settings.showTiming();
        this.preview = preview;
    }

    @Override public void onTokens(byte[] bytes, int count, long elapsed) {
        generated = count;
        decodeMs = elapsed;
        String raw = new String(bytes, StandardCharsets.UTF_8);
        if (!raw.endsWith("\uFFFD")) update(HyMtTranslator.cleanHyMtOutput(raw));
    }

    void update(String text) {
        if (text.isEmpty() || text.startsWith("[SIL") || GameTrOfflineText.isPromptLeak(text)) return;
        long now = SystemClock.uptimeMillis();
        if (firstMs < 0) firstMs = now - started;
        if (now - lastUpdate < 60) return;
        lastUpdate = now;
        if (stream || timing) preview.accept(stream ? text : "", rate(false));
    }

    String rate(boolean finished) {
        return formatRate(generated, decodeMs, finished);
    }

    static String formatRate(int generated, long decodeMs, boolean finished) {
        int intervals = finished ? generated : generated - 1;
        if (intervals <= 0 || decodeMs <= 0) return "";
        return String.format(Locale.ROOT, " · %.1f Token/s", intervals * 1000.0 / decodeMs);
    }

    String details(long duration) {
        String result = duration + "ms";
        if (threads == 0 && loadMs > 0) result += " · 加载 " + loadMs + "ms";
        if (firstMs >= 0) result += " · 首段 " + firstMs + "ms";
        if (threads > 0) result += " · 加载 " + loadMs + "ms · 预填 " + prefillMs
            + "ms · 生成 " + decodeMs + "ms · " + threads + "线程" + rate(true);
        return result;
    }
}

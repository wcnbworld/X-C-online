package com.requiem.gametr;

import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Bounded persistent translation cache with normalized fuzzy lookup
 * and debounced async disk flushing (eliminates per-frame I/O stalls).
 */
final class GameTrStore {
    private static final int MAX_ENTRIES = 600;
    private final File file;
    private final LinkedHashMap<String, String> cache = new LinkedHashMap<String, String>(256, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > MAX_ENTRIES;
        }
    };
    private final ScheduledExecutorService ioExec = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "xc-store-io");
        t.setDaemon(true);
        return t;
    });
    private ScheduledFuture<?> pendingSave;
    private boolean dirty = false;

    GameTrStore(File dir) {
        this.file = new File(dir, "xc-gametr-cache.json");
        load();
    }

    private synchronized void load() {
        if (!file.isFile()) return;
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] buf = new byte[(int) Math.min(file.length(), 1024 * 1024)];
            int n = in.read(buf);
            if (n <= 0) return;
            JSONObject obj = new JSONObject(new String(buf, 0, n, StandardCharsets.UTF_8));
            Iterator<String> it = obj.keys();
            boolean scrubbed = false;
            while (it.hasNext()) {
                String k = it.next();
                String v = obj.optString(k, "");
                if (!k.isEmpty() && !v.isEmpty()) {
                    if (GameTrOfflineText.isPromptLeak(v)) {
                        scrubbed = true;
                    } else {
                        cache.put(k, v);
                    }
                }
            }
            if (scrubbed) {
                dirty = true;
                scheduleFlush();
            }
        } catch (Exception ignored) { }
    }

    private static String normKey(String engine, String english) {
        String norm = GameTrOfflineText.normalize(english);
        return norm.isEmpty() ? (engine + "|" + english) : (engine + "|n|" + norm);
    }

    synchronized String get(String engine, String english) {
        if (english == null || english.isEmpty()) return null;
        String exact = cache.get(engine + "|" + english);
        if (exact != null) return exact;
        String byNorm = cache.get(normKey(engine, english));
        if (byNorm != null) return byNorm;
        String prefix = engine + "|";
        for (Map.Entry<String, String> e : cache.entrySet()) {
            String k = e.getKey();
            if (!k.startsWith(prefix) || k.startsWith(engine + "|n|")) continue;
            String oldEn = k.substring(prefix.length());
            if (GameTrOfflineText.safeMatch(english, oldEn) || GameTrOfflineText.isNearDuplicate(english, oldEn)) {
                return e.getValue();
            }
        }
        return null;
    }

    synchronized void put(String engine, String english, String chinese) {
        if (english == null || english.isEmpty() || chinese == null || chinese.isEmpty()) return;
        if (GameTrOfflineText.isPromptLeak(chinese)) return;
        cache.put(engine + "|" + english, chinese);
        cache.put(normKey(engine, english), chinese);
        dirty = true;
        scheduleFlush();
    }

    synchronized void clear() {
        cache.clear();
        dirty = false;
        if (pendingSave != null) {
            pendingSave.cancel(false);
            pendingSave = null;
        }
        if (file.isFile()) file.delete();
    }

    synchronized int size() { return cache.size() / 2; }

    private void scheduleFlush() {
        if (pendingSave != null && !pendingSave.isDone()) return;
        pendingSave = ioExec.schedule(this::flushNow, 3000L, TimeUnit.MILLISECONDS);
    }

    void flushNow() {
        String payload;
        synchronized (this) {
            if (!dirty) return;
            dirty = false;
            try {
                JSONObject obj = new JSONObject();
                for (Map.Entry<String, String> e : cache.entrySet()) {
                    obj.put(e.getKey(), e.getValue());
                }
                payload = obj.toString();
            } catch (Exception ignored) {
                return;
            }
        }
        try {
            File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(payload.getBytes(StandardCharsets.UTF_8));
            }
            if (file.exists()) file.delete();
            tmp.renameTo(file);
        } catch (Exception ignored) { }
    }

    void close() {
        flushNow();
        ioExec.shutdown();
    }
}

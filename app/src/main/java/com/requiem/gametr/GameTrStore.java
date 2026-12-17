package com.requiem.gametr;

import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/** Bounded persistent translation cache stored on disk per engine namespace. */
final class GameTrStore {
    private static final int MAX_ENTRIES = 600;
    private final File file;
    private final LinkedHashMap<String, String> cache = new LinkedHashMap<String, String>(256, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > MAX_ENTRIES;
        }
    };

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
            while (it.hasNext()) {
                String k = it.next();
                String v = obj.optString(k, "");
                if (!k.isEmpty() && !v.isEmpty()) cache.put(k, v);
            }
        } catch (Exception ignored) { }
    }

    synchronized String get(String engine, String english) {
        if (english == null || english.isEmpty()) return null;
        return cache.get(engine + "|" + english);
    }

    synchronized void put(String engine, String english, String chinese) {
        if (english == null || english.isEmpty() || chinese == null || chinese.isEmpty()) return;
        cache.put(engine + "|" + english, chinese);
        save();
    }

    synchronized void clear() {
        cache.clear();
        if (file.isFile()) file.delete();
    }

    synchronized int size() { return cache.size(); }

    private void save() {
        try {
            JSONObject obj = new JSONObject();
            for (Map.Entry<String, String> e : cache.entrySet()) {
                obj.put(e.getKey(), e.getValue());
            }
            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write(obj.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) { }
    }
}

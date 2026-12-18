package com.requiem.gametr;

import android.content.SharedPreferences;

/** Compare sustained decode rates on actual translations without running extra prompts. */
final class CpuTuner {
    private final SharedPreferences prefs;
    private final int[] candidates;
    private final String key;

    CpuTuner(SharedPreferences prefs, String model, int cores) {
        this.prefs = prefs;
        key = model + "/" + cores + "/";
        candidates = java.util.stream.IntStream.of(4, 2, 6, 8)
            .map(n -> Math.min(n, cores)).distinct().toArray();
    }

    int select() {
        int best = candidates[0];
        float fastest = 0;
        for (int threads : candidates) {
            float score = median(prefs.getFloat(key + threads + "/0", 0),
                prefs.getFloat(key + threads + "/1", 0), prefs.getFloat(key + threads + "/2", 0));
            if (score > fastest) {
                fastest = score;
                best = threads;
            }
        }
        int samples = prefs.getInt(key + "samples", 0);
        return samples < 3 * candidates.length ? candidates[samples % candidates.length] : best;
    }

    static float median(float a, float b, float c) {
        return Math.max(Math.min(a, b), Math.min(Math.max(a, b), c));
    }

    void record(int threads, int count, long ms) {
        int samples = prefs.getInt(key + "samples", 0);
        if (count < 12 || ms < 100 || samples >= 3 * candidates.length) return;
        prefs.edit().putFloat(key + threads + "/" + samples / candidates.length, count * 1000f / ms)
            .putInt(key + "samples", samples + 1).apply();
    }
}

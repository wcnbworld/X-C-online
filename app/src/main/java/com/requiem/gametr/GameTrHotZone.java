package com.requiem.gametr;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;

/**
 * Zero-config adaptive OCR hot-zone tracker (pure Java for unit testing).
 * Learns where English text typically appears per app using a rolling window of normalized boxes
 * [0..1] and optionally expands a hit to enclose a uniform surrounding dialogue color block.
 */
final class GameTrHotZone {
    static final class NormRect {
        final float left;
        final float top;
        final float right;
        final float bottom;

        NormRect(float left, float top, float right, float bottom) {
            this.left = clamp01(Math.min(left, right));
            this.top = clamp01(Math.min(top, bottom));
            this.right = clamp01(Math.max(left, right));
            this.bottom = clamp01(Math.max(top, bottom));
        }

        float width() { return Math.max(0f, right - left); }
        float height() { return Math.max(0f, bottom - top); }
        float area() { return width() * height(); }
        boolean isValid() { return width() >= 0.04f && height() >= 0.02f; }

        String serialize() {
            return String.format(Locale.US, "%.4f,%.4f,%.4f,%.4f", left, top, right, bottom);
        }

        static NormRect parse(String s) {
            if (s == null || s.trim().isEmpty()) return null;
            String[] p = s.trim().split(",");
            if (p.length != 4) return null;
            try {
                NormRect r = new NormRect(
                    Float.parseFloat(p[0]), Float.parseFloat(p[1]),
                    Float.parseFloat(p[2]), Float.parseFloat(p[3])
                );
                return r.isValid() ? r : null;
            } catch (Exception ignored) {
                return null;
            }
        }
    }

    private static final int WINDOW_SIZE = 10;
    private static final int MIN_HITS_TO_ACTIVATE = 3;
    private static final float MAX_HOTZONE_AREA = 0.68f;

    private final Deque<NormRect> history = new ArrayDeque<>();
    private NormRect learned;

    GameTrHotZone(String persisted) {
        NormRect restored = NormRect.parse(persisted);
        if (restored != null) {
            this.learned = restored;
            for (int i = 0; i < MIN_HITS_TO_ACTIVATE; i++) history.addLast(restored);
        }
    }

    synchronized void recordHit(int left, int top, int right, int bottom, int frameW, int frameH) {
        if (frameW <= 0 || frameH <= 0 || right <= left || bottom <= top) return;
        NormRect hit = new NormRect(
            left / (float) frameW,
            top / (float) frameH,
            right / (float) frameW,
            bottom / (float) frameH
        );
        if (!hit.isValid()) return;
        // Ignore full-screen splash/inventory dumps or top-HUD + bottom-dialogue spans.
        if (hit.area() > 0.72f && learned != null) return;
        if (hit.top < 0.14f && hit.bottom > 0.65f && hit.height() > 0.55f) return;

        history.addLast(hit);
        while (history.size() > WINDOW_SIZE) history.removeFirst();
        if (history.size() < MIN_HITS_TO_ACTIVATE) return;

        float minL = 1f, minT = 1f, maxR = 0f, maxB = 0f;
        for (NormRect r : history) {
            if (r.left < minL) minL = r.left;
            if (r.top < minT) minT = r.top;
            if (r.right > maxR) maxR = r.right;
            if (r.bottom > maxB) maxB = r.bottom;
        }
        // Add generous padding (+8% horizontal, +10% vertical) so multi-line dialogue isn't clipped.
        NormRect padded = new NormRect(
            minL - 0.08f,
            minT - 0.10f,
            maxR + 0.08f,
            maxB + 0.10f
        );
        if (padded.isValid() && padded.area() <= MAX_HOTZONE_AREA) {
            learned = padded;
        } else if (padded.area() > MAX_HOTZONE_AREA) {
            // If hits are scattered across the whole screen, disable priority crop so nothing is missed.
            learned = null;
        }
    }

    synchronized NormRect activeZone() {
        return learned;
    }

    synchronized boolean hasActiveZone() {
        return learned != null && learned.isValid() && learned.area() <= MAX_HOTZONE_AREA;
    }

    synchronized void reset() {
        history.clear();
        learned = null;
    }

    synchronized String serialize() {
        return learned == null ? "" : learned.serialize();
    }

    /**
     * Lightweight color-block expansion on a small RGB array: if the pixels around an OCR hit
     * share a uniform low-variance background (e.g. a dialogue box), expands the box outward
     * to capture the full dialogue container.
     */
    static int[] expandToColorBlock(
            int[] pixels, int w, int h,
            int hitLeft, int hitTop, int hitRight, int hitBottom) {
        int l = Math.max(0, Math.min(w - 1, hitLeft));
        int t = Math.max(0, Math.min(h - 1, hitTop));
        int r = Math.max(l + 1, Math.min(w, hitRight));
        int b = Math.max(t + 1, Math.min(h, hitBottom));
        if (pixels == null || pixels.length < w * h || w < 16 || h < 16) {
            return new int[] { l, t, r, b };
        }
        // Sample background color along the 4 inner edges just outside the text bounds.
        int bgColor = sampleEdgeMedianColor(pixels, w, h, l, t, r, b);
        if (bgColor == 0) return new int[] { l, t, r, b };

        int maxExpandX = Math.max(4, w / 5);
        int maxExpandY = Math.max(4, h / 5);
        int nl = l, nt = t, nr = r, nb = b;

        while (nl > Math.max(0, l - maxExpandX) && colMatchesBg(pixels, w, nl - 1, nt, nb, bgColor)) nl--;
        while (nr < Math.min(w, r + maxExpandX) && colMatchesBg(pixels, w, nr, nt, nb, bgColor)) nr++;
        while (nt > Math.max(0, t - maxExpandY) && rowMatchesBg(pixels, w, nt - 1, nl, nr, bgColor)) nt--;
        while (nb < Math.min(h, b + maxExpandY) && rowMatchesBg(pixels, w, nb, nl, nr, bgColor)) nb++;

        // Sanity cap: never expand into a giant full-screen background.
        float areaRatio = ((nr - nl) * (float) (nb - nt)) / Math.max(1f, w * (float) h);
        if (areaRatio > 0.62f) {
            return new int[] { l, t, r, b };
        }
        return new int[] { nl, nt, nr, nb };
    }

    private static int sampleEdgeMedianColor(int[] px, int w, int h, int l, int t, int r, int b) {
        int[] samples = new int[16];
        int count = 0;
        int yTop = Math.max(0, t - 2);
        int yBot = Math.min(h - 1, b + 1);
        int xLeft = Math.max(0, l - 2);
        int xRight = Math.min(w - 1, r + 1);
        for (int i = 0; i < 4; i++) {
            int sx = l + ((r - l) * (i + 1)) / 5;
            int sy = t + ((b - t) * (i + 1)) / 5;
            if (sx >= 0 && sx < w) {
                samples[count++] = px[yTop * w + sx];
                samples[count++] = px[yBot * w + sx];
            }
            if (sy >= 0 && sy < h) {
                samples[count++] = px[sy * w + xLeft];
                samples[count++] = px[sy * w + xRight];
            }
        }
        if (count < 6) return 0;
        // Pick the sample that has the most close neighbors (mode color).
        int bestColor = 0, bestSupport = 0;
        for (int i = 0; i < count; i++) {
            int support = 0;
            for (int j = 0; j < count; j++) {
                if (colorDist(samples[i], samples[j]) <= 36) support++;
            }
            if (support > bestSupport) {
                bestSupport = support;
                bestColor = samples[i];
            }
        }
        return bestSupport >= (count * 6) / 10 ? bestColor : 0;
    }

    private static boolean rowMatchesBg(int[] px, int w, int y, int x0, int x1, int bg) {
        int len = Math.max(1, x1 - x0);
        int step = Math.max(1, len / 12);
        int total = 0, match = 0;
        for (int x = x0; x < x1; x += step) {
            total++;
            if (colorDist(px[y * w + x], bg) <= 40) match++;
        }
        return total > 0 && (match * 100) / total >= 72;
    }

    private static boolean colMatchesBg(int[] px, int w, int x, int y0, int y1, int bg) {
        int len = Math.max(1, y1 - y0);
        int step = Math.max(1, len / 12);
        int total = 0, match = 0;
        for (int y = y0; y < y1; y += step) {
            total++;
            if (colorDist(px[y * w + x], bg) <= 40) match++;
        }
        return total > 0 && (match * 100) / total >= 72;
    }

    private static int colorDist(int c1, int c2) {
        int dr = Math.abs(((c1 >> 16) & 255) - ((c2 >> 16) & 255));
        int dg = Math.abs(((c1 >> 8) & 255) - ((c2 >> 8) & 255));
        int db = Math.abs((c1 & 255) - (c2 & 255));
        return dr + dg + db;
    }

    private static float clamp01(float v) {
        return Math.max(0f, Math.min(1f, v));
    }
}

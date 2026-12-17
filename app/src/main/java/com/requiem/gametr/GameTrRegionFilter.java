package com.requiem.gametr;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure-Java spatial change & persistent static-HUD filter (v0.3.2).
 * Prevents unchanged top HUD / header bars from polluting OCR text, translation context, and hot-zone learning.
 */
final class GameTrRegionFilter {
    static final int GRID_COLS = 32;
    static final int GRID_ROWS = 48;

    static final class GridDiff {
        final int state; // 0 = static, 1 = localized change, 2 = large scene cut
        final boolean[] changedCells;
        final int changedCount;

        GridDiff(int state, boolean[] changedCells, int changedCount) {
            this.state = state;
            this.changedCells = changedCells;
            this.changedCount = changedCount;
        }
    }

    private final Map<String, Integer> persistCounts = new HashMap<>();
    private Set<String> prevKeys = new HashSet<>();

    /**
     * Compares two 32x48 luma grids and returns both the diff state (0/1/2) and the exact
     * per-cell change mask so downstream OCR can ignore unchanged static regions.
     */
    static GridDiff diff(byte[] prev, byte[] curr, GameTrHotZone.NormRect hotZone) {
        if (prev == null || curr == null || prev.length != curr.length
                || curr.length != GRID_COLS * GRID_ROWS) {
            return new GridDiff(2, null, 0);
        }
        boolean[] changed = new boolean[GRID_COLS * GRID_ROWS];
        int fullDiff = 0;
        int sceneDiff = 0;
        int hzDiff = 0;
        for (int r = 0; r < GRID_ROWS; r++) {
            float fy = r / (float) GRID_ROWS;
            boolean inRow = hotZone != null && fy >= hotZone.top && fy <= hotZone.bottom;
            for (int c = 0; c < GRID_COLS; c++) {
                int i = r * GRID_COLS + c;
                if (prev[i] == -1 || curr[i] == -1) continue;
                int d = Math.abs(prev[i] - curr[i]);
                if (d >= 4) {
                    changed[i] = true;
                    fullDiff++;
                    if (d >= 5) sceneDiff++;
                    if (inRow) {
                        float fx = c / (float) GRID_COLS;
                        if (fx >= hotZone.left && fx <= hotZone.right) {
                            hzDiff++;
                        }
                    }
                }
            }
        }
        int state;
        if (sceneDiff >= 70) {
            state = 2;
        } else if (hotZone != null) {
            state = hzDiff >= 6 ? 1 : 0;
        } else {
            state = fullDiff >= 18 ? 1 : 0;
        }
        return new GridDiff(state, changed, fullDiff);
    }

    /**
     * Groups OCR lines into vertical spatial clusters and keeps only clusters that overlap
     * at least one changed luma-grid cell (with a 1-cell margin). If all clusters changed or
     * none overlapped, returns the original list unchanged.
     */
    static List<GameTrTextLayout.Line> filterByChangedCells(
            List<GameTrTextLayout.Line> lines, boolean[] changedCells, int frameW, int frameH) {
        if (lines == null || lines.size() <= 1 || changedCells == null
                || changedCells.length != GRID_COLS * GRID_ROWS || frameW <= 0 || frameH <= 0) {
            return lines;
        }
        List<GameTrTextLayout.Line> sorted = new ArrayList<>(lines);
        sorted.sort(Comparator.comparingInt((GameTrTextLayout.Line l) -> l.top).thenComparingInt(l -> l.left));

        List<List<GameTrTextLayout.Line>> clusters = new ArrayList<>();
        List<GameTrTextLayout.Line> cur = new ArrayList<>();
        int curBottom = 0;
        int curHeightSum = 0;
        for (GameTrTextLayout.Line line : sorted) {
            if (cur.isEmpty()) {
                cur.add(line);
                curBottom = line.bottom;
                curHeightSum = line.height();
                continue;
            }
            int avgH = Math.max(1, curHeightSum / cur.size());
            int maxGap = Math.max(Math.round(Math.max(avgH, line.height()) * 2.2f), Math.round(frameH * 0.065f));
            if (line.top - curBottom <= maxGap) {
                cur.add(line);
                curBottom = Math.max(curBottom, line.bottom);
                curHeightSum += line.height();
            } else {
                clusters.add(cur);
                cur = new ArrayList<>();
                cur.add(line);
                curBottom = line.bottom;
                curHeightSum = line.height();
            }
        }
        if (!cur.isEmpty()) clusters.add(cur);
        if (clusters.size() <= 1) return lines;

        List<GameTrTextLayout.Line> active = new ArrayList<>();
        int activeClusterCount = 0;
        for (List<GameTrTextLayout.Line> cluster : clusters) {
            boolean clusterChanged = false;
            for (GameTrTextLayout.Line line : cluster) {
                if (overlapsChangedCell(line, changedCells, frameW, frameH)) {
                    clusterChanged = true;
                    break;
                }
            }
            if (clusterChanged) {
                activeClusterCount++;
                active.addAll(cluster);
            }
        }
        if (activeClusterCount > 0 && activeClusterCount < clusters.size()) {
            return active;
        }
        return lines;
    }

    private static boolean overlapsChangedCell(
            GameTrTextLayout.Line line, boolean[] changedCells, int frameW, int frameH) {
        int c0 = clamp((line.left * GRID_COLS) / frameW - 1, 0, GRID_COLS - 1);
        int c1 = clamp(((line.right - 1) * GRID_COLS) / frameW + 1, 0, GRID_COLS - 1);
        int r0 = clamp((line.top * GRID_ROWS) / frameH - 1, 0, GRID_ROWS - 1);
        int r1 = clamp(((line.bottom - 1) * GRID_ROWS) / frameH + 1, 0, GRID_ROWS - 1);
        for (int r = r0; r <= r1; r++) {
            int rowOff = r * GRID_COLS;
            for (int c = c0; c <= c1; c++) {
                if (changedCells[rowOff + c]) return true;
            }
        }
        return false;
    }

    synchronized void reset() {
        persistCounts.clear();
        prevKeys.clear();
    }

    /**
     * Two-layer static-area suppression:
     * 1) Drops spatially separated clusters that had zero pixel change on localized updates.
     * 2) Tracks lines that stay verbatim at the same Y-band across screen transitions and strips
     *    confirmed static HUD lines (immediately in the top 20% strip, or after >= 2 transitions
     *    elsewhere) whenever dynamic lines are present.
     */
    synchronized List<GameTrTextLayout.Line> filterFrame(
            List<GameTrTextLayout.Line> rawLines,
            boolean[] changedCells,
            boolean sceneCut,
            boolean forced,
            int frameW,
            int frameH) {
        if (rawLines == null || rawLines.isEmpty() || frameW <= 0 || frameH <= 0) {
            return rawLines;
        }

        Set<String> currentKeys = new HashSet<>();
        for (GameTrTextLayout.Line line : rawLines) {
            String k = lineKey(line, frameH);
            if (!k.isEmpty()) currentKeys.add(k);
        }

        int newLineCount = 0;
        for (String k : currentKeys) {
            if (!prevKeys.contains(k)) newLineCount++;
        }
        if (!prevKeys.isEmpty() && newLineCount > 0) {
            Map<String, Integer> nextPersist = new HashMap<>();
            for (String k : currentKeys) {
                if (prevKeys.contains(k)) {
                    int prevCount = persistCounts.containsKey(k) ? persistCounts.get(k) : 0;
                    nextPersist.put(k, prevCount + 1);
                }
            }
            persistCounts.clear();
            persistCounts.putAll(nextPersist);
        }
        prevKeys = currentKeys;

        if (forced) return rawLines;

        List<GameTrTextLayout.Line> working = rawLines;
        if (!sceneCut && changedCells != null) {
            working = filterByChangedCells(working, changedCells, frameW, frameH);
        }

        List<GameTrTextLayout.Line> dynamicOnly = new ArrayList<>();
        for (GameTrTextLayout.Line line : working) {
            String k = lineKey(line, frameH);
            int persist = persistCounts.containsKey(k) ? persistCounts.get(k) : 0;
            boolean inTopStrip = line.centerY() < Math.round(frameH * 0.20f);
            boolean isStaticHud = persist >= 2 || (inTopStrip && persist >= 1);
            if (!isStaticHud) {
                dynamicOnly.add(line);
            }
        }
        if (!dynamicOnly.isEmpty()) {
            return dynamicOnly;
        }
        return working;
    }

    private static String lineKey(GameTrTextLayout.Line line, int frameH) {
        if (line == null || line.text == null) return "";
        String norm = GameTrOfflineText.normalize(line.text);
        if (norm.isEmpty()) return "";
        int yBand = clamp(Math.round((line.centerY() * 20f) / Math.max(1, frameH)), 0, 20);
        return yBand + "|" + norm;
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}

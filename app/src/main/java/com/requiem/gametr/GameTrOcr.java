package com.requiem.gametr;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Offline ML Kit Latin OCR with PixelReader refinement, 0.70x squeeze, bright/colored + light-box isolation, quiet-zone padding, and row-level fusion. */
final class GameTrOcr {
    private static final Pattern WORD_PATTERN = Pattern.compile("[A-Za-z]{2,}");
    private static final Pattern HUD_NOISE = Pattern.compile(
        "^(?:HP|MP|SP|AP|XP|EXP|LV|LVL|FPS|MS|PING|OK|GO|VS|UI|HUD|ATK|DEF|STR|INT|AGI|DEX|VIT|LUK|MAX|MIN|AM|PM|K|M|B|[\\d.,:/%+-]+)+$",
        Pattern.CASE_INSENSITIVE
    );
    private static volatile TextRecognizer recognizer;

    private static synchronized TextRecognizer client() {
        if (recognizer == null) {
            recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
        }
        return recognizer;
    }

    static final class Scan {
        final String text;
        final Rect bounds = new Rect();
        final List<GameTrTextLayout.Line> rawLines = new ArrayList<>();
        boolean uncertain;

        Scan(Text result) {
            List<GameTrTextLayout.Line> prefixes = new ArrayList<>();
            for (Text.TextBlock block : result.getTextBlocks()) {
                for (Text.Line line : block.getLines()) {
                    Rect box = line.getBoundingBox();
                    if (box != null && line.getText().matches("[01568]{1,2}")) {
                        prefixes.add(new GameTrTextLayout.Line(line.getText(), box.left, box.top, box.right, box.bottom));
                    }
                }
            }
            List<List<GameTrTextLayout.Line>> blocks = new ArrayList<>();
            for (Text.TextBlock block : result.getTextBlocks()) {
                List<GameTrTextLayout.Line> blockLines = new ArrayList<>();
                for (Text.Line line : block.getLines()) {
                    String rawLine = line.getText();
                    if (rawLine == null || !rawLine.matches(".*[A-Za-z].*")) continue;
                    if (GameTrTextLayout.hud(rawLine)) continue;
                    Rect box = line.getBoundingBox();
                    if (box == null) continue;
                    GameTrTextLayout.Line layoutLine = new GameTrTextLayout.Line(rawLine, box.left, box.top, box.right, box.bottom);
                    layoutLine = GameTrTextLayout.recoverPrefix(layoutLine, prefixes);
                    blockLines.add(layoutLine);
                    rawLines.add(layoutLine);
                    if (!rawLine.matches(".*[A-Za-z]{2,}.*")) continue;
                    bounds.union(box);
                    float conf = line.getConfidence();
                    if (conf > 0 && conf < 0.68f) uncertain = true;
                }
                if (!blockLines.isEmpty()) blocks.add(blockLines);
            }
            String merged = result.getTextBlocks().isEmpty()
                ? GameTrTextLayout.mergePlainText(result.getText())
                : GameTrTextLayout.mergeBlocks(blocks);
            text = extractEnglishLines(merged);
        }

        Scan(List<GameTrTextLayout.Line> fusedLines) {
            if (fusedLines != null) {
                for (GameTrTextLayout.Line line : fusedLines) {
                    if (line == null || line.text.isEmpty()) continue;
                    rawLines.add(line);
                    if (line.text.matches(".*[A-Za-z]{2,}.*")) {
                        bounds.union(new Rect(line.left, line.top, line.right, line.bottom));
                    }
                }
            }
            String merged = rawLines.isEmpty() ? "" : GameTrTextLayout.mergeBlocks(Collections.singletonList(rawLines));
            text = extractEnglishLines(merged);
            String repaired = GameTrOfflineText.fixOcrNoise(text);
            uncertain = text.isEmpty() || GameTrOfflineText.needsPixelRetry(repaired) || GameTrOfflineText.readabilityScore(repaired) < 4;
        }
    }

    static String extractEnglishLines(String rawText) {
        if (rawText == null || rawText.trim().isEmpty()) return "";
        String[] lines = rawText.replace("\r\n", "\n").replace('\r', '\n').split("\n");
        StringBuilder out = new StringBuilder();
        int totalWords = 0, totalLetters = 0;
        for (String line : lines) {
            String trimmed = line.trim().replaceAll("\\s+", " ");
            if (trimmed.length() < 2) continue;
            if (HUD_NOISE.matcher(trimmed.replace(" ", "")).matches()) continue;
            Matcher m = WORD_PATTERN.matcher(trimmed);
            int words = 0, letters = 0;
            while (m.find()) {
                String w = m.group();
                if (HUD_NOISE.matcher(w).matches()) continue;
                words++;
                letters += w.length();
            }
            if (words == 0 || letters < 3) continue;
            if (out.length() > 0) out.append('\n');
            out.append(trimmed);
            totalWords += words;
            totalLetters += letters;
            if (out.length() > 1400) break;
        }
        if (totalWords >= 2 || totalLetters >= 4 || GameTrOfflineText.lookupUiTerm(out.toString()) != null) {
            return out.toString();
        }
        return "";
    }

    private static Scan read(Bitmap bitmap) throws Exception {
        return new Scan(Tasks.await(client().process(InputImage.fromBitmap(bitmap, 0)), 4, TimeUnit.SECONDS));
    }

    private static void scaleScanCoordinates(Scan scan, int origW, int origH, int scaledW, int scaledH) {
        float invX = (float) origW / (float) Math.max(1, scaledW);
        float invY = (float) origH / (float) Math.max(1, scaledH);
        if (!scan.bounds.isEmpty()) {
            scan.bounds.left = Math.max(0, Math.min(origW, Math.round(scan.bounds.left * invX)));
            scan.bounds.top = Math.max(0, Math.min(origH, Math.round(scan.bounds.top * invY)));
            scan.bounds.right = Math.max(scan.bounds.left + 1, Math.min(origW, Math.round(scan.bounds.right * invX)));
            scan.bounds.bottom = Math.max(scan.bounds.top + 1, Math.min(origH, Math.round(scan.bounds.bottom * invY)));
        }
        for (int i = 0; i < scan.rawLines.size(); i++) {
            GameTrTextLayout.Line l = scan.rawLines.get(i);
            int left = Math.max(0, Math.min(origW, Math.round(l.left * invX)));
            int top = Math.max(0, Math.min(origH, Math.round(l.top * invY)));
            int right = Math.max(left + 1, Math.min(origW, Math.round(l.right * invX)));
            int bottom = Math.max(top + 1, Math.min(origH, Math.round(l.bottom * invY)));
            scan.rawLines.set(i, new GameTrTextLayout.Line(l.text, left, top, right, bottom));
        }
    }

    private static Scan pixelSqueeze(Bitmap source) throws Exception {
        final float ratioX = 0.70f;
        int w = source.getWidth(), h = source.getHeight();
        int squeezedW = Math.max(1, Math.round(w * ratioX));
        Bitmap squeezed = Bitmap.createScaledBitmap(source, squeezedW, h, true);
        try {
            Scan scan = read(squeezed);
            scaleScanCoordinates(scan, w, h, squeezedW, h);
            return scan;
        } finally {
            if (squeezed != source) squeezed.recycle();
        }
    }

    private static void scalePaddedScanCoordinates(Scan scan, int origW, int origH, int pad, int scaledW, int scaledH) {
        int paddedW = origW + pad * 2;
        int paddedH = origH + pad * 2;
        float invX = (float) paddedW / (float) Math.max(1, scaledW);
        float invY = (float) paddedH / (float) Math.max(1, scaledH);
        if (!scan.bounds.isEmpty()) {
            scan.bounds.left = Math.max(0, Math.min(origW, Math.round(scan.bounds.left * invX) - pad));
            scan.bounds.top = Math.max(0, Math.min(origH, Math.round(scan.bounds.top * invY) - pad));
            scan.bounds.right = Math.max(scan.bounds.left + 1, Math.min(origW, Math.round(scan.bounds.right * invX) - pad));
            scan.bounds.bottom = Math.max(scan.bounds.top + 1, Math.min(origH, Math.round(scan.bounds.bottom * invY) - pad));
        }
        for (int i = 0; i < scan.rawLines.size(); i++) {
            GameTrTextLayout.Line l = scan.rawLines.get(i);
            int left = Math.max(0, Math.min(origW, Math.round(l.left * invX) - pad));
            int top = Math.max(0, Math.min(origH, Math.round(l.top * invY) - pad));
            int right = Math.max(left + 1, Math.min(origW, Math.round(l.right * invX) - pad));
            int bottom = Math.max(top + 1, Math.min(origH, Math.round(l.bottom * invY) - pad));
            scan.rawLines.set(i, new GameTrTextLayout.Line(l.text, left, top, right, bottom));
        }
    }

    private static Scan readIsolatedBinary(int[] px, int w, int h, int pad) throws Exception {
        int pw = w + pad * 2;
        int ph = h + pad * 2;
        Bitmap bw = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888);
        bw.eraseColor(Color.WHITE);
        bw.setPixels(px, 0, w, pad, pad, w, h);
        Bitmap scaled = null;
        try {
            float sx = 1.60f;
            float sy = 2.00f;
            int maxScaled = 2200;
            int sw = Math.max(1, Math.round(pw * sx));
            int sh = Math.max(1, Math.round(ph * sy));
            if (sw > maxScaled || sh > maxScaled) {
                float down = maxScaled / (float) Math.max(sw, sh);
                sw = Math.max(1, Math.round(sw * down));
                sh = Math.max(1, Math.round(sh * down));
            }
            scaled = Bitmap.createScaledBitmap(bw, sw, sh, true);
            Scan scan = read(scaled);
            scalePaddedScanCoordinates(scan, w, h, pad, sw, sh);
            return scan;
        } finally {
            if (scaled != null && scaled != bw) scaled.recycle();
            bw.recycle();
        }
    }

    /**
     * Isolates bright white/light-gray, yellow/gold, and mint/cyan game dialogue text onto a pure white
     * canvas with a 16px quiet-zone border and 1.60x x 2.00x upscale, erasing busy pixel backgrounds.
     */
    private static Scan whiteTextPass(Bitmap source) throws Exception {
        int w = source.getWidth(), h = source.getHeight();
        if (w < 16 || h < 16) return null;
        int total = w * h;
        int[] px = new int[total];
        source.getPixels(px, 0, w, 0, 0, w, h);
        int[] hist = new int[256];
        int maxLuma = 0;
        for (int i = 0; i < total; i++) {
            int c = px[i];
            int r = (c >> 16) & 255;
            int g = (c >> 8) & 255;
            int b = c & 255;
            int luma = (r * 3 + g * 6 + b) / 10;
            hist[luma]++;
            if (luma > maxLuma) maxLuma = luma;
        }
        int acc = 0, medianLuma = 0;
        int half = total / 2;
        for (int v = 0; v < 256; v++) {
            acc += hist[v];
            if (acc >= half) {
                medianLuma = v;
                break;
            }
        }
        // Relax threshold on dim semi-transparent dark boxes (e.g. off-white text around luma 150-185).
        boolean dimFrame = maxLuma <= 188 && maxLuma >= 125 && medianLuma <= 95 && (maxLuma - medianLuma) >= 55;
        int whiteLumaThr = dimFrame ? Math.max(125, maxLuma - 28) : 195;
        int whiteSatMax = dimFrame ? 45 : 55;
        int maxTextPct = dimFrame ? 35 : 45;

        int textPixels = 0;
        for (int i = 0; i < total; i++) {
            int c = px[i];
            int r = (c >> 16) & 255;
            int g = (c >> 8) & 255;
            int b = c & 255;
            int maxC = Math.max(r, Math.max(g, b));
            int minC = Math.min(r, Math.min(g, b));
            int sat = maxC - minC;
            int luma = (r * 3 + g * 6 + b) / 10;
            boolean isWhite = luma >= whiteLumaThr && sat <= whiteSatMax;
            boolean isYellow = r >= 200 && g >= 170 && b <= 145 && (r - b) >= 65;
            boolean isCyan = g >= 195 && b >= 195 && r <= 155 && (b - r) >= 55;
            if (isWhite || isYellow || isCyan) {
                px[i] = Color.BLACK;
                textPixels++;
            } else {
                px[i] = Color.WHITE;
            }
        }
        // Skip if virtually no bright text exists or if the frame itself is a bright white/gray page.
        if (textPixels < 16 || textPixels > (total * maxTextPct) / 100) {
            return null;
        }
        return readIsolatedBinary(px, w, h, 16);
    }

    /**
     * Isolates dark text printed on light/parchment/cream RPG dialogue boxes (e.g. visual novels, menus).
     */
    private static Scan darkTextOnLightPass(Bitmap source) throws Exception {
        int w = source.getWidth(), h = source.getHeight();
        if (w < 16 || h < 16) return null;
        int total = w * h;
        int[] px = new int[total];
        source.getPixels(px, 0, w, 0, 0, w, h);
        int lightBg = 0;
        int darkText = 0;
        for (int i = 0; i < total; i++) {
            int c = px[i];
            int r = (c >> 16) & 255;
            int g = (c >> 8) & 255;
            int b = c & 255;
            int luma = (r * 3 + g * 6 + b) / 10;
            if (luma >= 170) lightBg++;
            if (luma <= 95) {
                px[i] = Color.BLACK;
                darkText++;
            } else {
                px[i] = Color.WHITE;
            }
        }
        // Only run when the frame actually looks like dark text on a predominantly light dialog box.
        if (lightBg < (total * 50) / 100 || darkText < 16 || darkText > (total * 35) / 100) {
            return null;
        }
        return readIsolatedBinary(px, w, h, 16);
    }

    private static Scan fuseBest(Scan base, Scan candidate) {
        if (candidate == null || candidate.text.isEmpty()) return base;
        if (base == null || base.text.isEmpty()) return candidate;
        Scan fused = (!base.rawLines.isEmpty() && !candidate.rawLines.isEmpty())
            ? new Scan(GameTrTextLayout.fuseLines(base.rawLines, candidate.rawLines))
            : candidate;
        int baseScore = GameTrOfflineText.readabilityScore(GameTrOfflineText.fixOcrNoise(base.text));
        int fusedScore = GameTrOfflineText.readabilityScore(GameTrOfflineText.fixOcrNoise(fused.text));
        int candScore = GameTrOfflineText.readabilityScore(GameTrOfflineText.fixOcrNoise(candidate.text));
        if (!fused.text.isEmpty() && fusedScore >= candScore
                && (fusedScore > baseScore || (fusedScore == baseScore && fused.rawLines.size() > base.rawLines.size()))) {
            return fused;
        }
        if (candScore > baseScore || (candScore == baseScore && candidate.rawLines.size() > base.rawLines.size())) {
            return candidate;
        }
        return base;
    }

    /** Masks overlay rects (subtitle bar + orb) in-place on a mutable bitmap, then runs OCR + pixel-font fusion. */
    static Scan scanBitmap(Bitmap mutableScreen, List<Rect> overlayMasks, PixelReader reader, android.content.Context context, String pkg) throws Exception {
        if (overlayMasks != null && !overlayMasks.isEmpty()) {
            Canvas canvas = new Canvas(mutableScreen);
            Paint paint = new Paint();
            paint.setColor(Color.BLACK);
            for (Rect r : overlayMasks) {
                if (r != null && !r.isEmpty()) canvas.drawRect(r, paint);
            }
        }
        Text detected = Tasks.await(client().process(InputImage.fromBitmap(mutableScreen, 0)), 4, TimeUnit.SECONDS);
        Scan scan = new Scan(detected);
        boolean refinedAny = reader.refine(context, pkg, mutableScreen, detected, scan.rawLines);
        if (refinedAny && !scan.rawLines.isEmpty()) {
            // Re-evaluate uncertainty from the refined text so cleanly fixed lines skip extra passes.
            scan = new Scan(scan.rawLines);
        } else if (!scan.rawLines.isEmpty()) {
            Scan rebuilt = new Scan(scan.rawLines);
            rebuilt.uncertain |= scan.uncertain;
            scan = rebuilt;
        }
        if (!scan.text.isEmpty() && (scan.uncertain || GameTrOfflineText.needsPixelRetry(scan.text))) {
            Scan squeezed = pixelSqueeze(mutableScreen);
            scan = fuseBest(scan, squeezed);
        }
        if (scan.text.isEmpty() || scan.uncertain
                || GameTrOfflineText.needsPixelRetry(scan.text)
                || GameTrOfflineText.needsPixelRetry(GameTrOfflineText.fixOcrNoise(scan.text))) {
            Scan white = whiteTextPass(mutableScreen);
            scan = fuseBest(scan, white);
        }
        if (scan.text.isEmpty() || scan.uncertain
                || GameTrOfflineText.needsPixelRetry(scan.text)
                || GameTrOfflineText.needsPixelRetry(GameTrOfflineText.fixOcrNoise(scan.text))) {
            Scan darkOnLight = darkTextOnLightPass(mutableScreen);
            scan = fuseBest(scan, darkOnLight);
        }
        return scan;
    }
}

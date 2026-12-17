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

/** Offline ML Kit Latin OCR with 0.70x bilinear RGB pixel-font retry and two-pass row-level fusion. */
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

    private static Scan pixelSqueeze(Bitmap source) throws Exception {
        final float ratioX = 0.70f;
        int w = source.getWidth(), h = source.getHeight();
        int squeezedW = Math.max(1, Math.round(w * ratioX));
        Bitmap squeezed = Bitmap.createScaledBitmap(source, squeezedW, h, true);
        try {
            Scan scan = read(squeezed);
            float invX = (float) w / (float) squeezedW;
            if (!scan.bounds.isEmpty()) {
                scan.bounds.left = Math.max(0, Math.min(w, Math.round(scan.bounds.left * invX)));
                scan.bounds.right = Math.max(scan.bounds.left + 1, Math.min(w, Math.round(scan.bounds.right * invX)));
            }
            for (int i = 0; i < scan.rawLines.size(); i++) {
                GameTrTextLayout.Line l = scan.rawLines.get(i);
                int left = Math.max(0, Math.min(w, Math.round(l.left * invX)));
                int right = Math.max(left + 1, Math.min(w, Math.round(l.right * invX)));
                scan.rawLines.set(i, new GameTrTextLayout.Line(l.text, left, l.top, right, l.bottom));
            }
            return scan;
        } finally {
            if (squeezed != source) squeezed.recycle();
        }
    }

    /** Masks overlay rects (subtitle bar + orb) in-place on a mutable bitmap, then runs OCR + pixel-font fusion. */
    static Scan scanBitmap(Bitmap mutableScreen, List<Rect> overlayMasks) throws Exception {
        if (overlayMasks != null && !overlayMasks.isEmpty()) {
            Canvas canvas = new Canvas(mutableScreen);
            Paint paint = new Paint();
            paint.setColor(Color.BLACK);
            for (Rect r : overlayMasks) {
                if (r != null && !r.isEmpty()) canvas.drawRect(r, paint);
            }
        }
        Scan scan = read(mutableScreen);
        if (!scan.text.isEmpty() && (scan.uncertain || GameTrOfflineText.needsPixelRetry(scan.text))) {
            Scan squeezed = pixelSqueeze(mutableScreen);
            if (!squeezed.text.isEmpty()) {
                Scan fused = (!scan.rawLines.isEmpty() && !squeezed.rawLines.isEmpty())
                    ? new Scan(GameTrTextLayout.fuseLines(scan.rawLines, squeezed.rawLines))
                    : squeezed;
                int baseScore = GameTrOfflineText.readabilityScore(GameTrOfflineText.fixOcrNoise(scan.text));
                int fusedScore = GameTrOfflineText.readabilityScore(GameTrOfflineText.fixOcrNoise(fused.text));
                int squeezedScore = GameTrOfflineText.readabilityScore(GameTrOfflineText.fixOcrNoise(squeezed.text));
                if (!fused.text.isEmpty() && fusedScore >= squeezedScore && (fusedScore > baseScore || (fusedScore == baseScore && fused.rawLines.size() > scan.rawLines.size()))) {
                    scan = fused;
                } else if (squeezedScore > baseScore) {
                    scan = squeezed;
                }
            }
        }
        return scan;
    }
}

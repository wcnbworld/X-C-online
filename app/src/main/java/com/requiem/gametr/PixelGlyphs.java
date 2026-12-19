package com.requiem.gametr;

import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Rect;
import com.google.mlkit.vision.text.Text;

/** Store only small normalized masks for ambiguous glyphs, isolated by package. */
final class PixelGlyphs {
    /** Detects known PP-OCRv5 high-confidence glued CMY/color hallucinations on noisy/high-contrast crops. */
    static boolean isLikelyHallucination(String raw, String candidate) {
        if (candidate == null || candidate.trim().isEmpty()) return true;
        String lowerCand = candidate.toLowerCase(java.util.Locale.ROOT);
        String lowerRaw = raw == null ? "" : raw.toLowerCase(java.util.Locale.ROOT);
        // Reject synthetic glued CMY artifacts unless the original line itself mentions those words.
        boolean hasCmyToken = lowerCand.contains("cyanm") || lowerCand.contains("mgeta")
            || lowerCand.contains("mageta") || lowerCand.contains("cYel".toLowerCase(java.util.Locale.ROOT))
            || lowerCand.contains("cyam") || lowerCand.contains("cyanma");
        boolean hasGluedYellow = lowerCand.matches(".*(?:cyan|magen|genta|cyam|cyel|mget).*yel.*")
            && !lowerRaw.contains("yellow");
        return hasCmyToken || hasGluedYellow;
    }

    static String choose(SharedPreferences prefs, Bitmap image, Text.Line source,
                         String raw, String candidate, double confidence) {
        if (candidate == null || candidate.trim().isEmpty() || isLikelyHallucination(raw, candidate)) {
            return raw;
        }
        String original = GameTrOfflineText.fixOcrNoise(raw);
        String proposed = GameTrOfflineText.fixOcrNoise(candidate);

        int origScore = GameTrOfflineText.readabilityScore(original);
        int propScore = GameTrOfflineText.readabilityScore(proposed);
        int delta = propScore - origScore;
        if (propScore <= 0 && origScore > 0) return raw;
        String compact = raw.replace(" ", "");
        String alternate = candidate.replace(" ", "");
        int votes = 0;
        if (prefs != null && compact.length() == alternate.length()) {
            StringBuilder labels = new StringBuilder();
            for (Text.Element element : source.getElements()) {
                for (Text.Symbol symbol : element.getSymbols()) labels.append(symbol.getText());
            }
            if (compact.contentEquals(labels)) {
                votes = compare(prefs, image, source, alternate, confidence);
            }
        }
        if (votes < 0 || delta < 0) return raw;
        if (!numbers(original).equals(numbers(proposed))) {
            // Only resolve mixed alphanumerics with independent glyph and dictionary evidence.
            if (votes <= 0 || delta <= 0 || !numbers(proposed).isEmpty()
                    || original.matches(".*\\b[0-9]+\\b.*")) return raw;
        }
        if (votes > 0 || (delta > 0 && propScore > 0 && confidence >= .90
                && candidate.length() >= raw.length() * .75)) return candidate;
        return raw;
    }

    private static String numbers(String text) {
        return text.replaceAll("[^0-9]+", " ").trim();
    }

    private static int compare(SharedPreferences prefs, Bitmap image, Text.Line line,
                               String other, double confidence) {
        int votes = 0, index = 0;
        SharedPreferences.Editor edit = prefs.edit();
        for (Text.Element element : line.getElements()) {
            for (Text.Symbol symbol : element.getSymbols()) {
                String label = symbol.getText();
                String alternative = other.substring(index, index + label.length());
                index += label.length();
                if (label.length() != 1 || !"S5O0oIl1B8G6".contains(label)) continue;
                Rect box = symbol.getBoundingBox();
                if (box == null || box.width() < 4 || box.height() < 6
                        || !new Rect(0,0,image.getWidth(),image.getHeight()).contains(box)) continue;
                long bits = mask(image, box);
                if (Long.bitCount(bits) < 6 || Long.bitCount(bits) > 55) continue;
                if (label.equals(alternative)) {
                    if (confidence > .97 && symbol.getConfidence() > .95) {
                        edit.putLong(label, bits);
                    }
                } else if (prefs.contains(label) && prefs.contains(alternative)) {
                    int first = Long.bitCount(bits ^ prefs.getLong(label, 0));
                    int second = Long.bitCount(bits ^ prefs.getLong(alternative, 0));
                    if (Math.min(first, second) <= 8 && Math.abs(first-second) >= 5) {
                        votes += Integer.compare(first, second);
                    }
                }
            }
        }
        edit.apply();
        return votes;
    }

    private static long mask(Bitmap image, Rect box) {
        int[] lumas = new int[64];
        int sum = 0;
        int idx = 0;
        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
                int pixel = image.getPixel(box.left + (2*x+1)*box.width()/16,
                    box.top + (2*y+1)*box.height()/16);
                int r = (pixel >> 16) & 255;
                int g = (pixel >> 8) & 255;
                int b = pixel & 255;
                int luma = (r * 3 + g * 6 + b) / 10;
                lumas[idx++] = luma;
                sum += luma;
            }
        }
        int threshold = Math.max(85, Math.min(200, sum / 64));
        long bits = 0;
        for (int i = 0; i < 64; i++) {
            bits = (bits << 1) | (lumas[i] >= threshold ? 1 : 0);
        }
        return bits;
    }
}

package com.requiem.gametr;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.util.Log;

import com.google.mlkit.vision.text.Text;
import com.requiem.gametr.GameTrTextLayout.Line;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.FloatBuffer;
import java.util.Collections;
import java.util.List;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;

/** PP-OCRv5 English line recognizer. All inference runs on the capture worker. */
final class PixelReader {
    private OrtSession session;
    private OrtEnvironment environment;
    private String[] alphabet;
    private boolean disabled;

    private void open(Context context) throws IOException, OrtException {
        if (session != null) return;
        environment = OrtEnvironment.getEnvironment();
        try (InputStream input = context.getAssets().open("pixel.onnx");
             OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[32768];
            int size;
            while ((size = input.read(buffer)) != -1) bytes.write(buffer, 0, size);
            options.setIntraOpNumThreads(2);
            session = environment.createSession(bytes.toByteArray(), options);
            String chars = session.getMetadata().getCustomMetadata().get("character");
            alphabet = ("\n" + chars.trim() + "\n ").split("\n");
            if (alphabet.length != 438) throw new IOException("Unexpected CTC alphabet");
        }
    }

    synchronized void close() {
        disabled = true;
        if (session != null) {
            try {
                session.close();
            } catch (OrtException e) {
                Log.w("PixelReader", "Closing session", e);
            }
            session = null;
        }
    }

    synchronized boolean refine(Context context, String pkg, Bitmap image, Text text, List<Line> lines) {
        if (disabled || lines.isEmpty()) return false;
        SharedPreferences profile = "_global".equals(pkg) ? null
            : context.getSharedPreferences("pixels." + pkg, Context.MODE_PRIVATE);
        int linesLeft = 4;
        boolean modified = false;
        try {
            for (Text.TextBlock block : text.getTextBlocks()) {
                for (Text.Line source : block.getLines()) {
                    Rect box = source.getBoundingBox();
                    if (box == null || box.isEmpty()) continue;
                    int index = find(lines, box);
                    if (index < 0) continue;
                    Line line = lines.get(index);
                    boolean suspect = (source.getConfidence() > 0 && source.getConfidence() < .88f)
                        || GameTrOfflineText.needsPixelRetry(line.text)
                        || line.text.matches(".*([0-9][A-Za-z]|[A-Za-z][0-9]).*");
                    if (!suspect) continue;
                    if (linesLeft-- <= 0) return modified;
                    open(context);
                    Rect cropBox = new Rect(
                        Math.min(box.left, line.left),
                        Math.min(box.top, line.top),
                        Math.max(box.right, line.right),
                        Math.max(box.bottom, line.bottom)
                    );
                    int preference = profile == null ? 0 : profile.getInt("contrast", 0);
                    // Always prefer normal continuous grayscale first; retry with soft contrast stretch if uncertain.
                    Reading normal = recognize(image, cropBox, false);
                    boolean normalValid = isAcceptableCandidate(line.text, normal);
                    Reading best = normal;
                    boolean usedStretch = false;
                    if (!normalValid || normal.confidence < .94) {
                        Reading stretched = recognize(image, cropBox, true);
                        boolean stretchValid = isAcceptableCandidate(line.text, stretched);
                        if (stretchValid && (!normalValid || stretched.confidence > normal.confidence + 0.03)) {
                            best = stretched;
                            usedStretch = true;
                        }
                        if (profile != null && best.confidence > .92 && (normalValid || stretchValid)) {
                            int next = Math.max(-4, Math.min(4, preference + (usedStretch ? 1 : -1)));
                            profile.edit().putInt("contrast", next).apply();
                        }
                    }
                    if (!isAcceptableCandidate(line.text, best)) continue;
                    String selected = PixelGlyphs.choose(profile, image, source, line.text, best.text, best.confidence);
                    if (!selected.equals(line.text)) {
                        lines.set(index, new Line(selected, line.left, line.top, line.right, line.bottom));
                        modified = true;
                    }
                }
            }
        } catch (IOException | OrtException | RuntimeException | LinkageError e) {
            Log.w("PixelReader", "Using ML Kit for this session", e);
            close();
        }
        return modified;
    }

    private static int find(List<Line> lines, Rect box) {
        for (int i = 0; i < lines.size(); i++) {
            Line l = lines.get(i);
            if (l.left == box.left && l.top == box.top && l.right == box.right && l.bottom == box.bottom) return i;
        }
        // Fallback when recoverPrefix() expanded line.left to attach a detached glyph box.
        int bestIdx = -1;
        int bestScore = Integer.MAX_VALUE;
        int boxCy = box.centerY();
        int boxH = Math.max(1, box.height());
        for (int i = 0; i < lines.size(); i++) {
            Line l = lines.get(i);
            int dy = Math.abs(l.centerY() - boxCy);
            int dRight = Math.abs(l.right - box.right);
            int overlapX = Math.min(l.right, box.right) - Math.max(l.left, box.left);
            if (dy <= Math.max(4, boxH / 3) && dRight <= Math.max(8, boxH / 2) && overlapX > 0) {
                int score = dy + dRight + Math.abs(l.top - box.top);
                if (score < bestScore) {
                    bestScore = score;
                    bestIdx = i;
                }
            }
        }
        return bestIdx;
    }

    private static boolean isAcceptableCandidate(String raw, Reading r) {
        if (r == null || r.text == null || r.text.isEmpty() || r.confidence < .85) return false;
        if (PixelGlyphs.isLikelyHallucination(raw, r.text)) return false;
        return GameTrOfflineText.readabilityScore(GameTrOfflineText.fixOcrNoise(r.text)) > 0
            || r.confidence >= .96;
    }

    private Reading recognize(Bitmap image, Rect box, boolean softStretch) throws OrtException {
        Rect crop = new Rect(box);
        crop.inset(-2, -Math.max(1, box.height()/8));
        if (!crop.intersect(0, 0, image.getWidth(), image.getHeight())) return new Reading("", 0);
        int width = Math.max(32, Math.min(1280, Math.round(crop.width()*48f/crop.height())));
        Bitmap original = Bitmap.createBitmap(image, crop.left, crop.top, crop.width(), crop.height());
        Bitmap resized = Bitmap.createScaledBitmap(original, width, 48, true);
        int plane = width * 48;
        int[] pixels = new int[plane];
        resized.getPixels(pixels, 0, width, 0, 0, width, 48);
        if (resized != original) resized.recycle();
        if (original != image) original.recycle();
        int[] grays = new int[plane];
        for (int i = 0; i < plane; i++) {
            int color = pixels[i];
            int r = (color >> 16) & 255;
            int g = (color >> 8) & 255;
            int b = color & 255;
            grays[i] = (r * 3 + g * 6 + b) / 10;
        }
        float[] data = new float[3*plane];
        if (softStretch) {
            int[] range = percentileRange(grays, 5, 95);
            int lo = range[0];
            int hi = range[1];
            float span = Math.max(24f, hi - lo);
            for (int i = 0; i < plane; i++) {
                float norm = (grays[i] - lo) / span;
                if (norm < 0f) norm = 0f;
                else if (norm > 1f) norm = 1f;
                // Keep continuous anti-aliased edges mapped to [-1, +1] without hard +/-1 clipping artifacts.
                float value = norm * 2f - 1f;
                data[i] = data[i+plane] = data[i+2*plane] = value;
            }
        } else {
            for (int i = 0; i < plane; i++) {
                float value = grays[i] / 127.5f - 1f;
                data[i] = data[i+plane] = data[i+2*plane] = value;
            }
        }
        String name = session.getInputNames().iterator().next();
        try (OnnxTensor tensor = OnnxTensor.createTensor(environment, FloatBuffer.wrap(data), new long[]{1,3,48,width});
             OrtSession.Result result = session.run(Collections.singletonMap(name, tensor))) {
            float[][] steps = ((float[][][])result.get(0).getValue())[0];
            StringBuilder out = new StringBuilder();
            int previous = 0, count = 0;
            double confidence = 0;
            for (float[] step : steps) {
                int top = 0;
                for (int j = 1; j < step.length; j++) if (step[j] > step[top]) top = j;
                if (top != 0 && top != previous) {
                    out.append(alphabet[top]);
                    confidence += step[top];
                    count++;
                }
                previous = top;
            }
            return new Reading(out.toString().trim(), confidence / Math.max(1, count));
        }
    }

    /** Computes robust [lowPct, highPct] luminance bounds for soft linear contrast stretching. */
    private static int[] percentileRange(int[] grays, int lowPct, int highPct) {
        int total = grays.length;
        if (total == 0) return new int[] { 0, 255 };
        int[] hist = new int[256];
        for (int g : grays) hist[Math.max(0, Math.min(255, g))]++;
        int lowTarget = (total * lowPct) / 100;
        int highTarget = (total * highPct) / 100;
        int acc = 0, lo = 0, hi = 255;
        boolean foundLo = false;
        for (int v = 0; v < 256; v++) {
            acc += hist[v];
            if (!foundLo && acc >= lowTarget) {
                lo = v;
                foundLo = true;
            }
            if (acc >= highTarget) {
                hi = v;
                break;
            }
        }
        return new int[] { lo, hi };
    }

    private static final class Reading {
        final String text;
        final double confidence;

        Reading(String text, double confidence) {
            this.text = text;
            this.confidence = confidence;
        }
    }
}

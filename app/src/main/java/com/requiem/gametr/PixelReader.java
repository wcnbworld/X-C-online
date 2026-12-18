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

    synchronized void refine(Context context, String pkg, Bitmap image, Text text, List<Line> lines) {
        if (disabled || lines.isEmpty()) return;
        SharedPreferences profile = "_global".equals(pkg) ? null
            : context.getSharedPreferences("pixels." + pkg, Context.MODE_PRIVATE);
        int remaining = 5;
        try {
            for (Text.TextBlock block : text.getTextBlocks()) {
                for (Text.Line source : block.getLines()) {
                    Rect box = source.getBoundingBox();
                    if (box == null || box.isEmpty()) continue;
                    int index = find(lines, box);
                    if (index < 0) continue;
                    Line line = lines.get(index);
                    boolean suspect = source.getConfidence() < .90f
                        || GameTrOfflineText.needsPixelRetry(line.text)
                        || line.text.matches(".*([0-9][A-Za-z]|[A-Za-z][0-9]).*");
                    if (!suspect && line.height() > 32) continue;
                    if (remaining-- == 0) return;
                    open(context);
                    int preference = profile == null ? 0 : profile.getInt("contrast", 0);
                    boolean binary = preference > 0;
                    Reading best = recognize(image, box, binary);
                    if (suspect && best.confidence < .94 && remaining > 0) {
                        remaining--;
                        Reading other = recognize(image, box, !binary);
                        double margin = Math.abs(other.confidence - best.confidence);
                        if (other.confidence > best.confidence) {
                            best = other;
                            binary = !binary;
                        }
                        if (profile != null && best.confidence > .92 && margin > .02) {
                            int next = Math.max(-4, Math.min(4, preference + (binary ? 1 : -1)));
                            profile.edit().putInt("contrast", next).apply();
                        }
                    }
                    if (best.confidence < .85 || best.text.isEmpty()) continue;
                    String selected = PixelGlyphs.choose(profile, image, source, line.text, best.text, best.confidence);
                    if (!selected.equals(line.text)) {
                        lines.set(index, new Line(selected, line.left, line.top, line.right, line.bottom));
                    }
                }
            }
        } catch (IOException | OrtException | RuntimeException | LinkageError e) {
            Log.w("PixelReader", "Using ML Kit for this session", e);
            close();
        }
    }

    private static int find(List<Line> lines, Rect box) {
        for (int i = 0; i < lines.size(); i++) {
            Line l = lines.get(i);
            if (l.left == box.left && l.top == box.top && l.right == box.right && l.bottom == box.bottom) return i;
        }
        return -1;
    }

    private Reading recognize(Bitmap image, Rect box, boolean binary) throws OrtException {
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
        float[] data = new float[3*plane];
        for (int i = 0; i < plane; i++) {
            int color = pixels[i];
            int gray = ((color & 255) + (color >> 8 & 255)*2 + (color >> 16 & 255))/4;
            float value = binary ? (gray >= 165 ? 1 : -1) : gray/127.5f - 1;
            data[i] = data[i+plane] = data[i+2*plane] = value;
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

    private static final class Reading {
        final String text;
        final double confidence;

        Reading(String text, double confidence) {
            this.text = text;
            this.confidence = confidence;
        }
    }
}

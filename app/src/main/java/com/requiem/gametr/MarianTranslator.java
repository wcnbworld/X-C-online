package com.requiem.gametr;

import ai.onnxruntime.*;
import java.io.*;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.Normalizer;
import java.util.*;
import org.json.JSONArray;
import org.json.JSONObject;

/** Xenova/opus-mt-en-zh, merged INT8 decoder with per-sentence attention cache. */
final class MarianTranslator implements AutoCloseable {
    private final OrtEnvironment env = OrtEnvironment.getEnvironment();
    private final OrtSession encoder;
    private final OrtSession decoder;
    private final String[] pieces;
    private final double[] scores;
    private final Map<String, Integer> ids = new HashMap<>();
    private int longest;

    MarianTranslator(File dir) throws Exception {
        byte[] data = Files.readAllBytes(new File(dir, "tokenizer.json").toPath());
        JSONArray vocab = new JSONObject(new String(data, StandardCharsets.UTF_8))
            .getJSONObject("model").getJSONArray("vocab");
        pieces = new String[vocab.length()];
        scores = new double[pieces.length];
        for (int i = 0; i < pieces.length; i++) {
            JSONArray entry = vocab.getJSONArray(i);
            pieces[i] = entry.getString(0);
            scores[i] = entry.getDouble(1);
            if (i > 1 && i < 65000 && scores[i] > -100) {
                ids.put(pieces[i], i);
                longest = Math.max(longest, pieces[i].length());
            }
        }
        try (OrtSession.SessionOptions opts = new OrtSession.SessionOptions()) {
            opts.setIntraOpNumThreads(Math.min(4, Runtime.getRuntime().availableProcessors()));
            encoder = env.createSession(new File(dir, "encoder_model_quantized.onnx").getPath(), opts);
            try {
                decoder = env.createSession(new File(dir, "decoder_model_merged_quantized.onnx").getPath(), opts);
            } catch (Exception e) {
                encoder.close();
                throw e;
            }
        }
    }

    // Viterbi segmentation over the exported SentencePiece unigram scores.
    private long[] encode(String text) {
        String input = "▁" + Normalizer.normalize(text, Normalizer.Form.NFKC).trim().replaceAll("\\s+", "▁");
        int n = input.length();
        double[] best = new double[n+1];
        Arrays.fill(best, Double.NEGATIVE_INFINITY);
        best[0] = 0;
        int[] before = new int[n+1];
        int[] token = new int[n+1];
        for (int i = 0; i < n; i++) {
            if (!Double.isFinite(best[i])) continue;
            int one = i + Character.charCount(input.codePointAt(i));
            for (int j = one; j <= Math.min(n, i+longest); j++) {
                Integer id = ids.get(input.substring(i, j));
                if (id == null && j != one) continue;
                double score = best[i] + (id == null ? -30 : scores[id]);
                if (score > best[j]) {
                    best[j] = score;
                    before[j] = i;
                    token[j] = id == null ? 1 : id;
                }
            }
        }
        int count = 2;
        for (int j = n; j > 0; j = before[j]) count++;
        if (count > 512) throw new IllegalArgumentException("Marian 单段超过 512 Token，请缩小选区");
        long[] result = new long[count];
        result[0] = 5; // >>cmn_Hans<<
        int pos = count - 1;
        for (int j = n; j > 0; j = before[j]) result[--pos] = token[j];
        return result;
    }

    String translate(String text, TranslationRun run) throws Exception {
        return translate(text, run, java.util.Collections.emptyMap());
    }

    String translate(String text, TranslationRun run, Map<String, String> names) throws Exception {
        long[] input = encode(text);
        long[] mask = new long[input.length];
        Arrays.fill(mask, 1);
        try (OnnxTensor source = OnnxTensor.createTensor(env, new long[][]{input});
             OnnxTensor attention = OnnxTensor.createTensor(env, new long[][]{mask})) {
            Map<String, OnnxTensor> feeds = new HashMap<>();
            feeds.put("input_ids", source);
            feeds.put("attention_mask", attention);
            try (OrtSession.Result encoded = encoder.run(feeds);
                 OnnxTensor empty = OnnxTensor.createTensor(env, FloatBuffer.allocate(0), new long[]{1,8,0,64});
                 OnnxTensor first = OnnxTensor.createTensor(env, new boolean[]{false});
                 OnnxTensor cached = OnnxTensor.createTensor(env, new boolean[]{true})) {
                feeds.clear();
                feeds.put("encoder_attention_mask", attention);
                feeds.put("encoder_hidden_states", (OnnxTensor) encoded.get(0));
                feeds.put("use_cache_branch", first);
                for (String name : decoder.getInputNames()) {
                    if (name.startsWith("past_key_values.")) feeds.put(name, empty);
                }
                return decode(feeds, cached, run, names);
            }
        }
    }

    private String decode(Map<String, OnnxTensor> feeds, OnnxTensor cached, TranslationRun run, Map<String, String> names) throws Exception {
        OrtSession.Result initial = null, previous = null;
        StringBuilder out = new StringBuilder();
        int next = 65000;
        try {
            for (int step = 0; step < 512; step++) {
                if (run != null && !run.current.getAsBoolean()) return "";
                try (OnnxTensor id = OnnxTensor.createTensor(env, new long[][]{{next}})) {
                    feeds.put("input_ids", id);
                    OrtSession.Result result = decoder.run(feeds);
                    if (initial == null) initial = result;
                    else {
                        if (previous != null) previous.close();
                        previous = result;
                    }
                    FloatBuffer logits = ((OnnxTensor) result.get(0)).getFloatBuffer();
                    next = 0;
                    for (int k = 1; k < 65000; k++) {
                        if (logits.get(k) > logits.get(next)) next = k;
                    }
                    if (next == 0) return GameTrOfflineText.unmaskProperNouns(out.toString().trim(), names);
                    out.append(pieces[next].replace('▁', ' '));
                    if (run != null) run.update(GameTrOfflineText.unmaskProperNouns(out.toString().trim(), names));
                    feeds.put("use_cache_branch", cached);
                    for (String name : decoder.getInputNames()) {
                        if (!name.startsWith("past_key_values.")) continue;
                        if (step > 0 && name.contains(".encoder.")) continue;
                        String key = name.replace("past_key_values.", "present.");
                        feeds.put(name, (OnnxTensor) result.get(key).get());
                    }
                }
            }
            if (run != null) run.incomplete = true;
            return GameTrOfflineText.unmaskProperNouns(out.toString().trim(), names);
        } finally {
            if (previous != null) previous.close();
            if (initial != null) initial.close();
        }
    }

    @Override public void close() throws OrtException {
        try { decoder.close(); } finally { encoder.close(); }
    }
}

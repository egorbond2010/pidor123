package com.saturnx.chatmod.detect;

import com.google.gson.reflect.TypeToken;
import com.saturnx.chatmod.ChatMod;
import com.saturnx.chatmod.normalize.Normalizer;
import com.saturnx.chatmod.util.Json;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Tiny transformer ONNX classifier (BERT-like inputs: input_ids, attention_mask, token_type_ids).
 *
 * Expected assets in resources:
 *  - /chatmod_defaults/chatmod_tiny.onnx
 *  - /chatmod_defaults/onnx_vocab.txt
 *  - /chatmod_defaults/onnx_labels.json
 */
public final class TinyOnnxClassifier {

    public record Prediction(String label, float score) {}

    private static final int DEFAULT_MAX_SEQ_LEN = 64;

    private OrtEnvironment environment;
    private OrtSession session;

    private final Map<String, Integer> vocab = new HashMap<>();
    private final List<String> labels = new ArrayList<>();

    private int maxSeqLen = DEFAULT_MAX_SEQ_LEN;
    private int padId = 0;
    private int unkId = 100;
    private int clsId = 101;
    private int sepId = 102;

    private String inputIdsName;
    private String attentionMaskName;
    private String tokenTypeIdsName;
    private String outputName;
    private Path tempModelDir;

    private boolean loaded;

    public boolean isLoaded() {
        return loaded;
    }

    public void load(InputStream modelStream, InputStream modelDataStream, InputStream vocabStream, InputStream labelsStream) throws IOException, OrtException {
        loadVocab(vocabStream);
        loadLabels(labelsStream);

        environment = OrtEnvironment.getEnvironment();
        OrtSession.SessionOptions options = new OrtSession.SessionOptions();
        options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT);

        if (modelDataStream != null) {
            tempModelDir = Files.createTempDirectory("chatmod-onnx-");
            Path modelPath = tempModelDir.resolve("chatmod_tiny.onnx");
            Path dataPath = tempModelDir.resolve("chatmod_tiny.onnx.data");
            Files.copy(modelStream, modelPath, StandardCopyOption.REPLACE_EXISTING);
            Files.copy(modelDataStream, dataPath, StandardCopyOption.REPLACE_EXISTING);
            session = environment.createSession(modelPath.toString(), options);
        } else {
            byte[] modelBytes = modelStream.readAllBytes();
            session = environment.createSession(modelBytes, options);
        }

        resolveIoNames(session.getInputNames(), session.getOutputNames());
        resolveSpecialTokenIds();

        loaded = true;
        ChatMod.LOGGER.info("[TinyOnnxClassifier] Loaded: vocab={}, labels={}, maxSeqLen={}",
                vocab.size(), labels.size(), maxSeqLen);
    }

    public Prediction predict(String text) {
        if (!loaded || text == null || text.isBlank()) {
            return new Prediction("clean", 0f);
        }

        long[] inputIds = buildInputIds(text);
        long[] attentionMask = buildAttentionMask(inputIds);
        long[] tokenTypeIds = new long[inputIds.length];

        try (
                OnnxTensor inputIdsTensor = OnnxTensor.createTensor(environment, new long[][]{inputIds});
                OnnxTensor attentionMaskTensor = OnnxTensor.createTensor(environment, new long[][]{attentionMask});
                OnnxTensor tokenTypeIdsTensor = OnnxTensor.createTensor(environment, new long[][]{tokenTypeIds})
        ) {
            Map<String, OnnxTensor> inputMap = new LinkedHashMap<>();
            inputMap.put(inputIdsName, inputIdsTensor);
            if (attentionMaskName != null) {
                inputMap.put(attentionMaskName, attentionMaskTensor);
            }
            if (tokenTypeIdsName != null) {
                inputMap.put(tokenTypeIdsName, tokenTypeIdsTensor);
            }

            try (OrtSession.Result result = session.run(inputMap)) {
                Object raw = result.get(outputName).get().getValue();
                float[] logits = extractLogits(raw);
                if (logits == null || logits.length == 0) {
                    return new Prediction("clean", 0f);
                }

                int bestIdx = 0;
                float best = logits[0];
                for (int i = 1; i < logits.length; i++) {
                    if (logits[i] > best) {
                        best = logits[i];
                        bestIdx = i;
                    }
                }

                float[] probs = softmax(logits);
                String label = bestIdx < labels.size() ? labels.get(bestIdx) : "clean";
                return new Prediction(label, probs[bestIdx]);
            }
        } catch (Throwable t) {
            ChatMod.LOGGER.error("[TinyOnnxClassifier] Prediction failed", t);
            return new Prediction("clean", 0f);
        }
    }

    private void resolveIoNames(Set<String> inputNames, Set<String> outputNames) {
        if (inputNames.contains("input_ids")) {
            inputIdsName = "input_ids";
        } else {
            inputIdsName = inputNames.iterator().next();
        }

        if (inputNames.contains("attention_mask")) {
            attentionMaskName = "attention_mask";
        }

        if (inputNames.contains("token_type_ids")) {
            tokenTypeIdsName = "token_type_ids";
        }

        if (outputNames.contains("logits")) {
            outputName = "logits";
        } else {
            outputName = outputNames.iterator().next();
        }
    }

    private void resolveSpecialTokenIds() {
        padId = resolveTokenId("[PAD]", "<pad>", 0);
        unkId = resolveTokenId("[UNK]", "<unk>", 100);
        clsId = resolveTokenId("[CLS]", "<s>", 101);
        sepId = resolveTokenId("[SEP]", "</s>", 102);
    }

    private int resolveTokenId(String bertToken, String robertaToken, int fallback) {
        Integer id = vocab.get(bertToken);
        if (id != null) return id;
        id = vocab.get(robertaToken);
        return id != null ? id : fallback;
    }

    private void loadVocab(InputStream vocabStream) throws IOException {
        List<String> lines = Arrays.asList(new String(vocabStream.readAllBytes(), StandardCharsets.UTF_8).split("\\R"));
        vocab.clear();
        int index = 0;
        for (String line : lines) {
            String token = line.trim();
            if (token.isEmpty()) continue;
            vocab.put(token, index++);
        }
    }

    private void loadLabels(InputStream labelsStream) throws IOException {
        String json = new String(labelsStream.readAllBytes(), StandardCharsets.UTF_8);
        Type listType = new TypeToken<List<String>>() {}.getType();
        List<String> parsed = Json.GSON.fromJson(json, listType);
        labels.clear();
        if (parsed != null) {
            labels.addAll(parsed);
        }
        if (labels.isEmpty()) {
            labels.add("clean");
        }
    }

    private long[] buildInputIds(String text) {
        String normalized = Normalizer.normalizeForScan(text).toLowerCase(Locale.ROOT);
        String[] words = normalized.isBlank() ? new String[0] : normalized.split("\\s+");

        List<Integer> ids = new ArrayList<>();
        ids.add(clsId);

        for (String word : words) {
            if (word.isBlank()) continue;
            List<Integer> pieceIds = wordpieceTokenize(word);
            if (pieceIds.isEmpty()) {
                ids.add(unkId);
            } else {
                ids.addAll(pieceIds);
            }
            if (ids.size() >= maxSeqLen - 1) break;
        }

        ids.add(sepId);

        if (ids.size() > maxSeqLen) {
            ids = ids.subList(0, maxSeqLen);
            ids.set(maxSeqLen - 1, sepId);
        }

        while (ids.size() < maxSeqLen) {
            ids.add(padId);
        }

        long[] out = new long[maxSeqLen];
        for (int i = 0; i < maxSeqLen; i++) {
            out[i] = ids.get(i);
        }
        return out;
    }

    private long[] buildAttentionMask(long[] inputIds) {
        long[] mask = new long[inputIds.length];
        for (int i = 0; i < inputIds.length; i++) {
            mask[i] = inputIds[i] == padId ? 0L : 1L;
        }
        return mask;
    }

    private List<Integer> wordpieceTokenize(String word) {
        List<Integer> out = new ArrayList<>();
        int start = 0;
        while (start < word.length()) {
            int end = word.length();
            Integer bestId = null;
            int bestEnd = -1;

            while (end > start) {
                String piece = word.substring(start, end);
                if (start > 0) piece = "##" + piece;
                Integer id = vocab.get(piece);
                if (id != null) {
                    bestId = id;
                    bestEnd = end;
                    break;
                }
                end--;
            }

            if (bestId == null) {
                return List.of(unkId);
            }

            out.add(bestId);
            start = bestEnd;
        }
        return out;
    }

    private static float[] extractLogits(Object raw) {
        if (raw instanceof float[][] f2 && f2.length > 0) {
            return f2[0];
        }
        if (raw instanceof float[][][] f3 && f3.length > 0 && f3[0].length > 0) {
            return f3[0][0];
        }
        return null;
    }

    private static float[] softmax(float[] logits) {
        float max = Float.NEGATIVE_INFINITY;
        for (float v : logits) {
            if (v > max) max = v;
        }

        float sum = 0f;
        float[] exps = new float[logits.length];
        for (int i = 0; i < logits.length; i++) {
            exps[i] = (float) Math.exp(logits[i] - max);
            sum += exps[i];
        }

        if (sum == 0f) {
            return exps;
        }

        for (int i = 0; i < exps.length; i++) {
            exps[i] /= sum;
        }
        return exps;
    }
}

package com.saturnx.chatmod.detect;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

import com.saturnx.chatmod.ChatMod;

/**
 * Pure Java FastText supervised classifier.
 * Loads a custom binary format exported from Python (FT01).
 * No JNI, no native libraries — just matrix math.
 */
public final class FastTextClassifier {

    private int dim;
    private int minn;
    private int maxn;
    private int bucket;
    private int totalInputRows; // nwords + bucket

    private String[] labels;
    private Map<String, Integer> wordIndex;

    private float[][] inputMatrix;
    private float[][] outputMatrix;

    private boolean loaded = false;

    /** Prediction result */
    public record Prediction(String label, float score) {}

    /**
     * Load model from an InputStream (resource or file).
     */
    public void load(InputStream is) throws IOException {
        try (DataInputStream dis = new DataInputStream(new BufferedInputStream(is, 1 << 16))) {
            // Magic
            byte[] magic = new byte[4];
            dis.readFully(magic);
            if (!"FT01".equals(new String(magic, StandardCharsets.US_ASCII))) {
                throw new IOException("Invalid FastText model magic: " + new String(magic));
            }

            dim = dis.readInt();
            minn = dis.readInt();
            maxn = dis.readInt();
            bucket = dis.readInt();
            int nlabels = dis.readInt();
            int nwords = dis.readInt();
            totalInputRows = dis.readInt();

            ChatMod.LOGGER.info("[FastText] dim={}, minn={}, maxn={}, bucket={}, labels={}, words={}, inputRows={}",
                    dim, minn, maxn, bucket, nlabels, nwords, totalInputRows);

            // Labels
            labels = new String[nlabels];
            for (int i = 0; i < nlabels; i++) {
                int len = dis.readInt();
                byte[] buf = new byte[len];
                dis.readFully(buf);
                labels[i] = new String(buf, StandardCharsets.UTF_8);
            }

            // Words
            wordIndex = new HashMap<>(nwords * 2);
            for (int i = 0; i < nwords; i++) {
                int len = dis.readInt();
                byte[] buf = new byte[len];
                dis.readFully(buf);
                String word = new String(buf, StandardCharsets.UTF_8);
                int wid = dis.readInt();
                wordIndex.put(word, wid);
            }

            // Input matrix
            inputMatrix = new float[totalInputRows][dim];
            for (int i = 0; i < totalInputRows; i++) {
                for (int j = 0; j < dim; j++) {
                    inputMatrix[i][j] = dis.readFloat();
                }
            }

            // Output matrix
            outputMatrix = new float[nlabels][dim];
            for (int i = 0; i < nlabels; i++) {
                for (int j = 0; j < dim; j++) {
                    outputMatrix[i][j] = dis.readFloat();
                }
            }

            loaded = true;
            ChatMod.LOGGER.info("[FastText] Model loaded: {} labels, {} words", nlabels, nwords);
        }
    }

    public boolean isLoaded() {
        return loaded;
    }

    /**
     * Predict the label for the given text.
     * Returns the top prediction with score.
     */
    public Prediction predict(String text) {
        if (!loaded) return new Prediction("clean", 0f);

        // Tokenize
        String normalized = text.toLowerCase().trim();
        String[] words = normalized.split("\\s+");

        // Collect feature indices
        List<Integer> features = new ArrayList<>();

        for (String word : words) {
            // Word lookup
            Integer wid = wordIndex.get(word);
            if (wid != null) {
                features.add(wid);
            }

            // Character n-grams (subword hashing)
            String padded = "<" + word + ">";
            for (int n = minn; n <= maxn && n <= padded.length(); n++) {
                for (int i = 0; i <= padded.length() - n; i++) {
                    String ngram = padded.substring(i, i + n);
                    // FastText uses uint32_t % bucket (unsigned modulo)
                    int h = (int)(Integer.toUnsignedLong(hash(ngram)) % bucket);
                    // Subword features start after nwords in the input matrix
                    int idx = wordIndex.size() + h;
                    if (idx < totalInputRows) {
                        features.add(idx);
                    }
                }
            }
        }

        if (features.isEmpty()) {
            return new Prediction("clean", 1.0f);
        }

        // Average input vectors
        float[] hidden = new float[dim];
        for (int idx : features) {
            float[] vec = inputMatrix[idx];
            for (int j = 0; j < dim; j++) {
                hidden[j] += vec[j];
            }
        }
        float invN = 1.0f / features.size();
        for (int j = 0; j < dim; j++) {
            hidden[j] *= invN;
        }

        // Compute output scores (dot product with output matrix rows)
        float maxScore = Float.NEGATIVE_INFINITY;
        int bestIdx = 0;
        float[] scores = new float[labels.length];

        for (int i = 0; i < labels.length; i++) {
            float dot = 0;
            for (int j = 0; j < dim; j++) {
                dot += hidden[j] * outputMatrix[i][j];
            }
            scores[i] = dot;
            if (dot > maxScore) {
                maxScore = dot;
                bestIdx = i;
            }
        }

        // Softmax to get probability
        float sumExp = 0;
        for (int i = 0; i < scores.length; i++) {
            scores[i] = (float) Math.exp(scores[i] - maxScore); // subtract max for numerical stability
            sumExp += scores[i];
        }
        float probability = scores[bestIdx] / sumExp;

        return new Prediction(labels[bestIdx], probability);
    }

    /**
     * Predict top-k labels.
     */
    public List<Prediction> predictTopK(String text, int k) {
        if (!loaded) return List.of(new Prediction("clean", 0f));

        String normalized = text.toLowerCase().trim();
        String[] words = normalized.split("\\s+");

        List<Integer> features = new ArrayList<>();
        for (String word : words) {
            Integer wid = wordIndex.get(word);
            if (wid != null) features.add(wid);

            String padded = "<" + word + ">";
            for (int n = minn; n <= maxn && n <= padded.length(); n++) {
                for (int i = 0; i <= padded.length() - n; i++) {
                    String ngram = padded.substring(i, i + n);
                    int h = (int)(Integer.toUnsignedLong(hash(ngram)) % bucket);
                    int idx = wordIndex.size() + h;
                    if (idx < totalInputRows) features.add(idx);
                }
            }
        }

        if (features.isEmpty()) return List.of(new Prediction("clean", 1.0f));

        float[] hidden = new float[dim];
        for (int idx : features) {
            for (int j = 0; j < dim; j++) hidden[j] += inputMatrix[idx][j];
        }
        float invN = 1.0f / features.size();
        for (int j = 0; j < dim; j++) hidden[j] *= invN;

        float[] scores = new float[labels.length];
        float maxScore = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < labels.length; i++) {
            float dot = 0;
            for (int j = 0; j < dim; j++) dot += hidden[j] * outputMatrix[i][j];
            scores[i] = dot;
            if (dot > maxScore) maxScore = dot;
        }

        float sumExp = 0;
        float[] probs = new float[labels.length];
        for (int i = 0; i < scores.length; i++) {
            probs[i] = (float) Math.exp(scores[i] - maxScore);
            sumExp += probs[i];
        }
        for (int i = 0; i < probs.length; i++) probs[i] /= sumExp;

        // Sort by probability
        Integer[] indices = new Integer[labels.length];
        for (int i = 0; i < indices.length; i++) indices[i] = i;
        Arrays.sort(indices, (a, b) -> Float.compare(probs[b], probs[a]));

        List<Prediction> result = new ArrayList<>();
        for (int i = 0; i < Math.min(k, labels.length); i++) {
            result.add(new Prediction(labels[indices[i]], probs[indices[i]]));
        }
        return result;
    }

    /**
     * FNV-1a hash (same as FastText uses for subwords).
     * FastText hashes UTF-8 bytes, not Unicode codepoints!
     */
    private static int hash(String str) {
        byte[] bytes = str.getBytes(StandardCharsets.UTF_8);
        int h = (int) 2166136261L;
        for (byte b : bytes) {
            h ^= (int) b;
            h *= 16777619;
        }
        return h;
    }
}

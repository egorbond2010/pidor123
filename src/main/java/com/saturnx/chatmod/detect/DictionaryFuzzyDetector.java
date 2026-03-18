package com.saturnx.chatmod.detect;

import com.saturnx.chatmod.ChatMod;
import com.saturnx.chatmod.config.ConfigManager;
import com.saturnx.chatmod.config.RuleDefinition;
import com.saturnx.chatmod.normalize.Normalizer;
import com.saturnx.chatmod.tokenize.Token;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

public class DictionaryFuzzyDetector implements Detector {
    private volatile List<String> cached = Collections.emptyList();
    private volatile String cachedFile;

    @Override
    public Optional<Violation> detect(RuleDefinition rule, String rawMessage, String normalizedMessage, List<Token> tokens) {
        List<String> dict = dictionary(rule.dictionaryFile);
        if (dict.isEmpty() || tokens.isEmpty()) return Optional.empty();

        Violation best = null;
        for (Token t : tokens) {
            String token = t.normalized;
            if (token.isEmpty()) continue;
            for (String w : dict) {
                int maxDist = rule.maxDistance;
                int dist = Levenshtein.distance(token, w, maxDist);
                if (dist <= maxDist) {
                    int maxLen = Math.max(token.length(), w.length());
                    double score = maxLen == 0 ? 0.0 : (1.0 - ((double) dist / (double) maxLen));
                    if (score >= rule.fuzzyThreshold) {
                        if (best == null || score > best.confidence) {
                            best = new Violation(rule, score, t.start, t.end, t.raw);
                        }
                    }
                }
            }
        }
        return Optional.ofNullable(best);
    }

    private List<String> dictionary(String file) {
        if (file == null || file.trim().isEmpty()) return Collections.emptyList();
        if (file.equals(cachedFile) && !cached.isEmpty()) return cached;

        Path p = ConfigManager.dictionariesDir().resolve(file);
        if (!Files.exists(p)) return Collections.emptyList();
        try {
            List<String> lines = Files.readAllLines(p, StandardCharsets.UTF_8);
            List<String> norm = new ArrayList<>();
            for (String line : lines) {
                if (line == null) continue;
                String s = line.trim();
                if (s.isEmpty() || s.startsWith("#")) continue;
                norm.add(Normalizer.normalizeToken(s));
            }
            cachedFile = file;
            cached = norm;
            return norm;
        } catch (Exception e) {
            ChatMod.LOGGER.error("Failed to read dictionary: {}", p, e);
            return Collections.emptyList();
        }
    }
}

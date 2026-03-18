package com.saturnx.chatmod.detect;

import com.saturnx.chatmod.config.RuleDefinition;
import com.saturnx.chatmod.config.RuleType;
import com.saturnx.chatmod.normalize.Normalizer;
import com.saturnx.chatmod.storage.PlayerMessageHistory;
import com.saturnx.chatmod.tokenize.Token;
import com.saturnx.chatmod.tokenize.Tokenizer;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public class RuleEngine {
    private final RegexDetector regexDetector = new RegexDetector();
    private final CapsDetector capsDetector = new CapsDetector();
    private final FloodDetector floodDetector = new FloodDetector();
    private final DictionaryFuzzyDetector dictionaryFuzzyDetector = new DictionaryFuzzyDetector();
    private final SpamRepeatDetector spamRepeatDetector = new SpamRepeatDetector();

    private final PlayerMessageHistory history = new PlayerMessageHistory();

    public List<Violation> analyze(UUID playerUuid, String rawMessage, List<RuleDefinition> rules,
                                  int historySize, int windowSeconds) {
        String normalized = Normalizer.normalizeForScan(rawMessage);
        List<Token> tokens = Tokenizer.tokenize(rawMessage);

        long now = Instant.now().getEpochSecond();
        history.pruneOlderThan(now - (windowSeconds + 5));

        List<Violation> out = new ArrayList<>();
        for (RuleDefinition rule : rules) {
            if (rule == null || rule.type == null) continue;

            Optional<Violation> v;
            switch (rule.type) {
                case REGEX:
                    v = regexDetector.detect(rule, rawMessage, normalized, tokens);
                    break;
                case CAPS:
                    v = capsDetector.detect(rule, rawMessage, normalized, tokens);
                    break;
                case FLOOD_SYMBOLS:
                    v = floodDetector.detect(rule, rawMessage, normalized, tokens);
                    break;
                case DICTIONARY_FUZZY:
                    v = dictionaryFuzzyDetector.detect(rule, rawMessage, normalized, tokens);
                    break;
                case SPAM_REPEAT:
                    v = spamRepeatDetector.detect(rule, rawMessage, normalized, tokens, playerUuid, now, history, historySize, windowSeconds);
                    break;
                default:
                    v = Optional.empty();
                    break;
            }
            v.ifPresent(out::add);
        }

        out.sort(Comparator.comparingInt((Violation vv) -> vv.rule.severity).reversed());
        return out;
    }
}
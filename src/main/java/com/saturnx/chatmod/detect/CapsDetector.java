package com.saturnx.chatmod.detect;

import com.saturnx.chatmod.config.RuleDefinition;
import com.saturnx.chatmod.tokenize.Token;

import java.util.List;
import java.util.Optional;

public class CapsDetector implements Detector {
    @Override
    public Optional<Violation> detect(RuleDefinition rule, String rawMessage, String normalizedMessage, List<Token> tokens) {
        if (rawMessage == null) return Optional.empty();
        int letters = 0;
        int upper = 0;
        for (int i = 0; i < rawMessage.length(); i++) {
            char c = rawMessage.charAt(i);
            if (Character.isLetter(c)) {
                letters++;
                if (Character.isUpperCase(c)) upper++;
            }
        }
        if (letters < rule.capsMinLen) return Optional.empty();
        double ratio = letters == 0 ? 0.0 : ((double) upper) / ((double) letters);
        if (ratio > rule.capsUpperRatio) {
            return Optional.of(new Violation(rule, 1.0, 0, rawMessage.length(), rawMessage));
        }
        return Optional.empty();
    }
}

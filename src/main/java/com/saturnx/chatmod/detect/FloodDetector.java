package com.saturnx.chatmod.detect;

import com.saturnx.chatmod.config.RuleDefinition;
import com.saturnx.chatmod.tokenize.Token;

import java.util.List;
import java.util.Optional;

public class FloodDetector implements Detector {
    @Override
    public Optional<Violation> detect(RuleDefinition rule, String rawMessage, String normalizedMessage, List<Token> tokens) {
        if (rawMessage == null || rawMessage.isEmpty()) return Optional.empty();

        int nonAlnum = 0;
        int maxRepeat = 1;
        int run = 1;
        for (int i = 0; i < rawMessage.length(); i++) {
            char c = rawMessage.charAt(i);
            if (!Character.isLetterOrDigit(c) && !Character.isWhitespace(c)) nonAlnum++;
            if (i > 0 && rawMessage.charAt(i - 1) == c) {
                run++;
                if (run > maxRepeat) maxRepeat = run;
            } else {
                run = 1;
            }
        }

        if (nonAlnum >= rule.floodNonAlnumThreshold || maxRepeat >= rule.floodMaxRepeatChar) {
            return Optional.of(new Violation(rule, 1.0, 0, rawMessage.length(), rawMessage));
        }
        return Optional.empty();
    }
}

package com.saturnx.chatmod.detect;

import com.saturnx.chatmod.config.RuleDefinition;
import com.saturnx.chatmod.tokenize.Token;

import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class RegexDetector implements Detector {
    @Override
    public Optional<Violation> detect(RuleDefinition rule, String rawMessage, String normalizedMessage, List<Token> tokens) {
        if (rule.regex == null || rule.regex.trim().isEmpty()) return Optional.empty();

        Pattern p;
        try {
            p = Pattern.compile(rule.regex, Pattern.UNICODE_CASE | Pattern.CASE_INSENSITIVE);
        } catch (Exception e) {
            return Optional.empty();
        }

        String hayNorm = normalizedMessage != null ? normalizedMessage : "";
        String hayRaw = rawMessage != null ? rawMessage.toLowerCase(java.util.Locale.ROOT) : "";

        Matcher m = p.matcher(hayNorm);
        boolean found = m.find();
        if (!found) {
            m = p.matcher(hayRaw);
            found = m.find();
        }
        if (!found) return Optional.empty();

        String matched = m.group();

        if (matched != null && !matched.isEmpty()) {
            String needle = matched.replace(" ", "");
            for (Token t : tokens) {
                if (t.normalized.contains(needle) || needle.contains(t.normalized)) {
                    return Optional.of(new Violation(rule, 0.95, t.start, t.end, t.raw));
                }
            }
        }

        return Optional.of(new Violation(rule, 0.9, 0, rawMessage != null ? rawMessage.length() : 0, matched));
    }
}

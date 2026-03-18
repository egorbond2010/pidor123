package com.saturnx.chatmod.tokenize;

import com.saturnx.chatmod.normalize.Normalizer;

import java.util.ArrayList;
import java.util.List;

public final class Tokenizer {
    private Tokenizer() {}

    public static List<Token> tokenize(String raw) {
        List<Token> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return out;

        int i = 0;
        int n = raw.length();
        while (i < n) {
            while (i < n && Character.isWhitespace(raw.charAt(i))) i++;
            if (i >= n) break;
            int start = i;
            while (i < n && !Character.isWhitespace(raw.charAt(i))) i++;
            int end = i;
            String token = raw.substring(start, end);
            out.add(new Token(token, start, end, Normalizer.normalizeToken(token)));
        }
        return out;
    }
}

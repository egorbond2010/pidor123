package com.saturnx.chatmod.normalize;

import java.text.Normalizer.Form;
import java.util.Locale;
import java.util.regex.Pattern;

public final class Normalizer {
    private static final Pattern MASK_CHARS = Pattern.compile("[\\*_~`'^\\\"\\\\]+", Pattern.UNICODE_CASE);
    private static final Pattern NON_ALNUM_TO_SPACE = Pattern.compile("[^\\p{L}\\p{Nd}]+", Pattern.UNICODE_CASE);
    private static final Pattern MULTI_SPACE = Pattern.compile("\\s{2,}");
    private static final Pattern REPEAT_CHARS = Pattern.compile("(.)\\1{2,}");

    private Normalizer() {}

    public static String normalizeForScan(String raw) {
        if (raw == null) return "";
        String s = java.text.Normalizer.normalize(raw, Form.NFKC);
        s = s.toLowerCase(Locale.ROOT);

        s = MASK_CHARS.matcher(s).replaceAll("");

        StringBuilder mapped = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            c = LeetMap.map(c);
            java.util.Optional<Character> conf = Confusables.latinToCyrillic(c);
            if (conf.isPresent()) c = conf.get();
            mapped.append(c);
        }
        s = mapped.toString();

        s = NON_ALNUM_TO_SPACE.matcher(s).replaceAll(" ");
        s = MULTI_SPACE.matcher(s).replaceAll(" ").trim();

        // Compress long repeats: "аааа" -> "аа"
        s = REPEAT_CHARS.matcher(s).replaceAll("$1$1");
        return s;
    }

    public static String normalizeToken(String rawToken) {
        return normalizeForScan(rawToken).replace(" ", "");
    }
}

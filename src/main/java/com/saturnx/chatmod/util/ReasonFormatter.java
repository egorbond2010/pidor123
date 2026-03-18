package com.saturnx.chatmod.util;

public final class ReasonFormatter {
    private ReasonFormatter() {
    }

    public static String capitalizeFirst(String input) {
        if (input == null) {
            return "";
        }
        String s = input.trim();
        if (s.isEmpty()) {
            return "";
        }
        int firstCodePoint = s.codePointAt(0);
        int firstLen = Character.charCount(firstCodePoint);
        String first = new String(Character.toChars(Character.toUpperCase(firstCodePoint)));
        return first + s.substring(firstLen);
    }
}

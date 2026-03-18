package com.saturnx.chatmod.normalize;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

public final class Confusables {
    private static final Map<Character, Character> LAT_TO_CYR = new HashMap<>();

    static {
        LAT_TO_CYR.put('a', '\u0430');
        LAT_TO_CYR.put('c', '\u0441');
        LAT_TO_CYR.put('e', '\u0435');
        LAT_TO_CYR.put('o', '\u043e');
        LAT_TO_CYR.put('p', '\u0440');
        LAT_TO_CYR.put('x', '\u0445');
        LAT_TO_CYR.put('y', '\u0443');
        LAT_TO_CYR.put('k', '\u043a');
        LAT_TO_CYR.put('m', '\u043c');
        LAT_TO_CYR.put('t', '\u0442');
        LAT_TO_CYR.put('b', '\u0432');
        LAT_TO_CYR.put('h', '\u043d');
    }

    private Confusables() {}

    public static Optional<Character> latinToCyrillic(char lowerLatin) {
        return Optional.ofNullable(LAT_TO_CYR.get(lowerLatin));
    }
}

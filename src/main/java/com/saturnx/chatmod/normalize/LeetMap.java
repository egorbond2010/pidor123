package com.saturnx.chatmod.normalize;

import java.util.HashMap;
import java.util.Map;

public final class LeetMap {
    private static final Map<Character, Character> MAP = new HashMap<>();

    static {
        MAP.put('0', 'o');
        MAP.put('1', 'i');
        MAP.put('3', 'e');
        MAP.put('4', 'a');
        MAP.put('5', 's');
        MAP.put('7', 't');
        MAP.put('@', 'a');
        MAP.put('$', 's');
    }

    private LeetMap() {}

    public static char map(char c) {
        Character mapped = MAP.get(c);
        return mapped != null ? mapped : c;
    }
}

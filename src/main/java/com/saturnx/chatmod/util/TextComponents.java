package com.saturnx.chatmod.util;

import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

/**
 * Helper methods for creating and manipulating Text components (Fabric 1.21).
 */
public final class TextComponents {
    private TextComponents() {}

    /**
     * Builds a text component from a raw string, highlighting a range with a given color.
     * Characters outside the range keep the default style (GRAY).
     */
    public static MutableText highlightRange(String raw, int start, int end, Formatting color) {
        if (raw == null || raw.isEmpty()) {
            return Text.literal("");
        }
        int s = Math.max(0, start);
        int e = Math.min(raw.length(), end);

        MutableText result = Text.empty();

        if (s > 0) {
            result.append(Text.literal(raw.substring(0, s)).formatted(Formatting.GRAY));
        }
        if (s < e) {
            result.append(Text.literal(raw.substring(s, e)).formatted(color));
        }
        if (e < raw.length()) {
            result.append(Text.literal(raw.substring(e)).formatted(Formatting.GRAY));
        }
        return result;
    }

    /**
     * Creates a colored literal text.
     */
    public static MutableText colored(String text, Formatting color) {
        return Text.literal(text).formatted(color);
    }

    /**
     * Appends a prefix tag like "[ChatMod]" in green.
     */
    public static MutableText prefix() {
        return Text.literal("[ChatMod] ").formatted(Formatting.GREEN);
    }
}

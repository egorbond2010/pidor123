package com.saturnx.chatmod.tokenize;

public class Token {
    public final String raw;
    public final int start;
    public final int end;
    public final String normalized;

    public Token(String raw, int start, int end, String normalized) {
        this.raw = raw;
        this.start = start;
        this.end = end;
        this.normalized = normalized;
    }
}

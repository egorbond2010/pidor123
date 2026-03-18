package com.saturnx.chatmod.detect;

import com.saturnx.chatmod.config.RuleDefinition;

public class Violation {
    public final RuleDefinition rule;
    public final double confidence;
    public final int highlightStart;
    public final int highlightEnd;
    public final String matched;

    public Violation(RuleDefinition rule, double confidence, int highlightStart, int highlightEnd, String matched) {
        this.rule = rule;
        this.confidence = confidence;
        this.highlightStart = highlightStart;
        this.highlightEnd = highlightEnd;
        this.matched = matched;
    }
}

package com.saturnx.chatmod.config;

public class RuleDefinition {
    public String id;
    public String name;
    public String reason;

    public RuleType type;

    public boolean autoEnforce = false;
    public int severity = 10;

    public String duration = "2h";
    public String commandTemplate;

    public String regex;

    public String dictionaryFile;
    public double fuzzyThreshold = 0.82;
    public int maxDistance = 2;

    public int capsMinLen = 6;
    public double capsUpperRatio = 0.5;

    public int spamRepeatThreshold = 3;

    public int floodNonAlnumThreshold = 15;
    public int floodMaxRepeatChar = 10;
}

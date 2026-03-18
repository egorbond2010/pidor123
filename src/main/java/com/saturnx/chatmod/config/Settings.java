package com.saturnx.chatmod.config;

public class Settings {
    public boolean enabled = true;

    public Mode mode = Mode.SUGGEST;
    public boolean autoEnforceGlobal = false;

    public int notifyPermissionLevel = 2;
    public boolean notifyOnlyOps = true;

    public ClickMode muteClickMode = ClickMode.RUN_COMMAND;
    public boolean executePunishmentAsConsole = true;

    public int spamWindowSeconds = 20;
    public int spamHistorySize = 5;

    // Telegram logging
    public String telegramBotToken = "";
    public String telegramChatId = "";
    public boolean telegramLogPunishments = true;
    public boolean telegramLogDetections = false;

    // Ollama LLM detection
    public boolean ollamaEnabled = true;
    public String ollamaUrl = "http://localhost:11434";
    public String ollamaModel = "qwen2.5:14b";
    public int ollamaTimeoutMs = 10000;

    // Detection routing
    public DetectionMode detectionMode = DetectionMode.AI_ONLY;

    public enum Mode {
        SUGGEST,
        AUTO
    }

    public enum ClickMode {
        RUN_COMMAND,
        SUGGEST_COMMAND
    }

    public enum DetectionMode {
        AI_ONLY,
        HYBRID
    }
}

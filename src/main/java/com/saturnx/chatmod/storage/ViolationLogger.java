package com.saturnx.chatmod.storage;

import com.saturnx.chatmod.ChatMod;
import com.saturnx.chatmod.config.ConfigManager;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

public final class ViolationLogger {
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private ViolationLogger() {}

    public static void log(String sender, String message, String ruleName, double confidence, String command) {
        try {
            Path logFile = ConfigManager.configDir().resolve("violations.log");
            String line = String.format("[%s] sender=%s rule=%s conf=%.2f cmd=%s msg=%s%n",
                    LocalDateTime.now().format(FMT), sender, ruleName, confidence, command, message);
            Files.writeString(logFile, line, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            ChatMod.LOGGER.warn("[ChatMod] Failed to write violation log: {}", e.getMessage());
        }
    }
}

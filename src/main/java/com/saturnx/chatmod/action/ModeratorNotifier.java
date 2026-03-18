package com.saturnx.chatmod.action;

import com.saturnx.chatmod.ChatMod;
import com.saturnx.chatmod.config.ConfigManager;
import com.saturnx.chatmod.config.Settings;
import com.saturnx.chatmod.storage.MessageHistory;
import com.saturnx.chatmod.telegram.TelegramNotifier;

import net.minecraft.client.MinecraftClient;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ModeratorNotifier {
    private volatile TelegramNotifier telegram;
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss");
    private static final Pattern DURATION_PATTERN = Pattern.compile(
            "\\b(\\d+[hHdDmM])\\b");

    public void refreshTelegram() {
        Settings s = ConfigManager.settings();
        if (s != null && s.telegramBotToken != null && !s.telegramBotToken.isEmpty()) {
            telegram = new TelegramNotifier(s.telegramBotToken, s.telegramChatId);
            ChatMod.LOGGER.info("[ChatMod] Telegram configured: bot={}..., chat={}",
                    s.telegramBotToken.substring(0, Math.min(10, s.telegramBotToken.length())), s.telegramChatId);
        } else {
            ChatMod.LOGGER.warn("[ChatMod] Telegram NOT configured (empty token)");
        }
    }

    /**
     * Send detection notification (when AI or local detection finds a violation).
     */
    public void notifyDetection(String sender, String message, String ruleName, double confidence) {
        Settings s = ConfigManager.settings();
        if (s == null || !s.telegramLogDetections) return;

        TelegramNotifier tg = telegram;
        if (tg == null || !tg.isConfigured()) return;

        // Simple detection notification (not a punishment yet)
        String text = "\uD83D\uDD0D <b>Обнаружение</b>\n"
                + "Игрок: <code>" + esc(sender) + "</code>\n"
                + "Правило: " + esc(ruleName) + "\n"
                + "Уверенность: " + formatConfidence(confidence) + "\n"
                + "Сообщение: <code>" + esc(message) + "</code>";
        ChatMod.LOGGER.info("[ChatMod] Sending TG detection: {}", sender);
        tg.sendAsync(text);
    }

    /**
     * Full moderation log — sent when a punishment command is executed.
     * Matches the exact format from Forge version.
     */
    public void notifyPunishment(String sender, String command) {
        notifyPunishment(sender, command, null, 0.0, null);
    }

    public void notifyPunishment(String sender, String command, String ruleName, double confidence, String violatorMessage) {
        Settings s = ConfigManager.settings();
        if (s == null || !s.telegramLogPunishments) return;

        TelegramNotifier tg = telegram;
        if (tg == null || !tg.isConfigured()) return;

        String now = LocalDateTime.now().format(FMT);
        String moderator = getModeratorName();
        String reason = extractReason(command, ruleName);
        String duration = extractDuration(command);

        StringBuilder sb = new StringBuilder();
        sb.append("<b>Модерация</b>\n");
        sb.append("Время: ").append(now).append("\n");
        sb.append("Модератор: ").append(esc(moderator)).append("\n");
        sb.append("Нарушитель: <code>").append(esc(sender != null ? sender : "(unknown)")).append("</code>\n");
        sb.append("Правило: ").append(esc(ruleName != null ? ruleName : extractRuleFromCmd(command))).append("\n");
        sb.append("Причина: ").append(esc(reason)).append("\n");
        if (duration != null && !duration.isEmpty()) {
            sb.append("Длительность: ").append(esc(duration)).append("\n");
        }
        sb.append("Уверенность: ").append(formatConfidence(confidence)).append("\n");
        sb.append("Команда: <code>").append(esc(command)).append("</code>\n");

        sb.append("\nПолный лог команды модератора:\n");
        sb.append("<code>").append(esc(command)).append(" (").append(now).append(")</code>\n");

        sb.append("\nПолный лог сообщения нарушителя:\n");
        if (sender != null && !sender.isEmpty()) {
            String history = MessageHistory.formatHistory(sender);
            sb.append("<code>").append(esc(history)).append("</code>");
        } else {
            sb.append("<code>(manual command)</code>");
        }

        ChatMod.LOGGER.info("[ChatMod] Sending TG punishment log: {} -> {}", sender, command);
        tg.sendAsync(sb.toString());
    }

    private static String getModeratorName() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player != null) {
            return mc.player.getName().getString();
        }
        return "Unknown";
    }

    private static String extractReason(String command, String ruleName) {
        if (ruleName != null && !ruleName.isEmpty()) {
            // Strip prefix like "AI:" or "Local:" or "Manual:"
            String clean = ruleName;
            if (clean.contains(":")) {
                clean = clean.substring(clean.indexOf(':') + 1).trim();
            }
            if (!clean.isEmpty()) return clean;
        }
        // Try to extract from command
        if (command == null) return "Unknown";
        // /tempmute Nick 2h Reason -> parts after duration
        // /warn Nick Reason
        // /ban Nick Reason
        String[] parts = command.split("\\s+");
        if (parts.length >= 3) {
            if (parts[0].equalsIgnoreCase("/tempmute") || parts[0].equalsIgnoreCase("/tempban")) {
                // /tempmute Nick Duration Reason...
                if (parts.length >= 4) {
                    return String.join(" ", java.util.Arrays.copyOfRange(parts, 3, parts.length));
                }
            } else {
                // /warn Nick Reason... or /ban Nick Reason...
                return String.join(" ", java.util.Arrays.copyOfRange(parts, 2, parts.length));
            }
        }
        return "Unknown";
    }

    private static String extractDuration(String command) {
        if (command == null) return null;
        Matcher m = DURATION_PATTERN.matcher(command);
        if (m.find()) {
            return m.group(1);
        }
        return null;
    }

    private static String extractRuleFromCmd(String command) {
        if (command == null) return "Command";
        String[] parts = command.split("\\s+");
        if (parts.length > 0) {
            return "Command: " + parts[0];
        }
        return "Command";
    }

    private static String formatConfidence(double confidence) {
        if (confidence <= 0) return "100%";
        return (int)(confidence * 100) + "%";
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}

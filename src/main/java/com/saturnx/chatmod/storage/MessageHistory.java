package com.saturnx.chatmod.storage;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks recent chat messages per player for TG logging.
 * When a punishment is issued, we can show the full message history.
 */
public final class MessageHistory {

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss");
    private static final int MAX_PER_PLAYER = 30;
    private static final long EXPIRE_MS = 10 * 60 * 1000L; // 10 minutes

    public record Entry(String sender, String message, String timestamp) {}

    private static final Map<String, Deque<Entry>> history = new ConcurrentHashMap<>();

    private MessageHistory() {}

    /**
     * Record a chat message from a player.
     */
    public static void record(String sender, String message) {
        if (sender == null || message == null) return;
        String key = sender.toLowerCase();
        String ts = LocalDateTime.now().format(FMT);

        Deque<Entry> deque = history.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (deque) {
            deque.addLast(new Entry(sender, message, ts));
            while (deque.size() > MAX_PER_PLAYER) {
                deque.pollFirst();
            }
        }
    }

    /**
     * Get recent messages for a player (newest last).
     */
    public static List<Entry> getHistory(String sender) {
        if (sender == null) return List.of();
        Deque<Entry> deque = history.get(sender.toLowerCase());
        if (deque == null) return List.of();
        synchronized (deque) {
            return new ArrayList<>(deque);
        }
    }

    /**
     * Format message history as text for TG.
     */
    public static String formatHistory(String sender) {
        List<Entry> entries = getHistory(sender);
        if (entries.isEmpty()) return "(нет сообщений)";

        StringBuilder sb = new StringBuilder();
        for (Entry e : entries) {
            sb.append("[").append(e.timestamp()).append("] ")
              .append(e.sender()).append(": ")
              .append(e.message()).append("\n");
        }
        return sb.toString().trim();
    }

    /**
     * Clean up old entries. Call periodically.
     */
    public static void cleanup() {
        // Simple: just remove empty deques
        history.entrySet().removeIf(e -> {
            Deque<Entry> d = e.getValue();
            synchronized (d) {
                return d.isEmpty();
            }
        });
    }
}

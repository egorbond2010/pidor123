package com.saturnx.chatmod.storage;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class PlayerMessageHistory {
    public static class Entry {
        public final long epochSeconds;
        public final String normalized;

        public Entry(long epochSeconds, String normalized) {
            this.epochSeconds = epochSeconds;
            this.normalized = normalized;
        }
    }

    private final Map<UUID, Deque<Entry>> byPlayer = new HashMap<>();

    public synchronized Deque<Entry> history(UUID uuid, int maxSize) {
        Deque<Entry> q = byPlayer.computeIfAbsent(uuid, u -> new ArrayDeque<>());
        while (q.size() > maxSize) q.removeFirst();
        return q;
    }

    public synchronized void pruneOlderThan(long minEpochSeconds) {
        for (Deque<Entry> q : byPlayer.values()) {
            while (!q.isEmpty() && q.peekFirst().epochSeconds < minEpochSeconds) q.removeFirst();
        }
    }
}

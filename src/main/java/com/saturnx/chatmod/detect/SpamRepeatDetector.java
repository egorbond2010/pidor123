package com.saturnx.chatmod.detect;

import com.saturnx.chatmod.config.RuleDefinition;
import com.saturnx.chatmod.storage.PlayerMessageHistory;
import com.saturnx.chatmod.tokenize.Token;

import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.Iterator;

public class SpamRepeatDetector {
    public Optional<Violation> detect(RuleDefinition rule,
                                     String rawMessage,
                                     String normalizedMessage,
                                     List<Token> tokens,
                                     UUID playerUuid,
                                     long nowEpochSeconds,
                                     PlayerMessageHistory history,
                                     int historySize,
                                     int windowSeconds) {
        if (playerUuid == null || normalizedMessage == null || normalizedMessage.isEmpty())
            return Optional.empty();

        Deque<PlayerMessageHistory.Entry> q = history.history(playerUuid, historySize);

        long cutoff = nowEpochSeconds - windowSeconds;
        while (!q.isEmpty() && q.peekFirst().epochSeconds < cutoff) q.removeFirst();

        q.addLast(new PlayerMessageHistory.Entry(nowEpochSeconds, normalizedMessage));
        while (q.size() > historySize) q.removeFirst();

        int sameTail = 0;
        String last = null;
        for (PlayerMessageHistory.Entry e : q) last = e.normalized;
        if (last == null) return Optional.empty();

        for (Iterator<PlayerMessageHistory.Entry> it = q.descendingIterator(); it.hasNext(); ) {
            PlayerMessageHistory.Entry e = it.next();
            if (last.equals(e.normalized)) sameTail++;
            else break;
        }

        if (sameTail >= rule.spamRepeatThreshold) {
            return Optional.of(new Violation(rule, 1.0, 0, rawMessage != null ? rawMessage.length() : 0, rawMessage));
        }
        return Optional.empty();
    }
}

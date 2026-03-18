package com.saturnx.chatmod.detect;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.saturnx.chatmod.ChatMod;
import com.saturnx.chatmod.client.DetectionPopup;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.text.HoverEvent;
import net.minecraft.text.Text;

/**
 * Detects Reach cheats from STEALER anti-cheat messages.
 * Tracks per-player Reach triggers and proposes bans when conditions are met:
 *   1) count > 15 AND ping <= 140ms  →  /banip for cheats
 *   2) distance > 3.9 AND count > 6 AND ping <= 140ms  →  /banip for soft
 */
public final class ReachDetector {

    // ── Per-player tracking ──
    private static final Map<String, PlayerReachData> players = new ConcurrentHashMap<>();

    // ── Patterns ──

    // Reach line: "Reach C:19.8 | 45tp"
    private static final Pattern REACH_LINE = Pattern.compile(
            "Reach\\s+C:(\\d+(?:\\.\\d+)?)\\s*[|│]\\s*(\\d+)\\s*tp",
            Pattern.CASE_INSENSITIVE);

    // STEALER fail line: "STEALER | Игрок pipidaster66 провалил"
    private static final Pattern STEALER_FAIL = Pattern.compile(
            "(?:STEALER|s\u1d1b\u1d07\u1d00\u029f\u1d07\u0280)\\s*[|│]\\s*Игрок\\s+(\\S+)\\s+провалил",
            Pattern.CASE_INSENSITIVE);

    // Hover-text patterns
    private static final Pattern H_PLAYER = Pattern.compile("Игрок:\\s*(\\S+)");
    private static final Pattern H_PING   = Pattern.compile("Пинг:\\s*(\\d+)\\s*ms");
    private static final Pattern H_MAX    = Pattern.compile("max:\\s*(\\d+(?:\\.\\d+)?)");

    // ── Thresholds ──
    private static final int    COUNT_HARD = 15;    // > 15 triggers → ban
    private static final int    COUNT_SOFT = 6;     // > 6 triggers  (with distance)
    private static final double DIST_SOFT  = 3.9;   // > 3.9 blocks  → soft ban
    private static final int    PING_MAX   = 140;   // ping <= 140 ms

    // ── Buffers for correlating Reach ↔ STEALER messages ──
    //  Reach line may come before or after the STEALER fail line.

    // Buffer when Reach line arrives first (no player name yet)
    private static volatile boolean reachBuffered   = false;
    private static volatile long    reachBufferTime = 0;
    private static volatile int     reachBufPing    = -1;
    private static volatile double  reachBufDist    = 0;

    // Buffer when STEALER fail arrives first (no Reach confirmation yet)
    private static volatile String  stealerBufPlayer = null;
    private static volatile long    stealerBufTime   = 0;
    private static volatile int     stealerBufPing   = -1;
    private static volatile double  stealerBufDist   = 0;

    private ReachDetector() {}

    // ── Player data ──────────────────────────────────────
    static class PlayerReachData {
        final String name;
        int count = 0;
        double maxDistance = 0;
        int lastPing = -1;
        long lastSeen = 0;
        boolean hardBanProposed = false;
        boolean softBanProposed = false;

        PlayerReachData(String name) { this.name = name; }
    }

    // ═══════════════════════════════════════════════════════
    //  MAIN ENTRY POINT
    // ═══════════════════════════════════════════════════════

    /**
     * Process an incoming message for Reach tracking.
     * Call BEFORE isSystemMessage filtering so both Reach lines
     * and STEALER fail lines are captured.
     *
     * @return true if the message was Reach/STEALER-related
     */
    public static boolean process(Text message) {
        String plain = message.getString();
        if (plain == null || plain.isEmpty()) return false;

        // Extract hover text from the Text component tree
        String hoverText = extractHoverText(message);

        // ── 1) Reach line? ──
        Matcher reachM = REACH_LINE.matcher(plain);
        if (reachM.find()) {
            onReachLine(hoverText);
            return true;
        }

        // ── 2) STEALER fail line? ──
        Matcher failM = STEALER_FAIL.matcher(plain);
        if (failM.find()) {
            String player = failM.group(1);
            onStealerFail(player, hoverText);
            return true;
        }

        return false;
    }

    // ═══════════════════════════════════════════════════════
    //  REACH LINE
    // ═══════════════════════════════════════════════════════

    private static void onReachLine(String hoverText) {
        String player = null;
        int ping = -1;
        double distance = 0;

        if (hoverText != null) {
            player   = matchGroup(hoverText, H_PLAYER);
            ping     = matchInt(hoverText, H_PING, -1);
            distance = matchDouble(hoverText, H_MAX, 0);
        }

        if (player != null) {
            // Hover text gave us the player — record directly
            if (ping < 0) ping = getTabListPing(player);
            recordTrigger(player, ping, distance);
            return;
        }

        // Check if a STEALER fail was buffered (STEALER line came first)
        if (stealerBufPlayer != null && System.currentTimeMillis() - stealerBufTime < 2000) {
            String bufPlayer = stealerBufPlayer;
            int bufPing = stealerBufPing;
            double bufDist = stealerBufDist;
            stealerBufPlayer = null; // consumed

            if (ping < 0 && bufPing >= 0) ping = bufPing;
            if (distance <= 0 && bufDist > 0) distance = bufDist;
            if (ping < 0) ping = getTabListPing(bufPlayer);
            recordTrigger(bufPlayer, ping, distance);
            return;
        }

        // No player info yet — buffer Reach data for next STEALER fail line
        reachBuffered   = true;
        reachBufferTime = System.currentTimeMillis();
        reachBufPing    = ping;
        reachBufDist    = distance;
    }

    // ═══════════════════════════════════════════════════════
    //  STEALER FAIL LINE
    // ═══════════════════════════════════════════════════════

    private static void onStealerFail(String player, String hoverText) {
        int ping = -1;
        double distance = 0;

        if (hoverText != null) {
            ping     = matchInt(hoverText, H_PING, -1);
            distance = matchDouble(hoverText, H_MAX, 0);
        }

        // Check if a Reach line was buffered (Reach line came first)
        if (reachBuffered && System.currentTimeMillis() - reachBufferTime < 2000) {
            reachBuffered = false; // consumed
            if (ping < 0 && reachBufPing >= 0) ping = reachBufPing;
            if (distance <= 0 && reachBufDist > 0) distance = reachBufDist;
            if (ping < 0) ping = getTabListPing(player);
            recordTrigger(player, ping, distance);
            return;
        }

        // No preceding Reach line — buffer STEALER fail data
        // so the next Reach line (if it follows) can correlate
        stealerBufPlayer = player;
        stealerBufTime   = System.currentTimeMillis();
        stealerBufPing   = ping;
        stealerBufDist   = distance;
    }

    // ═══════════════════════════════════════════════════════
    //  TRIGGER RECORDING & CONDITION CHECKS
    // ═══════════════════════════════════════════════════════

    private static void recordTrigger(String player, int ping, double distance) {
        PlayerReachData data = players.computeIfAbsent(player, PlayerReachData::new);

        data.count++;
        data.lastSeen = System.currentTimeMillis();
        if (ping >= 0) data.lastPing = ping;
        if (distance > data.maxDistance) data.maxDistance = distance;

        ChatMod.LOGGER.info("[ReachDetector] {} | count={} ping={} maxDist={}",
                player, data.count, data.lastPing, String.format("%.2f", data.maxDistance));

        checkConditions(data);
    }

    private static void checkConditions(PlayerReachData data) {
        // ── Condition 1: count > 15 AND ping <= 140 → ban ──
        if (!data.hardBanProposed
                && data.count > COUNT_HARD
                && data.lastPing >= 0
                && data.lastPing <= PING_MAX) {

            data.hardBanProposed = true;

            String cat = "Reach (" + data.count + "x, пинг " + data.lastPing + "ms)";
            String cmd = "/banip " + data.name + " Читы [CA]";

            ChatMod.LOGGER.info("[ReachDetector] BAN proposal: {} → {}", data.name, cat);
            MinecraftClient.getInstance().execute(() ->
                    DetectionPopup.push(data.name, "STEALER Reach", cat, cmd, "STEALER"));
        }

        // ── Condition 2: distance > 3.9 AND count > 6 AND ping <= 140 → soft ban ──
        if (!data.softBanProposed
                && data.maxDistance > DIST_SOFT
                && data.count > COUNT_SOFT
                && data.lastPing >= 0
                && data.lastPing <= PING_MAX) {

            data.softBanProposed = true;

            String cat = "Reach Soft (dist " + String.format("%.2f", data.maxDistance)
                    + ", " + data.count + "x, пинг " + data.lastPing + "ms)";
            String cmd = "/banip " + data.name + " Софт [CA]";

            ChatMod.LOGGER.info("[ReachDetector] SOFT BAN proposal: {} → {}", data.name, cat);
            MinecraftClient.getInstance().execute(() ->
                    DetectionPopup.push(data.name, "STEALER Reach", cat, cmd, "STEALER"));
        }
    }

    // ═══════════════════════════════════════════════════════
    //  TAB-LIST PING FALLBACK
    // ═══════════════════════════════════════════════════════

    private static int getTabListPing(String playerName) {
        try {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc.getNetworkHandler() == null) return -1;

            // Exact match
            PlayerListEntry entry = mc.getNetworkHandler().getPlayerListEntry(playerName);
            if (entry != null) return entry.getLatency();

            // Case-insensitive fallback
            for (PlayerListEntry e : mc.getNetworkHandler().getPlayerList()) {
                if (e.getProfile().getName().equalsIgnoreCase(playerName)) {
                    return e.getLatency();
                }
            }
        } catch (Exception ignored) {}
        return -1;
    }

    // ═══════════════════════════════════════════════════════
    //  HOVER TEXT EXTRACTION
    // ═══════════════════════════════════════════════════════

    private static String extractHoverText(Text text) {
        // Check this component
        HoverEvent hover = text.getStyle().getHoverEvent();
        if (hover != null) {
            Text content = hover.getValue(HoverEvent.Action.SHOW_TEXT);
            if (content != null) {
                String s = content.getString();
                if (s != null && !s.isEmpty()) return s;
            }
        }
        // Recurse into siblings
        for (Text sibling : text.getSiblings()) {
            String result = extractHoverText(sibling);
            if (result != null) return result;
        }
        return null;
    }

    // ═══════════════════════════════════════════════════════
    //  PATTERN HELPERS
    // ═══════════════════════════════════════════════════════

    private static String matchGroup(String text, Pattern p) {
        Matcher m = p.matcher(text);
        return m.find() ? m.group(1) : null;
    }

    private static int matchInt(String text, Pattern p, int def) {
        Matcher m = p.matcher(text);
        if (m.find()) {
            try { return Integer.parseInt(m.group(1)); }
            catch (NumberFormatException ignored) {}
        }
        return def;
    }

    private static double matchDouble(String text, Pattern p, double def) {
        Matcher m = p.matcher(text);
        if (m.find()) {
            try { return Double.parseDouble(m.group(1)); }
            catch (NumberFormatException ignored) {}
        }
        return def;
    }

    // ═══════════════════════════════════════════════════════
    //  CLEANUP
    // ═══════════════════════════════════════════════════════

    /** Remove stale player data (5 min timeout). Call from onTick. */
    public static void cleanup() {
        long now = System.currentTimeMillis();
        players.entrySet().removeIf(e -> now - e.getValue().lastSeen > 300_000);
    }
}

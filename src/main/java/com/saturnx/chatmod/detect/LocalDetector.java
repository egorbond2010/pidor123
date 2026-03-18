package com.saturnx.chatmod.detect;

import java.io.InputStream;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;

import com.saturnx.chatmod.ChatMod;

/**
 * Local chat violation detector powered by tiny transformer ONNX.
 * Uses a pre-trained supervised model for contextual classification.
 * Falls back to caps/flood/spam heuristics for behavioral violations.
 */
public final class LocalDetector {

    // ── ONNX model ──
    private static final TinyOnnxClassifier classifier = new TinyOnnxClassifier();
    private static final float CONFIDENCE_THRESHOLD = 0.60f;

    // ── Spam tracking ──
    private static final Map<String, Deque<MessageRecord>> playerHistory = new ConcurrentHashMap<>();
    private static final int MAX_HISTORY = 20;
    private record MessageRecord(String text, long timestamp) {}

    /** Returned when a violation is detected. */
    public record LocalResult(String category, String command) {}

    private LocalDetector() {}

    // ── Category → punishment mapping ──
    private static final Map<String, PunishmentInfo> CATEGORY_MAP = Map.ofEntries(
        Map.entry("threat",         new PunishmentInfo("Угроза расправой",           "/tempmute %s 2d 3.9")),
        Map.entry("suicide",        new PunishmentInfo("Призыв к суициду",           "/tempmute %s 2d Призыв к суициду")),
        Map.entry("admin_project",  new PunishmentInfo("Оск. Администрации/Проекта", "/tempmute %s 2d Оскр. проекта / Оск.Администрации")),
        Map.entry("polit_slurs",    new PunishmentInfo("Оскорбление нации",          "/tempmute %s 7d 2.23")),
        Map.entry("polit_slogans",  new PunishmentInfo("Полит. лозунги",             "/tempmute %s 1d 2.23")),
        Map.entry("oskrod",         new PunishmentInfo("Оскр. Родных",               "/tempmute %s 1d Оскр. Родных")),
        Map.entry("ypomrod",        new PunishmentInfo("Упом. Родных",               "/tempmute %s 16h Упом. Родных")),
        Map.entry("popr",           new PunishmentInfo("Попрошайничество",           "/tempmute %s 12h Попрошайничество")),
        Map.entry("provoke",        new PunishmentInfo("Провокация",                 "/tempmute %s 2h Провокация")),
        Map.entry("osk",            new PunishmentInfo("Оскорбление",                "/tempmute %s 2h Оск.")),
        Map.entry("nead",           new PunishmentInfo("Неадекватное поведение",      "/warn %s Неадекватное Поведение")),
        Map.entry("osk_light",      new PunishmentInfo("Лёгкое оскорб.",             "/warn %s Оск."))
    );

    private record PunishmentInfo(String displayName, String commandTemplate) {}

    // ═══════════════════════════════════════════════════════
    //  INIT
    // ═══════════════════════════════════════════════════════

    /** Load tiny transformer ONNX model from resources. Call once at mod init. */
    public static void init() {
        try {
            InputStream modelStream = LocalDetector.class.getResourceAsStream("/chatmod_defaults/chatmod_tiny.onnx");
            InputStream modelDataStream = LocalDetector.class.getResourceAsStream("/chatmod_defaults/chatmod_tiny.onnx.data");
            InputStream vocabStream = LocalDetector.class.getResourceAsStream("/chatmod_defaults/onnx_vocab.txt");
            InputStream labelsStream = LocalDetector.class.getResourceAsStream("/chatmod_defaults/onnx_labels.json");

            if (modelStream == null || vocabStream == null || labelsStream == null) {
                ChatMod.LOGGER.warn("[LocalDetector] ONNX assets missing. model={}, modelData={}, vocab={}, labels={}. Local ML disabled; heuristics still active.",
                        modelStream != null, modelDataStream != null, vocabStream != null, labelsStream != null);
                return;
            }

            long start = System.currentTimeMillis();
            classifier.load(modelStream, modelDataStream, vocabStream, labelsStream);
            long elapsed = System.currentTimeMillis() - start;
            ChatMod.LOGGER.info("[LocalDetector] Tiny ONNX model loaded in {}ms", elapsed);
        } catch (Exception e) {
            ChatMod.LOGGER.error("[LocalDetector] Failed to load tiny ONNX model", e);
        }
    }

    // ═══════════════════════════════════════════════════════
    //  MAIN CHECK
    // ═══════════════════════════════════════════════════════

    /**
     * Check a message for violations.
     * Uses ONNX tiny transformer for content classification + heuristics for caps/flood/spam.
     * Returns null if clean.
     */
    public static LocalResult check(String sender, String message) {
        if (message == null || message.isEmpty()) return null;

        // 1) ONNX classification
        if (classifier.isLoaded()) {
            // Normalize: strip evasions (repeated chars)
            String cleanMsg = message.replaceAll("(.)\\1{2,}", "$1");
            // Try both original and cleaned
            LocalResult onnxResult = classifyWithOnnx(sender, message);
            if (onnxResult != null) return onnxResult;

            if (!cleanMsg.equals(message)) {
                onnxResult = classifyWithOnnx(sender, cleanMsg);
                if (onnxResult != null) return onnxResult;
            }
        }

        // 2) Behavioral heuristics (no ML needed)
        // FLOOD
        LocalResult flood = checkFlood(sender, message);
        if (flood != null) return flood;

        // CAPS
        LocalResult caps = checkCaps(sender, message);
        if (caps != null) return caps;

        // SPAM
        LocalResult spam = checkSpam(sender, message);
        if (spam != null) return spam;

        return null;
    }

    // ═══════════════════════════════════════════════════════
    //  ONNX CLASSIFICATION
    // ═══════════════════════════════════════════════════════

    private static LocalResult classifyWithOnnx(String sender, String text) {
        TinyOnnxClassifier.Prediction pred = classifier.predict(text);

        // Skip "clean" predictions
        if ("clean".equals(pred.label())) return null;

        // Check confidence threshold
        if (pred.score() < CONFIDENCE_THRESHOLD) {
            ChatMod.LOGGER.debug("[LocalDetector] ONNX low confidence: {} = {} ({})",
                    text.length() > 50 ? text.substring(0, 50) + "..." : text,
                    pred.label(), pred.score());
            return null;
        }

        PunishmentInfo info = CATEGORY_MAP.get(pred.label());
        if (info == null) {
            ChatMod.LOGGER.warn("[LocalDetector] Unknown ONNX label: {}", pred.label());
            return null;
        }

        String command = String.format(info.commandTemplate, sender);
        ChatMod.LOGGER.info("[LocalDetector] ONNX detected: [{}] {} | {} > {}",
                pred.label(), pred.score(), sender, text.length() > 80 ? text.substring(0, 80) : text);

        return new LocalResult(info.displayName, command);
    }

    // ═══════════════════════════════════════════════════════
    //  BEHAVIORAL HEURISTICS
    // ═══════════════════════════════════════════════════════

    private static LocalResult checkCaps(String sender, String message) {
        if (message.length() <= 5) return null;

        int letters = 0, upper = 0;
        for (int i = 0; i < message.length(); i++) {
            char c = message.charAt(i);
            if (Character.isLetter(c)) {
                letters++;
                if (Character.isUpperCase(c)) upper++;
            }
        }
        if (letters < 4) return null;
        if ((double) upper / letters > 0.5) {
            return new LocalResult("Капс", "/tempmute " + sender + " 2h Капс");
        }
        return null;
    }

    private static LocalResult checkFlood(String sender, String message) {
        if (message.length() <= 15) return null;

        // 5+ identical chars in a row
        if (message.matches(".*?(.)\\1{4,}.*")) {
            return new LocalResult("Флуд", "/tempmute " + sender + " 2h Флуд");
        }

        // Repeated short patterns
        for (int patLen = 1; patLen <= 4; patLen++) {
            if (message.length() < patLen * 5) continue;
            String pat = message.substring(0, patLen);
            int repeats = 0, pos = 0;
            while (pos + patLen <= message.length()) {
                if (message.substring(pos, pos + patLen).equals(pat)) {
                    repeats++;
                    pos += patLen;
                } else break;
            }
            if (repeats >= 5 && (repeats * patLen) >= message.length() * 0.8) {
                return new LocalResult("Флуд", "/tempmute " + sender + " 2h Флуд");
            }
        }
        return null;
    }

    private static LocalResult checkSpam(String sender, String message) {
        long now = System.currentTimeMillis();
        String key = sender.toLowerCase();
        String normalized = message.toLowerCase().trim();

        Deque<MessageRecord> history = playerHistory.computeIfAbsent(key, k -> new ConcurrentLinkedDeque<>());

        while (!history.isEmpty() && (now - history.peekFirst().timestamp) > 60_000) {
            history.pollFirst();
        }

        int similar = 0;
        for (MessageRecord rec : history) {
            if (isSimilar(rec.text, normalized)) similar++;
        }

        history.addLast(new MessageRecord(normalized, now));
        if (history.size() > MAX_HISTORY) history.pollFirst();

        if (similar >= 2) {
            return new LocalResult("Спам", "/tempmute " + sender + " 2h Спам");
        }
        return null;
    }

    private static boolean isSimilar(String a, String b) {
        if (a.equals(b)) return true;
        int shorter = Math.min(a.length(), b.length());
        int longer = Math.max(a.length(), b.length());
        if (shorter == 0) return false;
        if ((double) shorter / longer > 0.7) {
            int common = lcsLen(a, b);
            return (double) common / longer > 0.7;
        }
        return false;
    }

    private static int lcsLen(String a, String b) {
        int j = 0, count = 0;
        for (int i = 0; i < a.length() && j < b.length(); i++) {
            if (a.charAt(i) == b.charAt(j)) { count++; j++; }
        }
        return count;
    }

    /** Clean up old spam data. */
    public static void cleanup() {
        long now = System.currentTimeMillis();
        playerHistory.entrySet().removeIf(e -> {
            Deque<MessageRecord> d = e.getValue();
            while (!d.isEmpty() && (now - d.peekFirst().timestamp) > 60_000) d.pollFirst();
            return d.isEmpty();
        });
    }
}

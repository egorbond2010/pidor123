package com.saturnx.chatmod.client;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.saturnx.chatmod.ChatMod;
import com.saturnx.chatmod.action.ModeratorNotifier;
import com.saturnx.chatmod.action.PunishmentExecutor;
import com.saturnx.chatmod.config.ConfigManager;
import com.saturnx.chatmod.config.Settings;
import com.saturnx.chatmod.detect.LocalDetector;
import com.saturnx.chatmod.detect.OllamaDetector;
import com.saturnx.chatmod.detect.ReachDetector;
import com.saturnx.chatmod.detect.RuleEngine;
import com.saturnx.chatmod.detect.Violation;
import com.saturnx.chatmod.normalize.Normalizer;
import com.saturnx.chatmod.storage.MessageHistory;
import com.saturnx.chatmod.storage.ViolationLogger;
import com.saturnx.chatmod.util.TextComponents;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.hud.ChatHud;
import net.minecraft.client.gui.hud.ChatHudLine;
import com.saturnx.chatmod.mixin.ChatHudAccessor;
import net.minecraft.text.ClickEvent;
import net.minecraft.text.HoverEvent;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.text.TranslatableTextContent;
import net.minecraft.util.Formatting;

/**
 * Client-side chat handler for Fabric 1.21.
 * Replaces the old Forge ClientForgeEvents.
 */
public final class ClientChatHandler {
    private static final RuleEngine ENGINE = new RuleEngine();
    private static final PunishmentExecutor EXECUTOR = new PunishmentExecutor();
    private static final ModeratorNotifier NOTIFIER = new ModeratorNotifier();
    private static OllamaDetector ollamaDetector;
    private static boolean greeted = false;

    // STEALER auto-ban: pattern for "Fighting suspiciously" messages
    private static final Pattern STEALER_PATTERN = Pattern.compile(
            "STEALER\\s*\\|\\s*Игрок\\s+(\\S+)\\s+возможно использует\\s+Fighting suspiciously",
            Pattern.CASE_INSENSITIVE);

    // Pending STEALER confirmation (Q key to confirm ban within 30 sec)
    private static final Map<String, Long> pendingStealerBans = new ConcurrentHashMap<>();

    private ClientChatHandler() {}

    public static void init() {
        Settings s = ConfigManager.settings();
        if (s != null && s.ollamaEnabled) {
            ollamaDetector = new OllamaDetector(s.ollamaUrl, s.ollamaModel, s.ollamaTimeoutMs);
        }
        NOTIFIER.refreshTelegram();
    }

    /**
     * Called when a game (system) message is received. Returns modified Text or original.
     */
    public static Text onGameMessage(Text message, boolean overlay) {
        // Process all messages including overlay (additional chat tabs)
        // Only skip actual HUD overlays like action bar
        if (overlay) return message;

        Settings settings = ConfigManager.settings();
        if (settings == null || !settings.enabled) return message;

        String plainText = message.getString();
        if (plainText == null || plainText.isEmpty()) return message;

        // Log all incoming messages for debugging
        ChatMod.LOGGER.info("[ChatMod] MODIFY_GAME: overlay={}, text='{}'",
                overlay, plainText.length() > 100 ? plainText.substring(0, 100) : plainText);

        // Skip our own messages
        if (plainText.startsWith("[ChatMod]")) return message;

        // Track STEALER Reach violations (before system-message filter)
        ReachDetector.process(message);

        // Skip system messages (punishment notifications, server announcements, etc.)
        if (isSystemMessage(plainText)) {
            ChatMod.LOGGER.debug("[ChatMod] Skipped system message: {}", plainText.length() > 60 ? plainText.substring(0, 60) : plainText);
            return message;
        }

        // Check for STEALER detection
        Text stealerResult = handleStealer(plainText);
        if (stealerResult != null) return stealerResult;

        // Try to parse sender and content
        ParsedChat parsed = ParsedChat.tryParse(message);
        if (parsed == null || parsed.sender == null || parsed.content == null) {
            ChatMod.LOGGER.debug("[ChatMod] MODIFY_GAME parse failed: {}", plainText);
            return message;
        }

        // Own messages — still check them (for testing / self-moderation)
        MinecraftClient mc = MinecraftClient.getInstance();

        // Skip staff messages (helpers, moderators, admins, spectators)
        if (isStaffMessage(plainText)) {
            ChatMod.LOGGER.debug("[ChatMod] Skipped staff message from {}: {}", parsed.sender, plainText.length() > 60 ? plainText.substring(0, 60) : plainText);
            return message;
        }

        ChatMod.LOGGER.debug("[ChatMod] MODIFY_GAME parsed: sender={}, content={}", parsed.sender, parsed.content);

        // Record message in history for TG log
        MessageHistory.record(parsed.sender, parsed.content);

        // Check AI_ONLY or HYBRID mode
        if (settings.detectionMode == Settings.DetectionMode.AI_ONLY) {
            return handleAiDetection(message, parsed, settings);
        } else {
            // HYBRID: run local rules first, then AI
            Text localResult = handleLocalDetection(message, parsed, settings);
            if (localResult != message) return localResult;
            return handleAiDetection(message, parsed, settings);
        }
    }

    /**
     * Called when player chat is received. Returns false to cancel, true to allow.
     */
    public static boolean onAllowChat(Text message) {
        Settings settings = ConfigManager.settings();
        if (settings == null || !settings.enabled) return true;

        String plainText = message.getString();
        if (plainText == null || plainText.startsWith("[ChatMod]")) return true;

        // Track STEALER Reach violations
        ReachDetector.process(message);

        // Check for STEALER detection
        Text stealerResult = handleStealer(plainText);
        if (stealerResult != null) {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc.inGameHud != null) {
                mc.inGameHud.getChatHud().addMessage(stealerResult);
            }
            return false;
        }

        ParsedChat parsed = ParsedChat.tryParse(message);
        if (parsed == null) {
            ChatMod.LOGGER.debug("[ChatMod] ALLOW_CHAT parse failed: {}", plainText);
            return true;
        }

        ChatMod.LOGGER.debug("[ChatMod] ALLOW_CHAT parsed: sender={}, content={}", parsed.sender, parsed.content);

        // AI detection (async) — always run for AI_ONLY or HYBRID
        if (settings.detectionMode == Settings.DetectionMode.AI_ONLY) {
            handleAiDetection(message, parsed, settings);
            return true; // Let original through, AI result added async
        }

        // HYBRID: try local rules first
        Text modified = processWithRules(message, parsed, settings);
        if (modified != message) {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc.inGameHud != null) {
                mc.inGameHud.getChatHud().addMessage(modified);
            }
            return false; // Cancel original, show modified
        }

        // Local rules found nothing, try AI
        handleAiDetection(message, parsed, settings);
        return true;
    }

    public static void onJoin() {
        if (greeted) return;
        greeted = true;

        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null) return;

        int ruleCount = ConfigManager.rules() != null ? ConfigManager.rules().size() : 0;
        Settings settings = ConfigManager.settings();
        boolean enabled = settings != null && settings.enabled;
        String mode = settings != null ? settings.detectionMode.name() : "?";

        mc.player.sendMessage(
                Text.literal("[ChatMod] Активен. enabled=" + enabled + ", rules=" + ruleCount
                        + ", mode=" + mode + ". Для проверки: chatmodtest")
                        .formatted(Formatting.GREEN),
                false);
    }

    public static void onTick(MinecraftClient mc) {
        // Clean up expired STEALER bans (older than 30 seconds)
        long now = System.currentTimeMillis();
        pendingStealerBans.entrySet().removeIf(e -> now - e.getValue() > 30_000);

        // Periodically clean up spam tracker and message history
        LocalDetector.cleanup();
        ReachDetector.cleanup();
        MessageHistory.cleanup();
    }

    /**
     * Handle Q key press for STEALER ban confirmation.
     */
    public static boolean handleQKeyPress() {
        if (pendingStealerBans.isEmpty()) return false;

        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.currentScreen != null) return false;

        // Get the most recent pending ban
        Map.Entry<String, Long> latest = null;
        long now = System.currentTimeMillis();
        for (Map.Entry<String, Long> entry : pendingStealerBans.entrySet()) {
            if (now - entry.getValue() <= 30_000) {
                if (latest == null || entry.getValue() > latest.getValue()) {
                    latest = entry;
                }
            }
        }

        if (latest == null) return false;

        String nick = latest.getKey();
        pendingStealerBans.remove(nick);

        String cmd = "/ban " + nick + " Читы [ChatMod]";
        mc.player.networkHandler.sendChatCommand(cmd.substring(1)); // Remove leading '/'

        mc.player.sendMessage(
                Text.literal("[ChatMod] Бан выполнен: " + nick).formatted(Formatting.RED),
                false);

        NOTIFIER.notifyPunishment(nick, cmd, "STEALER", 1.0, "Fighting suspiciously");
        return true;
    }

    // ======================== Internal methods ========================

    private static Text handleStealer(String plainText) {
        Matcher m = STEALER_PATTERN.matcher(plainText);
        if (!m.find()) return null;

        String nick = m.group(1);
        pendingStealerBans.put(nick, System.currentTimeMillis());

        // Record STEALER alert in message history
        MessageHistory.record(nick, "озможно использует Fighting suspiciously");

        MutableText result = Text.empty();
        result.append(Text.literal("STEALER | Игрок ").formatted(Formatting.RED));
        result.append(Text.literal(nick).formatted(Formatting.YELLOW, Formatting.BOLD));
        result.append(Text.literal(" возможно использует ").formatted(Formatting.RED));
        result.append(Text.literal("Fighting suspiciously").formatted(Formatting.DARK_RED, Formatting.BOLD));
        result.append(Text.literal(" ").formatted(Formatting.RESET));

        // [M] button for punishment menu
        MutableText mBtn = Text.literal("[M]").styled(style -> style
                .withColor(Formatting.GOLD)
                .withBold(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND,
                        "/chatmod_punish " + nick))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                        Text.literal("Открыть меню наказаний для " + nick))));
        result.append(mBtn);

        result.append(Text.literal(" [Q=Бан 30с]").formatted(Formatting.DARK_RED));

        return result;
    }

    private static Text handleAiDetection(Text original, ParsedChat parsed, Settings settings) {
        // ── LOCAL DETECTION FIRST (instant: caps, spam, flood) ──
        LocalDetector.LocalResult local = LocalDetector.check(parsed.sender, parsed.content);
        if (local != null) {
            ChatMod.LOGGER.info("[ChatMod] Local detected: sender={}, category={}, msg={}",
                    parsed.sender, local.category(), parsed.content);

            String cmd = local.command();
            String category = local.category();

            ClickEvent.Action clickAction = (settings.muteClickMode == Settings.ClickMode.SUGGEST_COMMAND)
                    ? ClickEvent.Action.SUGGEST_COMMAND
                    : ClickEvent.Action.RUN_COMMAND;

            MinecraftClient mc = MinecraftClient.getInstance();
            mc.execute(() -> {
                try {
                    // Truncate message for display
                    String msgShort = parsed.content.length() > 40
                            ? parsed.content.substring(0, 40) + "\u2026"
                            : parsed.content;

                    MutableText line = Text.literal(" \u26a0 ").formatted(Formatting.GOLD)
                            .append(Text.literal(parsed.sender).styled(s -> s.withColor(Formatting.YELLOW).withBold(true)))
                            .append(Text.literal(": ").formatted(Formatting.DARK_GRAY))
                            .append(Text.literal(msgShort).styled(s -> s.withColor(Formatting.RED).withItalic(true)))
                            .append(Text.literal(" \u2502 ").formatted(Formatting.DARK_GRAY))
                            .append(Text.literal(category).styled(s -> s.withColor(Formatting.GOLD).withBold(true)))
                            .append(Text.literal("  "))
                            .append(Text.literal("\u2588\u2588 \u041d\u0410\u041a\u0410\u0417\u0410\u0422\u042c \u2588\u2588").styled(style -> style
                                    .withColor(Formatting.RED)
                                    .withBold(true)
                                    .withClickEvent(new ClickEvent(clickAction, cmd))
                                    .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                            Text.literal("\u26a1 " + category
                                                    + "\n\u0421\u043e\u043e\u0431\u0449\u0435\u043d\u0438\u0435: " + parsed.content
                                                    + "\n\u041a\u043e\u043c\u0430\u043d\u0434\u0430: " + cmd
                                                    + "\n\n\u041a\u043b\u0438\u043a\u043d\u0438 \u0447\u0442\u043e\u0431\u044b \u0432\u044b\u043f\u043e\u043b\u043d\u0438\u0442\u044c")))));

                    if (mc.inGameHud != null) {
                        mc.inGameHud.getChatHud().addMessage(line);
                    }
                } catch (Throwable t) {
                    ChatMod.LOGGER.error("[ChatMod] Local detection display error", t);
                }
            });

            ViolationLogger.log(parsed.sender, parsed.content, "Local:" + category, 1.0, cmd);
            NOTIFIER.notifyPunishment(parsed.sender, cmd, "Local:" + category, 1.0, parsed.content);

            // Push popup for confirmation
            DetectionPopup.push(parsed.sender, parsed.content, category, cmd, "Local");

            // Highlight the original message in red
            MutableText highlighted = Text.empty();
            highlighted.append(Text.literal(parsed.sender).styled(s -> s.withColor(Formatting.YELLOW)));
            highlighted.append(Text.literal(": ").formatted(Formatting.DARK_GRAY));
            highlighted.append(Text.literal(parsed.content).styled(s -> s.withColor(Formatting.RED)));
            return highlighted;
        }

        // ── AI DETECTION (async via Ollama) ──
        if (ollamaDetector == null) {
            ChatMod.LOGGER.warn("[ChatMod] ollamaDetector is null, AI detection skipped");
            return original;
        }

        ChatMod.LOGGER.info("[ChatMod] AI classifying: sender={}, msg={}", parsed.sender, parsed.content);

        // Fire AI detection async
        final String senderName = parsed.sender;
        final String contentText = parsed.content;
        ollamaDetector.classifyAsync(senderName, contentText, ollamaResult -> {
            try {
                ChatMod.LOGGER.info("[ChatMod] AI callback: result={}",
                        ollamaResult != null ? "violation=" + ollamaResult.violation + " cat=" + ollamaResult.category : "null");

                if (ollamaResult == null || !ollamaResult.violation) {
                    ChatMod.LOGGER.info("[ChatMod] AI callback: no violation, skipping");
                    return;
                }

                MinecraftClient mc = MinecraftClient.getInstance();
                if (mc.player == null) {
                    ChatMod.LOGGER.warn("[ChatMod] AI callback: mc.player is null");
                    return;
                }

                String cmd = ollamaResult.command;
                String category = ollamaResult.category;
                String rawResp = ollamaResult.rawResponse;

                ClickEvent.Action clickAction = (settings.muteClickMode == Settings.ClickMode.SUGGEST_COMMAND)
                        ? ClickEvent.Action.SUGGEST_COMMAND
                        : ClickEvent.Action.RUN_COMMAND;

                // Add annotation line on main thread
                mc.execute(() -> {
                    try {
                        String msgShort = contentText.length() > 40
                                ? contentText.substring(0, 37) + "..."
                                : contentText;

                        MutableText line = Text.literal(" \u26a0 ").formatted(Formatting.LIGHT_PURPLE)
                                .append(Text.literal(senderName + ": ").styled(s -> s.withColor(Formatting.YELLOW).withBold(true)))
                                .append(Text.literal(msgShort).styled(s -> s.withColor(Formatting.RED).withItalic(true)))
                                .append(Text.literal(" \u2502 ").formatted(Formatting.DARK_GRAY))
                                .append(Text.literal(category).styled(s -> s.withColor(Formatting.LIGHT_PURPLE).withBold(true)))
                                .append(Text.literal("  "))
                                .append(Text.literal("\u2588\u2588 \u041d\u0410\u041a\u0410\u0417\u0410\u0422\u042c \u2588\u2588").styled(style -> style
                                        .withColor(Formatting.RED)
                                        .withBold(true)
                                        .withClickEvent(new ClickEvent(clickAction, cmd))
                                        .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                                Text.literal("\u26a1 AI: " + category
                                                        + "\n\u0421\u043e\u043e\u0431\u0449\u0435\u043d\u0438\u0435: " + contentText
                                                        + "\n\u041a\u043e\u043c\u0430\u043d\u0434\u0430: " + cmd
                                                        + "\n\n\u041a\u043b\u0438\u043a\u043d\u0438 \u0447\u0442\u043e\u0431\u044b \u0432\u044b\u043f\u043e\u043b\u043d\u0438\u0442\u044c")))));

                        ChatMod.LOGGER.info("[ChatMod] AI adding annotation line to chat");
                        if (mc.inGameHud != null) {
                            mc.inGameHud.getChatHud().addMessage(line);
                            // Highlight the original violating message red
                            highlightOriginalMessage(senderName, contentText);
                        }
                    } catch (Throwable t) {
                        ChatMod.LOGGER.error("[ChatMod] AI callback mc.execute error", t);
                    }
                });

                // Log and TG notify
                ViolationLogger.log(senderName, contentText,
                        "AI:" + category, 1.0, cmd);
                NOTIFIER.notifyPunishment(senderName, cmd, "AI:" + category, 0.75, contentText);

                // Push popup for confirmation
                mc.execute(() -> DetectionPopup.push(senderName, contentText, category, cmd, "AI"));
            } catch (Throwable t) {
                ChatMod.LOGGER.error("[ChatMod] AI callback error", t);
            }
        });

        return original; // Return original; AI result will be added async
    }

    /**
     * Find the sender's original message in chat history and replace it with a red-highlighted version.
     * Called from AI callback on main thread after annotation is added.
     */
    private static void highlightOriginalMessage(String sender, String content) {
        try {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc.inGameHud == null) return;

            ChatHud chatHud = mc.inGameHud.getChatHud();
            if (!(chatHud instanceof ChatHudAccessor acc)) return;

            List<ChatHudLine> messages = acc.chatmod_getMessages();
            if (messages == null) return;

            // Search recent messages (skip first — that's the annotation we just added)
            for (int i = 1; i < Math.min(messages.size(), 50); i++) {
                ChatHudLine msg = messages.get(i);
                String text = msg.content().getString();
                if (text.contains(sender) && text.contains(content.length() > 20 ? content.substring(0, 20) : content)) {
                    // Build red-highlighted replacement
                    MutableText highlighted = Text.empty();
                    highlighted.append(Text.literal(sender).styled(s -> s.withColor(Formatting.YELLOW)));
                    highlighted.append(Text.literal(": ").formatted(Formatting.DARK_GRAY));
                    highlighted.append(Text.literal(content).styled(s -> s.withColor(Formatting.RED)));

                    // Replace in the messages list
                    messages.set(i, new ChatHudLine(msg.creationTick(), highlighted, null, msg.indicator()));
                    ChatMod.LOGGER.info("[ChatMod] Highlighted original message for {} at index {}", sender, i);

                    // Also need to refresh visible messages — clear and re-add
                    // The simplest approach: just let Minecraft handle it on next resize/scroll
                    break;
                }
            }
        } catch (Throwable t) {
            ChatMod.LOGGER.error("[ChatMod] highlightOriginalMessage error", t);
        }
    }

    private static Text handleLocalDetection(Text original, ParsedChat parsed, Settings settings) {
        return processWithRules(original, parsed, settings);
    }

    private static Text processWithRules(Text original, ParsedChat parsed, Settings settings) {
        String normalized = Normalizer.normalizeForScan(parsed.content);

        // Whitelist check
        for (String w : ConfigManager.whitelist()) {
            String wn = Normalizer.normalizeForScan(w);
            if (!wn.isEmpty() && normalized.contains(wn)) {
                return original;
            }
        }

        UUID pseudoUuid = UUID.nameUUIDFromBytes(
                ("chatmod:" + parsed.sender).getBytes(StandardCharsets.UTF_8));
        List<Violation> violations = ENGINE.analyze(pseudoUuid, parsed.content,
                ConfigManager.rules(), settings.spamHistorySize, settings.spamWindowSeconds);

        if (violations.isEmpty()) return original;

        Violation top = violations.get(0);
        String ruleName = top.rule.name != null ? top.rule.name : top.rule.id;
        String reason = top.rule.reason != null ? top.rule.reason : ruleName;
        String punishCmd = EXECUTOR.buildCommand(top.rule, parsed.sender);

        // Build highlighted content
        MutableText base;
        if (parsed.canRebuildPreservingFormat()) {
            MutableText highlighted = TextComponents.highlightRange(
                    parsed.content, top.highlightStart, top.highlightEnd, Formatting.RED);
            base = parsed.rebuildWithContent(highlighted);
            if (base == null) {
                base = original.copy();
            }
        } else {
            base = original.copy();
        }

        // Add nick click handler
        MutableText senderClick = Text.literal(" [" + parsed.sender + "]").styled(style -> style
                .withColor(Formatting.AQUA)
                .withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND,
                        "/msg " + parsed.sender + " ")));

        // Add violation tag
        MutableText tag = Text.literal(" [Нарушение: " + ruleName + "]")
                .formatted(Formatting.DARK_RED);

        // Add [M] punishment button
        ClickEvent.Action clickAction = (settings.muteClickMode == Settings.ClickMode.SUGGEST_COMMAND)
                ? ClickEvent.Action.SUGGEST_COMMAND
                : ClickEvent.Action.RUN_COMMAND;

        MutableText muteBtn = Text.literal(" [M]").styled(style -> style
                .withColor(Formatting.RED)
                .withBold(true)
                .withClickEvent(new ClickEvent(clickAction, punishCmd))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                        Text.literal("Причина: " + reason
                                + "\nRule: " + top.rule.id
                                + "\nConfidence: " + String.format("%.2f", top.confidence)
                                + "\nКоманда: " + punishCmd))));

        base.append(tag).append(muteBtn);

        // Log violation
        ViolationLogger.log(parsed.sender, parsed.content, ruleName, top.confidence, punishCmd);
        NOTIFIER.notifyDetection(parsed.sender, parsed.content, ruleName, top.confidence);

        return base;
    }

    private static String safeShort(String s) {
        if (s == null) return "";
        String cleaned = s.replace("\n", " ").replace("\r", " ");
        return cleaned.length() > 100 ? cleaned.substring(0, 100) + "…" : cleaned;
    }

    /**
     * Detect system/server messages that should NOT be sent to AI.
     */
    private static boolean isSystemMessage(String text) {
        if (text == null || text.isEmpty()) return false;
        // Punishment notifications: ⛶ Модератор ... выдал ...
        if (text.startsWith("⛶")) return true;
        // Server announcements: ❙ ...
        if (text.startsWith("❙")) return true;
        // STEALER alerts (handled separately)
        if (text.contains("sᴛᴇᴀʟᴇʀ") || text.contains("STEALER")) return true;
        // Punishment reason fragments
        if (text.contains("| Причина:")) return true;
        // Own action confirmations
        if (text.startsWith("Вы установили") || text.startsWith("Вы телепортированы")) return true;
        // Server tip/link messages
        if (text.contains("ᴠᴋ.ᴄᴏᴍ") || text.contains("vk.com")) return true;
        // Queue/connection messages
        if (text.startsWith("Подключение") || text.startsWith("Переподключение")) return true;
        return false;
    }

    /**
     * Detect staff messages (helpers, moderators, admins) that should NOT trigger detection.
     * Staff have prefixes like [STAFF] HELPER, [STAFF] ML.ADMIN, [STAFF] SPECTATOR, etc.
     */
    private static final Pattern STAFF_PATTERN = Pattern.compile(
            "\\[sᴛᴀꜰꜰ\\]|\\[STAFF\\]|ʜᴇʟᴘᴇʀ|ᴍᴏᴅᴇʀᴀᴛᴏʀ|ᴍʟ\\.ᴀᴅᴍɪɴ|sᴘᴇᴄᴛᴀᴛᴏʀ|HELPER|MODERATOR|ML\\.ADMIN|SPECTATOR|ᴀᴅᴍɪɴ",
            Pattern.CASE_INSENSITIVE
    );

    private static boolean isStaffMessage(String text) {
        if (text == null || text.isEmpty()) return false;
        return STAFF_PATTERN.matcher(text).find();
    }

    // ======================== Chat parsing ========================

    static final class ParsedChat {
        private static final Pattern DELIM = Pattern.compile("\\s*[:»]\\s*|\\s+[>→]\\s*");
        private static final Pattern ANGLE_BRACKET = Pattern.compile("^(?:\\[\\S+\\]\\s*)*<([A-Za-z0-9_]{3,16})>\\s+(.+)$");

        final Text original;
        final Text senderComponent;
        final String sender;
        final String content;
        final boolean preserveFormat;

        private ParsedChat(Text original, Text senderComponent, String sender, String content, boolean preserveFormat) {
            this.original = original;
            this.senderComponent = senderComponent;
            this.sender = sender;
            this.content = content;
            this.preserveFormat = preserveFormat;
        }

        static ParsedChat tryParse(Text msg) {
            // Try TranslatableTextContent for vanilla "chat.type.text" format
            if (msg.getContent() instanceof TranslatableTextContent) {
                TranslatableTextContent t = (TranslatableTextContent) msg.getContent();
                if ("chat.type.text".equals(t.getKey())) {
                    Object[] args = t.getArgs();
                    if (args != null && args.length >= 2) {
                        Text senderComp = args[0] instanceof Text ? (Text) args[0] : Text.literal(String.valueOf(args[0]));
                        Text contentComp = args[1] instanceof Text ? (Text) args[1] : Text.literal(String.valueOf(args[1]));

                        String sender = senderComp.getString();
                        String content = contentComp.getString();
                        if (sender != null) sender = sender.trim();
                        return new ParsedChat(msg, senderComp, sender, content, true);
                    }
                }
            }

            // Fallback: parse from plain text
            String plain = msg.getString();
            if (plain == null || plain.trim().isEmpty()) return null;

            Extracted ex = extractFromPlain(plain.trim());
            if (ex == null) return null;

            return new ParsedChat(msg, null, ex.sender, ex.content, false);
        }

        boolean canRebuildPreservingFormat() {
            return preserveFormat && senderComponent != null
                    && original.getContent() instanceof TranslatableTextContent;
        }

        MutableText rebuildWithContent(Text newContent) {
            if (!(original.getContent() instanceof TranslatableTextContent)) return null;
            TranslatableTextContent t = (TranslatableTextContent) original.getContent();
            MutableText rebuilt = Text.translatable(t.getKey(), senderComponent, newContent);
            rebuilt.setStyle(original.getStyle());
            return rebuilt;
        }

        private static final class Extracted {
            final String sender;
            final String content;
            Extracted(String sender, String content) {
                this.sender = sender;
                this.content = content;
            }
        }

        private static Extracted extractFromPlain(String plain) {
            // Try <Nick> message format first (most servers)
            Matcher angleMatcher = ANGLE_BRACKET.matcher(plain);
            if (angleMatcher.matches()) {
                String sender = angleMatcher.group(1);
                String content = angleMatcher.group(2);
                if (sender != null && !sender.isEmpty() && content != null && !content.isEmpty()) {
                    return new Extracted(sender, content);
                }
            }

            // Fallback: Nick: message or Nick » message
            Matcher m = DELIM.matcher(plain);
            if (!m.find()) return null;
            int dStart = m.start();
            int dEnd = m.end();
            if (dStart <= 0 || dEnd >= plain.length()) return null;

            String left = plain.substring(0, dStart).trim();
            String right = plain.substring(dEnd).trim();
            if (left.isEmpty() || right.isEmpty()) return null;

            String[] parts = left.split("\\s+");
            for (int i = parts.length - 1; i >= 0; i--) {
                String candidate = parts[i];
                if (candidate.matches("[A-Za-z0-9_]{3,16}")) {
                    return new Extracted(candidate, right);
                }
            }
            return null;
        }
    }
}

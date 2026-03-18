package com.saturnx.chatmod.client;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.saturnx.chatmod.ChatMod;
import com.saturnx.chatmod.action.ModeratorNotifier;
import com.saturnx.chatmod.config.ConfigManager;
import com.saturnx.chatmod.config.Settings;
import com.saturnx.chatmod.mixin.ChatHudAccessor;
import com.saturnx.chatmod.storage.ViolationLogger;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.ChatHud;
import net.minecraft.client.gui.hud.ChatHudLine;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

/**
 * Click-to-lock punishment system.
 * <p>
 * Click on a chat message → nick is locked, message highlighted, overlay appears.
 * Only then digit keys (1-9) execute punishment. Cursor can move freely after lock.
 * Escape or clicking empty area unlocks.
 */
public final class HoverPunishHandler {

    // Nick extraction pattern
    private static final Pattern NICK_EXTRACT = Pattern.compile(
            "(?:<([A-Za-z0-9_]{3,16})>|\\b([A-Za-z0-9_]{3,16})\\s+[>→]|\\b([A-Za-z0-9_]{3,16})\\s*[:»])"
    );
    private static final Pattern NICK_ANY = Pattern.compile(
            "\\b([A-Za-z0-9_]{3,16})\\b"
    );
    private static final java.util.Set<String> SKIP_WORDS = java.util.Set.of(
            "ChatMod", "enabled", "true", "false", "rules", "mode",
            "AI_ONLY", "HYBRID", "SUGGEST", "chatmodtest",
            "Main", "ACT", "STAFF",
            "tempmute", "warn", "ban", "kick", "tempban",
            "the", "and", "for", "not", "has", "was", "are"
    );

    /** Punishment presets bound to keys 1-9. */
    public record PunishAction(int key, String label, String shortDesc, String cmdTemplate) {}

    private static final PunishAction[] ACTIONS = {
        new PunishAction(1, "Оскорбление",       "2h mute",  "/tempmute %s 2h Оскорбление"),
        new PunishAction(2, "Лёгкое оскорб.",     "warn",     "/warn %s Оскр."),
        new PunishAction(3, "Бан за софт",         "ban",      "/ban %s Запр. ПО"),
        new PunishAction(4, "Неадекват",           "warn",     "/warn %s Неадекватное поведение"),
        new PunishAction(5, "Упом. родных",        "16h mute", "/tempmute %s 16h Упом. родных"),
        new PunishAction(6, "Оскр. родных",        "1d mute",  "/tempmute %s 1d Оскр. родных"),
        new PunishAction(7, "Капс/Спам/Флуд",       "2h mute",  "/tempmute %s 2h Спам"),
        new PunishAction(8, "Оскр. проекта",       "2d mute",  "/tempmute %s 2d Оскр. проекта / Оск.Администрации"),
        new PunishAction(9, "Провокация",        "2h mute",  "/tempmute %s 2h Провокация"),
    };

    // ── LOCKED state (persists until unlock) ───────────────
    private static String  lockedNick     = null;   // null = not locked
    private static String  lockedMsg      = null;
    private static int     lockedTick     = -1;     // creationTick of the locked message
    // Computed each frame for highlight rendering:
    private static int     highlightY     = -1;
    private static int     highlightH     = -1;

    private HoverPunishHandler() {}

    // ── public API ─────────────────────────────────────────

    /** Reset lock when chat screen closes. */
    public static void unlock() {
        lockedNick = null;
        lockedMsg  = null;
        lockedTick = -1;
        highlightY = -1;
        highlightH = -1;
    }

    /** @return true if a target is currently locked */
    public static boolean isLocked() {
        return lockedNick != null;
    }

    /**
     * Called on mouse click inside ChatScreen.
     * Left-click (button 0) locks/unlocks target.
     * @return true if click was consumed
     */
    public static boolean onClick(double mouseX, double mouseY, int button) {
        if (button != 0) return false; // only left click

        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.inGameHud == null) return false;

        int scaledH = mc.getWindow().getScaledHeight();
        int my = (int) mouseY;
        int mx = (int) mouseX;

        // Clicking in input area → ignore
        if (my > scaledH - 14) return false;

        ChatHud chatHud = mc.inGameHud.getChatHud();
        double scale = chatHud.getChatScale();
        if (scale <= 0) scale = 1.0;

        // Check horizontal bounds: chat area is on the left side
        int chatW = (int)(chatHud.getWidth() * scale) + 8;
        if (mx > chatW) {
            // Clicked outside chat area horizontally → just unlock if locked
            if (lockedNick != null) {
                ChatMod.LOGGER.info("[ChatMod] Target unlocked (clicked outside chat)");
                unlock();
            }
            return false;
        }

        // Check vertical bounds: chat sits above the input bar (scaledH - 40) 
        // and only extends up based on visible message count
        if (!(chatHud instanceof ChatHudAccessor acc2)) return false;
        List<ChatHudLine.Visible> vis = acc2.chatmod_getVisibleMessages();
        int scrolled = acc2.chatmod_getScrolledLines();
        if (vis == null || vis.isEmpty()) return false;

        int visibleCount = Math.min(vis.size() - scrolled, vis.size());
        int chatBottom = scaledH - 40;
        int chatTop = chatBottom - (int)(visibleCount * 9 * scale);

        if (my > chatBottom || my < chatTop) {
            // Clicked above or below the chat messages → just unlock if locked
            if (lockedNick != null) {
                ChatMod.LOGGER.info("[ChatMod] Target unlocked (clicked outside chat vertically)");
                unlock();
            }
            return false;
        }

        ClickResult result = findClickedInfo(chatHud, mx, my, mc);

        // If the clicked line is our annotation (НАКАЗАТЬ button), let Minecraft handle the ClickEvent
        if (result != null && result.isAnnotation) {
            return false;
        }

        if (result == null || result.nick == null) {
            // Clicked on empty / non-player line → unlock
            if (lockedNick != null) {
                ChatMod.LOGGER.info("[ChatMod] Target unlocked (clicked empty)");
                unlock();
                return true; // consume click to not pass through
            }
            return false;
        }

        // Clicking the same nick+message → unlock (toggle)
        if (result.nick.equals(lockedNick) && result.tick == lockedTick) {
            ChatMod.LOGGER.info("[ChatMod] Target unlocked (toggle): {}", lockedNick);
            unlock();
            return true;
        }

        // Lock new target
        lockedNick = result.nick;
        lockedMsg  = result.msg;
        lockedTick = result.tick;
        ChatMod.LOGGER.info("[ChatMod] Target LOCKED: nick={}, msg='{}'",
                lockedNick, lockedMsg != null && lockedMsg.length() > 60 ? lockedMsg.substring(0, 60) : lockedMsg);
        return true;
    }

    /**
     * Called every frame when the ChatScreen is open.
     * Only draws if target is locked.
     */
    public static void onRender(DrawContext ctx, int mouseX, int mouseY) {
        if (lockedNick == null) return;

        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.inGameHud == null) return;

        ChatHud chatHud = mc.inGameHud.getChatHud();

        // Re-compute highlight position each frame (message may have scrolled)
        computeHighlightPos(chatHud, mc);

        // Highlight the locked message line
        if (highlightY >= 0) {
            int chatW = (int) (chatHud.getWidth() * chatHud.getChatScale()) + 8;
            ctx.fill(0, highlightY, chatW, highlightY + highlightH, 0x40FF4444);
        }

        renderOverlay(ctx, lockedNick, lockedMsg, mc);
    }

    /**
     * Called on key-press inside ChatScreen.
     * Only works when locked. Escape unlocks.
     * @return true if the key was consumed
     */
    public static boolean onKeyPress(int keyCode, int modifiers) {
        // Escape (256) → unlock
        if (keyCode == 256 && lockedNick != null) {
            ChatMod.LOGGER.info("[ChatMod] Target unlocked (Escape)");
            unlock();
            return false; // let Escape also close the screen normally
        }

        if (lockedNick == null) return false;

        // Don't intercept modified keys
        if (modifiers != 0) return false;

        // Don't intercept if the user is typing
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.currentScreen != null) {
            var focused = mc.currentScreen.getFocused();
            if (focused instanceof net.minecraft.client.gui.widget.TextFieldWidget tf
                    && !tf.getText().isEmpty()) {
                return false;
            }
        }

        // GLFW_KEY_1 = 49 … GLFW_KEY_9 = 57
        int idx = keyCode - 49;
        if (idx < 0 || idx >= ACTIONS.length) return false;

        PunishAction a = ACTIONS[idx];
        String cmd = String.format(a.cmdTemplate, lockedNick);
        execute(cmd, lockedNick, lockedMsg, a.label);
        unlock(); // auto-unlock after punishment
        return true;
    }

    // ── internals ──────────────────────────────────────────

    private record ClickResult(String nick, String msg, int tick, boolean isAnnotation) {}

    /**
     * Find message info at the given screen coordinates.
     */
    private static ClickResult findClickedInfo(ChatHud hud, int mx, int my, MinecraftClient mc) {
        if (!(hud instanceof ChatHudAccessor acc)) return null;

        List<ChatHudLine.Visible> visible = acc.chatmod_getVisibleMessages();
        List<ChatHudLine> messages = acc.chatmod_getMessages();
        int scrolled = acc.chatmod_getScrolledLines();
        if (visible == null || visible.isEmpty()) return null;

        int scaledH = mc.getWindow().getScaledHeight();
        double scale = hud.getChatScale();
        if (scale <= 0) scale = 1.0;

        double chatY = (scaledH - my - 40.0) / scale;
        int lineIdx = (int)(chatY / 9.0) + scrolled;
        if (lineIdx < 0 || lineIdx >= visible.size()) return null;

        int hoveredTime = visible.get(lineIdx).addedTime();

        // Match full message by creationTick
        if (messages != null) {
            for (int i = 0; i < Math.min(messages.size(), 100); i++) {
                ChatHudLine msg = messages.get(i);
                if (msg.creationTick() == hoveredTime) {
                    String fullText = msg.content().getString();

                    // Check if this is our annotation line (has НАКАЗАТЬ button)
                    if (fullText.contains("\u041d\u0410\u041a\u0410\u0417\u0410\u0422\u042c") || fullText.contains("НАКАЗАТЬ")) {
                        return new ClickResult(null, fullText, hoveredTime, true);
                    }

                    String nick = extractNick(fullText);
                    if (nick != null) {
                        return new ClickResult(nick, fullText, hoveredTime, false);
                    }
                    break;
                }
            }
        }

        // Fallback: visible lines
        for (int off = 0; off <= 5 && lineIdx + off < visible.size(); off++) {
            String text = orderedToString(visible.get(lineIdx + off).content());

            // Check annotation lines in fallback too
            if (text.contains("\u041d\u0410\u041a\u0410\u0417\u0410\u0422\u042c") || text.contains("НАКАЗАТЬ")) {
                return new ClickResult(null, text, hoveredTime, true);
            }

            String nick = extractNick(text);
            if (nick != null) {
                return new ClickResult(nick, text, hoveredTime, false);
            }
        }

        return null;
    }

    /**
     * Compute the screen Y position of the locked message for highlighting.
     * Called each frame so highlight follows scrolling.
     */
    private static void computeHighlightPos(ChatHud hud, MinecraftClient mc) {
        highlightY = -1;
        highlightH = -1;

        if (lockedTick < 0) return;
        if (!(hud instanceof ChatHudAccessor acc)) return;

        List<ChatHudLine.Visible> visible = acc.chatmod_getVisibleMessages();
        int scrolled = acc.chatmod_getScrolledLines();
        if (visible == null || visible.isEmpty()) return;

        int scaledH = mc.getWindow().getScaledHeight();
        double scale = hud.getChatScale();
        if (scale <= 0) scale = 1.0;

        // Find the visible line with matching addedTime
        for (int i = scrolled; i < visible.size(); i++) {
            if (visible.get(i).addedTime() == lockedTick) {
                int relLine = i - scrolled;
                highlightH = (int)(9 * scale);
                highlightY = scaledH - 40 - (int)((relLine + 1) * 9 * scale);
                return;
            }
        }
    }

    /**
     * Extract a player nick from chat text.
     */
    private static String extractNick(String text) {
        if (text == null || text.isEmpty()) return null;

        Matcher m = NICK_EXTRACT.matcher(text);
        while (m.find()) {
            String nick = m.group(1) != null ? m.group(1) : (m.group(2) != null ? m.group(2) : m.group(3));
            if (nick != null && !SKIP_WORDS.contains(nick) && nick.length() >= 3) {
                return nick;
            }
        }

        Matcher any = NICK_ANY.matcher(text);
        while (any.find()) {
            String candidate = any.group(1);
            if (candidate.length() >= 3 && !SKIP_WORDS.contains(candidate)
                    && !candidate.matches("\\d+[hds]?")) {
                return candidate;
            }
        }

        return null;
    }

    // ── overlay rendering ──────────────────────────────────

    private static void renderOverlay(DrawContext ctx, String nick, String message, MinecraftClient mc) {
        int sw = mc.getWindow().getScaledWidth();
        int sh = mc.getWindow().getScaledHeight();

        // Truncate message for display
        String msgShort = "";
        if (message != null && !message.isEmpty()) {
            // Extract just the content part after the nick
            int delimIdx = message.indexOf(nick);
            if (delimIdx >= 0) {
                String afterNick = message.substring(delimIdx + nick.length()).replaceFirst("^\\s*[:»>→]\\s*", "");
                msgShort = afterNick.length() > 50 ? afterNick.substring(0, 47) + "..." : afterNick;
            } else {
                msgShort = message.length() > 50 ? message.substring(0, 47) + "..." : message;
            }
        }

        int panelW  = 220;
        int lineH   = 11;
        int pad     = 5;
        int headerH = 14;
        int msgH    = msgShort.isEmpty() ? 0 : 12;
        int sepH    = 3;
        int hintH   = 12;
        int panelH  = pad * 2 + headerH + msgH + sepH + lineH * ACTIONS.length + hintH;

        int x = sw - panelW - 6;
        int y = sh - 40 - panelH - 6;

        // Background
        ctx.fill(x, y, x + panelW, y + panelH, 0xDD101010);
        // Top accent — red to show locked
        ctx.fill(x, y, x + panelW, y + 2, 0xFFFF4444);

        int ty = y + pad + 2;

        // Header — LOCKED icon + player name
        ctx.drawTextWithShadow(mc.textRenderer,
                Text.literal("\u25C9 ").formatted(Formatting.RED)
                        .append(Text.literal(nick).styled(s -> s.withColor(Formatting.YELLOW).withBold(true))),
                x + pad, ty, 0xFFFFFF);
        ty += headerH;

        // Message preview
        if (!msgShort.isEmpty()) {
            ctx.drawTextWithShadow(mc.textRenderer,
                    Text.literal(msgShort).formatted(Formatting.GRAY),
                    x + pad, ty, 0xAAAAAA);
            ty += msgH;
        }

        // Separator
        ctx.fill(x + pad, ty, x + panelW - pad, ty + 1, 0xFF333333);
        ty += sepH;

        // Action rows
        for (int i = 0; i < ACTIONS.length; i++) {
            PunishAction a = ACTIONS[i];
            Text row = Text.literal(String.valueOf(a.key)).formatted(Formatting.GREEN)
                    .append(Text.literal(" " + a.label + " ").formatted(Formatting.WHITE))
                    .append(Text.literal(a.shortDesc).formatted(Formatting.DARK_GRAY));
            ctx.drawTextWithShadow(mc.textRenderer, row, x + pad, ty + lineH * i, 0xFFFFFF);
        }

        // Bottom hint
        ty += lineH * ACTIONS.length + 2;
        ctx.drawTextWithShadow(mc.textRenderer,
                Text.literal("ESC / клик — отмена").formatted(Formatting.DARK_GRAY),
                x + pad, ty, 0x666666);
    }

    // ── command execution ──────────────────────────────────

    private static void execute(String cmd, String nick, String message, String label) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null) return;

        Settings s = ConfigManager.settings();

        if (s != null && s.muteClickMode == Settings.ClickMode.SUGGEST_COMMAND) {
            mc.setScreen(new ChatScreen(cmd));
        } else {
            if (cmd.startsWith("/")) {
                mc.player.networkHandler.sendCommand(cmd.substring(1));
            }
            if (mc.inGameHud != null) {
                mc.inGameHud.getChatHud().addMessage(
                        Text.literal("\u2192 ").formatted(Formatting.GREEN)
                                .append(Text.literal(cmd).formatted(Formatting.GRAY)));
            }
            mc.setScreen(null);
        }

        String msg = (message != null) ? message : "";
        ViolationLogger.log(nick, msg, "Manual:" + label, 1.0, cmd);

        ModeratorNotifier notifier = new ModeratorNotifier();
        notifier.refreshTelegram();
        notifier.notifyPunishment(nick, cmd, "Manual:" + label, 1.0, msg);

        ChatMod.LOGGER.info("[ChatMod] Punish executed: {} -> {}", nick, cmd);
    }

    // ── helpers ────────────────────────────────────────────

    private static String orderedToString(OrderedText ordered) {
        StringBuilder sb = new StringBuilder();
        ordered.accept((index, style, codePoint) -> {
            sb.appendCodePoint(codePoint);
            return true;
        });
        return sb.toString();
    }
}

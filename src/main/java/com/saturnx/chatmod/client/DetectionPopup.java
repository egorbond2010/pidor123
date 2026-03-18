package com.saturnx.chatmod.client;

import java.util.ArrayDeque;
import java.util.Deque;

import com.saturnx.chatmod.ChatMod;
import com.saturnx.chatmod.action.ModeratorNotifier;
import com.saturnx.chatmod.config.ConfigManager;
import com.saturnx.chatmod.config.Settings;
import com.saturnx.chatmod.storage.ViolationLogger;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

/**
 * Detection popup — appears at top-center of screen when a violation is detected.
 * Shows player nick, category, message preview.
 * Left arrow = dismiss (no action), Right arrow = punish.
 * Works without opening any screen — renders on HUD, keys polled in tick.
 */
public final class DetectionPopup {

    /** Pending detection entry */
    public record Detection(String sender, String message, String category, String command, String source, long timestamp) {}

    // Queue of pending detections (if multiple come in, they stack)
    private static final Deque<Detection> queue = new ArrayDeque<>();
    private static Detection current = null;

    // Animation
    private static float slideProgress = 0f; // 0 = hidden, 1 = fully shown
    private static boolean sliding = false;
    private static long showTime = 0;

    // Key state tracking (to detect press, not hold)
    private static boolean leftWasDown = false;
    private static boolean rightWasDown = false;

    private DetectionPopup() {}

    /**
     * Push a new detection to the popup queue.
     * Called from detection handlers on the main thread.
     */
    public static void push(String sender, String message, String category, String command, String source) {
        Detection d = new Detection(sender, message, category, command, source, System.currentTimeMillis());
        queue.addLast(d);
        ChatMod.LOGGER.info("[ChatMod] DetectionPopup queued: {} | {} | {}", sender, category, source);

        // If nothing is showing, start immediately
        if (current == null) {
            nextDetection();
        }
    }

    private static void nextDetection() {
        current = queue.pollFirst();
        if (current != null) {
            slideProgress = 0f;
            sliding = true;
            showTime = System.currentTimeMillis();
        }
    }

    /**
     * Called every client tick. Polls arrow keys for input.
     */
    public static void onTick(MinecraftClient client) {
        if (current == null) return;

        // Auto-dismiss after 15 seconds
        if (System.currentTimeMillis() - showTime > 15_000) {
            ChatMod.LOGGER.info("[ChatMod] DetectionPopup auto-dismissed (timeout): {}", current.sender);
            dismiss();
            return;
        }

        // Poll arrow keys (works even without a screen open)
        if (client.getWindow() == null) return;
        long handle = client.getWindow().getHandle();

        boolean leftDown = org.lwjgl.glfw.GLFW.glfwGetKey(handle, org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT) == org.lwjgl.glfw.GLFW.GLFW_PRESS;
        boolean rightDown = org.lwjgl.glfw.GLFW.glfwGetKey(handle, org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT) == org.lwjgl.glfw.GLFW.GLFW_PRESS;

        // Only respond to press (not hold)
        if (leftDown && !leftWasDown) {
            // LEFT = dismiss (no action)
            ChatMod.LOGGER.info("[ChatMod] DetectionPopup DISMISSED: {} | {}", current.sender, current.category);
            dismiss();
        }
        if (rightDown && !rightWasDown) {
            // RIGHT = punish
            ChatMod.LOGGER.info("[ChatMod] DetectionPopup CONFIRMED: {} | {} | cmd={}", current.sender, current.category, current.command);
            executePunishment(current);
            dismiss();
        }

        leftWasDown = leftDown;
        rightWasDown = rightDown;
    }

    /**
     * Called every frame from HudRenderCallback.
     */
    public static void onRender(DrawContext ctx, float tickDelta) {
        if (current == null) return;

        // Animate slide-in
        if (sliding && slideProgress < 1f) {
            slideProgress = Math.min(1f, slideProgress + 0.08f);
            if (slideProgress >= 1f) sliding = false;
        }

        MinecraftClient mc = MinecraftClient.getInstance();
        TextRenderer tr = mc.textRenderer;
        int sw = mc.getWindow().getScaledWidth();
        int sh = mc.getWindow().getScaledHeight();

        // Panel dimensions
        int panelW = 300;
        int panelH = 62;
        int x = (sw - panelW) / 2;

        // Slide from bottom: y goes from sh/2+panelH to just below crosshair
        int targetY = sh / 2 + 10; // 10px below crosshair
        int y = (int) (targetY + panelH - panelH * slideProgress);

        // Background
        ctx.fill(x, y, x + panelW, y + panelH, 0xEE1a1a2e);
        // Top border (color by source)
        int borderColor = current.source.startsWith("AI") ? 0xFFAA55FF : 0xFFFFAA00;
        ctx.fill(x, y, x + panelW, y + 2, borderColor);
        // Bottom border
        ctx.fill(x, y + panelH - 1, x + panelW, y + panelH, 0xFF333355);

        int pad = 6;
        int ty = y + pad;

        // Source tag
        String sourceTag = current.source.startsWith("AI") ? "[AI]" : "[LOCAL]";
        int sourceColor = current.source.startsWith("AI") ? 0xAA55FF : 0xFFAA00;

        // Line 1: source + category
        ctx.drawTextWithShadow(tr,
                Text.literal(sourceTag + " ").styled(s -> s.withColor(sourceColor))
                        .append(Text.literal(current.category).styled(s -> s.withColor(Formatting.WHITE).withBold(true))),
                x + pad, ty, 0xFFFFFF);

        // Timer bar (shows time remaining)
        float elapsed = (System.currentTimeMillis() - showTime) / 15_000f;
        int barW = (int) ((panelW - pad * 2) * (1f - elapsed));
        ctx.fill(x + pad, ty + 10, x + pad + barW, ty + 11, borderColor & 0x88FFFFFF);

        ty += 14;

        // Line 2: player nick + message preview
        String msgShort = current.message.length() > 35
                ? current.message.substring(0, 32) + "..."
                : current.message;
        ctx.drawTextWithShadow(tr,
                Text.literal(current.sender).styled(s -> s.withColor(Formatting.YELLOW).withBold(true))
                        .append(Text.literal(": ").formatted(Formatting.DARK_GRAY))
                        .append(Text.literal(msgShort).styled(s -> s.withColor(Formatting.RED).withItalic(true))),
                x + pad, ty, 0xFFFFFF);
        ty += 14;

        // Line 3: arrow key hints
        int arrowY = ty + 4;
        int midX = x + panelW / 2;

        // Left arrow = NO
        ctx.drawTextWithShadow(tr,
                Text.literal("← ").styled(s -> s.withColor(Formatting.RED).withBold(true))
                        .append(Text.literal("Нет").formatted(Formatting.GRAY)),
                midX - 80, arrowY, 0xFFFFFF);

        // Right arrow = YES
        ctx.drawTextWithShadow(tr,
                Text.literal("→ ").styled(s -> s.withColor(Formatting.GREEN).withBold(true))
                        .append(Text.literal("Да").formatted(Formatting.WHITE)),
                midX + 30, arrowY, 0xFFFFFF);
    }

    /** Check if a popup is currently showing */
    public static boolean isActive() {
        return current != null;
    }

    // ── internals ──────────────────────────────────────────

    private static void dismiss() {
        current = null;
        slideProgress = 0f;
        sliding = false;
        leftWasDown = true;  // prevent immediate re-trigger
        rightWasDown = true;
        // Show next in queue if any
        if (!queue.isEmpty()) {
            nextDetection();
        }
    }

    private static void executePunishment(Detection det) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null) return;

        Settings s = ConfigManager.settings();
        String cmd = det.command;

        if (s != null && s.muteClickMode == Settings.ClickMode.SUGGEST_COMMAND) {
            // Open chat with command pre-filled
            mc.setScreen(new ChatScreen(cmd));
        } else {
            // Execute directly
            if (cmd.startsWith("/")) {
                mc.player.networkHandler.sendCommand(cmd.substring(1));
            }
            // Confirmation in chat
            if (mc.inGameHud != null) {
                mc.inGameHud.getChatHud().addMessage(
                        Text.literal("→ ").formatted(Formatting.GREEN)
                                .append(Text.literal(cmd).formatted(Formatting.GRAY)));
            }
        }

        // Log + TG
        ViolationLogger.log(det.sender, det.message, det.source + ":" + det.category, 1.0, cmd);
        ModeratorNotifier notifier = new ModeratorNotifier();
        notifier.refreshTelegram();
        notifier.notifyPunishment(det.sender, cmd, det.source + ":" + det.category, 1.0, det.message);

        ChatMod.LOGGER.info("[ChatMod] Popup punishment executed: {} -> {}", det.sender, cmd);
    }
}

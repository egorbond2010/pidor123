package com.saturnx.chatmod.client;

import org.lwjgl.glfw.GLFW;

import com.saturnx.chatmod.ChatMod;
import com.saturnx.chatmod.detect.LocalDetector;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.text.Text;

public class ChatModClient implements ClientModInitializer {

    private static boolean qKeyWasDown = false;

    @Override
    public void onInitializeClient() {
        ChatMod.LOGGER.info("[ChatMod] Client initializing...");

        // Load tiny transformer ONNX model for local detection
        LocalDetector.init();

        ClientChatHandler.init();

        // Modify game (system) messages — this is the main hook for server plugin chat
        ClientReceiveMessageEvents.MODIFY_GAME.register((message, overlay) -> {
            try {
                Text result = ClientChatHandler.onGameMessage(message, overlay);
                return result != null ? result : message;
            } catch (Throwable t) {
                ChatMod.LOGGER.error("[ChatMod] Error processing game message", t);
                return message;
            }
        });

        // Intercept player chat messages (signed)
        ClientReceiveMessageEvents.ALLOW_CHAT.register((message, signedMessage, sender, params, receptionTimestamp) -> {
            try {
                return ClientChatHandler.onAllowChat(message);
            } catch (Throwable t) {
                ChatMod.LOGGER.error("[ChatMod] Error processing chat message", t);
                return true;
            }
        });

        // Player join greeting
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            // Delay greeting slightly to ensure player is fully loaded
            client.execute(() -> {
                try {
                    ClientChatHandler.onJoin();
                } catch (Throwable t) {
                    ChatMod.LOGGER.error("[ChatMod] Error on join", t);
                }
            });
        });

        // Client tick for Q key handling, cleanup, and detection popup
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            try {
                ClientChatHandler.onTick(client);

                // Detection popup arrow key handling
                DetectionPopup.onTick(client);

                // Q key for STEALER ban confirmation (only when no screen is open)
                if (client.currentScreen == null && client.getWindow() != null) {
                    boolean qDown = GLFW.glfwGetKey(client.getWindow().getHandle(), GLFW.GLFW_KEY_Q) == GLFW.GLFW_PRESS;
                    if (qDown && !qKeyWasDown) {
                        ClientChatHandler.handleQKeyPress();
                    }
                    qKeyWasDown = qDown;
                } else {
                    qKeyWasDown = false;
                }
            } catch (Throwable t) {
                // Silently ignore tick errors
            }
        });

        // Detection popup HUD rendering (always visible, no screen needed)
        HudRenderCallback.EVENT.register((ctx, tickCounter) -> {
            try {
                DetectionPopup.onRender(ctx, tickCounter.getTickDelta(true));
            } catch (Throwable t) {
                // silently ignore
            }
        });

        // Click-to-lock punishment system
        // Use class name check to support advancedchathud and other mods that replace ChatScreen
        ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) -> {
            boolean isChatScreen = screen instanceof ChatScreen
                    || screen.getClass().getName().toLowerCase().contains("chat");
            if (isChatScreen) {
                ChatMod.LOGGER.info("[ChatMod] Chat screen detected: {}", screen.getClass().getName());

                // Render the overlay after the chat screen renders
                ScreenEvents.afterRender(screen).register((scr, ctx, mouseX, mouseY, tickDelta) -> {
                    try {
                        HoverPunishHandler.onRender(ctx, mouseX, mouseY);
                    } catch (Throwable t) {
                        // silently ignore render errors
                    }
                });

                // Mouse click — lock/unlock target
                ScreenMouseEvents.allowMouseClick(screen).register((scr, mouseX, mouseY, button) -> {
                    try {
                        if (HoverPunishHandler.onClick(mouseX, mouseY, button)) {
                            return false; // consume click
                        }
                    } catch (Throwable t) {
                        ChatMod.LOGGER.error("[ChatMod] Click handler error", t);
                    }
                    return true;
                });

                // Intercept number keys for instant punishment (only when locked)
                // + Space key for chat shortcuts (AHK-style)
                ScreenKeyboardEvents.allowKeyPress(screen).register((scr, key, scancode, modifiers) -> {
                    try {
                        if (HoverPunishHandler.onKeyPress(key, modifiers)) {
                            return false; // consume the key
                        }
                        // Space key (32) → try expanding chat shortcuts
                        if (key == 32 && modifiers == 0 && scr.getFocused() instanceof net.minecraft.client.gui.widget.TextFieldWidget tf) {
                            if (ChatShortcuts.tryExpand(tf)) {
                                return false; // consume the space
                            }
                        }
                    } catch (Throwable t) {
                        ChatMod.LOGGER.error("[ChatMod] Key handler error", t);
                    }
                    return true; // let it through
                });

                // Unlock when chat screen closes
                ScreenEvents.remove(screen).register(scr -> {
                    HoverPunishHandler.unlock();
                });
            }
        });

        ChatMod.LOGGER.info("[ChatMod] Client initialized.");
    }
}

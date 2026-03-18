package com.saturnx.chatmod.client;

import com.saturnx.chatmod.action.ModeratorNotifier;
import com.saturnx.chatmod.config.ConfigManager;
import com.saturnx.chatmod.config.Settings;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

/**
 * Punishment menu screen — opened via [M] button or right-click on nick.
 * Shows punishment options for a specific player.
 */
public class PunishMenuScreen extends Screen {
    private final String targetPlayer;
    private static final ModeratorNotifier NOTIFIER = new ModeratorNotifier();

    private static final String[][] PUNISHMENTS = {
            {"Warn: Оскр.", "/warn {player} Оскр."},
            {"Warn: Неадекват", "/warn {player} Неадекватное поведение"},
            {"Mute 2h: Оскорбление", "/tempmute {player} 2h Оскорбление"},
            {"Mute 2h: Капс", "/tempmute {player} 2h Капс"},
            {"Mute 2h: Спам", "/tempmute {player} 2h Спам"},
            {"Mute 2h: Флуд", "/tempmute {player} 2h Флуд"},
            {"Mute 2h: Провокация", "/tempmute {player} 2h Провокация"},
            {"Mute 16h: Упом. родных", "/tempmute {player} 16h Упом. родных"},
            {"Mute 1d: Оскр. родных", "/tempmute {player} 1d Оскр. родных"},
            {"Mute 2d: 3.9", "/tempmute {player} 2d 3.9"},
            {"Mute 2d: Оскр. проекта", "/tempmute {player} 2d Оскр. проекта / Оск.Администрации"},
            {"Mute 2d: Призыв к суициду", "/tempmute {player} 2d Призыв к суициду"},
            {"Mute 7d: 2.23", "/tempmute {player} 7d 2.23"},
            {"Mute 12h: Попрошайничество", "/tempmute {player} 12h Попрошайничество"},
            {"Ban: Читы", "/ban {player} Читы [ChatMod]"},
    };

    public PunishMenuScreen(String targetPlayer) {
        super(Text.literal("Наказание: " + targetPlayer));
        this.targetPlayer = targetPlayer;
        NOTIFIER.refreshTelegram();
    }

    @Override
    protected void init() {
        super.init();

        int btnWidth = 260;
        int btnHeight = 20;
        int gap = 2;
        int startY = 30;
        int centerX = this.width / 2 - btnWidth / 2;

        for (int i = 0; i < PUNISHMENTS.length; i++) {
            String label = PUNISHMENTS[i][0];
            String cmdTemplate = PUNISHMENTS[i][1];
            int y = startY + i * (btnHeight + gap);

            this.addDrawableChild(ButtonWidget.builder(Text.literal(label), button -> {
                executePunishment(cmdTemplate);
            }).dimensions(centerX, y, btnWidth, btnHeight).build());
        }

        // Close button
        int closeY = startY + PUNISHMENTS.length * (btnHeight + gap) + 10;
        this.addDrawableChild(ButtonWidget.builder(Text.literal("Закрыть"), button -> {
            this.close();
        }).dimensions(centerX, closeY, btnWidth, btnHeight).build());
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        this.renderBackground(context, mouseX, mouseY, delta);

        context.drawCenteredTextWithShadow(this.textRenderer,
                Text.literal("Наказание для: ").append(
                        Text.literal(targetPlayer).formatted(Formatting.YELLOW)),
                this.width / 2, 12, 0xFFFFFF);

        super.render(context, mouseX, mouseY, delta);
    }

    private void executePunishment(String cmdTemplate) {
        String cmd = cmdTemplate.replace("{player}", targetPlayer);
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player != null) {
            Settings settings = ConfigManager.settings();
            if (settings != null && settings.muteClickMode == Settings.ClickMode.SUGGEST_COMMAND) {
                // Suggest command in chat
                mc.player.networkHandler.sendChatCommand(""); // Clear
                // Use setScreen to null and then open chat with command
                this.close();
                // Add command to chat input
                mc.setScreen(null);
                mc.player.sendMessage(
                        Text.literal("[ChatMod] Команда: " + cmd).formatted(Formatting.GRAY),
                        false);
            } else {
                // Execute directly
                if (cmd.startsWith("/")) {
                    mc.player.networkHandler.sendChatCommand(cmd.substring(1));
                }
                NOTIFIER.notifyPunishment(targetPlayer, cmd);
                mc.player.sendMessage(
                        Text.literal("[ChatMod] Выполнено: " + cmd).formatted(Formatting.GREEN),
                        false);
                this.close();
            }
        }
    }

    @Override
    public boolean shouldPause() {
        return false;
    }
}

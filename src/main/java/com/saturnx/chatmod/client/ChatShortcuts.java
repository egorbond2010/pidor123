package com.saturnx.chatmod.client;

import java.util.LinkedHashMap;
import java.util.Map;

import com.saturnx.chatmod.ChatMod;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.widget.TextFieldWidget;

/**
 * AHK-style chat shortcuts.
 * Type "nick shortcut" in chat, press Space → text is replaced with the full command.
 * Example: "test osk" + Space → "/tempmute test 2h Оск."
 */
public final class ChatShortcuts {

    /** shortcut keyword → command template (%s = nick) */
    private static final Map<String, String> SHORTCUTS = new LinkedHashMap<>();

    static {
        // Mutes — sorted by severity
        SHORTCUTS.put("threat",    "/tempmute %s 2d 3.9");                         // Угроза расправой
        SHORTCUTS.put("priz",      "/tempmute %s 2d Призыв к суициду");            // Суицид
        SHORTCUTS.put("osk2",      "/tempmute %s 2d Оскр. проекта / Оск.Администрации"); // Адм/Проект
        SHORTCUTS.put("osk3",      "/tempmute %s 2d Оск. Администрации");          // Администрация
        SHORTCUTS.put("politn",    "/tempmute %s 7d 2.23");                         // Оскорбление нации
        SHORTCUTS.put("rozhig",    "/tempmute %s 1d 2.23");                         // Полит. лозунги
        SHORTCUTS.put("oskrod",    "/tempmute %s 1d Оскр. Родных");                // Оск. Родных
        SHORTCUTS.put("ypomrod",   "/tempmute %s 16h Упом. Родных");               // Упом. Родных
        SHORTCUTS.put("popr",      "/tempmute %s 12h Попрошайничество");           // Попрошайничество
        SHORTCUTS.put("prov",      "/tempmute %s 2h Провокация");                  // Провокация
        SHORTCUTS.put("osk",       "/tempmute %s 2h Оск.");                         // Тяжёлый мат
        SHORTCUTS.put("caps",      "/tempmute %s 2h Капс");                         // Капс
        SHORTCUTS.put("flood",     "/tempmute %s 2h Флуд");                         // Флуд
        SHORTCUTS.put("spam",      "/tempmute %s 2h Спам");                         // Спам

        // Warns
        SHORTCUTS.put("nead",      "/warn %s Неадекватное Поведение");              // Неадекват
        SHORTCUTS.put("osk1",      "/warn %s Оск.");                                // Лёгкое оск.

        // Bans
        SHORTCUTS.put("bans",          "/banip %s 30d Soft");
        SHORTCUTS.put("banotkaz",      "/banip %s 30d Отказ от проверки");
        SHORTCUTS.put("bannead",       "/banip %s 30d Неадекватное поведение во время проверки");
        SHORTCUTS.put("banzaderjka",   "/banip %s 30d Задержка проверки");
        SHORTCUTS.put("banobmanadm",   "/banip %s 30d Обман Администрации");
        SHORTCUTS.put("banignor",      "/banip %s 30d Игнор проверки");
        SHORTCUTS.put("banpriznanie",  "/banip %s 21d Признание");
    }

    private ChatShortcuts() {}

    /**
     * Called when Space key is pressed in chat input.
     * Checks if the current text matches "nick shortcut" pattern.
     * If so, replaces the text with the full command.
     *
     * @return true if a shortcut was expanded (space should be consumed)
     */
    public static boolean tryExpand(TextFieldWidget chatInput) {
        if (chatInput == null) return false;

        String text = chatInput.getText();
        if (text == null || text.isEmpty()) return false;

        // Trim trailing spaces just in case
        text = text.trim();

        // Find last space — split into "nick" and "shortcut"
        int spaceIdx = text.lastIndexOf(' ');
        if (spaceIdx <= 0) return false; // need at least "x y"

        String nick = text.substring(0, spaceIdx).trim();
        String keyword = text.substring(spaceIdx + 1).trim().toLowerCase();

        if (nick.isEmpty() || keyword.isEmpty()) return false;

        // Look up the shortcut
        String template = SHORTCUTS.get(keyword);
        if (template == null) return false;

        // Build the full command
        String command = String.format(template, nick);

        // Replace the chat input text
        chatInput.setText(command);
        // Move cursor to end
        chatInput.setCursorToEnd(false);

        ChatMod.LOGGER.info("[ChatMod] Shortcut expanded: '{}' → '{}'", text, command);
        return true;
    }
}

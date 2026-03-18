package com.saturnx.chatmod.config;

import com.saturnx.chatmod.ChatMod;
import com.saturnx.chatmod.util.Json;
import com.google.gson.reflect.TypeToken;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class ConfigManager {
    private static final String DIR_NAME = "chatmod";
    private static final String DEFAULTS_PREFIX = "/chatmod_defaults/";

    private static volatile Settings settings;
    private static volatile List<RuleDefinition> rules = Collections.emptyList();
    private static volatile List<String> whitelist = Collections.emptyList();

    private ConfigManager() {}

    public static Path configDir() {
        return FabricLoader.getInstance().getConfigDir().resolve(DIR_NAME);
    }

    public static Path dictionariesDir() {
        return configDir().resolve("dictionaries");
    }

    public static Settings settings() {
        return settings;
    }

    public static List<RuleDefinition> rules() {
        return rules;
    }

    public static List<String> whitelist() {
        return whitelist;
    }

    public static void load() {
        try {
            Path dir = configDir();
            Files.createDirectories(dir);
            Files.createDirectories(dictionariesDir());

            copyDefault("settings.json", dir.resolve("settings.json"));
            copyDefault("rules.json", dir.resolve("rules.json"));
            copyDefault("whitelist.txt", dir.resolve("whitelist.txt"));
            copyDefault("dictionaries/insults.txt", dictionariesDir().resolve("insults.txt"));
            copyDefault("dictionaries/insults_placeholder.txt", dictionariesDir().resolve("insults_placeholder.txt"));

            settings = loadJson(dir.resolve("settings.json"), Settings.class, new Settings());
            rules = loadRules(dir.resolve("rules.json"));
            whitelist = loadWhitelist(dir.resolve("whitelist.txt"));

            ChatMod.LOGGER.info("[ChatMod] Config loaded: enabled={}, rules={}, whitelist={}",
                    settings.enabled, rules.size(), whitelist.size());
        } catch (Exception e) {
            ChatMod.LOGGER.error("[ChatMod] Failed to load config", e);
            if (settings == null) settings = new Settings();
        }
    }

    public static void reload() {
        load();
    }

    private static void copyDefault(String resourceName, Path target) {
        if (Files.exists(target)) return;
        try (InputStream is = ConfigManager.class.getResourceAsStream(DEFAULTS_PREFIX + resourceName)) {
            if (is != null) {
                Files.copy(is, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            ChatMod.LOGGER.warn("[ChatMod] Could not copy default {}: {}", resourceName, e.getMessage());
        }
    }

    private static <T> T loadJson(Path path, Class<T> type, T fallback) {
        try {
            String json = Files.readString(path, StandardCharsets.UTF_8);
            T result = Json.GSON.fromJson(json, type);
            return result != null ? result : fallback;
        } catch (Exception e) {
            ChatMod.LOGGER.warn("[ChatMod] Failed to load {}: {}", path.getFileName(), e.getMessage());
            return fallback;
        }
    }

    private static List<RuleDefinition> loadRules(Path path) {
        try {
            String json = Files.readString(path, StandardCharsets.UTF_8);
            Type listType = new TypeToken<List<RuleDefinition>>(){}.getType();
            List<RuleDefinition> result = Json.GSON.fromJson(json, listType);
            return result != null ? result : Collections.emptyList();
        } catch (Exception e) {
            ChatMod.LOGGER.warn("[ChatMod] Failed to load rules: {}", e.getMessage());
            return Collections.emptyList();
        }
    }

    private static List<String> loadWhitelist(Path path) {
        try {
            List<String> lines = Files.readAllLines(path, StandardCharsets.UTF_8);
            List<String> result = new ArrayList<>();
            for (String line : lines) {
                String s = line.trim();
                if (!s.isEmpty() && !s.startsWith("#")) {
                    result.add(s);
                }
            }
            return result;
        } catch (Exception e) {
            ChatMod.LOGGER.warn("[ChatMod] Failed to load whitelist: {}", e.getMessage());
            return Collections.emptyList();
        }
    }
}

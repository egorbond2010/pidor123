package com.saturnx.chatmod;

import com.saturnx.chatmod.config.ConfigManager;
import net.fabricmc.api.ModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ChatMod implements ModInitializer {
    public static final String MOD_ID = "chatmod";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitialize() {
        LOGGER.info("[ChatMod] Initializing v0.3.0 (Fabric 1.21)");
        ConfigManager.load();
        LOGGER.info("[ChatMod] Loaded. enabled={}, rules={}", 
                ConfigManager.settings().enabled, ConfigManager.rules().size());
    }
}

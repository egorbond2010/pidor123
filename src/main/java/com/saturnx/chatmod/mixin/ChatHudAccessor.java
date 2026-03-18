package com.saturnx.chatmod.mixin;

import java.util.List;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.client.gui.hud.ChatHud;
import net.minecraft.client.gui.hud.ChatHudLine;

/**
 * Accessor mixin to read ChatHud's private fields needed for hover detection.
 */
@Mixin(ChatHud.class)
public interface ChatHudAccessor {

    @Accessor("visibleMessages")
    List<ChatHudLine.Visible> chatmod_getVisibleMessages();

    @Accessor("scrolledLines")
    int chatmod_getScrolledLines();

    @Accessor("messages")
    List<ChatHudLine> chatmod_getMessages();
}

package com.teamlifebind.clientui.mixin;

import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.network.chat.MutableComponent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(CycleButton.class)
public interface ArchiveCycleAccess {
    @Invoker("createNarrationMessage")
    MutableComponent tlb$narrationMessage();
}

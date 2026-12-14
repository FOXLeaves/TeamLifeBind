package com.teamlifebind.clientui.mixin;

import com.teamlifebind.clientui.ArchivePresenter;
import net.minecraft.client.gui.components.inventory.SlotWidget;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(AbstractContainerScreen.class)
public abstract class ArchiveContainerMixin {
    // 26.4 now reads the global cursor position here, bypassing the translated event coordinates.
    @Inject(method="getHoveredSlot", at=@At("HEAD"), cancellable=true)
    private void tlb$hover(CallbackInfoReturnable<SlotWidget> result) {
        var owner = (AbstractContainerScreen<?>)(Object)this;
        if (ArchivePresenter.projectsSlots(owner)) result.setReturnValue(ArchivePresenter.hoveredWidget(owner));
    }
}

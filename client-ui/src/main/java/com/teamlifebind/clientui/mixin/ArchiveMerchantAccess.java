package com.teamlifebind.clientui.mixin;
import net.minecraft.client.gui.screens.inventory.MerchantScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;
@Mixin(MerchantScreen.class)
public interface ArchiveMerchantAccess {
    @Invoker("selectTrade") void tlb$offer(int index);
}

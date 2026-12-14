package com.teamlifebind.clientui.mixin;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.CreativeModeTab;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;
@Mixin(CreativeModeInventoryScreen.class)
public interface ArchiveCreativeAccess {
    @Accessor("selectedTab")
    static CreativeModeTab tlb$selectedTab() { throw new AssertionError(); }
    @Accessor("scrollOffs") float tlb$scrollOffset();
    @Accessor("destroyItemSlot") Slot tlb$destroyItemSlot();
    @Invoker("selectTab") void tlb$tab(CreativeModeTab tab);
}

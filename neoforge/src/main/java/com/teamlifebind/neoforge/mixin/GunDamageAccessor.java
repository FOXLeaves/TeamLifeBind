package com.teamlifebind.neoforge.mixin;

import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Lets independently bounded hits preserve the ordinary damage cooldown. */
@Mixin(LivingEntity.class)
public interface GunDamageAccessor {
    @Accessor("lastHurt") float tlb$getLastHurt();
    @Accessor("lastHurt") void tlb$setLastHurt(float amount);
}

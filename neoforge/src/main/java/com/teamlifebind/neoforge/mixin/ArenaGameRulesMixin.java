package com.teamlifebind.neoforge.mixin;

import com.teamlifebind.arena.ArenaDimensions;
import com.teamlifebind.arena.ArenaGameRules;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.gamerules.GameRules;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerLevel.class)
abstract class ArenaGameRulesMixin {
    @Unique private GameRules tlb$arenaRules;

    @Inject(method = "getGameRules", at = @At("RETURN"), cancellable = true)
    private void tlb$arenaRules(CallbackInfoReturnable<GameRules> callback) {
        ServerLevel level = (ServerLevel) (Object) this;
        if (!ArenaDimensions.managed(level.dimension())) return;
        if (tlb$arenaRules == null) tlb$arenaRules = new ArenaGameRules(callback.getReturnValue());
        callback.setReturnValue(tlb$arenaRules);
    }
}

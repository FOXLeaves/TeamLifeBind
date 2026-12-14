package com.teamlifebind.neoforge.mixin;

import com.teamlifebind.neoforge.TeamLifeBindNeoForge;
import java.util.Objects;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerPlayer.class)
abstract class ClientLanguageMixin {
    @Unique private String tlb$previousLanguage;

    @Inject(method = "updateOptions", at = @At("HEAD"))
    private void tlb$readPreviousLanguage(ClientInformation options, CallbackInfo callback) {
        tlb$previousLanguage = ((ServerPlayer) (Object) this).clientInformation().language();
    }

    @Inject(method = "updateOptions", at = @At("TAIL"))
    private void tlb$refreshLanguage(ClientInformation options, CallbackInfo callback) {
        ServerPlayer player = (ServerPlayer) (Object) this;
        if (!Objects.equals(tlb$previousLanguage, player.clientInformation().language()))
            TeamLifeBindNeoForge.refreshClientLanguage(player, tlb$previousLanguage);
    }
}

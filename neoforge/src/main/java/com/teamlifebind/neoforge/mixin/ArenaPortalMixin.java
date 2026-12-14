package com.teamlifebind.neoforge.mixin;

import com.teamlifebind.arena.ArenaDimensions;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.EndPortalBlock;
import net.minecraft.world.level.block.NetherPortalBlock;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin({NetherPortalBlock.class, EndPortalBlock.class})
abstract class ArenaPortalMixin {
    @Inject(method = "getPortalDestination", at = @At("HEAD"), cancellable = true)
    private void tlb$handleArenaExit(ServerLevel source, Entity entity, BlockPos portal, CallbackInfoReturnable<TeleportTransition> callback) {
        var key = source.dimension();
        if (ArenaDimensions.LOBBY.equals(key)) {
            callback.setReturnValue(null);
            return;
        }
        if (!ArenaDimensions.END.equals(key)) return;
        ServerLevel target = source.getServer().getLevel(ArenaDimensions.OVERWORLD);
        if (target == null) {
            callback.setReturnValue(null);
            return;
        }
        BlockPos landing = target.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, portal);
        callback.setReturnValue(new TeleportTransition(target, Vec3.atBottomCenterOf(landing), Vec3.ZERO,
            entity.getYRot(), entity.getXRot(), Set.of(), TeleportTransition.PLACE_PORTAL_TICKET));
    }

    // Select the arena before vanilla searches for or builds the destination portal/platform.
    @Redirect(method = "getPortalDestination", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/MinecraftServer;getLevel(Lnet/minecraft/resources/ResourceKey;)Lnet/minecraft/server/level/ServerLevel;"))
    private ServerLevel tlb$selectArena(MinecraftServer server, ResourceKey<Level> requested,
                                       ServerLevel source, Entity entity, BlockPos portal) {
        var origin = source.dimension();
        if (ArenaDimensions.OVERWORLD.equals(origin) && Level.NETHER.equals(requested)) requested = ArenaDimensions.NETHER;
        else if (ArenaDimensions.NETHER.equals(origin) && Level.OVERWORLD.equals(requested)) requested = ArenaDimensions.OVERWORLD;
        else if (ArenaDimensions.BATTLE.contains(origin) && Level.END.equals(requested)) requested = ArenaDimensions.END;
        return server.getLevel(requested);
    }

    @Redirect(method = "getPortalDestination", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/level/ServerLevel;dimension()Lnet/minecraft/resources/ResourceKey;"))
    private ResourceKey<Level> tlb$portalGeometry(ServerLevel level) {
        return ArenaDimensions.NETHER.equals(level.dimension()) ? Level.NETHER : level.dimension();
    }
}

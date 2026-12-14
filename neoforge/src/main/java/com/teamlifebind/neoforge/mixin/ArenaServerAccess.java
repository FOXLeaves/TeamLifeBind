package com.teamlifebind.neoforge.mixin;

import java.util.Map;
import java.util.concurrent.Executor;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(MinecraftServer.class)
public interface ArenaServerAccess {
    @Accessor("levels")
    Map<ResourceKey<Level>, ServerLevel> tlb$levels();

    @Accessor("executor")
    Executor tlb$worldExecutor();
}

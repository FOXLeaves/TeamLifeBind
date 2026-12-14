package com.teamlifebind.arena;

import java.util.Set;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

public final class ArenaDimensions {
    public static final ResourceKey<Level> OVERWORLD = dimension("battle_overworld");
    public static final ResourceKey<Level> NETHER = dimension("battle_nether");
    public static final ResourceKey<Level> END = dimension("battle_end");
    public static final ResourceKey<Level> LOBBY = dimension("lobby_overworld");
    public static final Set<ResourceKey<Level>> BATTLE = Set.of(OVERWORLD, NETHER, END);

    private ArenaDimensions() {}

    public static boolean managed(ResourceKey<Level> key) {
        return key != null && (LOBBY.equals(key) || BATTLE.contains(key));
    }

    private static ResourceKey<Level> dimension(String name) {
        return ResourceKey.create(Registries.DIMENSION, Identifier.fromNamespaceAndPath("teamlifebind", name));
    }
}

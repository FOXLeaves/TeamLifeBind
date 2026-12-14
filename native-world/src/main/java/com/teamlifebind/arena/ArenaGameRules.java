package com.teamlifebind.arena;

import java.util.List;
import java.util.stream.Stream;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.protocol.game.ClientboundGameEventPacket;
import net.minecraft.world.level.gamerules.GameRule;
import net.minecraft.world.level.gamerules.GameRuleMap;
import net.minecraft.world.level.gamerules.GameRules;

/** Match overrides are kept with the level. Other rules follow the live vanilla save. */
public final class ArenaGameRules extends GameRules {
    private final GameRules worldRules;
    private final GameRuleMap overrides = GameRuleMap.of();

    public ArenaGameRules(GameRules worldRules) {
        super(List.of());
        this.worldRules = worldRules;
        overrides.set(LOCATOR_BAR, false);
        overrides.set(SHOW_DEATH_MESSAGES, false);
        overrides.set(IMMEDIATE_RESPAWN, true);
    }

    @Override
    public <T> T get(GameRule<T> rule) {
        return overrides.has(rule) ? overrides.get(rule) : worldRules.get(rule);
    }

    @Override
    public <T> void set(GameRule<T> rule, T value, MinecraftServer server) {
        if (overrides.has(rule) || rule == SHOW_ADVANCEMENT_MESSAGES || rule == MOB_GRIEFING) {
            overrides.set(rule, value);
        } else {
            worldRules.set(rule, value, server);
        }
    }

    @Override
    public Stream<GameRule<?>> availableRules() {
        return worldRules.availableRules();
    }

    public static void syncRespawn(ServerPlayer player) {
        if (player.connection != null) {
            boolean immediate = player.level().getGameRules().get(IMMEDIATE_RESPAWN);
            player.connection.send(new ClientboundGameEventPacket(ClientboundGameEventPacket.IMMEDIATE_RESPAWN, immediate ? 1 : 0));
        }
    }
}

package com.teamlifebind.gear;

import com.teamlifebind.common.GunCombatState;
import com.teamlifebind.common.MagicHitFeedback;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

/** Groups automatic fire and multi-target blasts into a private, server-confirmed readout. */
public final class GunHitFeedback {
    @FunctionalInterface
    public interface Localize { String text(ServerPlayer player, String key, Object... args); }

    private static final int WINDOW_TICKS = 5;
    private static final int MAX_TARGETS = 256;
    private final Map<UUID, Burst> pending = new HashMap<>();

    public void record(ServerPlayer shooter, LivingEntity target, long tick, double health, double absorption, boolean headshot, boolean echo) {
        Burst burst = pending.get(shooter.getUUID());
        if (burst == null || burst.level != shooter.level()) {
            if (burst == null && pending.size() >= GunCombatState.MAX_PLAYERS) return;
            burst = new Burst(shooter.level(), tick + WINDOW_TICKS);
            pending.put(shooter.getUUID(), burst);
        }
        burst.health += health;
        burst.absorption += absorption;
        burst.headshot |= headshot;
        burst.echo |= echo;
        if (burst.targets.size() < MAX_TARGETS) burst.targets.add(target.getUUID());
    }

    public void flush(MinecraftServer server, long tick, Predicate<ServerPlayer> eligible, Localize language) {
        for (var it = pending.entrySet().iterator(); it.hasNext();) {
            var entry = it.next();
            Burst burst = entry.getValue();
            if (tick < burst.due) continue;
            ServerPlayer shooter = server.getPlayerList().getPlayer(entry.getKey());
            it.remove();
            if (shooter == null || shooter.level() != burst.level || !eligible.test(shooter)) continue;
            var line = Component.literal(language.text(shooter, burst.headshot ? "gun.hit.critical" : "gun.hit.normal"))
                    .withColor(burst.headshot ? 0xFFD180 : 0xECEFF1);
            if (burst.echo) line.append(Component.literal("  ·  " + language.text(shooter, "gun.hit.echo")).withColor(0xBDABFF));
            if (burst.health > 0) line.append(Component.literal("  ·  " + language.text(shooter, "magic.hit.health_hearts",
                    MagicHitFeedback.hearts(burst.health))).withColor(0xFF9787));
            if (burst.absorption > 0) line.append(Component.literal("  ·  " + language.text(shooter, "magic.hit.shield_hearts",
                    MagicHitFeedback.hearts(burst.absorption))).withColor(0xFFE09B));
            if (burst.targets.size() > 1) {
                String count = burst.targets.size() == MAX_TARGETS ? "≥" + MAX_TARGETS : Integer.toString(burst.targets.size());
                line.append(Component.literal("  ·  " + language.text(shooter, "magic.hit.targets", count)).withColor(0xE3E7EA));
            }
            shooter.connection.send(new ClientboundSetActionBarTextPacket(line));
        }
    }

    public void cancel(UUID player) { pending.remove(player); }
    public void clear() { pending.clear(); }

    private static final class Burst {
        final ServerLevel level;
        final long due;
        final Set<UUID> targets = new HashSet<>();
        double health, absorption;
        boolean headshot, echo;

        Burst(ServerLevel level, long due) { this.level = level; this.due = due; }
    }
}

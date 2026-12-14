package com.teamlifebind.common;

import java.util.LinkedHashMap;
import java.util.Map;

/** Vanilla sound cues shared by the mod loaders and servers with unmodded clients. */
public record MagicSound(String event, float volume, float pitch) {
    public static final int RITUAL_CHARGE_LEAD_TICKS = 16;
    public static final MagicSound RITUAL_CHARGE = vanilla("block.beacon.power_select", 0.95F, 0.62F);
    public static final MagicSound RITUAL_RELEASE = vanilla("block.beacon.activate", 1.22F, 0.57F);
    public static final MagicSound RITUAL_IMPACT = vanilla("entity.warden.sonic_boom", 0.85F, 0.68F);

    public static MagicSound release(SpellDefinition spell) {
        float tier = (spell.tier() - 1) / 7F;
        float pitch = 1.28F - 0.51F * tier;
        float volume = 0.7F + 0.36F * tier;
        return switch (spell.school()) {
            case FIRE -> vanilla("entity.blaze.shoot", volume, pitch);
            case WATER -> vanilla("item.trident.riptide_1", volume * 0.84F, pitch);
            case ICE -> vanilla("block.glass.break", volume * 0.9F, pitch * 1.12F);
            case WIND -> vanilla("entity.breeze.shoot", volume, pitch * 1.12F);
            case EARTH -> vanilla("block.deepslate.break", volume, pitch * 0.84F);
            case LIGHTNING -> vanilla("entity.lightning_bolt.impact", volume * 0.71F, pitch);
            case LIGHT -> vanilla("block.amethyst_block.chime", volume, pitch * 1.18F);
            case SHADOW -> vanilla("entity.illusioner.mirror_move", volume * 0.84F, pitch * 0.91F);
            case ARCANE -> vanilla("block.enchantment_table.use", volume, pitch * 1.08F);
            case NATURE -> vanilla("block.azalea_leaves.break", volume, pitch);
            case GRAVITY -> vanilla("block.respawn_anchor.deplete", volume * 0.84F, pitch * 0.82F);
            case TIME -> vanilla("block.note_block.chime", volume, pitch * 1.2F);
            case BLOOD -> vanilla("entity.warden.heartbeat", volume, pitch * 0.88F);
            case SPIRIT -> vanilla("entity.allay.item_given", volume * 0.84F, pitch);
        };
    }

    private static MagicSound impact(SpellDefinition spell, MagicMechanic mechanic, double health, double absorption) {
        float volume = (spell.superTier() ? 0.76F : 0.46F) + Math.min(0.22F, (float) Math.sqrt(health + absorption) * 0.045F);
        float pitch = spell.superTier() ? 0.73F : 1.16F - spell.tier() * 0.045F;
        if (health == 0) return vanilla("item.shield.block", volume, pitch * 1.22F);
        return switch (mechanic) {
            case METEOR, MINE, NOVA, ECHO -> vanilla("entity.generic.explode", volume, pitch);
            case WALL, SHIELD, DASH -> vanilla("block.deepslate.break", volume, pitch);
            case ORBIT, VORTEX, SUMMON, CHANNEL, DOMAIN, DRAIN -> vanilla("block.amethyst_cluster.hit", volume * 0.74F, pitch * 1.08F);
            default -> vanilla("entity.shulker_bullet.hit", volume, pitch);
        };
    }

    private static MagicSound vanilla(String path, float volume, float pitch) {
        return new MagicSound("minecraft:" + path, volume, pitch);
    }

    public static final class ImpactGate {
        private long nextAt = Long.MIN_VALUE;
        private boolean ritualAccentPlayed;
    }

    @FunctionalInterface
    public interface Playback<W, P> {
        void accept(W world, P position, MagicSound cue);
    }

    /** Keeps one confirmed contact per cast for the tick, then emits a bounded set of world cues. */
    public static final class Impacts<W, P> {
        private static final int MAX_CUES_PER_TICK = 8;
        private final Map<ImpactGate, Contact<W, P>> pending = new LinkedHashMap<>();

        public void record(ImpactGate gate, long tick, W world, P point, SpellDefinition spell,
                           MagicMechanic mechanic, double health, double absorption) {
            if (!(health + absorption > 0) || tick < gate.nextAt && !ritualAccent(gate, spell, health)) return;
            Contact<W, P> previous = pending.get(gate);
            // An actual health hit wins over a shield hit, even if the shield absorbed more damage.
            if (previous == null || health > 0 && previous.health == 0
                    || (health > 0) == (previous.health > 0) && health + absorption > previous.health + previous.absorption) {
                pending.put(gate, new Contact<>(world, point, spell, mechanic, health, absorption));
            }
        }

        public void flush(long tick, Playback<W, P> playback) {
            int budget = MAX_CUES_PER_TICK;
            for (var entry : pending.entrySet()) {
                if (budget == 0) break;
                ImpactGate gate = entry.getKey();
                Contact<W, P> hit = entry.getValue();
                boolean accent = ritualAccent(gate, hit.spell, hit.health);
                if (tick >= gate.nextAt && budget > (accent ? 1 : 0)) {
                    budget--;
                    playback.accept(hit.world, hit.point, impact(hit.spell, hit.mechanic, hit.health, hit.absorption));
                }
                gate.nextAt = tick + (hit.spell.superTier() ? 12 : 10);
                if (accent) {
                    budget--;
                    gate.ritualAccentPlayed = true;
                    playback.accept(hit.world, hit.point, RITUAL_IMPACT);
                }
            }
            pending.clear();
        }

        public void clear() { pending.clear(); }

        private static boolean ritualAccent(ImpactGate gate, SpellDefinition spell, double health) {
            return spell.superTier() && health > 0 && !gate.ritualAccentPlayed;
        }

        private record Contact<W, P>(W world, P point, SpellDefinition spell, MagicMechanic mechanic,
                                      double health, double absorption) { }
    }
}

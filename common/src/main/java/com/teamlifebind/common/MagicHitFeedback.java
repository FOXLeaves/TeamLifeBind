package com.teamlifebind.common;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;

/** Coalesces confirmed damage and lost absorption into one short update for the caster. */
public final class MagicHitFeedback<W> {
    public static final int NO_STAGE = -1;
    private static final int WINDOW = 3;
    private static final int MAX_CASTERS = 256, MAX_TARGETS = 256;
    private final Map<UUID, Burst<W>> pending = new HashMap<>();

    public void record(UUID caster, W level, SpellDefinition spell, int stageIndex, UUID target, long tick, double health, double absorption) {
        record(caster, level, spell, stageIndex, target, tick, health, absorption, MagicReaction.NONE);
    }

    public void record(UUID caster, W level, SpellDefinition spell, int stageIndex, UUID target, long tick,
                       double health, double absorption, MagicReaction reaction) {
        if (!Double.isFinite(health) || !Double.isFinite(absorption) || health < 0 || absorption < 0
                || health + absorption <= 0) return;
        if (!spell.superTier()) stageIndex = NO_STAGE;
        Burst<W> burst = pending.get(caster);
        if (burst == null || burst.level != level) {
            if (burst == null && pending.size() >= MAX_CASTERS) return;
            burst = new Burst<>(level, spell, stageIndex, tick + WINDOW);
            pending.put(caster, burst);
        }
        if (burst.spell != spell) {
            burst.spell = null;
            burst.stageIndex = NO_STAGE;
        } else if (burst.stageIndex != stageIndex) burst.stageIndex = NO_STAGE;
        burst.health += health;
        burst.absorption += absorption;
        if (reaction != MagicReaction.NONE) burst.reactions.add(reaction);
        if (burst.targets.size() < MAX_TARGETS) burst.targets.add(target);
    }

    public void flush(long tick, BiConsumer<UUID, Report<W>> consumer) {
        for (var iterator = pending.entrySet().iterator(); iterator.hasNext();) {
            var entry = iterator.next();
            Burst<W> burst = entry.getValue();
            if (tick < burst.due) continue;
            UUID caster = entry.getKey();
            iterator.remove();
            int count = burst.targets.size();
            UUID singleTarget = count == 1 ? burst.targets.iterator().next() : null;
            consumer.accept(caster, new Report<>(burst.level, burst.spell, burst.stageIndex, burst.health, burst.absorption,
                    count, singleTarget, List.copyOf(burst.reactions)));
        }
    }

    /** Let the interruption reason stay on the action bar before reporting a pending hit. */
    public void deferForChannelNotice(UUID caster, long tick) {
        Burst<W> burst = pending.get(caster);
        if (burst != null) burst.due = Math.max(burst.due, tick + 16);
    }

    public void cancel(UUID caster) { pending.remove(caster); }
    public void clear() { pending.clear(); }

    public record Report<W>(W level, SpellDefinition spell, int stageIndex, double health, double absorption, int targets,
                            UUID singleTarget, List<MagicReaction> reactions) {
        public int stageNumber() { return stageIndex + 1; }
        public String targetCount() { return targets == MAX_TARGETS ? "≥" + targets : Integer.toString(targets); }
    }

    public static String points(double amount) {
        long tenths = Math.round(amount * 10);
        if (tenths == 0 && amount > 0) return "<0.1";
        return tenths % 10 == 0 ? Long.toString(tenths / 10) : (tenths / 10) + "." + (tenths % 10);
    }

    public static String hearts(double health) { return points(health / 2); }

    /** Owned by one super-tier cast until its last scheduled action resolves. */
    public static final class RitualTotal {
        private final Set<UUID> targets = new HashSet<>();
        private double health, absorption;

        public void add(UUID target, double lostHealth, double lostAbsorption) {
            if (lostHealth + lostAbsorption <= 0) return;
            health += lostHealth;
            absorption += lostAbsorption;
            if (targets.size() < MAX_TARGETS) targets.add(target);
        }

        public boolean hasHits() { return !targets.isEmpty(); }

        public String format(SpellDefinition spell, SpellBookText.Localize local) {
            String count = targets.size() == MAX_TARGETS ? "≥" + MAX_TARGETS : Integer.toString(targets.size());
            return local.text("magic.ritual.total", local.text("magic.spell.name", spell.zhName(), spell.enName()),
                    count, hearts(health), hearts(absorption));
        }
    }

    public static String shortName(String name) {
        String firstLine = name.lines().findFirst().orElse("").strip();
        return firstLine.codePointCount(0, firstLine.length()) <= 24 ? firstLine
            : firstLine.substring(0, firstLine.offsetByCodePoints(0, 23)) + "…";
    }

    private static final class Burst<W> {
        final W level;
        long due;
        final Set<UUID> targets = new HashSet<>();
        final EnumSet<MagicReaction> reactions = EnumSet.noneOf(MagicReaction.class);
        SpellDefinition spell;
        int stageIndex;
        double health, absorption;

        Burst(W level, SpellDefinition spell, int stageIndex, long due) {
            this.level = level;
            this.spell = spell;
            this.stageIndex = stageIndex;
            this.due = due;
        }
    }
}

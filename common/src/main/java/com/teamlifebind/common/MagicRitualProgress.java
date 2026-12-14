package com.teamlifebind.common;

/** A running stage of a released ritual. The spell definition supplies timing and delivery. */
public record MagicRitualProgress(SpellDefinition spell, int index, int remainingTicks) {
    public MagicMechanic mechanic() { return spell.mechanics().get(index); }
    public int stageNumber() { return index + 1; }
    public int stageCount() { return spell.mechanics().size(); }
    public int stageTicks() { return spell.behaviour().stages().get(index).durationTicks(); }
}

package com.teamlifebind.common;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Reservations are made and consumed on the world adapter's server thread. */
public final class MagicCastCapacity {
    public static final int MAX_EFFECTS = 128;

    private final Map<UUID, SpellDefinition> reservations = new HashMap<>();
    private int reservedEffects;

    public boolean canFit(SpellDefinition spell, int activeEffects, int activeRuns) {
        return activeEffects + reservedEffects + spell.mechanics().size() <= MAX_EFFECTS
            && activeRuns + reservations.size() < MAX_EFFECTS;
    }

    public boolean reserve(UUID player, SpellDefinition spell, int activeEffects, int activeRuns) {
        if (reservations.containsKey(player) || !canFit(spell, activeEffects, activeRuns)) return false;
        reservations.put(player, spell);
        reservedEffects += spell.mechanics().size();
        return true;
    }

    /** Converts exactly one player's reservation to a live cast. */
    public boolean claim(UUID player, SpellDefinition spell) {
        if (!reservations.remove(player, spell)) return false;
        reservedEffects -= spell.mechanics().size();
        return true;
    }

    public void release(UUID player) {
        SpellDefinition spell = reservations.remove(player);
        if (spell != null) reservedEffects -= spell.mechanics().size();
    }

    public void clear() {
        reservations.clear();
        reservedEffects = 0;
    }
}

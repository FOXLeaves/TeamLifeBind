package com.teamlifebind.common;

/** A primary spell hit resolves at most one elemental reaction against the target's pre-hit state. */
public enum MagicReaction {
    NONE(1.0, ""),
    STEAM(1.0, "magic.reaction.steam"),
    CONDUCTION(1.35, "magic.reaction.conduction"),
    SHATTER(1.30, "magic.reaction.shatter"),
    ECLIPSE(1.25, "magic.reaction.eclipse");

    public final double multiplier;
    public final String labelKey;
    public static final int STEAM_RADIUS = 3, STEAM_TICKS = 40;

    MagicReaction(double multiplier, String labelKey) {
        this.multiplier = multiplier;
        this.labelKey = labelKey;
    }

    public static MagicReaction resolve(MagicSchool school, boolean wet, int frozenTicks, boolean glowingEffect, boolean canRaiseSteam) {
        return switch (school) {
            case FIRE -> canRaiseSteam ? STEAM : NONE;
            case LIGHTNING -> wet ? CONDUCTION : NONE;
            case ICE -> frozenTicks > 80 ? SHATTER : NONE;
            case SHADOW -> glowingEffect ? ECLIPSE : NONE;
            default -> NONE;
        };
    }
}

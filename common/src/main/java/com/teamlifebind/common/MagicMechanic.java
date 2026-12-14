package com.teamlifebind.common;

/** A delivery operator interpreted by the server; no client packet authorizes damage. */
public enum MagicMechanic {
    BOLT("飞矢", "Bolt", 1, 0), BEAM("射线", "Beam", 1, 0), CONE("扇击", "Cone", 1, 0), NOVA("环爆", "Nova", 1, 0),
    ORBIT("环绕", "Orbit", 0.3, 15), CHAIN("连锁", "Chain", 1, 0), WAVE("地波", "Wave", 1, 0), VORTEX("旋涡", "Vortex", 0.18, 12),
    METEOR("陨星", "Meteor", 1.5, 0), MINE("陷阱", "Trap", 1.25, 0), DASH("突进", "Dash", 1, 0), BLINK("闪现", "Blink", 0.65, 1),
    WALL("障壁", "Wall", 0.15, 20), SHIELD("护盾", "Ward", 0.5, 10), SUMMON("使魔", "Summon", 0.3, 10), MARK("印记", "Mark", 1.5, 0),
    DRAIN("汲取", "Siphon", 0.85, 0), CHANNEL("引导", "Channel", 0.2, 8), ECHO("回响", "Echo", 0.6, 10), DOMAIN("领域", "Domain", 0.15, 15);

    public static final double CHAIN_FALLOFF = 0.85, MARK_SPLASH = 0.5, ECHO_FIRST_HIT = 0.65;
    public static final int METEOR_LANDING_TICK = 26, MARK_DETONATION_TICK = 36, ECHO_PULSE_INTERVAL = 16, ECHO_PULSES = 2;
    public static final int DRAIN_PULSE_INTERVAL = 10;

    private final String zhName, enName;
    private final double damageScale;
    private final int hitInterval;

    MagicMechanic(String zhName, String enName, double damageScale, int hitInterval) {
        this.zhName = zhName;
        this.enName = enName;
        this.damageScale = damageScale;
        this.hitInterval = hitInterval;
    }

    public String zhName() { return zhName; }
    public String enName() { return enName; }
    public double damageScale() { return damageScale; }
    public int hitInterval() { return hitInterval; }

    public static int drainPulses(int durationTicks) {
        return Math.ceilDiv(durationTicks, DRAIN_PULSE_INTERVAL);
    }

    public boolean usesPlacedAnchor() {
        return switch (this) {
            case VORTEX, METEOR, MINE, WALL, SUMMON, DOMAIN -> true;
            default -> false;
        };
    }
}

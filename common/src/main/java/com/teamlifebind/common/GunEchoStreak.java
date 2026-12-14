package com.teamlifebind.common;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Counts confirmed shots, after pellets and dragon parts have been grouped by owner. */
public final class GunEchoStreak {
    public static final int WINDOW_TICKS = 40, RADIUS = 4;
    private final Map<UUID, Streak> streaks = new HashMap<>();
    private record Streak(UUID serial, UUID target, long lastHit, int hits) {}

    public boolean hit(UUID player, UUID serial, UUID target, long tick) {
        Streak last = streaks.get(player);
        if (last == null && streaks.size() >= GunCombatState.MAX_PLAYERS) return false;
        int hits = last != null && last.serial.equals(serial) && last.target.equals(target)
                && tick >= last.lastHit && tick - last.lastHit <= WINDOW_TICKS ? last.hits + 1 : 1;
        if (hits == 3) {
            streaks.remove(player);
            return true;
        }
        streaks.put(player, new Streak(serial, target, tick, hits));
        return false;
    }

    public void cancel(UUID player) { streaks.remove(player); }
    public void clear() { streaks.clear(); }
}

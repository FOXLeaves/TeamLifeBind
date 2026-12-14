package com.teamlifebind.common;

import java.util.ArrayList;
import java.util.List;

/** Wave five locks a straight charge at the start of its warning. Only its own pillars stun it. */
public abstract class SiegeBeast {
    public record Point(double x, double y, double z) {}
    public record Pillar(int x, int y, int z) {}
    private enum Phase { HUNT, WARNING, CHARGE, STUN }
    private static final int RANGE = 18;
    private static final int PILLAR_HEIGHT = 3;
    protected static final int[] SURFACE_OFFSETS = {0, -1, 1, -2, 2, -3, 3, -4, 4};
    protected static final int[] STEP_OFFSETS = {0, 1, -1};
    private final List<Pillar> pillars = new ArrayList<>(3);
    private Phase phase = Phase.HUNT;
    private long until;
    private long previousTick = Long.MIN_VALUE;
    private double dx, dz;
    private int steps;

    public void start(long tick, Point origin) {
        until = tick + 60;
        for (int side = 0; side < 3; side++) {
            for (int attempt = 0; attempt < 6; attempt++) {
                double angle = Math.PI * 2 * side / 3 + (attempt % 3 - 1) * .23;
                int radius = attempt < 3 ? 6 : 9;
                int x = (int) Math.floor(origin.x + radius * Math.cos(angle));
                int z = (int) Math.floor(origin.z + radius * Math.sin(angle));
                Pillar pillar = placePillar(x, (int) Math.floor(origin.y), z, PILLAR_HEIGHT);
                if (pillar != null) { pillars.add(pillar); break; }
            }
        }
        if (!pillars.isEmpty()) announce("play.pve.siege.arrival");
    }

    public void clear() {
        if (phase != Phase.HUNT) lock(false);
        phase = Phase.HUNT;
        for (Pillar pillar : pillars) removePillar(pillar, PILLAR_HEIGHT);
        pillars.clear();
    }

    public void tick(long tick, Point at, Point target) {
        if (previousTick == tick) return;
        previousTick = tick;
        if (phase == Phase.STUN) {
            if (tick >= until) hunt(tick);
            return;
        }
        if (target == null) {
            if (phase != Phase.HUNT) hunt(tick);
            return;
        }
        if (phase == Phase.HUNT) {
            if (tick < until) return;
            double distance = Math.hypot(target.x - at.x, target.z - at.z);
            if (distance < .25 || distance > RANGE + 3 || Math.abs(target.y - at.y) > 5) return;
            dx = (target.x - at.x) / distance;
            dz = (target.z - at.z) / distance;
            lock(true);
            face(dx, dz);
            phase = Phase.WARNING;
            until = tick + 32;
            announce("play.pve.siege.warning");
        }
        if (phase == Phase.WARNING) {
            if (tick < until) {
                if ((until - tick) % 4 == 0) {
                    for (int d = 1; d <= RANGE; d++) trail(at.x + d * dx, at.y, at.z + d * dz);
                }
                return;
            }
            phase = Phase.CHARGE;
            steps = 0;
        }
        double x = at.x + dx * .9, z = at.z + dz * .9;
        for (Pillar pillar : pillars) {
            if (Math.abs(x - pillar.x - .5) <= 1.45 && Math.abs(z - pillar.z - .5) <= 1.45
                && at.y < pillar.y + PILLAR_HEIGHT && at.y + 2 > pillar.y && stands(pillar)) {
                phase = Phase.STUN;
                until = tick + 60;
                announce("play.pve.siege.stunned");
                return;
            }
        }
        if (!advance(x, at.y, z) || hitFighters() || ++steps >= 20) hunt(tick);
    }

    private void hunt(long tick) {
        lock(false);
        phase = Phase.HUNT;
        until = tick + 100;
    }

    protected abstract Pillar placePillar(int x, int nearY, int z, int height);
    protected abstract void removePillar(Pillar pillar, int height);
    protected abstract boolean stands(Pillar pillar);
    protected abstract void lock(boolean locked);
    protected abstract void face(double dx, double dz);
    protected abstract void trail(double x, double y, double z);
    protected abstract boolean advance(double x, double y, double z);
    protected abstract boolean hitFighters();
    protected abstract void announce(String key);
}

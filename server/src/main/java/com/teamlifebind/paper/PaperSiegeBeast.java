package com.teamlifebind.paper;

import com.teamlifebind.common.SiegeBeast;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

final class PaperSiegeBeast extends SiegeBeast {
    private final Mob boss;
    private final World world;
    private final Predicate<Player> fighter;
    private final Consumer<String> notices;

    PaperSiegeBeast(Mob boss, Predicate<Player> fighter, Consumer<String> notices, long tick) {
        this.boss = boss;
        this.world = boss.getWorld();
        this.fighter = fighter;
        this.notices = notices;
        start(tick, position(boss.getLocation()));
    }

    private static Point position(Location p) { return new Point(p.getX(), p.getY(), p.getZ()); }

    void update(long tick) {
        if (!boss.isValid() || boss.isDead() || boss.getWorld() != world) return;
        var target = boss.getTarget();
        tick(tick, position(boss.getLocation()), target instanceof Player p && p.getWorld() == world && fighter.test(p)
            ? position(p.getLocation()) : null);
    }

    @Override protected Pillar placePillar(int x, int nearY, int z, int height) {
        for (int offset : SURFACE_OFFSETS) {
            int y = nearY + offset;
            if (y <= world.getMinHeight() || y + height > world.getMaxHeight()
                || !world.getBlockAt(x, y - 1, z).getType().isSolid()) continue;
            boolean clear = true;
            for (int i = 0; i < height; i++) if (!world.getBlockAt(x, y + i, z).getType().isAir()) clear = false;
            if (!clear || !world.getNearbyEntities(new BoundingBox(x, y, z, x + 1, y + height, z + 1)).isEmpty()) continue;
            for (int i = 0; i < height; i++) world.getBlockAt(x, y + i, z).setType(Material.CHISELED_STONE_BRICKS, false);
            return new Pillar(x, y, z);
        }
        return null;
    }

    @Override protected void removePillar(Pillar p, int height) {
        for (int i = 0; i < height; i++) {
            var block = world.getBlockAt(p.x(), p.y() + i, p.z());
            if (block.getType() == Material.CHISELED_STONE_BRICKS) block.setType(Material.AIR, false);
        }
    }

    @Override protected boolean stands(Pillar p) {
        return world.getBlockAt(p.x(), p.y(), p.z()).getType() == Material.CHISELED_STONE_BRICKS;
    }

    @Override protected void lock(boolean locked) {
        if (locked) boss.setVelocity(new Vector());
        boss.setAI(!locked);
    }

    @Override protected void face(double dx, double dz) {
        boss.setRotation((float) Math.toDegrees(Math.atan2(-dx, dz)), 0);
    }

    @Override protected void trail(double x, double y, double z) {
        for (int offset : SURFACE_OFFSETS) {
            int floor = (int) Math.floor(y) + offset;
            if (floor <= world.getMinHeight() || floor >= world.getMaxHeight()) continue;
            var cell = world.getBlockAt((int) Math.floor(x), floor, (int) Math.floor(z));
            if (cell.getType().isAir() && world.getBlockAt(cell.getX(), floor - 1, cell.getZ()).getType().isSolid()) {
                world.spawnParticle(Particle.FLAME, x, floor + .15, z, 1, 0, 0, 0, 0);
                return;
            }
        }
    }

    @Override protected boolean advance(double x, double y, double z) {
        Location current = boss.getLocation();
        for (int offset : STEP_OFFSETS) {
            int floor = (int) Math.floor(y) + offset;
            if (floor <= world.getMinHeight() || floor + boss.getHeight() > world.getMaxHeight()) continue;
            var feet = world.getBlockAt((int) Math.floor(x), floor, (int) Math.floor(z));
            if (!world.getBlockAt(feet.getX(), floor - 1, feet.getZ()).getType().isSolid() || feet.isLiquid()) continue;
            BoundingBox box = boss.getBoundingBox().shift(x - current.getX(), floor - current.getY(), z - current.getZ());
            if (clearPath(box)) return boss.teleport(new Location(world, x, floor, z, current.getYaw(), 0));
        }
        return false;
    }

    private boolean clearPath(BoundingBox box) {
        for (int x = (int) Math.floor(box.getMinX()); x < box.getMaxX(); x++)
            for (int y = (int) Math.floor(box.getMinY()); y < box.getMaxY(); y++)
                for (int z = (int) Math.floor(box.getMinZ()); z < box.getMaxZ(); z++) {
                    var block = world.getBlockAt(x, y, z);
                    if (!block.isPassable() && block.getCollisionShape().overlaps(box.clone().shift(-x, -y, -z))) return false;
                }
        return true;
    }

    @Override protected boolean hitFighters() {
        var players = world.getNearbyEntities(boss.getBoundingBox().expand(.15), e -> e instanceof Player p && fighter.test(p));
        for (var player : players) boss.attack(player);
        return !players.isEmpty();
    }

    @Override protected void announce(String key) { notices.accept(key); }
}

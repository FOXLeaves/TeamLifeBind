package com.teamlifebind.arena;

import com.teamlifebind.common.SiegeBeast;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class NativeSiegeBeast extends SiegeBeast {
    private final ServerLevel world;
    private final Mob boss;
    private final Predicate<ServerPlayer> fighter;
    private final Consumer<String> notices;

    public NativeSiegeBeast(ServerLevel world, Mob boss, Predicate<ServerPlayer> fighter, Consumer<String> notices, long tick) {
        this.world = world;
        this.boss = boss;
        this.fighter = fighter;
        this.notices = notices;
        start(tick, position());
    }

    private Point position() { return new Point(boss.getX(), boss.getY(), boss.getZ()); }

    public void update(long tick) {
        if (!boss.isAlive() || boss.level() != world) return;
        var target = boss.getTarget();
        tick(tick, position(), target instanceof ServerPlayer p && p.level() == world && fighter.test(p)
            ? new Point(p.getX(), p.getY(), p.getZ()) : null);
    }

    @Override protected Pillar placePillar(int x, int nearY, int z, int height) {
        for (int offset : SURFACE_OFFSETS) {
            BlockPos base = new BlockPos(x, nearY + offset, z);
            if (!world.getBlockState(base.below()).isSolid() || !world.getEntities(boss, new AABB(x, base.getY(), z, x + 1, base.getY() + height, z + 1)).isEmpty()) continue;
            boolean clear = true;
            for (int i = 0; i < height; i++) if (!world.getBlockState(base.above(i)).isAir()) clear = false;
            if (!clear || world.isOutsideBuildHeight(base) || world.isOutsideBuildHeight(base.above(height - 1))) continue;
            for (int i = 0; i < height; i++) world.setBlockAndUpdate(base.above(i), Blocks.CHISELED_STONE_BRICKS.defaultBlockState());
            return new Pillar(x, base.getY(), z);
        }
        return null;
    }

    @Override protected void removePillar(Pillar p, int height) {
        for (int i = 0; i < height; i++) {
            BlockPos pos = new BlockPos(p.x(), p.y() + i, p.z());
            if (world.getBlockState(pos).is(Blocks.CHISELED_STONE_BRICKS)) world.removeBlock(pos, false);
        }
    }

    @Override protected boolean stands(Pillar p) {
        return world.getBlockState(new BlockPos(p.x(), p.y(), p.z())).is(Blocks.CHISELED_STONE_BRICKS);
    }

    @Override protected void lock(boolean locked) {
        if (locked) { boss.getNavigation().stop(); boss.setDeltaMovement(Vec3.ZERO); }
        boss.setNoAi(locked);
    }

    @Override protected void face(double dx, double dz) {
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        boss.setYRot(yaw); boss.setYHeadRot(yaw); boss.setYBodyRot(yaw);
    }

    @Override protected void trail(double x, double y, double z) {
        BlockPos cell = BlockPos.containing(x, y, z);
        for (int offset : SURFACE_OFFSETS) {
            BlockPos pos = cell.offset(0, offset, 0);
            if (world.getBlockState(pos).isAir() && world.getBlockState(pos.below()).isSolid()) {
                world.sendParticles(ParticleTypes.FLAME, x, pos.getY() + .15, z, 1, 0, 0, 0, 0);
                return;
            }
        }
    }

    @Override protected boolean advance(double x, double y, double z) {
        for (int offset : STEP_OFFSETS) {
            BlockPos feet = BlockPos.containing(x, Math.floor(y) + offset, z);
            if (!world.getBlockState(feet.below()).isSolid() || !world.getFluidState(feet).isEmpty()) continue;
            AABB box = boss.getBoundingBox().move(x - boss.getX(), feet.getY() - boss.getY(), z - boss.getZ());
            if (!world.getBlockCollisions(boss, box).iterator().hasNext()) {
                boss.setPos(x, feet.getY(), z);
                return true;
            }
        }
        return false;
    }

    @Override protected boolean hitFighters() {
        var players = world.getEntitiesOfClass(ServerPlayer.class, boss.getBoundingBox().inflate(.15), fighter);
        for (ServerPlayer player : players) boss.doHurtTarget(world, player);
        return !players.isEmpty();
    }

    @Override protected void announce(String key) { notices.accept(key); }
}

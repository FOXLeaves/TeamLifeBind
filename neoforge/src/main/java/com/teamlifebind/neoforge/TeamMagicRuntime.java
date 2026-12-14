package com.teamlifebind.neoforge;

import com.teamlifebind.common.MagicChannelProgress;
import com.teamlifebind.common.MagicMechanic;
import com.teamlifebind.common.MagicCastCapacity;
import com.teamlifebind.common.MagicHitFeedback;
import com.teamlifebind.common.MagicReaction;
import com.teamlifebind.common.MagicSchool;
import com.teamlifebind.common.MagicSound;
import com.teamlifebind.common.SpellDefinition;
import com.teamlifebind.common.SpellBehaviour;
import com.teamlifebind.common.SpellGeometry;
import com.teamlifebind.neoforge.mixin.GunDamageAccessor;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.enderdragon.EnderDragonPart;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Bounded, non-destructive world operators. Every hit uses the ordinary attributed damage path. */
final class TeamMagicRuntime {
    private static final int MAX_TARGETS = 64, MAX_SCENES_PER_TICK = 96;
    private final TeamMagicController controller;
    private final List<Effect> effects = new ArrayList<>();
    private final Map<UUID, Status> statuses = new HashMap<>();
    private final List<SpellRun> runs = new ArrayList<>();
    private final List<QueuedAction> queued = new ArrayList<>();
    private final Map<UUID, PreparingScene> preparing = new HashMap<>();
    private final MagicHitFeedback<ServerLevel> hitFeedback = new MagicHitFeedback<>();
    private final MagicSound.Impacts<ServerLevel, Vec3> impactSounds = new MagicSound.Impacts<>();
    private final MagicCastCapacity capacity = new MagicCastCapacity();
    private int sceneBudget = MAX_SCENES_PER_TICK;
    private long nextVisualId;
    private long tick;

    TeamMagicRuntime(TeamMagicController controller) { this.controller = controller; }
    void clear() {
        Set<UUID> casters = new HashSet<>(preparing.keySet());
        for (SpellRun run : runs) casters.add(run.caster);
        for (UUID caster : casters) cancel(caster);
        effects.clear(); statuses.clear(); runs.clear(); queued.clear(); preparing.clear(); hitFeedback.clear(); impactSounds.clear(); capacity.clear();
    }
    void cancel(UUID player) {
        PreparingScene cast = preparing.remove(player);
        ServerLevel level = cast == null ? null : cast.level;
        for (SpellRun run : runs) if (run.caster.equals(player)) { level = run.level; run.cancelled = true; }
        if (level != null) control(level, player, 0, MagicScenePayload.CLEAR_CASTER);
        effects.removeIf(effect -> effect.caster.equals(player));
        runs.removeIf(run -> run.caster.equals(player)); queued.removeIf(action -> action.run.caster.equals(player));
        hitFeedback.cancel(player);
        releaseCast(player);
    }
    boolean cancelChannel(UUID player) {
        Set<SpellRun> interrupted = new HashSet<>();
        // An upcoming channel stage should not make an already released ritual interruptible.
        for (Effect effect : effects)
            if (effect.age > 0 && effect.caster.equals(player) && effect.mechanic == MagicMechanic.CHANNEL)
                interrupted.add(effect.run);
        boolean removed = effects.removeIf(effect -> interrupted.contains(effect.run));
        for (SpellRun run : interrupted) { run.cancelled = true; queued.removeIf(action -> action.run == run); removeRunScenes(run); }
        return removed;
    }
    int effectCount() { return effects.size() + queued.size(); }
    boolean canLaunch(SpellDefinition spell) { return queued.size() < 256 && capacity.canFit(spell, effects.size(), runs.size()); }
    boolean reserveCast(UUID player, SpellDefinition spell) {
        return queued.size() < 256 && capacity.reserve(player, spell, effects.size(), runs.size());
    }
    void releaseCast(UUID player) { capacity.release(player); }

    void chargeRitual(ServerPlayer caster) { playCue(caster.level(), caster.position(), MagicSound.RITUAL_CHARGE); }

    void previewCast(ServerPlayer caster, SpellDefinition spell, int age) {
        if (spell == null || !controller.allowed(caster)) return;
        PreparingScene cast = preparing.get(caster.getUUID());
        boolean starting = cast == null || cast.level != caster.level() || cast.spell != spell;
        if (starting) {
            cancelPreparing(caster.getUUID());
            if (preparing.size() >= MagicCastCapacity.MAX_EFFECTS) return;
            cast = new PreparingScene(nextSceneBlock(), caster.level(), spell);
            preparing.put(caster.getUUID(), cast);
        }
        Vec3 center = caster.position().add(0, 0.12, 0);
        scene(cast.level, caster.getUUID(), cast.id, spell, SpellGeometry.Phase.CAST, spell.mechanics().getFirst(),
                center, center.add(caster.getLookAngle()), age, spell.castTicks(), spell.superTier() ? 4.8 : Math.min(2.8, spell.radius()));
        if (spell.showsAimMarker() && (starting || tick % 6 == 0)) {
            Vec3 eye = caster.getEyePosition();
            Vec3 end = trace(cast.level, caster, eye, eye.add(caster.getLookAngle().normalize().scale(spell.range())));
            Vec3 anchor = aimTarget(caster, eye, end).add(0, 0.12, 0);
            scene(cast.level, caster.getUUID(), cast.id + MagicScenePayload.AIM_OFFSET, spell, SpellGeometry.Phase.TRAVEL,
                spell.primaryMechanic(), anchor, anchor.add(0, 1, 0), age, spell.castTicks(), spell.superTier() ? 1.4 : 0.9);
        }
    }

    void cancelPreparing(UUID caster) {
        PreparingScene cast = preparing.remove(caster);
        if (cast != null) {
            control(cast.level, caster, cast.id, MagicScenePayload.REMOVE);
            if (cast.spell.showsAimMarker()) control(cast.level, caster, cast.id + MagicScenePayload.AIM_OFFSET, MagicScenePayload.REMOVE);
        }
    }

    private long nextSceneBlock() { return ++nextVisualId * 256; }

    void launch(ServerPlayer caster, SpellDefinition spell) {
        if (canLaunch(spell)) launchAdmitted(caster, spell);
    }

    boolean launchReserved(ServerPlayer caster, SpellDefinition spell) {
        if (!capacity.claim(caster.getUUID(), spell)) return false;
        launchAdmitted(caster, spell);
        return true;
    }

    private void launchAdmitted(ServerPlayer caster, SpellDefinition spell) {
        SpellBehaviour.Plan plan = SpellBehaviour.byId(spell.id());
        if (plan == null) return;
        Vec3 direction = caster.getLookAngle().normalize();
        Vec3 origin = caster.getEyePosition();
        Vec3 aimEnd = trace(caster.level(), caster, origin, origin.add(direction.scale(spell.range())));
        Vec3 target = aimTarget(caster, origin, aimEnd);
        SpellRun run = new SpellRun(caster, spell, plan, target, aimEnd, direction, tick, nextSceneBlock());
        runs.add(run);
        int delay = 0;
        for (int i = 0; i < spell.mechanics().size(); i++) {
            MagicMechanic mechanic = spell.mechanics().get(i);
            Effect effect = new Effect(caster, spell, mechanic, origin, direction, target, delay, i, run);
            effects.add(effect);
            delay += effect.stage != null ? effect.stage.durationTicks() : switch (mechanic) {
                case METEOR -> MagicMechanic.METEOR_LANDING_TICK;
                case MARK -> MagicMechanic.MARK_DETONATION_TICK;
                case ECHO -> MagicMechanic.ECHO_PULSE_INTERVAL * MagicMechanic.ECHO_PULSES;
                case CHANNEL -> MagicChannelProgress.DEFAULT_DURATION;
                case BOLT -> Math.min(60, (int) Math.ceil(spell.range() / (1.5 + spell.tier() * 0.06)) + 2);
                default -> 20;
            };
        }
        cancelPreparing(caster.getUUID());
        transientScene(run, SpellGeometry.Phase.CAST, spell.mechanics().getFirst(), caster.position().add(0, 0.12, 0), direction,
                spell.superTier() ? 5.2 : Math.min(2.8, spell.radius()));
        if (spell.superTier()) playCue(caster.level(), caster.position(), MagicSound.RITUAL_RELEASE);
        playCue(caster.level(), caster.position(), MagicSound.release(spell));
        if (spell.school() == MagicSchool.LIGHT) {
            caster.removeEffect(MobEffects.POISON); caster.removeEffect(MobEffects.WEAKNESS);
            caster.removeEffect(MobEffects.BLINDNESS); caster.removeEffect(MobEffects.WITHER);
        }
        if (spell.school() == MagicSchool.SHADOW) caster.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, 20 + spell.tier() * 8, 0));
        if (spell.school() == MagicSchool.EARTH) caster.addEffect(new MobEffectInstance(MobEffects.RESISTANCE, 40 + spell.tier() * 10, 0));
        if (spell.school() == MagicSchool.BLOOD && caster.getHealth() > 2) caster.hurtServer(caster.level(), caster.damageSources().magic(), Math.min(2F, caster.getHealth() - 1F));
    }

    private Vec3 aimTarget(ServerPlayer caster, Vec3 origin, Vec3 aimEnd) {
        LivingEntity aimed = aimedTarget(caster, origin, aimEnd);
        return aimed == null ? aimEnd : aimed.position();
    }

    private static void playCue(ServerLevel level, Vec3 point, MagicSound cue) {
        var sound = BuiltInRegistries.SOUND_EVENT.getValue(Identifier.parse(cue.event()));
        if (sound != null) level.playSound(null, point.x, point.y, point.z, sound, SoundSource.PLAYERS, cue.volume(), cue.pitch());
    }

    void tick(MinecraftServer server, long now) {
        tick = now; sceneBudget = MAX_SCENES_PER_TICK;
        statuses.entrySet().removeIf(entry -> entry.getValue().lastSeen + 240 < now);
        for (SpellRun run : List.copyOf(runs)) {
            ServerPlayer caster = server.getPlayerList().getPlayer(run.caster);
            if (caster == null || caster.level() != run.level || !controller.allowed(caster)) { cancel(run.caster); continue; }
            if (!run.finished && !run.cancelled) enqueue(run, run.tracker.pulse(run.age(now)), run.anchor, MagicHitFeedback.NO_STAGE);
        }
        for (Effect effect : List.copyOf(effects)) {
            if (!effects.contains(effect)) continue;
            ServerPlayer caster = server.getPlayerList().getPlayer(effect.caster);
            if (caster == null || caster.level() != effect.level || !controller.allowed(caster)) { effects.remove(effect); continue; }
            if (effect.delay-- > 0) continue;
            if (effect.age++ >= lifetime(effect)) { closeStage(effect); effects.remove(effect); continue; }
            effect.beamSlot = 0;
            if (effect.age == 1 && effect.stage != null) {
                if (effect.mechanic == MagicMechanic.ECHO)
                    effect.echo = effect.run.lastPoint == null ? effect.target : effect.run.lastPoint;
                stageActions(effect, effect.stage.opening());
            }
            if (effect.stage != null && (effect.age == 1 || effect.age % 9 == 0)) ritualScene(caster, effect);
            if (effect.mechanic == MagicMechanic.METEOR && (effect.age == 1 || effect.age % 6 == 0) && effect.age < MagicMechanic.METEOR_LANDING_TICK) {
                Vec3 center = effect.target.add(0, 0.09, 0);
                scene(effect.level, effect.caster, effect.run.visualBase + MagicScenePayload.TELEGRAPH_OFFSET + effect.stageIndex,
                        effect.spell, SpellGeometry.Phase.TRAVEL, effect.mechanic, center, center.add(0, 1, 0),
                        effect.age, MagicMechanic.METEOR_LANDING_TICK, Math.min(14, effect.spell.radius()));
            }
            boolean oneShot = switch (effect.mechanic) { case BEAM, CONE, CHAIN, DASH, BLINK -> true; default -> false; };
            if ((!oneShot || effect.age == 1) && (effect.mechanic != MagicMechanic.WAVE || effect.age <= 25)) operate(caster, effect);
            boolean active = effects.contains(effect);
            boolean finishingBolt = !active && effect.mechanic == MagicMechanic.BOLT;
            if (!effect.run.cancelled && !(effect.mechanic == MagicMechanic.DRAIN && effect.stage != null)
                    && (effect.age == 1 || finishingBolt || (active && effect.age % 3 == 0))) {
                travelScene(caster, effect, active);
            }
            if (!active) closeStage(effect);
        }
        for (SpellRun run : List.copyOf(runs)) {
            if (!run.finished && effects.stream().noneMatch(effect -> effect.run == run)) {
                run.finished = true;
                if (!run.cancelled) {
                    enqueue(run, run.tracker.finish(run.age(now)), run.lastPoint == null ? run.anchor : run.lastPoint, MagicHitFeedback.NO_STAGE);
                    Vec3 aftermath = run.visualEnd == null ? run.anchor.add(0, 0.25, 0) : run.visualEnd;
                    transientScene(run, SpellGeometry.Phase.FINISH, run.spell.mechanics().getLast(),
                            aftermath, run.direction, Math.clamp(run.spell.radius(), 0.85, run.spell.superTier() ? 11 : 7));
                    if (run.spell.superTier()) run.level.playSound(null, BlockPos.containing(aftermath),
                            SoundEvents.BEACON_DEACTIVATE, SoundSource.PLAYERS, 0.9F, 0.72F);
                }
            }
        }
        int budget = 128;
        for (QueuedAction action : List.copyOf(queued)) {
            if (action.due > now) continue;
            if (budget-- <= 0) break;
            if (!queued.remove(action)) continue;
            ServerPlayer caster = server.getPlayerList().getPlayer(action.run.caster);
            if (caster != null && caster.level() == action.run.level && controller.allowed(caster)) execute(caster, action);
        }
        impactSounds.flush(now, TeamMagicRuntime::playCue);
        runs.removeIf(run -> {
            if (!run.finished || queued.stream().anyMatch(action -> action.run == run)) return false;
            if (!run.cancelled && run.total != null && run.total.hasHits()) {
                ServerPlayer caster = server.getPlayerList().getPlayer(run.caster);
                if (caster != null && caster.level() == run.level && controller.allowed(caster))
                    controller.showRitualTotal(caster, run.spell, run.total);
            }
            return true;
        });
        hitFeedback.flush(now, (casterId, report) -> {
            ServerPlayer caster = server.getPlayerList().getPlayer(casterId);
            if (caster != null && caster.level() == report.level() && controller.allowed(caster)) controller.showHit(caster, report);
        });
    }

    private int lifetime(Effect e) {
        if (e.stage != null) return e.stage.durationTicks();
        return switch (e.mechanic) {
            case BOLT -> Math.min(80, (int) Math.ceil(e.spell.range() / 1.5) + 2);
            case BEAM, CONE, CHAIN, DASH, BLINK, DRAIN -> 1; case NOVA -> 8;
            case METEOR -> MagicMechanic.METEOR_LANDING_TICK; case MARK -> MagicMechanic.MARK_DETONATION_TICK;
            case ECHO -> MagicMechanic.ECHO_PULSE_INTERVAL * MagicMechanic.ECHO_PULSES;
            case WAVE -> 25; case CHANNEL -> MagicChannelProgress.DEFAULT_DURATION;
            case ORBIT, VORTEX, WALL, SHIELD, SUMMON, DOMAIN -> 60 + e.spell.tier() * 10;
            case MINE -> 200;
        };
    }

    private void operate(ServerPlayer caster, Effect e) {
        SpellDefinition s = e.spell;
        int age = e.age;
        double damageScale = e.mechanic.damageScale();
        int hitInterval = e.mechanic.hitInterval();
        double radius = Math.min(14, s.radius());
        switch (e.mechanic) {
            case BOLT -> {
                if (s.school() == MagicSchool.SPIRIT) {
                    LivingEntity seeking = nearest(caster, e.origin.add(e.direction.scale(4)), 5, Set.of());
                    if (seeking != null) e.direction = e.direction.scale(0.85).add(seeking.getBoundingBox().getCenter().subtract(e.origin).normalize().scale(0.15)).normalize();
                }
                double step = Math.min(1.5 + s.tier() * 0.06, Math.max(0, s.range() - e.travel));
                Vec3 next = e.origin.add(e.direction.scale(step));
                Vec3 end = trace(e.level, caster, e.origin, next);
                LivingEntity target = firstHit(caster, e, e.origin, end, 0.28);
                if (target != null) {
                    Vec3 contact = target.getBoundingBox().getCenter();
                    pathVisual(e, e.origin, contact);
                    if (hit(caster, e, target, damageScale, hitInterval) <= 0) burst(e, contact);
                    effects.remove(e);
                } else {
                    // Keep surface effects on the visible side of a solid block.
                    boolean blocked = end.distanceToSqr(next) > 0.001;
                    Vec3 contact = blocked ? end.lerp(e.origin, 0.08) : end;
                    pathVisual(e, e.origin, contact);
                    e.travel += e.origin.distanceTo(end);
                    if (blocked || e.travel >= s.range() - 1.0e-6) {
                        burst(e, contact);
                        effects.remove(e);
                    } else {
                        e.origin = end;
                    }
                }
            }
            case BEAM -> {
                Vec3 end = trace(e.level, caster, caster.getEyePosition(), caster.getEyePosition().add(caster.getLookAngle().scale(s.range())));
                pathVisual(e, caster.getEyePosition(), end);
                for (LivingEntity target : targets(caster, caster.getEyePosition().add(end).scale(0.5), caster.getEyePosition().distanceTo(end) / 2 + 2)) {
                    Entity contact = pathContact(target, caster.getEyePosition(), end, 0.45);
                    if (contact != null) { e.struckParts.put(target.getUUID(), contact); hit(caster, e, target, damageScale, hitInterval); }
                }
            }
            case CONE -> {
                for (LivingEntity target : targets(caster, caster.position(), Math.min(s.range(), 16))) {
                    Vec3 delta = target.getBoundingBox().getCenter().subtract(caster.getEyePosition());
                    if (delta.lengthSqr() > 0.001 && delta.normalize().dot(e.direction) > 0.68 && visible(caster, caster.getEyePosition(), target.getBoundingBox().getCenter())) hit(caster, e, target, damageScale, hitInterval);
                }
            }
            case NOVA -> {
                double front = radius * age / 8;
                Vec3 base = s.superTier() && e.stageIndex > 0 ? e.target : e.casterStart;
                Vec3 center = base.add(0, 0.5, 0);
                for (LivingEntity target : targets(caster, center, front + 0.7)) if (!e.hits.containsKey(target.getUUID()) && visible(caster, center, target.getBoundingBox().getCenter()) && hit(caster, e, target, damageScale, hitInterval) > 0) { Vec3 radial = target.position().subtract(base); impulse(target, (radial.lengthSqr() < 0.01 ? e.direction : radial.normalize()).scale(0.4).add(0, 0.12, 0)); }
            }
            case ORBIT -> {
                for (int i = 0; i < 3 + s.tier() / 2; i++) {
                    double angle = age * 0.18 + i * Math.PI * 2 / (3 + s.tier() / 2);
                    Vec3 orb = caster.position().add(Math.cos(angle) * radius, 1.2 + Math.sin(angle * 2) * 0.5, Math.sin(angle) * radius);
                    area(caster, e, orb, 1.25, damageScale, hitInterval);
                }
            }
            case CHAIN -> {
                boolean followUp = e.stageIndex > 0;
                Vec3 previous = followUp ? (e.run.lastPoint == null ? e.target : e.run.lastPoint).add(0, 0.8, 0) : e.origin;
                Entity branded = e.run.branded == null ? null : e.level.getEntity(e.run.branded);
                LivingEntity initial;
                if (followUp && branded instanceof LivingEntity marked && legal(caster, marked)
                        && marked.position().distanceToSqr(previous) <= (radius + 3) * (radius + 3)
                        && visible(caster, previous, marked.getBoundingBox().getCenter())) initial = marked;
                else initial = followUp ? nearest(caster, previous, radius + 3, Set.of())
                        : firstHit(caster, e, e.origin, e.run.aimEnd, 0.7);
                Set<UUID> visited = new HashSet<>();
                for (int hop = 0; hop < 3 + s.tier() / 2; hop++) {
                    LivingEntity nearest = hop == 0 ? initial : nearest(caster, previous, radius + 3, visited);
                    if (nearest == null) break; visited.add(nearest.getUUID());
                    Vec3 end = nearest.getBoundingBox().getCenter(); beamScene(e, previous, end, MagicMechanic.CHAIN); hit(caster, e, nearest, damageScale * Math.pow(MagicMechanic.CHAIN_FALLOFF, hop), hitInterval); previous = end;
                }
            }
            case WAVE -> {
                double waveRange = Math.min(s.range(), 25);
                Vec3 base = s.superTier() && e.stageIndex > 0 ? e.target.subtract(e.direction.scale(waveRange / 2)) : e.casterStart;
                Vec3 center = base.add(e.direction.scale(age * waveRange / 25));
                Vec3 next = trace(e.level, caster, base.add(0, 0.5, 0), center.add(0, 0.5, 0));
                if (next.distanceToSqr(center.add(0, 0.5, 0)) > 0.1) {
                    burst(e, next.lerp(base.add(0, 0.5, 0), 0.04));
                    effects.remove(e);
                    break;
                }
                for (LivingEntity target : targets(caster, center, radius)) if (!e.hits.containsKey(target.getUUID()) && Math.abs(target.position().subtract(center).dot(e.direction)) < 1.0 && visible(caster, center.add(0, 0.5, 0), target.getBoundingBox().getCenter()) && hit(caster, e, target, damageScale, hitInterval) > 0) impulse(target, e.direction.scale(0.35).add(0, 0.1, 0));
            }
            case VORTEX -> {
                for (LivingEntity target : targets(caster, e.target, radius)) {
                    if (!visible(caster, e.target, target.getBoundingBox().getCenter())) continue;
                    impulse(target, e.target.subtract(target.position()).normalize().scale(0.22).add(0, 0.025, 0));
                    hit(caster, e, target, damageScale, hitInterval);
                }
            }
            case METEOR -> {
                if (age == MagicMechanic.METEOR_LANDING_TICK) { area(caster, e, e.target, radius, damageScale, hitInterval); burst(e, e.target); }
            }
            case MINE -> {
                Vec3 center = e.target.add(0, 0.25, 0);
                if (age > 10 && targets(caster, e.target, Math.max(1.5, radius * 0.45)).stream()
                        .anyMatch(target -> visible(caster, center, target.getBoundingBox().getCenter()))) {
                    area(caster, e, e.target, radius, damageScale, hitInterval);
                    burst(e, e.target);
                    effects.remove(e);
                }
            }
            case DASH -> {
                Vec3 start = caster.position(); Vec3 destination = safeDestination(caster, start, e.direction, Math.min(s.range(), 10), false);
                if (destination != null) { beamScene(e, start.add(0, 0.5, 0), destination.add(0, 0.5, 0), MagicMechanic.DASH); for (LivingEntity target : targets(caster, start.add(destination).scale(0.5), start.distanceTo(destination) / 2 + radius)) if (target.getBoundingBox().inflate(radius * 0.35).clip(start.add(0, 0.8, 0), destination.add(0, 0.8, 0)).isPresent()) hit(caster, e, target, damageScale, hitInterval); caster.teleportTo(destination.x, destination.y, destination.z); }
            }
            case BLINK -> {
                Vec3 destination = safeDestination(caster, caster.position(), e.direction, Math.min(s.range(), 24), true);
                if (destination != null) { burst(e, caster.position().add(0, 1, 0)); area(caster, e, caster.position(), radius, damageScale, hitInterval); caster.teleportTo(destination.x, destination.y, destination.z); burst(e, destination.add(0, 1, 0)); area(caster, e, destination, radius, damageScale, hitInterval); }
            }
            case WALL -> {
                Vec3 right = new Vec3(-e.direction.z, 0, e.direction.x).normalize();
                for (LivingEntity target : targets(caster, e.target, radius + 1)) {
                    Vec3 offset = target.position().subtract(e.target);
                    if (Math.abs(offset.dot(e.direction)) < 1 && Math.abs(offset.dot(right)) < radius) {
                        impulse(target, e.direction.scale(offset.dot(e.direction) >= 0 ? 0.3 : -0.3));
                        target.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, 25, 2)); hit(caster, e, target, damageScale, hitInterval);
                    }
                }
            }
            case SHIELD -> {
                if (age == 1) { caster.addEffect(new MobEffectInstance(MobEffects.ABSORPTION, lifetime(e), Math.min(3, s.tier() / 2))); caster.addEffect(new MobEffectInstance(MobEffects.RESISTANCE, lifetime(e), 0)); e.lastWard = caster.getHealth() + caster.getAbsorptionAmount(); }
                float ward = caster.getHealth() + caster.getAbsorptionAmount();
                var source = caster.getLastDamageSource();
                if (ward + 0.01F < e.lastWard && source != null && source.getEntity() instanceof LivingEntity attacker && legal(caster, attacker) && attacker.position().distanceToSqr(caster.position()) <= radius * radius) area(caster, e, caster.position(), radius, damageScale, hitInterval);
                e.lastWard = ward;
            }
            case SUMMON -> {
                int i = age % 12;
                if (i >= 2 + s.tier() / 2) break;
                LivingEntity prey = nearest(caster, e.target, Math.min(s.range(), 20), Set.of());
                if (prey != null) {
                    double angle = age * 0.12 + i * 2.1; Vec3 wisp = e.target.add(Math.cos(angle) * 1.5, 1 + Math.sin(age * 0.08 + i), Math.sin(angle) * 1.5);
                    beamScene(e, wisp, prey.getBoundingBox().getCenter(), MagicMechanic.CHAIN);
                    hit(caster, e, prey, damageScale, hitInterval);
                }
            }
            case MARK -> {
                if (age == 1) { LivingEntity marked = firstHit(caster, e, e.origin, e.run.aimEnd, 0.8); if (marked != null) e.marked = marked.getUUID(); }
                Entity marked = e.marked == null ? null : e.level.getEntity(e.marked);
                if (!(marked instanceof LivingEntity target) || !legal(caster, target) || target.position().distanceToSqr(caster.position()) > s.range() * s.range()) { effects.remove(e); break; }
                if (age == MagicMechanic.MARK_DETONATION_TICK) {
                    if (hit(caster, e, target, damageScale, hitInterval) > 0) e.run.branded = target.getUUID();
                    area(caster, e, target.position(), radius, MagicMechanic.MARK_SPLASH, hitInterval); burst(e, target.position());
                }
            }
            case DRAIN -> {
                if ((age - 1) % MagicMechanic.DRAIN_PULSE_INTERVAL != 0) break;
                int pulses = MagicMechanic.drainPulses(lifetime(e));
                int pulse = (age - 1) / MagicMechanic.DRAIN_PULSE_INTERVAL;
                Vec3 start = e.stage == null ? e.origin : caster.getEyePosition();
                Vec3 end = e.stage == null ? e.run.aimEnd : trace(e.level, caster, start, start.add(caster.getLookAngle().scale(s.range())));
                LivingEntity target = firstHit(caster, e, start, end, 0.6);
                if (target != null) end = target.getBoundingBox().getCenter();
                pathVisual(e, start, end);
                if (e.stage != null) beamScene(e, start, end, MagicMechanic.DRAIN);
                if (target != null) {
                    double actual = hit(caster, e, target, damageScale / pulses, hitInterval);
                    if (actual > 0) {
                        caster.heal((float) Math.min(6.0 / pulses, actual * 0.2));
                        int mana = 8 + s.tier() * 3;
                        if (target instanceof ServerPlayer player)
                            controller.drainMana(caster, player, (pulse + 1) * mana / pulses - pulse * mana / pulses);
                    }
                }
            }
            case CHANNEL -> {
                if (age == 1) e.channelStart = caster.position();
                boolean moved = caster.position().distanceToSqr(e.channelStart) > MagicChannelProgress.MAX_DISTANCE_SQUARED;
                if (moved || (MagicChannelProgress.paymentDue(age) && !controller.payChannel(caster, s))) {
                    cancelChannel(caster.getUUID());
                    hitFeedback.deferForChannelNotice(caster.getUUID(), tick);
                    if (moved) controller.channelMoved(caster, s);
                    break;
                }
                Vec3 end = trace(e.level, caster, caster.getEyePosition(), caster.getEyePosition().add(caster.getLookAngle().scale(s.range())));
                pathVisual(e, caster.getEyePosition(), end); LivingEntity target = firstHit(caster, e, caster.getEyePosition(), end, 0.7);
                if (target != null) hit(caster, e, target, damageScale, hitInterval);
            }
            case ECHO -> {
                if (age == 1 && e.stage == null) {
                    LivingEntity target = firstHit(caster, e, e.origin, e.run.aimEnd, 0.8);
                    if (target == null) { effects.remove(e); break; }
                    e.echo = target.position();
                    beamScene(e, e.origin, target.getBoundingBox().getCenter(), MagicMechanic.CHAIN);
                    hit(caster, e, target, MagicMechanic.ECHO_FIRST_HIT, 0);
                }
                if (e.echo != null && age <= MagicMechanic.ECHO_PULSE_INTERVAL * MagicMechanic.ECHO_PULSES
                        && age % MagicMechanic.ECHO_PULSE_INTERVAL == 0) {
                    area(caster, e, e.echo, radius, damageScale, hitInterval);
                    burst(e, e.echo);
                }
            }
            case DOMAIN -> {
                area(caster, e, e.target, radius, damageScale, hitInterval);
            }
        }
    }

    private double hit(ServerPlayer caster, Effect e, LivingEntity target, double multiplier, int interval) {
        if (!legal(caster, target) || e.hits.getOrDefault(target.getUUID(), Long.MIN_VALUE / 2) + interval > tick) return 0;
        e.hits.put(target.getUUID(), tick);
        Status status = trackStatus(target);
        if (status == null) return 0;
        SpellBehaviour.HitContext context = new SpellBehaviour.HitContext(target.getUUID(), e.run.age(tick),
                Math.max(0, Math.min(1, target.getHealth() / target.getMaxHealth())), target.onGround(),
                status.wetUntil > tick || target.isInWater(), target.isOnFire(), caster.position().distanceTo(target.position()));
        MagicReaction reaction = MagicReaction.resolve(e.spell.school(), context.wet(), target.getTicksFrozen(),
                target.hasEffect(MobEffects.GLOWING), status.wetUntil > tick && e.run.steamTarget == null);
        double amount = e.spell.damage() * multiplier * reaction.multiplier * (1 + Math.min(3, status.arcaneStacks) * 0.08);
        int duration = 30 + e.spell.tier() * 10;
        // Read interactions before damage. Mutations are applied only after an accepted real hit.
        if (e.spell.school() == MagicSchool.FIRE && target.isOnFire()) amount *= 1.2;
        if (e.spell.school() == MagicSchool.EARTH && target.getDeltaMovement().y > 0) amount *= 1.15;
        if (e.spell.school() == MagicSchool.LIGHT && target.isInvertedHealAndHarm()) amount *= 1.35;
        if (e.spell.school() == MagicSchool.SHADOW && target.getLookAngle().dot(caster.position().subtract(target.position()).normalize()) < -0.3) amount *= 1.2;
        if (e.spell.school() == MagicSchool.GRAVITY && target.getDeltaMovement().y < -0.25) amount *= 1.2;
        if (e.spell.school() == MagicSchool.TIME && status.lastTimeHit + 60 > tick) amount += status.timeDamage * 0.25;
        double actual = 0;
        if (amount > 0 && legal(caster, target)) {
            double health = target.getHealth(), absorption = target.getAbsorptionAmount();
            controller.recordAttack(caster, target);
            Entity contact = e.struckParts.remove(target.getUUID());
            if (contact == null) contact = target instanceof EnderDragon dragon ? dragon.head : target;
            boolean accepted = contact.hurtServer(e.level, caster.damageSources().indirectMagic(caster, caster), (float) amount);
            if (accepted) {
                actual = Math.max(0, health + absorption - target.getHealth() - target.getAbsorptionAmount());
                confirmedImpact(e.run, e.stageIndex, target, contact.getBoundingBox().getCenter(), e.direction,
                        health - target.getHealth(), absorption - target.getAbsorptionAmount(), reaction);
            }
        }
        if (actual <= 0) return 0;
        switch (e.spell.school()) {
            case FIRE -> {
                if (reaction == MagicReaction.STEAM) {
                    status.wetUntil = 0;
                    e.run.steamTarget = target.getUUID();
                    target.clearFire();
                    Vec3 center = target.getBoundingBox().getCenter();
                    for (LivingEntity nearby : targets(caster, center, MagicReaction.STEAM_RADIUS)) {
                        if (!visible(caster, center, nearby.getBoundingBox().getCenter())) continue;
                        nearby.addEffect(new MobEffectInstance(MobEffects.BLINDNESS, MagicReaction.STEAM_TICKS, 0));
                        nearby.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, MagicReaction.STEAM_TICKS, 0));
                    }
                    transientScene(e.run, SpellGeometry.Phase.IMPACT, MagicMechanic.VORTEX, center, new Vec3(0, 1, 0), MagicReaction.STEAM_RADIUS);
                } else if (!target.getUUID().equals(e.run.steamTarget)) target.setRemainingFireTicks(Math.max(target.getRemainingFireTicks(), duration));
            }
            case WATER -> { target.clearFire(); status.wetUntil = tick + duration * 2; target.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, duration, 0)); }
            case ICE -> { if (reaction == MagicReaction.SHATTER) target.setTicksFrozen(0); else target.setTicksFrozen(Math.min(300, target.getTicksFrozen() + (context.wet() ? 150 : 70))); target.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, duration, context.wet() ? 2 : 1)); }
            case WIND -> { impulse(target, target.position().subtract(caster.position()).normalize().scale(0.35).add(0, 0.2, 0)); effects.removeIf(other -> {
                boolean removed = other != e && (other.mechanic == MagicMechanic.DOMAIN || other.mechanic == MagicMechanic.VORTEX)
                        && other.level == e.level && other.target.distanceToSqr(target.position()) < 9;
                if (removed) removeStageVisuals(other);
                return removed;
            }); }
            case EARTH -> { target.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, duration, 2)); if (target.getDeltaMovement().y > 0) impulse(target, new Vec3(0, -0.5, 0)); }
            case LIGHTNING -> {
                target.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, 15, 3));
                if (reaction == MagicReaction.CONDUCTION && e.arcDepth == 0) {
                    e.arcDepth++;
                    Vec3 source = target.getBoundingBox().getCenter();
                    for (LivingEntity nearby : targets(caster, target.position(), 3)) {
                        Vec3 end = nearby.getBoundingBox().getCenter();
                        if (nearby == target || !visible(caster, source, end)) continue;
                        beamScene(e, source, end, MagicMechanic.CHAIN);
                        hit(caster, e, nearby, multiplier * 0.4, Math.max(1, interval));
                    }
                    e.arcDepth--;
                }
            }
            case LIGHT -> target.addEffect(new MobEffectInstance(MobEffects.GLOWING, duration, 0));
            case SHADOW -> {
                if (reaction == MagicReaction.ECLIPSE) target.removeEffect(MobEffects.GLOWING);
                target.addEffect(new MobEffectInstance(MobEffects.BLINDNESS, duration, 0));
            }
            case ARCANE -> { stripAbsorption(e.run, e.stageIndex, target, 2 + e.spell.tier()); status.arcaneStacks = Math.min(3, status.arcaneStacks + 1); if (target instanceof ServerPlayer player) controller.interrupt(player); }
            case NATURE -> { target.addEffect(new MobEffectInstance(MobEffects.POISON, duration, 0)); target.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, duration, 2)); }
            case GRAVITY -> {
                Vec3 gravityCenter = switch (e.mechanic) { case VORTEX, METEOR, MINE, WALL, SUMMON, DOMAIN -> e.target; default -> caster.position(); };
                if (e.mechanic != MagicMechanic.NOVA) impulse(target, gravityCenter.subtract(target.position()).normalize().scale(0.25).add(0, -0.15, 0));
            }
            case TIME -> { target.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, duration, 1)); target.addEffect(new MobEffectInstance(MobEffects.MINING_FATIGUE, duration, 0)); status.lastTimeHit = tick; status.timeDamage = amount; controller.accelerate(caster, 2); }
            case BLOOD -> target.addEffect(new MobEffectInstance(MobEffects.WITHER, duration, 0));
            case SPIRIT -> { target.removeEffect(MobEffects.INVISIBILITY); target.addEffect(new MobEffectInstance(MobEffects.GLOWING, duration, 0)); target.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, duration, 0)); }
        }
        if (actual > 0 && e.spell.school() == MagicSchool.NATURE && target.getHealth() < target.getMaxHealth() * 0.75) caster.heal((float) Math.min(1.5, actual * 0.08));
        if (actual > 0 && e.spell.school() == MagicSchool.BLOOD) caster.heal((float) Math.min(3, actual * 0.16));
        {
            e.run.lastPoint = target.position();
            enqueue(e.run, e.run.tracker.hit(context), target.position(), e.stageIndex);
            Vec3 contact = target.getBoundingBox().getCenter();
            e.run.visualEnd = contact;
        }
        return actual;
    }

    private Status trackStatus(LivingEntity target) {
        UUID id = target.getUUID();
        Status status = statuses.get(id);
        if (status == null) {
            if (statuses.size() >= 2048) return null;
            status = new Status();
            statuses.put(id, status);
        }
        status.lastSeen = tick;
        return status;
    }

    private void area(ServerPlayer caster, Effect e, Vec3 center, double radius, double multiplier, int interval) {
        for (LivingEntity target : targets(caster, center, radius)) if (visible(caster, center.add(0, 0.25, 0), target.getBoundingBox().getCenter())) hit(caster, e, target, multiplier, interval);
    }
    private List<LivingEntity> targets(ServerPlayer caster, Vec3 center, double radius) {
        List<LivingEntity> result = new ArrayList<>();
        caster.level().getEntities(EntityTypeTest.forClass(LivingEntity.class), new AABB(center, center).inflate(radius),
            target -> legal(caster, target) && target.getBoundingBox().getCenter().distanceToSqr(center) <= radius * radius,
            result, MAX_TARGETS);
        return result;
    }
    private boolean legal(ServerPlayer caster, LivingEntity target) { return target != caster && target.isAlive() && !target.isSpectator() && target.level() == caster.level() && controller.allowed(caster) && (!(target instanceof ServerPlayer player) || controller.pvpAllowed(caster, player)); }
    private LivingEntity nearest(ServerPlayer caster, Vec3 center, double radius, Set<UUID> skip) {
        LivingEntity nearest = null; double distance = radius * radius;
        for (LivingEntity candidate : targets(caster, center, radius)) { double next = candidate.position().distanceToSqr(center); if (!skip.contains(candidate.getUUID()) && next < distance && visible(caster, center, candidate.getBoundingBox().getCenter())) { distance = next; nearest = candidate; } }
        return nearest;
    }
    private LivingEntity firstHit(ServerPlayer caster, Effect effect, Vec3 start, Vec3 end, double width) {
        LivingEntity nearest = null; double distance = start.distanceToSqr(end);
        Entity nearestContact = null; int checked = 0;
        for (Entity candidate : caster.level().getEntities(caster, new AABB(start, end).inflate(width + 2), target -> target instanceof LivingEntity && target.isAlive())) {
            if (checked++ >= MAX_TARGETS) break;
            if (!(candidate instanceof LivingEntity target) || !legal(caster, target)) continue;
            Entity contact = pathContact(target, start, end, width);
            Vec3 point = contact == null ? null : rayContact(contact, start, end, width);
            if (point != null && start.distanceToSqr(point) < distance) { distance = start.distanceToSqr(point); nearest = target; nearestContact = contact; }
        }
        if (nearest != null) effect.struckParts.put(nearest.getUUID(), nearestContact);
        return nearest;
    }
    private LivingEntity aimedTarget(ServerPlayer caster, Vec3 start, Vec3 end) {
        LivingEntity selected = null; double distance = start.distanceToSqr(end); int checked = 0;
        for (Entity candidate : caster.level().getEntities(caster, new AABB(start, end).inflate(2), target -> target instanceof LivingEntity && target.isAlive())) {
            if (checked++ >= MAX_TARGETS) break;
            if (!(candidate instanceof LivingEntity target) || !legal(caster, target)) continue;
            Entity contact = pathContact(target, start, end, 0.35);
            Vec3 point = contact == null ? null : rayContact(contact, start, end, 0.35);
            if (point != null && start.distanceToSqr(point) < distance) { selected = target; distance = start.distanceToSqr(point); }
        }
        return selected;
    }
    private static Entity pathContact(LivingEntity owner, Vec3 start, Vec3 end, double width) {
        if (!(owner instanceof EnderDragon dragon)) return rayContact(owner, start, end, width) != null ? owner : null;
        EnderDragonPart selected = null; double closest = Double.POSITIVE_INFINITY;
        for (EnderDragonPart part : dragon.getSubEntities()) { Vec3 point = rayContact(part, start, end, width); if (point != null && start.distanceToSqr(point) < closest) { closest = start.distanceToSqr(point); selected = part; } }
        return selected;
    }
    private static Vec3 rayContact(Entity target, Vec3 start, Vec3 end, double width) {
        AABB bounds = target.getBoundingBox().inflate(width);
        return bounds.contains(start) ? start : bounds.clip(start, end).orElse(null);
    }

    private static Vec3 trace(ServerLevel level, ServerPlayer caster, Vec3 start, Vec3 end) { HitResult wall = level.clip(new ClipContext(start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, caster)); return wall.getType() == HitResult.Type.MISS ? end : wall.getLocation(); }
    private static boolean visible(ServerPlayer caster, Vec3 start, Vec3 end) { return trace(caster.level(), caster, start, end).distanceToSqr(end) < 0.05; }
    private static void impulse(LivingEntity target, Vec3 velocity) { target.setDeltaMovement(target.getDeltaMovement().add(velocity)); target.syncVelocity = true; }
    private Vec3 safeDestination(ServerPlayer caster, Vec3 start, Vec3 direction, double distance, boolean standing) {
        Vec3 end = trace(caster.level(), caster, caster.getEyePosition(), caster.getEyePosition().add(direction.scale(distance)));
        double clear = Math.max(0, Math.min(distance, end.distanceTo(caster.getEyePosition()) - 0.7));
        if (!standing) {
            Vec3 safe = null;
            for (double step = 0.25; step <= clear; step += 0.25) {
                Vec3 candidate = start.add(direction.scale(step)); AABB body = caster.getBoundingBox().move(candidate.subtract(start));
                if (candidate.y < caster.level().getMinY() + 1 || candidate.y + caster.getBbHeight() > caster.level().getMaxY() || !caster.level().hasChunkAt(net.minecraft.core.BlockPos.containing(candidate)) || !caster.level().getWorldBorder().isWithinBounds(body) || !caster.level().noCollision(caster, body)) break;
                safe = candidate;
            }
            return safe;
        }
        for (double step = clear; step > 0.5; step -= 0.5) {
            Vec3 candidate = start.add(direction.scale(step));
            AABB body = caster.getBoundingBox().move(candidate.subtract(start));
            if (candidate.y < caster.level().getMinY() + 1 || candidate.y + caster.getBbHeight() > caster.level().getMaxY() || !caster.level().hasChunkAt(net.minecraft.core.BlockPos.containing(candidate)) || !caster.level().getWorldBorder().isWithinBounds(body) || !caster.level().noCollision(caster, body)) continue;
            if (!standing || !caster.level().noCollision(caster, body.move(0, -0.6, 0))) return candidate;
        }
        return null;
    }

    private void enqueue(SpellRun run, List<SpellBehaviour.Activation> activations, Vec3 point, int stageIndex) {
        if (run.cancelled) return;
        for (SpellBehaviour.Activation activation : activations) {
            if (queued.size() >= 256) break;
            queued.add(new QueuedAction(run, activation, point, tick + activation.delayTicks(), stageIndex));
        }
    }

    private void stageActions(Effect effect, List<SpellBehaviour.Action> actions) {
        List<SpellBehaviour.Activation> values = new ArrayList<>();
        for (SpellBehaviour.Action action : actions) {
            boolean buff = action == SpellBehaviour.Action.HEAL || action == SpellBehaviour.Action.ABSORB
                    || action == SpellBehaviour.Action.RESTORE_MANA || action == SpellBehaviour.Action.CLEANSE;
            values.add(new SpellBehaviour.Activation(action, buff ? SpellBehaviour.Target.CASTER : SpellBehaviour.Target.ANCHOR, null, 0.8, 0));
        }
        enqueue(effect.run, values, effect.echo == null ? effect.target : effect.echo, effect.stageIndex);
    }

    private void closeStage(Effect effect) {
        if (effect.closed) return;
        effect.closed = true;
        if (effect.mechanic == MagicMechanic.SHIELD || effect.mechanic == MagicMechanic.ORBIT) {
            ServerPlayer caster = (ServerPlayer) effect.level.getPlayerByUUID(effect.caster);
            if (caster != null) effect.run.visualEnd = caster.position().add(0, 0.9, 0);
        }
        if (!effect.run.cancelled) {
            removeStageVisuals(effect);
            if (effect.stage != null) stageActions(effect, effect.stage.closing());
        }
    }

    private void removeStageVisuals(Effect effect) {
        if (lifetime(effect) > 1) control(effect.level, effect.caster, effect.run.visualBase + 1 + effect.stageIndex, MagicScenePayload.REMOVE);
        if (effect.stage != null) control(effect.level, effect.caster,
                effect.run.visualBase + MagicScenePayload.RITUAL_OFFSET + effect.stageIndex, MagicScenePayload.REMOVE);
        if (effect.mechanic == MagicMechanic.METEOR) control(effect.level, effect.caster,
                effect.run.visualBase + MagicScenePayload.TELEGRAPH_OFFSET + effect.stageIndex, MagicScenePayload.REMOVE);
    }

    private void execute(ServerPlayer caster, QueuedAction queuedAction) {
        SpellRun run = queuedAction.run;
        if (run.cancelled) return;
        SpellBehaviour.Activation action = queuedAction.activation;
        Vec3 center = queuedAction.point;
        if (action.target() == SpellBehaviour.Target.CASTER) applyAction(caster, caster, queuedAction);
        else if (action.target() == SpellBehaviour.Target.ANCHOR) {
            for (LivingEntity enemy : targets(caster, center, Math.min(8, run.spell.radius()))) {
                if (visible(caster, center.add(0, 0.3, 0), enemy.getBoundingBox().getCenter())) applyAction(caster, enemy, queuedAction);
            }
        } else {
            Entity entity = action.targetId() == null ? null : run.level.getEntity(action.targetId());
            if (entity instanceof LivingEntity enemy && legal(caster, enemy)
                    && caster.position().distanceToSqr(enemy.position()) <= run.spell.range() * run.spell.range()
                    && visible(caster, caster.getEyePosition(), enemy.getBoundingBox().getCenter())) {
                if (action.action() == SpellBehaviour.Action.SPLASH_DAMAGE) {
                    for (LivingEntity neighbor : targets(caster, center, Math.min(8, run.spell.radius())))
                        if (visible(caster, center.add(0, 0.3, 0), neighbor.getBoundingBox().getCenter())) applyAction(caster, neighbor, queuedAction);
                } else applyAction(caster, enemy, queuedAction);
            }
        }
    }

    private void applyAction(ServerPlayer caster, LivingEntity target, QueuedAction queuedAction) {
        if (target != caster && !legal(caster, target)) return;
        SpellRun run = queuedAction.run;
        SpellBehaviour.Activation activation = queuedAction.activation;
        Vec3 center = queuedAction.point;
        double power = activation.power();
        int duration = Math.min(100, Math.max(1, (int) Math.round(40 * power)));
        switch (activation.action()) {
            case IGNITE -> {
                if (!target.getUUID().equals(run.steamTarget)) target.setRemainingFireTicks(Math.max(target.getRemainingFireTicks(), duration));
            }
            case DOUSE -> {
                target.clearFire();
                if (statuses.size() < 2048 || statuses.containsKey(target.getUUID())) {
                    Status status = statuses.computeIfAbsent(target.getUUID(), ignored -> new Status());
                    status.wetUntil = Math.max(status.wetUntil, tick + duration); status.lastSeen = tick;
                }
            }
            case CHILL -> { target.setTicksFrozen(Math.min(300, target.getTicksFrozen() + duration)); target.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, duration, 1)); }
            case SLOW -> target.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, duration, 0));
            case ROOT -> { Vec3 velocity = target.getDeltaMovement(); target.setDeltaMovement(0, velocity.y, 0); target.syncVelocity = true; target.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, duration, 4)); }
            case WEAKEN -> target.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, duration, 0));
            case BLIND -> target.addEffect(new MobEffectInstance(MobEffects.BLINDNESS, duration, 0));
            case REVEAL -> { target.removeEffect(MobEffects.INVISIBILITY); target.addEffect(new MobEffectInstance(MobEffects.GLOWING, duration, 0)); }
            case LEVITATE -> target.addEffect(new MobEffectInstance(MobEffects.LEVITATION, duration, 0));
            case PUSH -> { Vec3 origin = activation.target() == SpellBehaviour.Target.ANCHOR ? center : caster.position(); Vec3 push = target.position().subtract(origin); impulse(target, (push.lengthSqr() < 0.01 ? run.direction : push.normalize()).scale(0.3 * power)); }
            case PULL -> { Vec3 pull = center.subtract(target.position()); if (pull.lengthSqr() < 0.01) pull = caster.position().subtract(target.position()); impulse(target, pull.normalize().scale(0.3 * power)); }
            case LAUNCH -> impulse(target, new Vec3(0, 0.3 * power, 0));
            case SLAM -> impulse(target, new Vec3(0, -0.3 * power, 0));
            case POISON -> target.addEffect(new MobEffectInstance(MobEffects.POISON, duration, 0));
            case WITHER -> target.addEffect(new MobEffectInstance(MobEffects.WITHER, duration, 0));
            case SILENCE -> {
                if (target instanceof ServerPlayer player) controller.interruptCasting(player);
                else target.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, duration, 0));
            }
            case BURN_MANA -> {
                int amount = (int) Math.ceil(4 * power);
                if (target instanceof ServerPlayer player) {
                    controller.state().drainMana(player.getUUID(), amount, tick);
                    controller.sync(player);
                } else {
                    stripAbsorption(run, queuedAction.stageIndex, target, amount);
                    Status status = trackStatus(target);
                    if (status != null) status.arcaneStacks = Math.min(3, status.arcaneStacks + 1);
                }
            }
            case RESTORE_MANA -> { controller.state().restoreMana(caster.getUUID(), (int) Math.ceil(4 * power), tick); controller.sync(caster); }
            case HEAL -> caster.heal((float) power);
            case ABSORB -> caster.addEffect(new MobEffectInstance(MobEffects.ABSORPTION, duration, 0));
            case RESET_VELOCITY -> { target.setDeltaMovement(Vec3.ZERO); target.syncVelocity = true; }
            case CLEANSE -> { caster.removeEffect(MobEffects.POISON); caster.removeEffect(MobEffects.WEAKNESS); caster.removeEffect(MobEffects.BLINDNESS); caster.removeEffect(MobEffects.WITHER); caster.removeEffect(MobEffects.SLOWNESS); caster.removeEffect(MobEffects.MINING_FATIGUE); }
            case ECHO_DAMAGE, SPLASH_DAMAGE -> {
                if (target != caster) followUpDamage(caster, target, run, queuedAction.stageIndex, (float) (run.spell.damage() * 0.15 * power));
                return;
            }
        }
        transientScene(run, SpellGeometry.Phase.IMPACT, run.spell.mechanics().getFirst(), target.getBoundingBox().getCenter(), run.direction, Math.min(8, 0.6 + power));
    }

    private void followUpDamage(ServerPlayer caster, LivingEntity target, SpellRun run, int stageIndex, float amount) {
        controller.recordAttack(caster, target);
        Entity contact = target instanceof EnderDragon dragon ? dragon.head : target;
        double health = target.getHealth(), absorption = target.getAbsorptionAmount();
        int originalCooldown = target.damageCooldownTime;
        GunDamageAccessor damage = (GunDamageAccessor) target;
        float originalHit = damage.tlb$getLastHurt();
        try {
            // The spell already limits secondary damage via its activation rule.
            // Keep vanilla attribution and protections while admitting this hit.
            target.damageCooldownTime = 0;
            if (contact.hurtServer(run.level, caster.damageSources().indirectMagic(caster, caster), amount))
                confirmedImpact(run, stageIndex, target, contact.getBoundingBox().getCenter(), run.direction,
                        health - target.getHealth(), absorption - target.getAbsorptionAmount(), MagicReaction.NONE);
        } finally {
            target.damageCooldownTime = originalCooldown;
            damage.tlb$setLastHurt(originalHit);
        }
    }

    private void stripAbsorption(SpellRun run, int stageIndex, LivingEntity target, int amount) {
        float before = target.getAbsorptionAmount();
        if (before <= 0) return;
        target.setAbsorptionAmount(Math.max(0, before - amount));
        recordHit(run, stageIndex, target, target.getBoundingBox().getCenter(), 0, before - target.getAbsorptionAmount(), MagicReaction.NONE);
    }

    private void recordHit(SpellRun run, int stageIndex, LivingEntity target, Vec3 point, double health, double absorption, MagicReaction reaction) {
        hitFeedback.record(run.caster, run.level, run.spell, stageIndex, target.getUUID(), tick, health, absorption, reaction);
        if (run.total != null) run.total.add(target.getUUID(), health, absorption);
        impactSounds.record(run.impactSound, tick, run.level, point, run.spell, run.spell.mechanics().get(Math.max(0, stageIndex)), health, absorption);
    }

    private void confirmedImpact(SpellRun run, int stageIndex, LivingEntity target, Vec3 center, Vec3 direction,
            double health, double absorption, MagicReaction reaction) {
        health = Math.max(0, health);
        absorption = Math.max(0, absorption);
        if (health + absorption <= 0) return;
        recordHit(run, stageIndex, target, center, health, absorption, reaction);
        int offset = health > 0 ? MagicScenePayload.HEALTH_IMPACT_OFFSET : MagicScenePayload.SHIELD_IMPACT_OFFSET;
        long id = run.visualBase + offset + (run.hitVisualCursor++ & (MagicScenePayload.IMPACT_SLOTS - 1));
        double radius = Math.clamp(0.85 + Math.sqrt(health + absorption) * 0.17 + run.spell.tier() * 0.05,
                0.85, run.spell.superTier() ? 4.0 : 2.5);
        scene(run.level, run.caster, id, run.spell, SpellGeometry.Phase.IMPACT, run.spell.mechanics().get(Math.max(0, stageIndex)), center, center.add(direction),
                0, run.spell.superTier() ? 21 : 13, radius);
    }

    private void ritualScene(ServerPlayer caster, Effect e) {
        Vec3 anchor = switch (e.mechanic) {
            case ORBIT, SHIELD -> caster.position();
            case NOVA -> e.stageIndex == 0 ? e.casterStart : e.target;
            case ECHO -> e.echo;
            default -> e.target;
        };
        double radius = switch (e.mechanic) {
            case DOMAIN, VORTEX, NOVA, ECHO, METEOR, MINE, SUMMON -> Math.min(14, e.spell.radius());
            case ORBIT, SHIELD -> 4.8;
            default -> 5.5;
        };
        Vec3 center = anchor.add(0, 0.13, 0);
        scene(e.level, e.caster, e.run.visualBase + MagicScenePayload.RITUAL_OFFSET + e.stageIndex,
                e.spell, SpellGeometry.Phase.TRAVEL, e.mechanic, center, center.add(e.direction), e.age, lifetime(e) + 2, radius, true);
        if (e.age == 1) e.level.playSound(null, BlockPos.containing(center), SoundEvents.AMETHYST_BLOCK_RESONATE,
                SoundSource.PLAYERS, 1.15F, 0.68F + 0.19F * e.stageIndex);
    }

    /** One scene describes a whole GPU volume; no per-point rendering data leaves the server. */
    private void scene(ServerLevel level, UUID caster, long id, SpellDefinition spell, SpellGeometry.Phase phase,
            MagicMechanic mechanic, Vec3 start, Vec3 end, int age, int duration, double radius) {
        scene(level, caster, id, spell, phase, mechanic, start, end, age, duration, radius, false);
    }

    private void scene(ServerLevel level, UUID caster, long id, SpellDefinition spell, SpellGeometry.Phase phase,
            MagicMechanic mechanic, Vec3 start, Vec3 end, int age, int duration, double radius, boolean keepForCaster) {
        boolean aimMarker = phase == SpellGeometry.Phase.TRAVEL && (id & 255) == MagicScenePayload.AIM_OFFSET;
        boolean broadcast = !aimMarker && sceneBudget > 0;
        if (broadcast) sceneBudget--;
        else if (!keepForCaster && !aimMarker) return;
        start = boundedVisualPoint(start); end = boundedVisualPoint(end);
        if (start == null || end == null || !Double.isFinite(radius)) {
            control(level, caster, id, MagicScenePayload.REMOVE);
            return;
        }
        MagicScenePayload packet = new MagicScenePayload(id, caster, level.dimension().identifier(), spell.id(),
                MagicScenePayload.UPSERT, phase.ordinal(), mechanic.ordinal(), Math.min(600, Math.max(0, age)),
                Math.min(600, Math.max(1, duration)), start.x, start.y, start.z, end.x, end.y, end.z,
                (float) Math.clamp(radius, 0.15, 32));
        if (broadcast) sendScene(level, packet, start, end);
        // A completed cast still gets one local confirmation when shared updates fill the tick.
        else if (level.getPlayerByUUID(caster) instanceof ServerPlayer player) TeamMagicNetwork.sendScene(player, packet);
    }

    private static Vec3 boundedVisualPoint(Vec3 point) {
        if (!Double.isFinite(point.x) || !Double.isFinite(point.y) || !Double.isFinite(point.z)) return null;
        // A legal caster may aim past the world border. Cosmetic bounds must never abort combat.
        return new Vec3(Math.clamp(point.x, -30_000_000, 30_000_000), Math.clamp(point.y, -30_000_000, 30_000_000),
                Math.clamp(point.z, -30_000_000, 30_000_000));
    }

    private void sendScene(ServerLevel level, MagicScenePayload packet, Vec3 start, Vec3 end) {
        Vec3 center = start.add(end).scale(0.5);
        double reach = 128 + start.distanceTo(end) * 0.5;
        for (ServerPlayer observer : level.getServer().getPlayerList().getPlayers())
            if (observer.level() == level && (packet.operation() != MagicScenePayload.UPSERT
                    || observer.position().distanceToSqr(center) <= reach * reach)) TeamMagicNetwork.sendScene(observer, packet);
    }

    private void control(ServerLevel level, UUID caster, long id, int operation) {
        sendScene(level, new MagicScenePayload(id, caster, level.dimension().identifier(), "", operation,
                0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0), Vec3.ZERO, Vec3.ZERO);
    }

    private void removeRunScenes(SpellRun run) {
        control(run.level, run.caster, run.visualBase, MagicScenePayload.REMOVE_RUN);
    }

    private void travelScene(ServerPlayer caster, Effect e, boolean active) {
        Vec3 start = e.target.add(0, 0.2, 0), end;
        double radius = Math.min(14, e.spell.radius());
        switch (e.mechanic) {
            case BOLT -> { start = e.origin; radius = Math.clamp(radius * 0.40, 0.36, 1.5); }
            case CONE -> { start = e.origin; radius = Math.min(5, radius); }
            case ORBIT, SHIELD -> { start = caster.position().add(0, 1, 0); if (e.mechanic == MagicMechanic.SHIELD) radius = 1.7; }
            case NOVA -> start = (e.spell.superTier() && e.stageIndex > 0 ? e.target : e.casterStart).add(0, 0.2, 0);
            case WAVE -> {
                double range = Math.min(e.spell.range(), 25);
                Vec3 base = e.spell.superTier() && e.stageIndex > 0 ? e.target.subtract(e.direction.scale(range / 2)) : e.casterStart;
                start = base.add(e.direction.scale(e.age * range / 25)).add(0, 0.2, 0);
            }
            case METEOR -> start = e.target.add(0, Math.max(0, MagicMechanic.METEOR_LANDING_TICK - e.age) * 0.55 + 0.3, 0);
            case MARK -> { Entity marked = e.marked == null ? null : e.level.getEntity(e.marked); if (marked != null) start = marked.position().add(0, 1, 0); }
            case ECHO -> { if (e.echo != null) start = e.echo.add(0, 0.2, 0); }
            default -> { }
        }
        end = start.add(e.mechanic == MagicMechanic.METEOR ? new Vec3(0, -1, 0) : e.direction);
        if (e.mechanic == MagicMechanic.BOLT && e.visualStart != null && e.visualEnd != null) {
            start = e.visualStart; end = e.visualEnd;
        } else if (e.mechanic == MagicMechanic.BEAM || e.mechanic == MagicMechanic.CHANNEL || e.mechanic == MagicMechanic.DRAIN) {
            start = e.visualStart == null ? e.origin : e.visualStart;
            end = e.visualEnd == null ? e.target : e.visualEnd;
            radius = Math.min(1.2, 0.3 + e.spell.tier() * 0.1);
        } else if (e.mechanic == MagicMechanic.CONE) {
            end = trace(e.level, caster, start, start.add(e.direction.scale(Math.min(16, e.spell.range()))));
            e.run.visualEnd = end.lerp(start, 0.04);
        }

        if (e.visualEnd == null && (e.mechanic != MagicMechanic.CONE && e.mechanic != MagicMechanic.BLINK
                && e.mechanic != MagicMechanic.DASH && e.mechanic != MagicMechanic.CHAIN)) {
            e.run.visualEnd = start;
        }
        boolean flash = !active || lifetime(e) <= 1;
        long id = e.run.visualBase + (flash ? 16 : 1) + e.stageIndex;
        scene(e.level, e.caster, id, e.spell, SpellGeometry.Phase.TRAVEL,
                e.mechanic, start, end, flash ? 0 : e.age,
                flash ? 13 + e.spell.tier() : Math.max(12, lifetime(e)), radius);
    }

    private void transientScene(SpellRun run, SpellGeometry.Phase phase, MagicMechanic mechanic, Vec3 center, Vec3 direction, double radius) {
        long id = run.visualBase + 32 + (run.visualCursor++ & 7);
        int duration = switch (phase) {
            case FINISH -> run.spell.superTier() ? 42 : 21 + run.spell.tier() * 2;
            case IMPACT -> 13 + run.spell.tier();
            default -> 10;
        };
        scene(run.level, run.caster, id, run.spell, phase, mechanic, center, center.add(direction), 0,
                duration, radius, phase == SpellGeometry.Phase.CAST);
    }

    private void pathVisual(Effect e, Vec3 start, Vec3 end) {
        e.visualStart = start; e.visualEnd = end; e.run.visualEnd = end;
    }

    private void beamScene(Effect e, Vec3 start, Vec3 end, MagicMechanic mechanic) {
        long id = e.run.visualBase + 64 + e.stageIndex * 16 + (e.beamSlot++ & 7);
        e.run.visualEnd = end;
        scene(e.level, e.caster, id, e.spell, SpellGeometry.Phase.TRAVEL, mechanic,
                start, end, 0, 13 + e.spell.tier(), Math.min(1.35, 0.38 + e.spell.tier() * 0.11));
    }

    private void burst(Effect e, Vec3 center) {
        e.run.visualEnd = center;
        transientScene(e.run, SpellGeometry.Phase.IMPACT, e.mechanic, center, e.direction, Math.min(14, e.spell.radius()));
    }

    private record PreparingScene(long id, ServerLevel level, SpellDefinition spell) { }
    static int color(MagicSchool school) { return switch (school) { case FIRE -> 0xFF6235; case WATER -> 0x43B9FF; case ICE -> 0xC0F9FF; case WIND -> 0x95FFDE; case EARTH -> 0xDDBA76; case LIGHTNING -> 0xCFA2FF; case LIGHT -> 0xFFF1A9; case SHADOW -> 0x874CDD; case ARCANE -> 0xF57AFF; case NATURE -> 0x69E66B; case GRAVITY -> 0x8D79FF; case TIME -> 0x68FFF0; case BLOOD -> 0xDF385B; case SPIRIT -> 0x91CDF5; }; }
    private static final class Status { long wetUntil, lastSeen, lastTimeHit; int arcaneStacks; double timeDamage; }
    private static final class SpellRun {
        final UUID caster; final ServerLevel level; final SpellDefinition spell; final SpellBehaviour.Plan plan;
        final MagicSound.ImpactGate impactSound = new MagicSound.ImpactGate();
        final MagicHitFeedback.RitualTotal total;
        final SpellBehaviour.Tracker tracker; final Vec3 anchor, aimEnd, direction; final long started, visualBase; int visualCursor, hitVisualCursor;
        Vec3 lastPoint, visualEnd; UUID branded, steamTarget; boolean finished, cancelled;
        SpellRun(ServerPlayer caster, SpellDefinition spell, SpellBehaviour.Plan plan, Vec3 anchor, Vec3 aimEnd, Vec3 direction, long started, long visualBase) {
            this.caster = caster.getUUID(); this.level = caster.level(); this.spell = spell; this.plan = plan;
            this.total = spell.superTier() ? new MagicHitFeedback.RitualTotal() : null;
            this.tracker = plan.tracker(); this.anchor = anchor; this.aimEnd = aimEnd; this.direction = direction; this.started = started; this.visualBase = visualBase;
        }
        int age(long tick) { return (int) Math.min(12000, Math.max(0, tick - started)); }
    }
    private record QueuedAction(SpellRun run, SpellBehaviour.Activation activation, Vec3 point, long due, int stageIndex) { }
    private static final class Effect {
        final UUID caster; final ServerLevel level; final SpellDefinition spell; final MagicMechanic mechanic; final Vec3 target, casterStart; final int stageIndex;
        final Map<UUID, Long> hits = new HashMap<>(); final Map<UUID, Entity> struckParts = new HashMap<>(); Vec3 origin, echo, direction, channelStart, visualStart, visualEnd; UUID marked; int age, delay, arcDepth, beamSlot; double travel; float lastWard;
        final SpellRun run; final SpellBehaviour.Stage stage; boolean closed;
        Effect(ServerPlayer caster, SpellDefinition spell, MagicMechanic mechanic, Vec3 origin, Vec3 direction, Vec3 target, int delay, int stageIndex, SpellRun run) { this.caster = caster.getUUID(); this.level = caster.level(); this.spell = spell; this.mechanic = mechanic; this.origin = origin; this.direction = mechanic == MagicMechanic.WAVE ? Vec3.directionFromRotation(0, caster.getYRot()) : direction; this.target = target; this.delay = delay; this.casterStart = caster.position(); this.stageIndex = stageIndex; this.run = run; this.stage = run.plan.stages().isEmpty() ? null : run.plan.stages().get(stageIndex); }
    }
}

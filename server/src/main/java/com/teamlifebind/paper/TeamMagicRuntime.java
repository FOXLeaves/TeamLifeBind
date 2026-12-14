package com.teamlifebind.paper;

import com.teamlifebind.common.MagicChannelProgress;
import com.teamlifebind.common.MagicMechanic;
import com.teamlifebind.common.MagicRitualProgress;
import com.teamlifebind.common.MagicCastCapacity;
import com.teamlifebind.common.MagicHitFeedback;
import com.teamlifebind.common.MagicReaction;
import com.teamlifebind.common.MagicSchool;
import com.teamlifebind.common.MagicSound;
import com.teamlifebind.common.SpellDefinition;
import com.teamlifebind.common.SpellBehaviour;
import com.teamlifebind.common.SpellGeometry;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.EnderDragonPart;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

/** Twenty bounded world operators; school interactions occur only after accepted ordinary damage. */
final class TeamMagicRuntime {
    private static final int MAX_TARGETS = 64, MAX_PARTICLES = 1200;
    private final TeamMagicController controller;
    private final List<Effect> effects = new ArrayList<>();
    private final List<CastContext> casts = new ArrayList<>();
    private final List<ScheduledAction> scheduled = new ArrayList<>();
    private final Map<UUID, Status> statuses = new HashMap<>();
    private final Map<UUID, Effect> currentRituals = new HashMap<>();
    private final Map<UUID, Effect> currentChannels = new HashMap<>();
    private final MagicHitFeedback<World> hitFeedback = new MagicHitFeedback<>();
    private final MagicSound.Impacts<World, Vec> impactSounds = new MagicSound.Impacts<>();
    private final MagicCastCapacity capacity = new MagicCastCapacity();
    private final Map<UUID, EnderDragonPart> struckParts = new HashMap<>();
    private int particleBudget;
    private long tick;

    TeamMagicRuntime(TeamMagicController controller) { this.controller = controller; }
    void clear() { effects.clear(); casts.clear(); scheduled.clear(); statuses.clear(); currentRituals.clear(); currentChannels.clear(); struckParts.clear(); hitFeedback.clear(); impactSounds.clear(); capacity.clear(); }
    void cancel(UUID player) { effects.removeIf(effect -> effect.caster.equals(player)); casts.removeIf(context -> context.caster.equals(player)); scheduled.removeIf(action -> action.context.caster.equals(player)); currentRituals.remove(player); currentChannels.remove(player); hitFeedback.cancel(player); releaseCast(player); }
    boolean cancelChannels(UUID player) {
        Set<CastContext> interrupted = new HashSet<>();
        for (Effect effect : effects)
            if (effect.opened && effect.caster.equals(player) && effect.mechanic == MagicMechanic.CHANNEL)
                interrupted.add(effect.context);
        for (CastContext context : interrupted) cancelContext(context);
        return !interrupted.isEmpty();
    }
    private void cancelContext(CastContext context) {
        context.cancelled = true;
        effects.removeIf(effect -> effect.context == context); casts.remove(context);
        scheduled.removeIf(action -> action.context == context);
    }
    MagicChannelProgress channel(UUID caster) {
        Effect effect = currentChannels.get(caster);
        if (effect == null || effect.context.cancelled) return null;
        return MagicChannelProgress.at(effect.spell, effect.stage, effect.age);
    }
    MagicRitualProgress ritual(UUID caster) {
        Effect effect = currentRituals.get(caster);
        if (effect == null || effect.context.cancelled) return null;
        return new MagicRitualProgress(effect.spell, effect.stage, lifetime(effect) - effect.age + 1);
    }
    int effectCount() { return effects.size() + scheduled.size(); }
    boolean canLaunch(SpellDefinition spell) { return capacity.canFit(spell, effects.size(), casts.size()); }
    boolean reserveCast(UUID player, SpellDefinition spell) { return capacity.reserve(player, spell, effects.size(), casts.size()); }
    void releaseCast(UUID player) { capacity.release(player); }
    void chargeRitual(Player caster) { playCue(caster.getWorld(), pos(caster), MagicSound.RITUAL_CHARGE); }
    void preparing(Player caster, SpellDefinition spell, int age) {
        Vec origin = pos(caster).add(0, 0.12, 0);
        if (spell.showsAimMarker() && (age < 3 || tick % 6 == 0) && particleBudget > 0) {
            Vec eye = eye(caster);
            Vec end = trace(caster.getWorld(), caster, eye, eye.add(look(caster).normalize().scale(spell.range())));
            Vec anchor = aimTarget(caster, eye, end).add(0, 0.12, 0);
            double size = spell.superTier() ? 1.4 : 0.9;
            Particle.DustOptions dust = new Particle.DustOptions(Color.fromRGB(color(spell.school())), 0.9F);
            for (int i = 0; i < 16 && particleBudget > 0; i++) {
                double angle = i * Math.PI / 8;
                double radius = i % 4 == 0 ? size * 0.76 : size;
                Vec point = anchor.add(Math.cos(angle) * radius, 0, Math.sin(angle) * radius);
                caster.spawnParticle(Particle.DUST, point.location(caster.getWorld()), 1, 0, 0, 0, 0, dust);
                particleBudget--;
            }
        }
        if (spell.superTier()) {
            double charge = Math.clamp(age / (double) spell.castTicks(), 0, 1);
            ritualCrown(caster.getWorld(), spell, origin, 3.8 + charge, charge, age);
        } else circle(caster.getWorld(), spell, origin, 0.7 + spell.tier() * 0.08, 12 + spell.tier() * 2, tick * 0.17);
        geometry(caster.getWorld(), spell, SpellGeometry.Phase.CAST, origin, look(caster), age, spell.superTier() ? 3.0 : 0.9 + spell.tier() * 0.09);
    }

    void launch(Player caster, SpellDefinition spell) {
        if (canLaunch(spell)) launchAdmitted(caster, spell);
    }

    boolean launchReserved(Player caster, SpellDefinition spell) {
        if (!capacity.claim(caster.getUniqueId(), spell)) return false;
        launchAdmitted(caster, spell);
        return true;
    }

    private void launchAdmitted(Player caster, SpellDefinition spell) {
        Vec direction = look(caster).normalize(); Vec origin = eye(caster);
        Vec aimEnd = trace(caster.getWorld(), caster, origin, origin.add(direction.scale(spell.range())));
        Vec target = aimTarget(caster, origin, aimEnd);
        CastContext context = new CastContext(caster, spell, target, aimEnd, direction, tick); casts.add(context);
        int stageDelay = 0;
        for (int i = 0; i < spell.mechanics().size(); i++) {
            MagicMechanic mechanic = spell.mechanics().get(i);
            Effect effect = new Effect(caster, spell, mechanic, origin, direction, target, stageDelay, i, context);
            effects.add(effect); context.effects.add(effect);
            stageDelay += !context.plan.stages().isEmpty() ? context.plan.stages().get(i).durationTicks() : switch (mechanic) {
                case METEOR -> MagicMechanic.METEOR_LANDING_TICK;
                case MARK -> MagicMechanic.MARK_DETONATION_TICK;
                case ECHO -> MagicMechanic.ECHO_PULSE_INTERVAL * MagicMechanic.ECHO_PULSES;
                case CHANNEL -> MagicChannelProgress.DEFAULT_DURATION;
                case BOLT -> Math.min(60, (int) Math.ceil(spell.range() / (1.5 + spell.tier() * 0.06)) + 2);
                default -> 20;
            };
        }
        if (particleBudget > 0) {
            if (spell.superTier()) ritualCrown(caster.getWorld(), spell, pos(caster).add(0, 0.12, 0), 5.2, 1, 12);
            geometry(caster.getWorld(), spell, SpellGeometry.Phase.CAST, pos(caster).add(0, 0.2, 0), direction, 0, Math.min(3, spell.radius()));
            circle(caster.getWorld(), spell, pos(caster).add(0, 0.1, 0), Math.min(3, spell.radius()), 20 + spell.tier() * 3, 0);
        } else {
            caster.spawnParticle(accent(spell.school()), caster.getLocation().add(0, 1, 0), spell.superTier() ? 16 : 8,
                0.6, 0.4, 0.6, 0.06);
        }
        if (spell.superTier()) playCue(caster.getWorld(), pos(caster), MagicSound.RITUAL_RELEASE);
        playCue(caster.getWorld(), pos(caster), MagicSound.release(spell));
        if (spell.school() == MagicSchool.LIGHT) {
            caster.removePotionEffect(PotionEffectType.POISON); caster.removePotionEffect(PotionEffectType.WEAKNESS);
            caster.removePotionEffect(PotionEffectType.BLINDNESS); caster.removePotionEffect(PotionEffectType.WITHER);
        }
        if (spell.school() == MagicSchool.SHADOW) addEffect(caster, PotionEffectType.INVISIBILITY, 20 + spell.tier() * 8, 0);
        if (spell.school() == MagicSchool.EARTH) addEffect(caster, PotionEffectType.RESISTANCE, 40 + spell.tier() * 10, 0);
        if (spell.school() == MagicSchool.BLOOD && caster.getHealth() > 2)
            caster.damage(Math.min(2, caster.getHealth() - 1), DamageSource.builder(DamageType.MAGIC).build());
    }

    private Vec aimTarget(Player caster, Vec origin, Vec aimEnd) {
        LivingEntity aimed = firstHit(caster, origin, aimEnd, 0.35);
        return aimed == null ? aimEnd : pos(aimed);
    }

    private static void playCue(World world, Vec position, MagicSound cue) {
        world.playSound(position.location(world), cue.event(), SoundCategory.PLAYERS, cue.volume(), cue.pitch());
    }

    void tick(long now) {
        tick = now; particleBudget = MAX_PARTICLES; struckParts.clear(); currentRituals.clear(); currentChannels.clear();
        statuses.entrySet().removeIf(entry -> entry.getValue().lastSeen + 240 < now);
        for (Effect effect : List.copyOf(effects)) {
            if (!effects.contains(effect)) continue;
            Player caster = Bukkit.getPlayer(effect.caster);
            if (caster == null || caster.getWorld() != effect.level || !controller.allowed(caster)) { effects.remove(effect); continue; }
            if (effect.delay-- > 0) continue;
            if (effect.age++ >= lifetime(effect)) { effects.remove(effect); closeStage(effect); continue; }
            if (effect.age == 1) {
                if (!moveForStage(caster, effect)) {
                    cancelContext(effect.context);
                    controller.movementBlocked(caster);
                    continue;
                }
                if (!effects.contains(effect)) continue;
                effect.opened = true;
                if (!effect.context.plan.stages().isEmpty()) {
                    if (effect.mechanic == MagicMechanic.ECHO)
                        effect.echo = effect.context.lastHitPoint == null ? effect.target : effect.context.lastHitPoint;
                    stageActions(effect, effect.context.plan.stages().get(effect.stage).opening());
                }
            }
            Vec visualCenter = switch (effect.mechanic) {
                case DOMAIN, VORTEX, METEOR, MINE, WALL, SUMMON -> effect.target;
                case SHIELD, ORBIT -> pos(caster).add(0, 1, 0);
                case ECHO -> effect.echo == null ? effect.origin : effect.echo;
                case DRAIN -> eye(caster);
                default -> effect.origin;
            };
            if (effect.age == 1 || effect.age % 3 == 0) geometry(effect.level, effect.spell, SpellGeometry.Phase.TRAVEL,
                visualCenter, effect.direction, effect.age, Math.max(0.35, effect.spell.radius() * 0.25));
            if (effect.spell.superTier() && (effect.age == 1 || effect.age % 6 == 0)) {
                Vec anchor = switch (effect.mechanic) {
                    case SHIELD, ORBIT -> pos(caster);
                    case NOVA -> effect.stage == 0 ? effect.casterStart : effect.target;
                    case DASH, BLINK -> effect.movementEnd;
                    case ECHO -> effect.echo;
                    default -> effect.target;
                };
                double radius = switch (effect.mechanic) {
                    case DOMAIN, VORTEX, NOVA, ECHO, METEOR, MINE, SUMMON -> Math.min(14, effect.spell.radius());
                    case ORBIT, SHIELD -> 4.8;
                    default -> 5.5;
                };
                ritualCrown(effect.level, effect.spell, anchor.add(0, 0.13, 0), radius,
                    (effect.stage + 1.0) / effect.spell.mechanics().size(), effect.age);
                if (effect.age == 1) effect.level.playSound(anchor.location(effect.level), Sound.BLOCK_AMETHYST_BLOCK_RESONATE, SoundCategory.PLAYERS,
                    1.15F, 0.68F + 0.19F * effect.stage);
            }
            operate(caster, effect);
            if (!effects.contains(effect)) closeStage(effect);
            else {
                if (effect.spell.superTier()) currentRituals.put(effect.caster, effect);
                if (effect.mechanic == MagicMechanic.CHANNEL) currentChannels.put(effect.caster, effect);
            }
        }
        for (CastContext context : List.copyOf(casts)) {
            Player caster = Bukkit.getPlayer(context.caster);
            if (caster == null || !controller.allowed(caster) || caster.getWorld() != context.level) { cancel(context.caster); continue; }
            if (context.finished) continue;
            int age = (int) Math.max(0, Math.min(Integer.MAX_VALUE, now - context.startedAt));
            queue(context, context.tracker.pulse(age), context.stageAnchor, MagicHitFeedback.NO_STAGE);
            for (Effect effect : context.effects) if (!effects.contains(effect)) closeStage(effect);
            if (context.effects.stream().noneMatch(effects::contains)) {
                Vec finishPoint = context.lastHitPoint == null ? context.stageAnchor : context.lastHitPoint;
                queue(context, context.tracker.finish(age), finishPoint, MagicHitFeedback.NO_STAGE);
                geometry(context.level, context.spell, SpellGeometry.Phase.FINISH, finishPoint, context.direction, age, Math.min(5, context.spell.radius()));
                if (context.spell.superTier()) {
                    ritualCrown(context.level, context.spell, finishPoint.add(0, 0.13, 0), Math.min(11, context.spell.radius()), 1, 18);
                    context.level.playSound(finishPoint.location(context.level), Sound.BLOCK_BEACON_DEACTIVATE, SoundCategory.PLAYERS, 0.9F, 0.72F);
                }
                context.finished = true;
            }
        }
        int processed = 0;
        for (ScheduledAction action : List.copyOf(scheduled)) {
            if (action.readyAt > now) continue;
            if (++processed > 128) break;
            if (scheduled.remove(action)) execute(action);
        }
        impactSounds.flush(now, TeamMagicRuntime::playCue);
        casts.removeIf(context -> {
            if (!context.finished) return false;
            if (context.total != null && scheduled.stream().anyMatch(action -> action.context == context)) return false;
            if (!context.cancelled && context.total != null && context.total.hasHits()) {
                Player caster = Bukkit.getPlayer(context.caster);
                if (caster != null && caster.getWorld() == context.level && controller.allowed(caster))
                    controller.showRitualTotal(caster, context.spell, context.total);
            }
            return true;
        });
        hitFeedback.flush(now, (casterId, report) -> {
            Player caster = Bukkit.getPlayer(casterId);
            if (caster != null && caster.getWorld() == report.level() && controller.allowed(caster)) controller.showHit(caster, report, now);
        });
    }

    private boolean moveForStage(Player caster, Effect effect) {
        boolean blink = effect.mechanic == MagicMechanic.BLINK;
        if (!blink && effect.mechanic != MagicMechanic.DASH) return true;
        Vec start = pos(caster);
        Vec destination = safeDestination(caster, start, effect.direction, Math.min(effect.spell.range(), blink ? 24 : 10), blink);
        if (destination == null || !teleport(caster, destination)) return false;
        effect.movementStart = start;
        effect.movementEnd = destination;
        return true;
    }

    private int lifetime(Effect e) {
        if (!e.context.plan.stages().isEmpty()) return e.context.plan.stages().get(e.stage).durationTicks();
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

    private void operate(Player caster, Effect e) {
        SpellDefinition s = e.spell;
        int age = e.age;
        double damageScale = e.mechanic.damageScale();
        int hitInterval = e.mechanic.hitInterval();
        double radius = Math.min(14, s.radius());
        if (age > 1 && switch (e.mechanic) { case BEAM, CONE, CHAIN, DASH, BLINK -> true; default -> false; }) return;
        if ((e.mechanic == MagicMechanic.WAVE && age > 25) || (e.mechanic == MagicMechanic.METEOR && age > MagicMechanic.METEOR_LANDING_TICK) || (e.mechanic == MagicMechanic.NOVA && age > 8)) return;
        switch (e.mechanic) {
            case BOLT -> {
                if (s.school() == MagicSchool.SPIRIT) {
                    LivingEntity seeking = nearest(caster, e.origin.add(e.direction.scale(4)), 5, Set.of());
                    if (seeking != null) e.direction = e.direction.scale(0.85).add(center(seeking).subtract(e.origin).normalize().scale(0.15)).normalize();
                }
                double step = Math.min(1.5 + s.tier() * 0.06, s.range() - e.travel);
                Vec next = e.origin.add(e.direction.scale(step));
                Vec end = trace(e.level, caster, e.origin, next);
                LivingEntity target = firstHit(caster, e.origin, end, 0.28);
                if (target != null) { hit(caster, e, target, damageScale, hitInterval); burst(e, center(target)); effects.remove(e); }
                else {
                    e.travel += e.origin.distanceTo(end);
                    beam(e, e.origin, end, 9);
                    if (end.distanceToSqr(next) > 0.001 || e.travel >= s.range() - 1.0e-6) {
                        burst(e, end);
                        effects.remove(e);
                    } else e.origin = end;
                }
            }
            case BEAM -> {
                Vec end = trace(e.level, caster, eye(caster), eye(caster).add(look(caster).scale(s.range())));
                beam(e, eye(caster), end, 24 + s.tier() * 3);
                for (LivingEntity target : targets(caster, eye(caster).add(end).scale(0.5), eye(caster).distanceTo(end) / 2 + 2))
                    if (intersection(target, eye(caster), end, 0.45) != null) hit(caster, e, target, damageScale, hitInterval);
            }
            case CONE -> {
                for (LivingEntity target : targets(caster, pos(caster), Math.min(s.range(), 16))) {
                    Vec delta = center(target).subtract(eye(caster));
                    if (delta.lengthSqr() > 0.001 && delta.normalize().dot(e.direction) > 0.68 && visible(caster, eye(caster), center(target))) hit(caster, e, target, damageScale, hitInterval);
                }
                for (int i = 0; i < 16; i++) {
                    double angle = (i / 15.0 - 0.5) * 1.3; Vec right = new Vec(-e.direction.z, 0, e.direction.x).normalize();
                    beam(e, e.origin, trace(e.level, caster, e.origin, e.origin.add(e.direction.scale(Math.min(s.range(), 16) * Math.cos(angle))).add(right.scale(Math.min(s.range(), 16) * Math.sin(angle)))), 8);
                }
            }
            case NOVA -> {
                double front = radius * Math.min(age, 8) / 8;
                Vec center = s.superTier() && e.stage > 0 ? e.target.add(0, 0.25, 0) : e.casterStart.add(0, 0.25, 0);
                circle(e.level, s, center, front, 24 + s.tier() * 3, age * 0.1);
                for (LivingEntity target : targets(caster, center, front + 0.7)) if (!e.hits.containsKey(target.getUniqueId()) && visible(caster, center, center(target)) && hit(caster, e, target, damageScale, hitInterval) > 0)
                    impulse(target, (pos(target).distanceToSqr(center) < 0.001 ? e.direction : pos(target).subtract(center).normalize()).scale(0.4).add(0, 0.12, 0));
            }
            case ORBIT -> {
                for (int i = 0; i < 3 + s.tier() / 2; i++) {
                    double angle = age * 0.18 + i * Math.PI * 2 / (3 + s.tier() / 2);
                    Vec orb = pos(caster).add(Math.cos(angle) * radius, 1.2 + Math.sin(angle * 2) * 0.5, Math.sin(angle) * radius);
                    particle(e.level, s, orb, 1.2F); area(caster, e, orb, 1.25, damageScale, hitInterval);
                }
            }
            case CHAIN -> {
                boolean followUp = e.stage > 0;
                Vec previous = followUp ? (e.context.lastHitPoint == null ? e.target : e.context.lastHitPoint).add(0, 0.8, 0) : e.origin;
                Entity branded = e.context.branded == null ? null : Bukkit.getEntity(e.context.branded);
                LivingEntity initial;
                if (followUp && branded instanceof LivingEntity marked && legal(caster, marked)
                    && pos(marked).distanceToSqr(previous) <= (radius + 3) * (radius + 3)
                    && visible(caster, previous, center(marked))) initial = marked;
                else initial = followUp ? nearest(caster, previous, radius + 3, Set.of())
                    : firstHit(caster, e.origin, e.context.aimEnd, 0.7);
                Set<UUID> visited = new HashSet<>();
                for (int hop = 0; hop < 3 + s.tier() / 2; hop++) {
                    LivingEntity nearest = hop == 0 ? initial : nearest(caster, previous, radius + 3, visited);
                    if (nearest == null) break; visited.add(nearest.getUniqueId());
                    Vec end = center(nearest); beam(e, previous, end, 18); hit(caster, e, nearest, damageScale * Math.pow(MagicMechanic.CHAIN_FALLOFF, hop), hitInterval); previous = end;
                }
            }
            case WAVE -> {
                double span = Math.min(s.range(), 25);
                Vec waveStart = s.superTier() && e.stage > 0 ? e.target.subtract(e.direction.scale(span * 0.5)) : e.casterStart;
                Vec center = waveStart.add(e.direction.scale(age * span / 25));
                Vec next = trace(e.level, caster, waveStart.add(0, 0.5, 0), center.add(0, 0.5, 0));
                if (next.distanceToSqr(center.add(0, 0.5, 0)) > 0.1) { effects.remove(e); break; }
                circle(e.level, s, center, radius, 18, age * 0.1);
                for (LivingEntity target : targets(caster, center, radius)) if (!e.hits.containsKey(target.getUniqueId()) && Math.abs(pos(target).subtract(center).dot(e.direction)) < 1.0 && visible(caster, center.add(0, 0.5, 0), center(target)) && hit(caster, e, target, damageScale, hitInterval) > 0)
                    impulse(target, e.direction.scale(0.35).add(0, 0.1, 0));
            }
            case VORTEX -> {
                circle(e.level, s, e.target, radius, 20, age * 0.15);
                for (LivingEntity target : targets(caster, e.target, radius)) {
                    if (!visible(caster, e.target, center(target))) continue;
                    impulse(target, e.target.subtract(pos(target)).normalize().scale(0.22).add(0, 0.025, 0));
                    hit(caster, e, target, damageScale, hitInterval);
                }
            }
            case METEOR -> {
                circle(e.level, s, e.target, radius, 24 + s.tier() * 4, -age * 0.09);
                Vec meteor = e.target.add(0, (MagicMechanic.METEOR_LANDING_TICK - age) * 0.55 + 0.3, 0); burst(e, meteor);
                if (age == MagicMechanic.METEOR_LANDING_TICK) { area(caster, e, e.target, radius, damageScale, hitInterval); burst(e, e.target); }
            }
            case MINE -> {
                if (age % 4 == 0) circle(e.level, s, e.target.add(0, 0.06, 0), radius * 0.45, 10, 0);
                Vec center = e.target.add(0, 0.25, 0);
                if (age > 10 && targets(caster, e.target, Math.max(1.5, radius * 0.45)).stream()
                    .anyMatch(enemy -> visible(caster, center, center(enemy)))) {
                    area(caster, e, e.target, radius, damageScale, hitInterval); burst(e, e.target); effects.remove(e);
                }
            }
            case DASH -> {
                Vec start = e.movementStart, end = e.movementEnd;
                beam(e, start.add(0, 0.5, 0), end.add(0, 0.5, 0), 26);
                Vec from = start.add(0, 0.8, 0), to = end.add(0, 0.8, 0);
                for (LivingEntity target : targets(caster, start.add(end).scale(0.5), start.distanceTo(end) / 2 + radius)) {
                    if (intersection(target, from, to, radius * 0.35) != null) hit(caster, e, target, damageScale, hitInterval, start);
                }
            }
            case BLINK -> {
                Vec start = e.movementStart, end = e.movementEnd;
                burst(e, start.add(0, 1, 0));
                area(caster, e, start, radius, damageScale, hitInterval, start);
                burst(e, end.add(0, 1, 0));
                area(caster, e, end, radius, damageScale, hitInterval);
            }
            case WALL -> {
                Vec right = new Vec(-e.direction.z, 0, e.direction.x).normalize();
                for (int i = -6; i <= 6; i++) { Vec point = e.target.add(right.scale(i * radius / 6)); particle(e.level, s, point.add(0, age % 8 * 0.35, 0), 1.5F); }
                for (LivingEntity target : targets(caster, e.target, radius + 1)) {
                    Vec offset = pos(target).subtract(e.target);
                    if (Math.abs(offset.dot(e.direction)) < 1 && Math.abs(offset.dot(right)) < radius) {
                        impulse(target, e.direction.scale(offset.dot(e.direction) >= 0 ? 0.3 : -0.3));
                        addEffect(target, PotionEffectType.SLOWNESS, 25, 2); hit(caster, e, target, damageScale, hitInterval);
                    }
                }
            }
            case SHIELD -> {
                if (age == 1) { addEffect(caster, PotionEffectType.ABSORPTION, lifetime(e), Math.min(3, s.tier() / 2)); addEffect(caster, PotionEffectType.RESISTANCE, lifetime(e), 0); e.lastWard = caster.getHealth() + caster.getAbsorptionAmount(); }
                if (age % 4 == 0) for (int i = 0; i < 3; i++) circle(e.level, s, pos(caster).add(0, 0.4 + i * 0.45, 0), 1.0, 12, age * 0.05);
                double ward = caster.getHealth() + caster.getAbsorptionAmount();
                var source = caster.getLastDamageCause();
                if (ward + 0.01F < e.lastWard && source instanceof org.bukkit.event.entity.EntityDamageByEntityEvent attack
                    && attack.getDamageSource().getCausingEntity() instanceof LivingEntity attacker && legal(caster, attacker)
                    && pos(attacker).distanceToSqr(pos(caster)) <= radius * radius) area(caster, e, pos(caster), radius, damageScale, hitInterval);
                e.lastWard = ward;
            }
            case SUMMON -> {
                int shooter = age % 12;
                for (int i = 0; i < 2 + s.tier() / 2; i++) {
                    double angle = age * 0.12 + i * 2.1; Vec wisp = e.target.add(Math.cos(angle) * 1.5, 1 + Math.sin(age * 0.08 + i), Math.sin(angle) * 1.5);
                    particle(e.level, s, wisp, 1.5F);
                    if (i == shooter) {
                        LivingEntity prey = nearest(caster, e.target, Math.min(s.range(), 20), Set.of());
                        if (prey != null) { beam(e, wisp, center(prey), 16); hit(caster, e, prey, damageScale, hitInterval); }
                    }
                }
            }
            case MARK -> {
                if (age == 1) { LivingEntity marked = firstHit(caster, e.origin, e.context.aimEnd, 0.8); if (marked != null) e.marked = marked.getUniqueId(); }
                Entity marked = e.marked == null ? null : Bukkit.getEntity(e.marked);
                if (!(marked instanceof LivingEntity target) || !legal(caster, target) || pos(target).distanceToSqr(pos(caster)) > s.range() * s.range()) { effects.remove(e); break; }
                circle(e.level, s, pos(target).add(0, 1, 0), 0.8, 10, age * 0.2);
                if (age == MagicMechanic.MARK_DETONATION_TICK) {
                    if (hit(caster, e, target, damageScale, hitInterval) > 0) e.context.branded = target.getUniqueId();
                    area(caster, e, pos(target), radius, MagicMechanic.MARK_SPLASH, hitInterval); burst(e, pos(target));
                }
            }
            case DRAIN -> {
                if ((age - 1) % MagicMechanic.DRAIN_PULSE_INTERVAL != 0) break;
                int pulses = MagicMechanic.drainPulses(lifetime(e));
                int pulse = (age - 1) / MagicMechanic.DRAIN_PULSE_INTERVAL;
                boolean ritual = !e.context.plan.stages().isEmpty();
                Vec start = ritual ? eye(caster) : e.origin;
                Vec end = ritual ? trace(e.level, caster, start, start.add(look(caster).scale(s.range()))) : e.context.aimEnd;
                LivingEntity target = firstHit(caster, start, end, 0.6);
                if (target != null) end = center(target);
                beam(e, start, end, 30);
                if (target != null) {
                    double actual = hit(caster, e, target, damageScale / pulses, hitInterval);
                    if (actual > 0) {
                        heal(caster, Math.min(6.0 / pulses, actual * 0.2));
                        int mana = 8 + s.tier() * 3;
                        if (target instanceof Player player)
                            controller.drainMana(caster, player, (pulse + 1) * mana / pulses - pulse * mana / pulses);
                    }
                }
            }
            case CHANNEL -> {
                if (age == 1) e.channelStart = pos(caster);
                boolean moved = pos(caster).distanceToSqr(e.channelStart) > MagicChannelProgress.MAX_DISTANCE_SQUARED;
                if (moved || (MagicChannelProgress.paymentDue(age) && !controller.payChannel(caster, s))) {
                    cancelContext(e.context);
                    hitFeedback.deferForChannelNotice(caster.getUniqueId(), tick);
                    if (moved) controller.channelMoved(caster, s);
                    break;
                }
                Vec end = trace(e.level, caster, eye(caster), eye(caster).add(look(caster).scale(s.range())));
                beam(e, eye(caster), end, 26); LivingEntity target = firstHit(caster, eye(caster), end, 0.7);
                if (target != null) hit(caster, e, target, damageScale, hitInterval);
            }
            case ECHO -> {
                if (age == 1 && e.stage == 0) {
                    LivingEntity target = firstHit(caster, e.origin, e.context.aimEnd, 0.8);
                    if (target == null) { effects.remove(e); break; }
                    e.echo = pos(target);
                    beam(e, e.origin, center(target), 25);
                    hit(caster, e, target, MagicMechanic.ECHO_FIRST_HIT, 0);
                }
                if (e.echo != null && age % 3 == 0) circle(e.level, s, e.echo.add(0, 0.1, 0), radius, 12, age * 0.1);
                if (e.echo != null && age <= MagicMechanic.ECHO_PULSE_INTERVAL * MagicMechanic.ECHO_PULSES
                        && age % MagicMechanic.ECHO_PULSE_INTERVAL == 0) {
                    area(caster, e, e.echo, radius, damageScale, hitInterval);
                    burst(e, e.echo);
                }
            }
            case DOMAIN -> {
                circle(e.level, s, e.target, radius, 26 + s.tier() * 4, age * 0.06);
                for (int i = 0; i < 6; i++) { double angle = age * 0.1 + i * Math.PI / 3; particle(e.level, s, e.target.add(Math.cos(angle) * radius, 0.5 + (age % 20) * 0.08, Math.sin(angle) * radius), 1.2F); }
                area(caster, e, e.target, radius, damageScale, hitInterval);
            }
        }
    }

    private double hit(Player caster, Effect e, LivingEntity target, double multiplier, int interval) {
        return hit(caster, e, target, multiplier, interval, null);
    }

    private double hit(Player caster, Effect e, LivingEntity target, double multiplier, int interval, Vec strikeOrigin) {
        UUID id = target.getUniqueId();
        if (!legal(caster, target) || e.hits.getOrDefault(id, Long.MIN_VALUE / 2) + interval > tick) return 0;
        e.hits.put(id, tick);
        if (statuses.size() >= 2048 && !statuses.containsKey(id)) return 0;
        Status status = statuses.computeIfAbsent(id, ignored -> new Status()); status.lastSeen = tick;
        Vec source = strikeOrigin == null ? pos(caster) : strikeOrigin;
        SpellBehaviour.HitContext hitContext = new SpellBehaviour.HitContext(id, (int) Math.max(0, Math.min(Integer.MAX_VALUE, tick - e.context.startedAt)), Math.max(0, Math.min(1, target.getHealth() / maxHealth(target))), target.isOnGround(), status.wetUntil > tick || target.isInWater(), target.getFireTicks() > 0, pos(target).distanceTo(source));
        MagicReaction reaction = MagicReaction.resolve(e.spell.school(), hitContext.wet(), target.getFreezeTicks(),
                target.hasPotionEffect(PotionEffectType.GLOWING), status.wetUntil > tick && e.context.steamTarget == null);
        double amount = e.spell.damage() * multiplier * reaction.multiplier * (1 + Math.min(3, status.arcaneStacks) * 0.08);
        int duration = 30 + e.spell.tier() * 10;
        switch (e.spell.school()) {
            case FIRE -> { if (target.getFireTicks() > 0) amount *= 1.2; }
            case EARTH -> { if (target.getVelocity().getY() > 0) amount *= 1.15; }
            case LIGHT -> { if (undead(target)) amount *= 1.35; }
            case SHADOW -> { if (look(target).dot(source.subtract(pos(target)).normalize()) < -0.3) amount *= 1.2; }
            case GRAVITY -> { if (target.getVelocity().getY() < -0.25) amount *= 1.2; }
            case TIME -> { if (status.lastTimeHit + 60 > tick) amount += status.timeDamage * 0.25; }
            default -> { }
        }
        double actual = damage(caster, target, e.context, e.stage, amount, strikeOrigin, reaction);
        if (actual <= 0) return 0;
        switch (e.spell.school()) {
            case FIRE -> {
                if (reaction == MagicReaction.STEAM) {
                    status.wetUntil = 0;
                    e.context.steamTarget = target.getUniqueId();
                    target.setFireTicks(0);
                    Vec center = center(target);
                    for (LivingEntity nearby : targets(caster, center, MagicReaction.STEAM_RADIUS)) {
                        if (!visible(caster, center, center(nearby))) continue;
                        addEffect(nearby, PotionEffectType.BLINDNESS, MagicReaction.STEAM_TICKS, 0);
                        addEffect(nearby, PotionEffectType.SLOWNESS, MagicReaction.STEAM_TICKS, 0);
                    }
                    int count = Math.min(18, particleBudget);
                    if (count > 0) {
                        particleBudget -= count;
                        e.level.spawnParticle(Particle.CLOUD, center.location(e.level), count, 0.95, 0.4, 0.95, 0.035);
                    }
                } else if (!target.getUniqueId().equals(e.context.steamTarget)) target.setFireTicks(Math.max(target.getFireTicks(), duration));
            }
            case WATER -> { target.setFireTicks(0); status.wetUntil = tick + duration * 2; addEffect(target, PotionEffectType.SLOWNESS, duration, 0); }
            case ICE -> { target.setFreezeTicks(reaction == MagicReaction.SHATTER ? 0 : Math.min(300, target.getFreezeTicks() + (hitContext.wet() ? 150 : 70))); addEffect(target, PotionEffectType.SLOWNESS, duration, hitContext.wet() ? 2 : 1); }
            case WIND -> { impulse(target, pos(target).subtract(source).normalize().scale(0.35).add(0, 0.2, 0)); effects.removeIf(other -> other != e && (other.mechanic == MagicMechanic.DOMAIN || other.mechanic == MagicMechanic.VORTEX) && other.level == e.level && other.target.distanceToSqr(pos(target)) < 9); }
            case EARTH -> { addEffect(target, PotionEffectType.SLOWNESS, duration, 2); if (target.getVelocity().getY() > 0) impulse(target, new Vec(0, -0.5, 0)); }
            case LIGHTNING -> {
                addEffect(target, PotionEffectType.SLOWNESS, 15, 3);
                if (reaction == MagicReaction.CONDUCTION && e.arcDepth == 0) {
                    e.arcDepth++;
                    for (LivingEntity nearby : targets(caster, pos(target), 3)) if (nearby != target) {
                        if (!visible(caster, center(target), center(nearby))) continue;
                        beam(e, center(target), center(nearby), 12); hit(caster, e, nearby, multiplier * 0.4, Math.max(1, interval), strikeOrigin);
                    }
                    e.arcDepth--;
                }
            }
            case LIGHT -> addEffect(target, PotionEffectType.GLOWING, duration, 0);
            case SHADOW -> {
                if (reaction == MagicReaction.ECLIPSE) target.removePotionEffect(PotionEffectType.GLOWING);
                addEffect(target, PotionEffectType.BLINDNESS, duration, 0);
            }
            case ARCANE -> { stripAbsorption(e.context, e.stage, target, 2 + e.spell.tier()); status.arcaneStacks = Math.min(3, status.arcaneStacks + 1); if (target instanceof Player player) controller.interruptCasting(player); }
            case NATURE -> { addEffect(target, PotionEffectType.POISON, duration, 0); addEffect(target, PotionEffectType.SLOWNESS, duration, 2); if (target.getHealth() < maxHealth(target) * 0.75) heal(caster, Math.min(1.5, actual * 0.08)); }
            case GRAVITY -> {
                Vec anchor = e.mechanic.usesPlacedAnchor() ? e.target : source;
                if (e.mechanic != MagicMechanic.NOVA) impulse(target, anchor.subtract(pos(target)).normalize().scale(0.25).add(0, -0.15, 0));
            }
            case TIME -> { addEffect(target, PotionEffectType.SLOWNESS, duration, 1); addEffect(target, PotionEffectType.MINING_FATIGUE, duration, 0); status.lastTimeHit = tick; status.timeDamage = amount; controller.accelerate(caster, 2); }
            case BLOOD -> { addEffect(target, PotionEffectType.WITHER, duration, 0); heal(caster, Math.min(3, actual * 0.16)); }
            case SPIRIT -> { target.removePotionEffect(PotionEffectType.INVISIBILITY); addEffect(target, PotionEffectType.GLOWING, duration, 0); addEffect(target, PotionEffectType.WEAKNESS, duration, 0); }
        }
        e.context.lastHitPoint = pos(target);
        queue(e.context, e.context.tracker.hit(hitContext), e.context.lastHitPoint, e.stage);
        geometry(e.level, e.spell, SpellGeometry.Phase.IMPACT, center(target), e.direction, hitContext.age(), Math.min(3, e.spell.radius()));
        return actual;
    }

    private double damage(Player caster, LivingEntity target, CastContext context, int stageIndex, double amount, Vec strikeOrigin, MagicReaction reaction) {
        if (amount <= 0 || !legal(caster, target)) return 0;
        double health = target.getHealth(), absorption = target.getAbsorptionAmount();
        EnderDragonPart part = struckParts.remove(target.getUniqueId());
        if (target instanceof EnderDragon dragon && part == null) part = dragon.getParts().stream().filter(EnderDragonPart.class::isInstance).map(EnderDragonPart.class::cast).filter(ServerMagicDamageCompat::isHead).findFirst().orElse(null);
        if (part != null) ServerMagicDamageCompat.magicDamage(part, caster, amount);
        else {
            var source = DamageSource.builder(DamageType.INDIRECT_MAGIC).withDirectEntity(caster).withCausingEntity(caster);
            if (strikeOrigin != null) source.withDamageLocation(strikeOrigin.location(context.level));
            target.damage(amount, source.build());
        }
        double healthLoss = health - target.getHealth(), shieldLoss = absorption - target.getAbsorptionAmount();
        if (healthLoss > 0 || shieldLoss > 0) {
            Vec point = center(part == null ? target : part);
            recordHit(context, stageIndex, target, point, Math.max(0, healthLoss), Math.max(0, shieldLoss), reaction);
            if (particleBudget > 0) {
                int sparks = Math.min(particleBudget, 6);
                particleBudget -= sparks;
                context.level.spawnParticle(healthLoss > 0 ? Particle.CRIT : Particle.ELECTRIC_SPARK,
                    point.location(context.level), sparks, 0.22, 0.22, 0.22, 0.16, null, false);
            }
        }
        return Math.max(0, healthLoss + shieldLoss);
    }

    private void recordHit(CastContext context, int stageIndex, LivingEntity target, Vec point, double health, double absorption, MagicReaction reaction) {
        hitFeedback.record(context.caster, context.level, context.spell, stageIndex, target.getUniqueId(), tick, health, absorption, reaction);
        if (context.total != null) context.total.add(target.getUniqueId(), health, absorption);
        impactSounds.record(context.impactSound, tick, context.level, point, context.spell,
            context.spell.mechanics().get(Math.max(0, stageIndex)), health, absorption);
    }

    private void stripAbsorption(CastContext context, int stageIndex, LivingEntity target, int amount) {
        double before = target.getAbsorptionAmount();
        if (before <= 0) return;
        target.setAbsorptionAmount(Math.max(0, before - amount));
        recordHit(context, stageIndex, target, center(target), 0, before - target.getAbsorptionAmount(), MagicReaction.NONE);
    }
    private void closeStage(Effect effect) {
        if (!effect.opened || effect.closed) return;
        effect.closed = true;
        if (!effect.context.plan.stages().isEmpty()) stageActions(effect, effect.context.plan.stages().get(effect.stage).closing());
    }

    private void stageActions(Effect effect, List<SpellBehaviour.Action> actions) {
        queue(effect.context, actions.stream().map(action -> new SpellBehaviour.Activation(action,
                beneficial(action) ? SpellBehaviour.Target.CASTER : SpellBehaviour.Target.ANCHOR, null, 0.8, 0)).toList(),
            effect.echo == null ? effect.target : effect.echo, effect.stage);
    }
    private void queue(CastContext context, List<SpellBehaviour.Activation> actions, Vec point, int stageIndex) {
        if (context.cancelled) return;
        for (SpellBehaviour.Activation action : actions) {
            if (scheduled.size() >= 256) break;
            scheduled.add(new ScheduledAction(context, action, point, tick + action.delayTicks(), stageIndex));
        }
    }
    private void execute(ScheduledAction scheduledAction) {
        CastContext context = scheduledAction.context; SpellBehaviour.Activation action = scheduledAction.activation;
        if (context.cancelled) return;
        Player caster = Bukkit.getPlayer(context.caster);
        if (caster == null || caster.getWorld() != context.level || !controller.allowed(caster)) return;
        if (action.target() == SpellBehaviour.Target.CASTER) { applyAction(caster, caster, scheduledAction); return; }
        if (action.target() == SpellBehaviour.Target.ANCHOR) {
            if (beneficial(action.action())) { applyAction(caster, caster, scheduledAction); return; }
            double radius = Math.min(8, context.spell.radius());
            for (LivingEntity target : targets(caster, scheduledAction.anchor, radius)) if (visible(caster, scheduledAction.anchor.add(0, 0.3, 0), center(target))) applyAction(caster, target, scheduledAction);
            return;
        }
        Entity found = action.targetId() == null ? null : Bukkit.getEntity(action.targetId());
        if (found instanceof LivingEntity target && legal(caster, target) && pos(target).distanceToSqr(pos(caster)) <= Math.pow(context.spell.range(), 2) && visible(caster, eye(caster), center(target))) {
            if (action.action() == SpellBehaviour.Action.SPLASH_DAMAGE) {
                for (LivingEntity nearby : targets(caster, scheduledAction.anchor, Math.min(8, context.spell.radius())))
                    if (visible(caster, scheduledAction.anchor.add(0, 0.3, 0), center(nearby)))
                        applyAction(caster, nearby, scheduledAction);
            } else applyAction(caster, target, scheduledAction);
        }
    }
    private static boolean beneficial(SpellBehaviour.Action action) { return switch (action) { case RESTORE_MANA, HEAL, ABSORB, CLEANSE -> true; default -> false; }; }
    private void applyAction(Player caster, LivingEntity target, ScheduledAction scheduledAction) {
        CastContext context = scheduledAction.context;
        SpellBehaviour.Activation activation = scheduledAction.activation;
        Vec anchor = scheduledAction.anchor;
        SpellBehaviour.Action action = activation.action();
        double power = activation.power();
        int duration = Math.min(100, Math.max(1, (int) Math.round(40 * power)));
        Status status = statuses.get(target.getUniqueId());
        if (status == null && statuses.size() < 2048) { status = new Status(); statuses.put(target.getUniqueId(), status); }
        if (status != null) status.lastSeen = tick;
        switch (action) {
            case IGNITE -> {
                if (!target.getUniqueId().equals(context.steamTarget)) target.setFireTicks(Math.max(target.getFireTicks(), duration));
            }
            case DOUSE -> { target.setFireTicks(0); if (status != null) status.wetUntil = Math.max(status.wetUntil, tick + duration); }
            case CHILL -> { target.setFreezeTicks(Math.min(300, target.getFreezeTicks() + duration)); addEffect(target, PotionEffectType.SLOWNESS, duration, 1); }
            case SLOW -> addEffect(target, PotionEffectType.SLOWNESS, duration, 0);
            case ROOT -> { addEffect(target, PotionEffectType.SLOWNESS, duration, 4); target.setVelocity(new Vector(0, target.getVelocity().getY(), 0)); }
            case WEAKEN -> addEffect(target, PotionEffectType.WEAKNESS, duration, 0);
            case BLIND -> addEffect(target, PotionEffectType.BLINDNESS, duration, 0);
            case REVEAL -> { target.removePotionEffect(PotionEffectType.INVISIBILITY); addEffect(target, PotionEffectType.GLOWING, duration, 0); }
            case LEVITATE -> addEffect(target, PotionEffectType.LEVITATION, duration, 0);
            case PUSH -> { Vec origin = activation.target() == SpellBehaviour.Target.ANCHOR ? anchor : pos(caster); Vec direction = pos(target).subtract(origin); impulse(target, (direction.lengthSqr() < 0.001 ? context.direction : direction.normalize()).scale(0.3 * power)); }
            case PULL -> { Vec direction = anchor.subtract(pos(target)); if (direction.lengthSqr() < 0.001) direction = pos(caster).subtract(pos(target)); impulse(target, direction.normalize().scale(0.3 * power)); }
            case LAUNCH -> impulse(target, new Vec(0, 0.3 * power, 0));
            case SLAM -> impulse(target, new Vec(0, -0.3 * power, 0));
            case POISON -> addEffect(target, PotionEffectType.POISON, duration, 0);
            case WITHER -> addEffect(target, PotionEffectType.WITHER, duration, 0);
            case SILENCE -> {
                if (target instanceof Player player) controller.interruptCasting(player);
                else addEffect(target, PotionEffectType.WEAKNESS, duration, 0);
            }
            case BURN_MANA -> {
                int amount = (int) Math.ceil(4 * power);
                if (target instanceof Player player) controller.state().drainMana(player.getUniqueId(), amount, tick);
                else {
                    stripAbsorption(context, scheduledAction.stageIndex, target, amount);
                    if (status != null) status.arcaneStacks = Math.min(3, status.arcaneStacks + 1);
                }
            }
            case RESTORE_MANA -> { if (target instanceof Player player) controller.state().restoreMana(player.getUniqueId(), (int) Math.ceil(4 * power), tick); }
            case HEAL -> heal(target, power);
            case ABSORB -> addEffect(target, PotionEffectType.ABSORPTION, duration, 0);
            case RESET_VELOCITY -> target.setVelocity(new Vector());
            case CLEANSE -> { target.removePotionEffect(PotionEffectType.POISON); target.removePotionEffect(PotionEffectType.WEAKNESS); target.removePotionEffect(PotionEffectType.BLINDNESS); target.removePotionEffect(PotionEffectType.WITHER); target.removePotionEffect(PotionEffectType.SLOWNESS); target.removePotionEffect(PotionEffectType.MINING_FATIGUE); }
            case ECHO_DAMAGE, SPLASH_DAMAGE -> {
                int originalCooldown = target.getNoDamageTicks();
                double originalDamage = target.getLastDamage();
                try {
                    // The spell's own trigger rule already limits secondary hits.
                    target.setNoDamageTicks(0);
                    damage(caster, target, context, scheduledAction.stageIndex, context.spell.damage() * 0.15 * power, null, MagicReaction.NONE);
                } finally {
                    target.setNoDamageTicks(originalCooldown);
                    target.setLastDamage(originalDamage);
                }
            }
        }
    }

    private void area(Player caster, Effect e, Vec center, double radius, double multiplier, int interval) {
        area(caster, e, center, radius, multiplier, interval, null);
    }
    private void area(Player caster, Effect e, Vec center, double radius, double multiplier, int interval, Vec strikeOrigin) {
        Vec start = center.add(0, 0.25, 0);
        for (LivingEntity target : targets(caster, center, radius)) {
            if (visible(caster, start, center(target))) hit(caster, e, target, multiplier, interval, strikeOrigin);
        }
    }
    private List<LivingEntity> targets(Player caster, Vec center, double radius) {
        List<LivingEntity> result = new ArrayList<>();
        for (Entity entity : caster.getWorld().getNearbyEntities(BoundingBox.of(center.vector(), center.vector()).expand(radius))) {
            if (entity instanceof LivingEntity living && legal(caster, living) && center(living).distanceToSqr(center) <= radius * radius) result.add(living);
            if (result.size() >= MAX_TARGETS) break;
        }
        return result;
    }
    private boolean legal(Player caster, LivingEntity target) { return target != caster && !target.isDead() && target.isValid() && target.getWorld() == caster.getWorld() && controller.allowed(caster) && (!(target instanceof Player player) || controller.pvpAllowed(caster, player)); }
    private LivingEntity nearest(Player caster, Vec center, double radius, Set<UUID> skip) {
        LivingEntity nearest = null; double distance = radius * radius;
        for (LivingEntity candidate : targets(caster, center, radius)) { double next = pos(candidate).distanceToSqr(center); if (!skip.contains(candidate.getUniqueId()) && next < distance && visible(caster, center, center(candidate))) { distance = next; nearest = candidate; } }
        return nearest;
    }
    private LivingEntity firstHit(Player caster, Vec start, Vec end, double width) {
        LivingEntity nearest = null; EnderDragonPart struck = null; double distance = start.distanceToSqr(end);
        BoundingBox query = BoundingBox.of(start.vector(), end.vector()).expand(width + 2);
        int examined = 0;
        for (Entity candidate : caster.getWorld().getNearbyEntities(query)) {
            if (++examined > MAX_TARGETS * 4) break;
            if (!(candidate instanceof LivingEntity target) || !legal(caster, target)) continue;
            if (target instanceof EnderDragon dragon) {
                for (var candidatePart : dragon.getParts()) if (candidatePart instanceof EnderDragonPart part) { Vec point = intersection(part, start, end, width); if (point != null && start.distanceToSqr(point) <= distance) { distance = start.distanceToSqr(point); nearest = dragon; struck = part; } }
            } else { Vec point = intersection(target, start, end, width); if (point != null && start.distanceToSqr(point) <= distance) { distance = start.distanceToSqr(point); nearest = target; struck = null; } }
        }
        if (nearest != null && struck != null) struckParts.put(nearest.getUniqueId(), struck);
        return nearest;
    }
    private static Vec intersection(Entity target, Vec start, Vec end, double width) {
        BoundingBox bounds = target.getBoundingBox().expand(width);
        if (bounds.contains(start.vector())) return start;
        Vec delta = end.subtract(start); double length = delta.length();
        if (length < 1E-8) return null;
        var result = bounds.rayTrace(start.vector(), delta.normalize().vector(), length);
        return result == null ? null : Vec.of(result.getHitPosition());
    }
    private static Vec trace(World world, Player caster, Vec start, Vec end) {
        Vec delta = end.subtract(start); if (delta.lengthSqr() < 1E-8) return end;
        var wall = world.rayTraceBlocks(start.location(world), delta.normalize().vector(), delta.length(), FluidCollisionMode.NEVER, true);
        return wall == null ? end : Vec.of(wall.getHitPosition());
    }
    private static boolean visible(Player caster, Vec start, Vec end) { return trace(caster.getWorld(), caster, start, end).distanceToSqr(end) < 0.05; }
    private static void impulse(LivingEntity target, Vec velocity) { Vector combined = target.getVelocity().add(velocity.vector()); if (combined.lengthSquared() > 4) combined.normalize().multiply(2); target.setVelocity(combined); }
    private Vec safeDestination(Player caster, Vec start, Vec direction, double distance, boolean standing) {
        World world = caster.getWorld(); Vec end = trace(world, caster, eye(caster), eye(caster).add(direction.scale(distance)));
        double clear = Math.max(0, Math.min(distance, end.distanceTo(eye(caster)) - 0.7));
        BoundingBox initialBody = caster.getBoundingBox();
        if (!standing) {
            Vec safe = null;
            for (double step = 0.25; step <= clear; step += 0.25) {
                Vec offset = direction.scale(step);
                BoundingBox body = initialBody.clone().shift(offset.vector());
                if (!canOccupy(world, body)) break;
                safe = start.add(offset);
            }
            return safe;
        }
        for (double step = clear; step > 0.5; step -= 0.5) {
            Vec offset = direction.scale(step);
            BoundingBox body = initialBody.clone().shift(offset.vector());
            if (canOccupy(world, body) && collidesWithBlocks(world, body.shift(0, -0.2, 0))) return start.add(offset);
        }
        return null;
    }

    private static boolean canOccupy(World world, BoundingBox body) {
        if (body.getMinY() < world.getMinHeight() + 1 || body.getMaxY() > world.getMaxHeight()) return false;
        var border = world.getWorldBorder();
        Location center = border.getCenter();
        double margin = border.getSize() / 2;
        if (body.getMinX() < center.getX() - margin || body.getMaxX() > center.getX() + margin
                || body.getMinZ() < center.getZ() - margin || body.getMaxZ() > center.getZ() + margin) return false;
        for (int x = (int) Math.floor(body.getMinX()) >> 4; x <= ((int) Math.floor(Math.nextDown(body.getMaxX())) >> 4); x++)
            for (int z = (int) Math.floor(body.getMinZ()) >> 4; z <= ((int) Math.floor(Math.nextDown(body.getMaxZ())) >> 4); z++)
                if (!world.isChunkLoaded(x, z)) return false;
        return !collidesWithBlocks(world, body);
    }

    private static boolean collidesWithBlocks(World world, BoundingBox body) {
        // Fences and walls can extend above the block that owns their shape.
        int bottom = Math.max(world.getMinHeight(), (int) Math.floor(body.getMinY()) - 1);
        int top = (int) Math.floor(Math.nextDown(body.getMaxY()));
        BoundingBox local = body.clone();
        for (int x = (int) Math.floor(body.getMinX()); x <= (int) Math.floor(Math.nextDown(body.getMaxX())); x++) {
            for (int z = (int) Math.floor(body.getMinZ()); z <= (int) Math.floor(Math.nextDown(body.getMaxZ())); z++) {
                for (int y = bottom; y <= top; y++) {
                    local.copy(body).shift(-x, -y, -z);
                    if (world.getBlockAt(x, y, z).getCollisionShape().overlaps(local)) return true;
                }
            }
        }
        return false;
    }
    private static boolean teleport(Player caster, Vec point) {
        Location facing = caster.getLocation();
        World world = facing.getWorld();
        Location destination = point.location(world);
        destination.setYaw(facing.getYaw());
        destination.setPitch(facing.getPitch());
        return caster.teleport(destination, org.bukkit.event.player.PlayerTeleportEvent.TeleportCause.PLUGIN)
            && caster.getWorld() == world && pos(caster).distanceToSqr(point) <= 1.0e-6;
    }
    private static Vec pos(Entity entity) { return Vec.of(entity.getLocation().toVector()); }
    private static Vec eye(LivingEntity entity) { return Vec.of(entity.getEyeLocation().toVector()); }
    private static Vec look(LivingEntity entity) { return Vec.of(entity.getEyeLocation().getDirection()); }
    private static Vec center(Entity entity) { return Vec.of(entity.getBoundingBox().getCenter()); }
    private static double maxHealth(LivingEntity entity) { var attribute = entity.getAttribute(Attribute.MAX_HEALTH); return attribute == null ? 20 : attribute.getValue(); }
    private static void heal(LivingEntity entity, double amount) { if (!entity.isDead() && amount > 0) entity.setHealth(Math.min(maxHealth(entity), entity.getHealth() + amount)); }
    private static void addEffect(LivingEntity entity, PotionEffectType type, int ticks, int amplifier) { entity.addPotionEffect(new PotionEffect(type, ticks, amplifier, false, true, true)); }
    private static boolean undead(LivingEntity entity) { return switch (entity.getType().name()) { case "ZOMBIE", "HUSK", "DROWNED", "ZOMBIFIED_PIGLIN", "SKELETON", "WITHER_SKELETON", "STRAY", "BOGGED", "PHANTOM", "WITHER", "ZOGLIN", "SKELETON_HORSE", "ZOMBIE_HORSE" -> true; default -> false; }; }
    private void geometry(World world, SpellDefinition spell, SpellGeometry.Phase phase, Vec anchor, Vec direction, double age, double radius) {
        SpellBehaviour.Plan plan = SpellBehaviour.byId(spell.id()); if (plan == null) return;
        Vec forward = new Vec(direction.x, 0, direction.z).normalize(); if (forward.lengthSqr() < 0.01) forward = new Vec(0, 0, 1);
        Vec right = new Vec(-forward.z, 0, forward.x);
        int layers = spell.superTier() ? 3 : spell.tier() >= 4 ? 2 : 1;
        for (int layer = 0; layer < layers && particleBudget > 0; layer++) {
            int index = 0;
            for (SpellGeometry.Point point : SpellGeometry.sample(plan.visual(), phase, age + layer * 5, radius * (1 + layer * 0.2), spell.superTier() ? 64 : 20 + spell.tier() * 4)) {
                if (particleBudget <= 0) break;
                double angle = layer * Math.PI / 3;
                Vec at = anchor.add(right.scale(point.x() * Math.cos(angle) - point.z() * Math.sin(angle))).add(0, point.y() + layer * 0.22, 0).add(forward.scale(point.x() * Math.sin(angle) + point.z() * Math.cos(angle)));
                particle(world, spell, at, 0.65F + spell.tier() * 0.08F);
                if (index++ % 6 == 0 && particleBudget > 0) { particleBudget--; world.spawnParticle(accent(spell.school()), at.location(world), 1, 0, 0, 0, 0, null, false); }
            }
        }
    }
    private static Particle accent(MagicSchool school) { return switch (school) {
        case FIRE -> Particle.FLAME; case WATER -> Particle.SPLASH; case ICE -> Particle.SNOWFLAKE;
        case WIND -> Particle.CLOUD; case EARTH -> Particle.CRIT; case LIGHTNING -> Particle.ELECTRIC_SPARK;
        case LIGHT -> Particle.GLOW; case SHADOW -> Particle.SMOKE; case ARCANE -> Particle.ENCHANT;
        case NATURE -> Particle.HAPPY_VILLAGER; case GRAVITY -> Particle.PORTAL; case TIME -> Particle.REVERSE_PORTAL;
        case BLOOD -> Particle.DAMAGE_INDICATOR; case SPIRIT -> Particle.SOUL_FIRE_FLAME;
    }; }
    private void ritualCrown(World world, SpellDefinition spell, Vec origin, double radius, double progress, int age) {
        int gates = spell.mechanics().size();
        double rotation = spell.school().ordinal() * 0.43;
        double opening = 0.38 + 0.62 * Math.min(age / 12.0, 1);
        circle(world, spell, origin, radius, 42, rotation);
        circle(world, spell, origin.add(0, radius * 0.20 * opening, 0), radius * 0.71, 32, -rotation);
        for (int i = 0; i < gates; i++) {
            double angle = rotation + i * Math.PI * 2 / gates;
            boolean active = (i + 1.0) / gates <= progress;
            for (int step = 0; step <= 8 && particleBudget > 0; step++) {
                double height = step / 8.0;
                if (!active && height > 0.32) break;
                double offset = radius * (0.87 - height * 0.28);
                particle(world, spell, origin.add(Math.cos(angle) * offset, radius * 0.77 * opening * height,
                    Math.sin(angle) * offset), active ? 1.35F : 0.8F);
            }
        }
    }
    private void beam(Effect e, Vec start, Vec end, int steps) { for (int i = 0; i <= steps && particleBudget > 0; i++) { Vec point = start.add(end.subtract(start).scale(i / (double) steps)); particle(e.level, e.spell, point, 0.7F + e.spell.tier() * 0.08F); if (e.spell.tier() >= 6 && i % 3 == 0) particle(e.level, e.spell, point.add(Math.sin(i + tick * 0.1) * 0.18, Math.cos(i + tick * 0.1) * 0.18, 0), 0.6F); } }
    private void circle(World level, SpellDefinition spell, Vec center, double radius, int steps, double phase) { for (int i = 0; i < steps && particleBudget > 0; i++) { double angle = Math.PI * 2 * i / steps + phase; particle(level, spell, center.add(Math.cos(angle) * radius, 0, Math.sin(angle) * radius), 0.8F + spell.tier() * 0.08F); } }
    private void burst(Effect e, Vec center) { for (int ring = 0; ring < (e.spell.superTier() ? 4 : 1 + e.spell.tier() / 3); ring++) circle(e.level, e.spell, center.add(0, ring * 0.2, 0), 0.2 + ring * 0.3, 10 + e.spell.tier() * 2, tick * 0.1); }
    private void particle(World level, SpellDefinition spell, Vec point, float size) {
        if (particleBudget <= 0) return; particleBudget--;
        level.spawnParticle(Particle.DUST, point.location(level), 1, 0, 0, 0, 0, new Particle.DustOptions(Color.fromRGB(color(spell.school())), size), false);
        if (spell.superTier() && particleBudget > 0 && (particleBudget & 7) == 0) { particleBudget--; level.spawnParticle(Particle.END_ROD, point.location(level), 1, 0, 0, 0, 0, null, false); }
    }
    static int color(MagicSchool school) { return switch (school) { case FIRE -> 0xFF6235; case WATER -> 0x43B9FF; case ICE -> 0xC0F9FF; case WIND -> 0x95FFDE; case EARTH -> 0xDDBA76; case LIGHTNING -> 0xCFA2FF; case LIGHT -> 0xFFF1A9; case SHADOW -> 0x874CDD; case ARCANE -> 0xF57AFF; case NATURE -> 0x69E66B; case GRAVITY -> 0x8D79FF; case TIME -> 0x68FFF0; case BLOOD -> 0xDF385B; case SPIRIT -> 0x91CDF5; }; }
    private static final class Status { long wetUntil, lastSeen, lastTimeHit; int arcaneStacks; double timeDamage; }
    private static final class Effect {
        final UUID caster; final World level; final SpellDefinition spell; final MagicMechanic mechanic; final Vec target, casterStart; final int stage;
        Vec direction; final CastContext context; boolean opened, closed;
        final Map<UUID, Long> hits = new HashMap<>(); Vec origin, echo, channelStart, movementStart, movementEnd; UUID marked; int age, delay, arcDepth; double travel, lastWard;
        Effect(Player caster, SpellDefinition spell, MagicMechanic mechanic, Vec origin, Vec direction, Vec target, int delay, int stage, CastContext context) {
            this.caster = caster.getUniqueId(); this.level = caster.getWorld(); this.spell = spell; this.mechanic = mechanic;
            this.origin = origin;
            this.direction = mechanic == MagicMechanic.WAVE ? Vec.of(new Location(level, 0, 0, 0, caster.getLocation().getYaw(), 0).getDirection()) : direction;
            this.target = target; this.delay = delay; this.stage = stage; this.context = context;
            this.casterStart = pos(caster); this.channelStart = casterStart;
        }
    }
    private static final class CastContext {
        final UUID caster; final World level; final SpellDefinition spell; final SpellBehaviour.Plan plan; final SpellBehaviour.Tracker tracker;
        final MagicSound.ImpactGate impactSound = new MagicSound.ImpactGate();
        final MagicHitFeedback.RitualTotal total;
        boolean finished;
        UUID steamTarget;
        final Vec direction, stageAnchor, aimEnd; final long startedAt; final List<Effect> effects = new ArrayList<>(); Vec lastHitPoint; UUID branded; boolean cancelled;
        CastContext(Player caster, SpellDefinition spell, Vec anchor, Vec aimEnd, Vec direction, long tick) {
            this.caster = caster.getUniqueId(); this.level = caster.getWorld(); this.spell = spell;
            this.plan = SpellBehaviour.byId(spell.id()); this.tracker = plan.tracker();
            this.stageAnchor = anchor; this.aimEnd = aimEnd; this.direction = direction; this.startedAt = tick;
            this.total = spell.superTier() ? new MagicHitFeedback.RitualTotal() : null;
        }
    }
    private record ScheduledAction(CastContext context, SpellBehaviour.Activation activation, Vec anchor, long readyAt, int stageIndex) { }
    private record Vec(double x, double y, double z) {
        static Vec of(Vector value) { return new Vec(value.getX(), value.getY(), value.getZ()); }
        Vector vector() { return new Vector(x, y, z); }
        Location location(World world) { return new Location(world, x, y, z); }
        Vec add(Vec other) { return new Vec(x + other.x, y + other.y, z + other.z); }
        Vec add(double dx, double dy, double dz) { return new Vec(x + dx, y + dy, z + dz); }
        Vec subtract(Vec other) { return new Vec(x - other.x, y - other.y, z - other.z); }
        Vec scale(double factor) { return new Vec(x * factor, y * factor, z * factor); }
        double lengthSqr() { return x * x + y * y + z * z; }
        double length() { return Math.sqrt(lengthSqr()); }
        Vec normalize() { double size = length(); return size < 1E-8 ? new Vec(0, 0, 0) : scale(1 / size); }
        double dot(Vec other) { return x * other.x + y * other.y + z * other.z; }
        double distanceToSqr(Vec other) { return subtract(other).lengthSqr(); }
        double distanceTo(Vec other) { return subtract(other).length(); }
    }
}

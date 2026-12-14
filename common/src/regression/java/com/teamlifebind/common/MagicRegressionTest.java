package com.teamlifebind.common;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.random.RandomGenerator;

/** Public gameplay contracts, probability boundaries, and paid-cast cancellation regression. */
public final class MagicRegressionTest {
    private static int assertions;
    private MagicRegressionTest() { }

    public static int run() throws Exception {
        assertions = 0;
        assertions += SpellBehaviourRegressionTest.run();
        assertions += SpellIdentityRegressionTest.run();
        catalogue();
        lootBoundaries();
        learnAndSelection();
        wheelAndScroll();
        manaAndTime();
        secondaryCostsAndAcceleration();
        paidChannelAndCancellation();
        channelProgress();
        liveCastReservations();
        hitReadout();
        impactSounds();
        allSpellsAreCastable();
        int beforeSaves = assertions;
        savesAndRestore();
        assertions += MagicProfileRegressionTest.run();
        System.out.println("Magic knowledge save/restore scenarios passed (" + (assertions - beforeSaves) + " assertions).");
        capacityAndConcurrency();
        System.out.println("Magic catalogue, loot and state scenarios passed (" + assertions + " assertions).");
        return assertions;
    }

    private static void wheelAndScroll() {
        var cursor = new MagicSelection();
        cursor.sync(0, true);
        cursor.select(0, 3);
        equal(-1, cursor.flush());
        cursor.scroll(-0.25, 3);
        equal(-1, cursor.flush());
        cursor.scroll(-0.75, 3);
        cursor.scroll(-1, 3);
        equal(2, cursor.selected());
        equal(2, cursor.flush());
        equal(-1, cursor.flush());
        cursor.sync(0, false);
        equal(2, cursor.selected()); // delayed periodic packet
        cursor.scroll(-2, 3);
        equal(1, cursor.flush());
        cursor.sync(2, false);
        equal(1, cursor.selected()); // old selection confirmed first
        cursor.sync(1, false);
        cursor.scroll(1, 3);
        cursor.scroll(-1, 3);
        equal(-1, cursor.flush()); // moved back in one frame
        cursor.scroll(-0.9, 3);
        cursor.scroll(0.8, 3);
        cursor.tick(false);
        cursor.scroll(0.3, 3);
        equal(-1, cursor.flush());
        cursor.select(2, 3);
        cursor.sync(0, true);
        equal(0, cursor.selected());
        equal(-1, cursor.flush());
        cursor.select(1, 3);
        equal(1, cursor.flush());
        for (int i = 0; i < 20; i++) cursor.tick(true);
        equal(0, cursor.selected()); // rejected selection expires
        cursor.scroll(-2, 3);
        cursor.clearInput();
        equal(-1, cursor.flush());
        cursor.scroll(Double.NaN, 3);
        cursor.scroll(1, 1);
        cursor.select(2, 2);
        equal(-1, cursor.flush());
    }

    private static void liveCastReservations() {
        MagicCastCapacity capacity = new MagicCastCapacity();
        SpellDefinition bolt = SpellCatalogue.byId("fire_bolt");
        SpellDefinition ritual = SpellCatalogue.all().stream().filter(spell -> spell.mechanics().size() == 5).findFirst().orElseThrow();
        UUID caster = UUID.randomUUID(), other = UUID.randomUUID();
        int limit = MagicCastCapacity.MAX_EFFECTS;
        truth(!capacity.reserve(caster, ritual, limit - 4, 1));
        truth(capacity.reserve(caster, ritual, limit - 5, 1));
        truth(!capacity.reserve(caster, bolt, limit - 6, 1));
        truth(!capacity.reserve(other, bolt, limit - 5, 1));
        truth(!capacity.claim(caster, bolt));
        truth(capacity.claim(caster, ritual));
        truth(!capacity.claim(caster, ritual));
        truth(!capacity.canFit(bolt, limit, 2));

        truth(capacity.reserve(caster, bolt, 0, limit - 1));
        truth(!capacity.reserve(other, bolt, 0, limit - 1));
        capacity.release(caster);
        capacity.release(caster);
        truth(capacity.reserve(other, bolt, 0, limit - 1));
        capacity.clear();
        truth(capacity.reserve(other, bolt, 0, limit - 1));
    }

    private static void catalogue() {
        equal(300, SpellCatalogue.all().size());
        equal(280L, SpellCatalogue.all().stream().filter(spell -> !spell.superTier()).count());
        equal(20L, SpellCatalogue.all().stream().filter(SpellDefinition::superTier).count());
        Set<String> ids = new HashSet<>();
        Set<String> names = new HashSet<>();
        Set<String> englishNames = new HashSet<>();
        Set<String> fingerprints = new HashSet<>();
        for (SpellDefinition spell : SpellCatalogue.all()) {
            truth(ids.add(spell.id()));
            truth(names.add(spell.zhName()));
            truth(englishNames.add(spell.enName()));
            truth(fingerprints.add(spell.mechanicFingerprint()));
            equal(spell, SpellCatalogue.byId(spell.id()));
            truth(spell.manaCost() <= MagicState.MAX_MANA);
            truth(spell.zhDescription().length() > 20);
            truth(spell.enDescription().length() > 40);
            truth(spell.castTicks() > 0);
            truth(spell.damage() > 0);
            if (spell.superTier()) {
                truth(spell.mechanics().size() >= 3);
                truth(spell.manaCost() > MagicState.INITIAL_MANA);
            }
            fails(() -> spell.mechanics().clear());
        }
        for (MagicSchool school : MagicSchool.values()) {
            List<SpellDefinition> spells = SpellCatalogue.all().stream().filter(spell -> spell.school() == school && !spell.superTier()).toList();
            equal(20, spells.size());
            equal(Set.of(MagicMechanic.values()), new HashSet<>(spells.stream().map(SpellDefinition::primaryMechanic).toList()));
            truth(!school.zhEffect().isBlank());
        }
        for (int tier = 1; tier < 8; tier++) {
            truth(!SpellCatalogue.tier(tier).isEmpty());
            final int highTier = tier + 1;
            double strongest = SpellCatalogue.tier(tier).stream().mapToDouble(SpellDefinition::damage).max().orElseThrow();
            truth(SpellCatalogue.tier(highTier).stream().allMatch(spell -> spell.damage() > strongest));
        }
        equal(28, SpellCatalogue.starterPool().size());
        truth(SpellCatalogue.starterPool().stream().allMatch(spell -> spell.tier() == 1));
        equal(List.of(), SpellCatalogue.tier(0));
        equal(null, SpellCatalogue.byId(null));
        equal(null, SpellCatalogue.byId("not_a_spell"));
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            equal(SpellCatalogue.byId("fire_bolt"), SpellCatalogue.byId(" FIRE_BOLT "));
        } finally { Locale.setDefault(previous); }
        fails(() -> SpellCatalogue.all().clear());
        fails(() -> SpellCatalogue.starterPool().clear());
        SpellDefinition example = SpellCatalogue.all().getFirst();
        fails(() -> new SpellDefinition(example.id(), example.zhName(), example.enName(), example.school(),
            9, 1, 1, 0, 1, 1, 1, List.of(MagicMechanic.BOLT), "description", "description"));
        fails(() -> new SpellDefinition(example.id(), example.zhName(), example.enName(), example.school(),
            1, 301, 1, 0, 1, 1, 1, List.of(MagicMechanic.BOLT), "description", "description"));
        fails(() -> new SpellDefinition(example.id(), example.zhName(), example.enName(), example.school(),
            1, 1, 1, 0, Double.NaN, 1, 1, List.of(MagicMechanic.BOLT), "description", "description"));
        fails(() -> new SpellDefinition(example.id(), example.zhName(), example.enName(), example.school(),
            1, 1, 1, 0, 1, 1, 1, List.of(MagicMechanic.BOLT, MagicMechanic.BOLT), "description", "description"));
    }

    private static void lootBoundaries() {
        equal(10_000, MagicLootRules.naturalWeights().stream().mapToInt(Integer::intValue).sum());
        equal(10_000, MagicLootRules.airdropWeights().stream().mapToInt(Integer::intValue).sum());
        equal(null, MagicLootRules.pickNatural(new Rolls(1_200)));
        equal(null, MagicLootRules.pickNatural(new Rolls(9_999)));
        equal(1, MagicLootRules.pickNatural(new Rolls(1_199, 0, 0)).tier());
        int natural = 0;
        int airdrop = 0;
        for (int tier = 1; tier <= 8; tier++) {
            int nw = MagicLootRules.naturalWeights().get(tier - 1);
            int aw = MagicLootRules.airdropWeights().get(tier - 1);
            equal(tier, MagicLootRules.pickNatural(new Rolls(0, natural, 0)).tier());
            equal(tier, MagicLootRules.pickNatural(new Rolls(0, natural + nw - 1, 0)).tier());
            equal(tier, MagicLootRules.pickAirdrop(new Rolls(airdrop, 0)).tier());
            equal(tier, MagicLootRules.pickAirdrop(new Rolls(airdrop + aw - 1, 0)).tier());
            natural += nw;
            airdrop += aw;
            if (tier > 1) {
                truth(MagicLootRules.naturalProbability(tier) < MagicLootRules.naturalProbability(tier - 1));
                truth(MagicLootRules.airdropProbability(tier) < MagicLootRules.airdropProbability(tier - 1));
            }
            if (tier >= 3) truth(MagicLootRules.airdropProbability(tier) > MagicLootRules.naturalProbability(tier));
        }
        near(0.000012, MagicLootRules.naturalProbability(8));
        near(0.005, MagicLootRules.airdropProbability(8));
        truth(MagicLootRules.airdropProbability(8) > MagicLootRules.naturalProbability(8));
        near(0, MagicLootRules.naturalProbability(9));
        near(0, MagicLootRules.airdropProbability(0));
        for (String chest : List.of("chests/ancient_city", "chests/bastion_treasure", "chests/end_city_treasure")) {
            truth(MagicLootRules.isSurvivalTreasure(chest));
        }
        truth(!MagicLootRules.isSurvivalTreasure("chests/ancient_city_ice_box"));
        truth(!MagicLootRules.isSurvivalTreasure("chests/bastion_other"));
        int[] thresholds = {0, 3_500, 7_000, 9_000, 10_000};
        for (int tier = 5; tier <= 8; tier++) {
            equal(tier, MagicLootRules.pickSurvivalTreasure(new Rolls(thresholds[tier - 5], 0)).tier());
            equal(tier, MagicLootRules.pickSurvivalTreasure(new Rolls(thresholds[tier - 4] - 1, 0)).tier());
        }
        fails(() -> MagicLootRules.naturalWeights().clear());
        Random random = new Random(873465L);
        int naturalBooks = 0;
        for (int index = 0; index < 20_000; index++) {
            SpellDefinition spell = MagicLootRules.pickNatural(random);
            if (spell != null) naturalBooks++;
            truth(MagicLootRules.pickAirdrop(random) != null);
            equal(1, MagicLootRules.pickStarter(random).tier());
        }
        truth(naturalBooks > 2_200 && naturalBooks < 2_600);
    }

    private static void hitReadout() {
        var feedback = new MagicHitFeedback<Object>();
        var dimension = new Object();
        var caster = UUID.randomUUID();
        var target = UUID.randomUUID();
        var reports = new ArrayList<MagicHitFeedback.Report<Object>>();
        var bolt = SpellCatalogue.byId("fire_bolt");
        feedback.record(caster, dimension, bolt, 0, target, 4, 3, 2);
        feedback.record(caster, dimension, bolt, 0, target, 6, 2, 0);
        feedback.flush(6, (ignored, report) -> reports.add(report));
        equal(0, reports.size());
        feedback.flush(7, (ignored, report) -> reports.add(report));
        var single = reports.removeFirst();
        equal(target, single.singleTarget());
        equal(MagicHitFeedback.NO_STAGE, single.stageIndex());
        equal("2.5", MagicHitFeedback.hearts(single.health()));
        equal("1", MagicHitFeedback.hearts(single.absorption()));
        equal("<0.1", MagicHitFeedback.hearts(0.04));
        equal("盾".repeat(23) + "…", MagicHitFeedback.shortName("盾".repeat(30) + "\nextra"));

        feedback.record(caster, dimension, bolt, 0, target, 8, 2, 0);
        feedback.record(caster, dimension, bolt, 0, UUID.randomUUID(), 8, 2, 0);
        feedback.flush(11, (ignored, report) -> reports.add(report));
        var group = reports.removeFirst();
        equal(2, group.targets());
        equal(null, group.singleTarget());
        equal("2", MagicHitFeedback.hearts(group.health()));

        var ritual = SpellCatalogue.byId("astral_annihilation");
        feedback.record(caster, dimension, ritual, 2, target, 12, 4, 1);
        feedback.record(caster, dimension, ritual, 2, target, 14, 1, 0);
        feedback.flush(15, (ignored, report) -> reports.add(report));
        equal(3, reports.removeFirst().stageNumber());
        feedback.record(caster, dimension, ritual, 2, target, 16, 2, 0);
        feedback.record(caster, dimension, ritual, 3, target, 17, 2, 0);
        feedback.record(caster, dimension, ritual, 2, target, 18, 2, 0);
        feedback.flush(19, (ignored, report) -> reports.add(report));
        var acrossStages = reports.removeFirst();
        equal(ritual, acrossStages.spell());
        equal(MagicHitFeedback.NO_STAGE, acrossStages.stageIndex());
        equal(6.0, acrossStages.health());
        equal(MagicReaction.CONDUCTION, MagicReaction.resolve(MagicSchool.LIGHTNING, true, 0, false, false));
        equal(MagicReaction.NONE, MagicReaction.resolve(MagicSchool.ICE, true, 80, false, false));
        equal(MagicReaction.SHATTER, MagicReaction.resolve(MagicSchool.ICE, false, 81, true, false));
        equal(MagicReaction.NONE, MagicReaction.resolve(MagicSchool.SHADOW, true, 140, false, true));
        equal(MagicReaction.ECLIPSE, MagicReaction.resolve(MagicSchool.SHADOW, false, 0, true, false));
        equal(MagicReaction.NONE, MagicReaction.resolve(MagicSchool.FIRE, true, 0, false, false));
        equal(MagicReaction.STEAM, MagicReaction.resolve(MagicSchool.FIRE, true, 0, false, true));
        feedback.record(caster, dimension, ritual, 0, target, 20, 0, 0, MagicReaction.ECLIPSE);
        feedback.record(caster, dimension, ritual, 0, target, 20, 0, 2, MagicReaction.SHATTER);
        feedback.record(caster, dimension, ritual, 0, target, 21, 1, 0, MagicReaction.SHATTER);
        feedback.flush(24, (ignored, report) -> reports.add(report));
        equal(List.of(MagicReaction.SHATTER), reports.removeFirst().reactions());

        feedback.record(caster, dimension, SpellCatalogue.byId("ice_channel"), 0, target, 30, 3, 2);
        feedback.record(UUID.randomUUID(), dimension, bolt, 0, target, 30, 1, 0);
        feedback.deferForChannelNotice(caster, 31);
        feedback.flush(33, (ignored, report) -> reports.add(report));
        equal(1, reports.size());
        equal(bolt, reports.removeFirst().spell());
        feedback.flush(46, (ignored, report) -> reports.add(report));
        equal(0, reports.size());
        feedback.flush(47, (ignored, report) -> reports.add(report));
        equal(1, reports.size());
        var held = reports.removeFirst();
        equal(3.0, held.health());
        equal(2.0, held.absorption());
        equal(target, held.singleTarget());
    }

    private static void impactSounds() {
        var impacts = new MagicSound.Impacts<Object, String>();
        var gate = new MagicSound.ImpactGate();
        var ritual = SpellCatalogue.byId("astral_annihilation");
        var dimension = new Object();
        var played = new ArrayList<String>();
        MagicSound.Playback<Object, String> play = (world, point, cue) -> {
            equal(dimension, world);
            played.add(point + ":" + cue.event());
        };
        impacts.record(gate, 0, dimension, "miss", ritual, MagicMechanic.MARK, 0, 0);
        impacts.flush(0, play);
        equal(List.of(), played);
        impacts.record(gate, 1, dimension, "ward", ritual, MagicMechanic.MARK, 0, 4);
        impacts.flush(1, play);
        equal(List.of("ward:minecraft:item.shield.block"), played);
        impacts.record(gate, 2, dimension, "absorbed repeat", ritual, MagicMechanic.MARK, 0, 4);
        impacts.flush(2, play);
        equal(1, played.size());
        impacts.record(gate, 3, dimension, "health", ritual, MagicMechanic.MARK, 4, 0);
        impacts.flush(3, play);
        equal(List.of("ward:minecraft:item.shield.block", "health:" + MagicSound.RITUAL_IMPACT.event()), played);
        played.clear();
        gate = new MagicSound.ImpactGate();
        impacts.record(gate, 13, dimension, "ward", ritual, MagicMechanic.METEOR, 0, 80);
        impacts.record(gate, 13, dimension, "contact", ritual, MagicMechanic.METEOR, 8, 0);
        impacts.record(gate, 13, dimension, "other", ritual, MagicMechanic.METEOR, 5, 0);
        impacts.flush(13, play);
        equal(List.of("contact:minecraft:entity.generic.explode", "contact:" + MagicSound.RITUAL_IMPACT.event()), played);
        impacts.record(gate, 25, dimension, "later", ritual, MagicMechanic.BEAM, 4, 0);
        impacts.flush(25, play);
        equal(3, played.size());
        played.clear();
        for (int i = 0; i < 20; i++)
            impacts.record(new MagicSound.ImpactGate(), 26, dimension, "crowd", ritual, MagicMechanic.BEAM, 4, 0);
        impacts.flush(26, play);
        equal(8, played.size());
        impacts.flush(27, play);
        equal(8, played.size());
        equal(14L, SpellCatalogue.all().stream().map(spell -> MagicSound.release(spell).event()).distinct().count());
    }

    private static void learnAndSelection() {
        MagicState state = new MagicState();
        UUID player = UUID.randomUUID();
        equal(MagicState.Reason.UNKNOWN_SPELL, state.learn(player, "bogus").reason());
        equal(0, state.playerCount());
        equal(MagicState.Reason.INVALID_PLAYER, state.learn(null, "fire_bolt").reason());
        equal(MagicState.Reason.NOT_LEARNED, state.tryCast(player, "fire_bolt", 0).reason());
        truth(state.learn(player, "fire_bolt").accepted());
        equal("fire_bolt", state.selected(player));
        equal(MagicState.Reason.ALREADY_KNOWN, state.learn(player, "fire_bolt").reason());
        truth(state.learn(player, "ice_beam").accepted());
        truth(state.learn(player, "lightning_chain").accepted());
        equal(MagicState.Reason.MAX_LEARNED, state.learn(player, "water_bolt").reason());
        equal(List.of("fire_bolt", "ice_beam", "lightning_chain"), state.learned(player));
        truth(!state.selectSlot(player, -1));
        truth(!state.selectSlot(player, 3));
        truth(state.selectSlot(player, 2));
        equal("lightning_chain", state.selected(player));
        truth(state.forget(player, 1));
        equal(1, state.snapshot(player, 0).selectedSlot());
        equal("lightning_chain", state.selected(player));
        truth(state.learn(player, "water_bolt").accepted());
        truth(!state.forget(player, 3));
        fails(() -> state.learned(player).clear());
        fails(() -> state.snapshot(player, 0).learned().clear());
        List<String> oldSnapshot = state.snapshot(player, 0).learned();
        state.forget(player, 0);
        equal(3, oldSnapshot.size());
    }

    private static void manaAndTime() {
        MagicState state = new MagicState();
        UUID player = UUID.randomUUID();
        state.learn(player, "fire_bolt");
        state.learn(player, "water_bolt");
        SpellDefinition bolt = SpellCatalogue.byId("fire_bolt");
        equal(100, state.mana(player, 0));
        equal(MagicState.Reason.CAST_READY, state.tryCast(player, bolt.id(), 0).reason());
        equal(100 - bolt.manaCost(), state.mana(player, 0));
        equal(MagicState.Reason.DUPLICATE_TICK, state.tryCast(player, "water_bolt", 0).reason());
        equal(MagicState.Reason.COOLDOWN, state.tryCast(player, bolt.id(), 1).reason());
        equal((long) bolt.cooldownTicks() - 1, state.cooldownRemaining(player, bolt.id(), 1));
        equal(100 - bolt.manaCost(), state.mana(player, 79));
        equal(101 - bolt.manaCost(), state.mana(player, 80));
        equal(102 - bolt.manaCost(), state.mana(player, 100));
        equal(102 - bolt.manaCost(), state.mana(player, 80));
        equal(MagicState.Reason.CLOCK_REWIND, state.tryCast(player, "water_bolt", 80).reason());
        equal(0, state.restoreMana(player, 30, 80));
        equal(18, state.restoreMana(player, Integer.MAX_VALUE, 100));
        equal(0, state.restoreMana(player, 1, 100));
        truth(state.tryCast(player, bolt.id(), 101).accepted());
        equal(80, state.mana(player, 101));
        equal(20, state.restoreMana(player, 30, 101));
        for (int index = 0; index < 20; index++) truth(state.increaseMaxMana(player, 102));
        equal(300, state.maxMana(player));
        equal(300, state.mana(player, 102));
        truth(!state.increaseMaxMana(player, 102));
        truth(!state.increaseMaxMana(player, 101));
        equal(0, state.restoreMana(null, 30, 102));
        equal(0, state.restoreMana(player, -1, 102));

        MagicState high = new MagicState();
        high.learn(player, "apocalypse_lotus");
        equal(MagicState.Reason.NO_MANA, high.beginCast(player, "apocalypse_lotus", 0).reason());
        equal(100, high.mana(player, 0));
        for (int index = 0; index < 6; index++) truth(high.increaseMaxMana(player, 0));
        truth(high.beginCast(player, "apocalypse_lotus", 0).accepted());
        equal(0, high.mana(player, 0));
        equal(MagicState.Reason.ALREADY_CASTING, high.tryCast(player, "apocalypse_lotus", 1).reason());

        MagicState extreme = new MagicState();
        extreme.learn(player, "fire_bolt");
        truth(extreme.tryCast(player, "fire_bolt", Long.MAX_VALUE - 1).accepted());
        equal(1L, extreme.cooldownRemaining(player, "fire_bolt", Long.MAX_VALUE - 1));
        equal(0L, extreme.cooldownRemaining(player, "fire_bolt", Long.MAX_VALUE));
        equal(80, extreme.mana(player, Long.MAX_VALUE));
    }

    private static void paidChannelAndCancellation() {
        MagicState state = new MagicState();
        UUID player = UUID.randomUUID();
        state.learn(player, "fire_bolt");
        state.learn(player, "water_bolt");
        MagicState.CastResult started = state.beginCast(player, "fire_bolt", 10);
        equal(MagicState.Reason.CAST_STARTED, started.reason());
        truth(started.token() != null);
        equal(80, state.mana(player, 10));
        equal(MagicState.Reason.NOT_READY, state.completeCast(player, started.token(), started.token().readyAt() - 1).reason());
        equal(MagicState.Reason.ALREADY_CASTING, state.beginCast(player, "water_bolt", 15).reason());
        truth(state.completeCast(player, started.token(), started.token().readyAt()).accepted());
        equal(MagicState.Reason.CANCELLED, state.completeCast(player, started.token(), 20).reason());
        equal(80, state.mana(player, 20));
        MagicState.CastResult second = state.beginCast(player, "water_bolt", 21);
        truth(second.accepted());
        state.cancel(player);
        equal(60, state.mana(player, 21));
        equal(MagicState.Reason.CANCELLED, state.completeCast(player, second.token(), 100).reason());
        truth(state.cooldownRemaining(player, "water_bolt", 21) > 0);
        MagicState.CastResult third = state.beginCast(player, "fire_bolt", 100);
        truth(third.accepted());
        equal(MagicState.Reason.INELIGIBLE, state.beginCast(player, "water_bolt", 101, false).reason());
        equal(MagicState.Reason.CANCELLED, state.completeCast(player, third.token(), 150).reason());
        truth(state.beginCast(player, "water_bolt", 200).accepted());
        MagicState.CastToken pending = state.beginCast(player, "fire_bolt", 201).token();
        state.forget(player, 1);
        equal(MagicState.Reason.CANCELLED, state.completeCast(player, 220).reason());
        truth(pending != null); // rejected attempts report the current token, which remains bounded.
        state.resetAll();
        equal(List.of(), state.learned(player));
        equal(100, state.mana(player, 300));
        equal(MagicState.Reason.CANCELLED, state.completeCast(player, third.token(), 300).reason());
    }

    private static void channelProgress() {
        int count = 0;
        truth(!MagicChannelProgress.paymentDue(0));
        for (var spell : SpellCatalogue.all()) {
            truth(MagicChannelProgress.at(spell, -1, 1) == null);
            truth(MagicChannelProgress.at(spell, spell.mechanics().size(), 1) == null);
            for (int i = 0; i < spell.mechanics().size(); i++) {
                if (spell.mechanics().get(i) != MagicMechanic.CHANNEL) {
                    truth(MagicChannelProgress.at(spell, i, 1) == null);
                    continue;
                }
                count++;
                int duration = spell.superTier() ? 50 : 40;
                int cost = spell.superTier() ? 10 : 8;
                truth(MagicChannelProgress.at(spell, i, 0) == null);
                truth(MagicChannelProgress.at(spell, i, duration + 1) == null);
                int paid = 0;
                for (int age = 1; age <= duration; age++) {
                    var progress = MagicChannelProgress.at(spell, i, age);
                    equal(duration, progress.totalTicks());
                    equal(duration - age + 1, progress.remainingTicks());
                    equal(cost, progress.cost());
                    if (MagicChannelProgress.paymentDue(age)) paid += progress.cost();
                    equal(age / 10 * cost, paid);
                }
                equal(spell.superTier() ? 50 : 32, paid);
            }
        }
        equal(16, count);
        var charge = new NativeHud.Magic("", "", "", "", 10, 100, 0, List.of(), 30, 40, 0, -1);
        var channel = new NativeHud.Magic("", "", "", "", 10, 100, 0, List.of(), 30, 40, -1, 0);
        equal(0.25, charge.castProgress());
        equal(0.75, channel.castProgress());
        equal(0, channel.activeSlot());

        // Local timers are keyed by cast and stage. A ritual preview, other cast or
        // removed phase cannot restart, clear, or extend the active channel.
        var timer = new MagicChannelProgress.Timer();
        var ice = SpellCatalogue.byId("ice_channel");
        var ritual = SpellCatalogue.byId("black_hole_requiem");
        timer.update(256 + 224, ice, 1, 10);
        timer.update(256 + 240, ice, 1, 10);
        timer.update(256 + 1, ice, 0, 10);
        truth(timer.current(10) == null);
        timer.update(256 + 1, ice, 1, 10);
        equal(40, timer.current(10).remainingTicks());
        timer.update(256 + 1, ice, 9, 18);
        timer.remove(256 + 224);
        timer.removeRun(512);
        equal(1, timer.current(49).remainingTicks());
        truth(timer.current(50) == null);
        timer.update(512 + 1, ritual, 1, 100);
        truth(timer.current(100) == null);
        timer.update(512 + 2, ritual, 1, 150);
        timer.update(512 + 225, ritual, 1, 152);
        timer.update(256 + 1, ice, 21, 152);
        equal(48, timer.current(152).remainingTicks());
        timer.removeRun(512);
        truth(timer.current(153) == null);
        timer.update(768 + 1, ice, 20, 200);
        timer.remove(768 + 1);
        truth(timer.current(200) == null);
        timer.update(1024 + 1, ice, 20, 250);
        timer.clear();
        truth(timer.current(250) == null);
        timer.update(1280 + 1, ice, 20, 300);
        truth(timer.current(299) == null);
    }

    private static void secondaryCostsAndAcceleration() {
        MagicState state = new MagicState();
        UUID player = UUID.randomUUID();
        UUID victim = UUID.randomUUID();
        state.learn(player, "fire_bolt");
        truth(!state.spendMana(victim, 1, 0));
        truth(!state.spendMana(player, -1, 0));
        truth(!state.spendMana(player, 101, 0));
        equal(100, state.mana(player, 0));
        truth(state.spendMana(player, 10, 0));
        equal(90, state.mana(player, 0));
        equal(90, state.mana(player, 79));
        equal(91, state.mana(player, 80));
        truth(!state.spendMana(player, 1, 79));
        equal(91, state.mana(player, 80));
        equal(100, state.drainMana(victim, Integer.MAX_VALUE, 0));
        equal(0, state.mana(victim, 0));
        equal(0, state.drainMana(victim, 1, 0));
        equal(0, state.drainMana(null, 1, 0));
        equal(1, state.mana(victim, 80));
        equal(0, state.drainMana(victim, 1, 79));
        truth(state.tryCast(player, "fire_bolt", 81).accepted());
        state.accelerateCooldowns(player, Integer.MAX_VALUE, 81);
        equal(0L, state.cooldownRemaining(player, "fire_bolt", 81));
        equal(MagicState.Reason.DUPLICATE_TICK, state.tryCast(player, "fire_bolt", 81).reason());
        truth(state.tryCast(player, "fire_bolt", 82).accepted());
        long previous = state.cooldownRemaining(player, "fire_bolt", 82);
        state.accelerateCooldowns(player, 5, 81);
        equal(previous, state.cooldownRemaining(player, "fire_bolt", 82));
        state.accelerateCooldowns(player, 5, 82);
        equal(previous - 5, state.cooldownRemaining(player, "fire_bolt", 82));
    }

    private static void allSpellsAreCastable() {
        for (SpellDefinition spell : SpellCatalogue.all()) {
            MagicState state = new MagicState();
            UUID player = UUID.randomUUID();
            truth(state.learn(player, spell.id()).accepted());
            for (int count = 0; count < 20; count++) state.increaseMaxMana(player, 0);
            MagicState.CastResult cast = state.beginCast(player, spell.id(), 0);
            truth(cast.accepted());
            equal(spell, cast.spell());
            equal(300 - spell.manaCost(), state.mana(player, 0));
            equal((long) spell.castTicks(), cast.token().readyAt());
            truth(state.completeCast(player, cast.token(), cast.token().readyAt()).accepted());
            equal(MagicState.Reason.CANCELLED, state.completeCast(player, cast.token(), cast.token().readyAt()).reason());
        }
    }

    private static void capacityAndConcurrency() throws Exception {
        MagicState state = new MagicState();
        for (int index = 0; index < MagicState.MAX_PLAYERS; index++) truth(state.learn(new UUID(0, index), "fire_bolt").accepted());
        equal(MagicState.MAX_PLAYERS, state.playerCount());
        equal(MagicState.Reason.LIMIT_REACHED, state.learn(new UUID(1, 1), "fire_bolt").reason());
        state.remove(new UUID(0, 0));
        truth(state.learn(new UUID(1, 1), "fire_bolt").accepted());
        state.clearSession();
        equal(0, state.playerCount());

        UUID shared = UUID.randomUUID();
        try (var executor = Executors.newFixedThreadPool(8)) {
            List<Callable<Boolean>> learns = new ArrayList<>();
            for (SpellDefinition spell : SpellCatalogue.all()) learns.add(() -> state.learn(shared, spell.id()).accepted());
            long succeeded = 0;
            for (var future : executor.invokeAll(learns)) if (future.get()) succeeded++;
            equal(3L, succeeded);
            equal(3, state.learned(shared).size());
            String selected = state.selected(shared);
            for (int index = 0; index < 20; index++) state.increaseMaxMana(shared, 0);
            List<Callable<Boolean>> casts = new ArrayList<>();
            for (int index = 0; index < 100; index++) casts.add(() -> state.tryCast(shared, selected, 0).accepted());
            long authorized = 0;
            for (var future : executor.invokeAll(casts)) if (future.get()) authorized++;
            equal(1L, authorized);
            equal(300 - SpellCatalogue.byId(selected).manaCost(), state.mana(shared, 0));
        }
    }

    private static void savesAndRestore() {
        MagicState original = new MagicState();
        UUID player = UUID.randomUUID();
        original.learn(player, "fire_bolt");
        original.learn(player, "ice_beam");
        original.learn(player, "lightning_chain");
        original.selectSlot(player, 2);
        for (int index = 0; index < 10; index++) original.increaseMaxMana(player, 0);
        MagicState.CastResult cast = original.beginCast(player, "fire_bolt", 0);
        original.cancel(player);
        MagicState.SavedPlayer saved = original.exportPlayer(player, 1);
        equal(List.of("fire_bolt", "ice_beam", "lightning_chain"), saved.learned());
        equal(2, saved.selectedSlot());
        equal(180, saved.mana());
        equal(200, saved.maxMana());
        equal(27L, saved.cooldownRemaining().get("fire_bolt"));
        fails(() -> saved.learned().clear());
        fails(() -> saved.cooldownRemaining().clear());
        MagicState.SavedPlayer exploration = saved.withoutManaGrowth();
        equal(100, exploration.maxMana());
        equal(100, exploration.mana());
        equal(saved.learned(), exploration.learned());
        equal(saved.selectedSlot(), exploration.selectedSlot());
        equal(saved.cooldownRemaining(), exploration.cooldownRemaining());
        equal(200, saved.maxMana());
        MagicState.SavedPlayer spent = new MagicState.SavedPlayer(saved.learned(), 2, 63, 200, saved.cooldownRemaining()).withoutManaGrowth();
        equal(63, spent.mana());
        equal(100, spent.maxMana());
        equal(spent, spent.withoutManaGrowth());
        MagicState explorationState = new MagicState();
        truth(explorationState.restorePlayer(player, spent, 1));
        equal(63, explorationState.mana(player, 1));
        equal(100, explorationState.maxMana(player));
        equal(27L, explorationState.cooldownRemaining(player, "fire_bolt", 1));
        truth(!original.restorePlayer(player, saved, 100));
        MagicState restored = new MagicState();
        truth(restored.restorePlayer(player, saved, 100));
        equal(original.learned(player), restored.learned(player));
        equal("lightning_chain", restored.selected(player));
        equal(180, restored.mana(player, 100));
        equal(200, restored.maxMana(player));
        equal(27L, restored.cooldownRemaining(player, "fire_bolt", 100));
        equal(MagicState.Reason.COOLDOWN, restored.tryCast(player, "fire_bolt", 100).reason());
        equal(MagicState.Reason.CANCELLED, restored.completeCast(player, cast.token(), 100).reason());
        truth(restored.tryCast(player, "fire_bolt", 127).accepted());
        truth(restored.forget(player, 0));
        MagicState.SavedPlayer forgottenCooldown = restored.exportPlayer(player, 128);
        truth(forgottenCooldown.cooldownRemaining().containsKey("fire_bolt"));
        restored.remove(player);
        truth(restored.restorePlayer(player, forgottenCooldown, 200));
        truth(restored.learn(player, "fire_bolt").accepted());
        equal(MagicState.Reason.COOLDOWN, restored.tryCast(player, "fire_bolt", 200).reason());
        equal(Map.of(), original.exportPlayer(player, 1000).cooldownRemaining());
        equal(100, original.exportPlayer(UUID.randomUUID(), 1000).mana());

        List<MagicState.SavedPlayer> invalid = List.of(
            new MagicState.SavedPlayer(List.of("fire_bolt", "ice_bolt", "water_bolt", "light_bolt"), 0, 100, 100, Map.of()),
            new MagicState.SavedPlayer(List.of("not_a_spell"), 0, 100, 100, Map.of()),
            new MagicState.SavedPlayer(List.of(" FIRE_BOLT "), 0, 100, 100, Map.of()),
            new MagicState.SavedPlayer(List.of("fire_bolt", "fire_bolt"), 0, 100, 100, Map.of()),
            new MagicState.SavedPlayer(List.of("fire_bolt"), 1, 100, 100, Map.of()),
            new MagicState.SavedPlayer(List.of(), 1, 100, 100, Map.of()),
            new MagicState.SavedPlayer(List.of("fire_bolt"), -1, 100, 100, Map.of()),
            new MagicState.SavedPlayer(List.of("fire_bolt"), 0, -1, 100, Map.of()),
            new MagicState.SavedPlayer(List.of("fire_bolt"), 0, 101, 100, Map.of()),
            new MagicState.SavedPlayer(List.of("fire_bolt"), 0, 50, 90, Map.of()),
            new MagicState.SavedPlayer(List.of("fire_bolt"), 0, 50, 310, Map.of()),
            new MagicState.SavedPlayer(List.of("fire_bolt"), 0, 50, 101, Map.of()),
            new MagicState.SavedPlayer(List.of("fire_bolt"), 0, 50, 100, Map.of("not_a_spell", 1L)),
            new MagicState.SavedPlayer(List.of("fire_bolt"), 0, 50, 100, Map.of("fire_bolt", -1L)),
            new MagicState.SavedPlayer(List.of("fire_bolt"), 0, 50, 100, Map.of("fire_bolt", 29L))
        );
        MagicState empty = new MagicState();
        for (MagicState.SavedPlayer malformed : invalid) {
            truth(!empty.restorePlayer(player, malformed, 0));
            equal(0, empty.playerCount());
        }
        truth(!empty.restorePlayer(null, saved, 0));
        truth(!empty.restorePlayer(player, null, 0));
        truth(!empty.restorePlayer(player, saved, -1));
        for (int index = 0; index < MagicState.MAX_PLAYERS; index++) truth(empty.restorePlayer(new UUID(0, index), saved, 0));
        truth(!empty.restorePlayer(new UUID(1, 0), saved, 0));
        equal(MagicState.MAX_PLAYERS, empty.playerCount());
    }

    private static void truth(boolean value) {
        assertions++;
        if (!value) throw new AssertionError("Magic assertion failed at " + assertions);
    }
    private static void equal(Object expected, Object actual) {
        assertions++;
        if (!java.util.Objects.equals(expected, actual)) throw new AssertionError("Expected " + expected + " but got " + actual);
    }
    private static void near(double expected, double actual) {
        assertions++;
        if (Math.abs(expected - actual) > 1e-10) throw new AssertionError("Expected " + expected + " but got " + actual);
    }
    private static void fails(Runnable task) {
        assertions++;
        try { task.run(); } catch (IllegalArgumentException | UnsupportedOperationException expected) { return; }
        throw new AssertionError("Expected rejection");
    }
    private static final class Rolls implements RandomGenerator {
        private final int[] values;
        private int index;
        Rolls(int... values) { this.values = values; }
        @Override public long nextLong() { throw new AssertionError("Unexpected random primitive"); }
        @Override public int nextInt(int bound) {
            if (index == values.length) throw new AssertionError("Unexpected reroll");
            int value = values[index++];
            if (value < 0 || value >= bound) throw new AssertionError("Out of range random fixture");
            return value;
        }
    }
}

package com.teamlifebind.common;

import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** A compact tooltip and a complete chat reference from the same spell definition. */
public final class SpellBookText {
    private static final int LINE_COLUMNS = 44;

    public enum Tone { STATS, DETAIL, RITUAL, INSTRUCTION }
    public record Line(String text, Tone tone) { }
    public record Strike(MagicMechanic mechanic, double healthPoints) { }
    @FunctionalInterface public interface Localize { String text(String key, Object... arguments); }

    private SpellBookText() { }

    public static List<Line> lore(SpellDefinition spell, Localize language) {
        List<Line> result = new ArrayList<>();
        append(result, Tone.STATS, language.text("magic.book.stats", spell.tier(), spell.manaCost(), spell.cooldownTicks() / 20.0));
        append(result, Tone.STATS, language.text("magic.book.cast", spell.castTicks() / 20.0, spell.range()));
        append(result, Tone.STATS, damageHeadline(spell, language));
        if (spell.superTier()) append(result, Tone.RITUAL, stages(spell, language));
        append(result, Tone.DETAIL, language.text("magic.book.description", spell.zhSummary(), spell.enSummary()));
        SpellBehaviour.Plan plan = spell.behaviour();
        String effects = String.join(" · ", plan.rules().stream().flatMap(rule -> rule.actions().stream()).distinct()
            .map(action -> language.text("magic.spell.name", action.zh(), action.en())).toList());
        append(result, Tone.DETAIL, language.text("magic.book.effects", effects));
        append(result, Tone.INSTRUCTION, language.text("magic.book.learn_short"));
        append(result, Tone.INSTRUCTION, language.text("magic.book.inspect", spell.id()));
        return List.copyOf(result);
    }

    public static List<String> reference(SpellDefinition spell, Localize language) {
        List<String> result = new ArrayList<>();
        result.add(language.text("magic.spell.name", spell.zhName(), spell.enName()) + "  ·  "
            + language.text("magic.book.stats", spell.tier(), spell.manaCost(), spell.cooldownTicks() / 20.0));
        result.add(language.text("magic.book.cast", spell.castTicks() / 20.0, spell.range()));
        result.add(language.text("magic.book.damage_outline"));
        for (int i = 0; i < spell.mechanics().size(); i++) {
            MagicMechanic mechanic = spell.mechanics().get(i);
            String stage = spell.superTier() ? (i + 1) + "/" + spell.mechanics().size() + "  ·  " : "";
            result.add(stage + mechanicName(mechanic, language) + "  ·  " + damageDetail(spell, i, language));
        }
        result.add(language.text("magic.book.description", spell.zhDescription(), spell.enDescription()));
        if (spell.behaviour().hasAction(SpellBehaviour.Action.SILENCE)) result.add(language.text("magic.book.native.silence_mob"));
        if (spell.behaviour().hasAction(SpellBehaviour.Action.BURN_MANA)) result.add(language.text("magic.book.native.mana_burn_mob"));
        return List.copyOf(result);
    }

    private static String stages(SpellDefinition spell, Localize language) {
        String order = String.join(" → ", spell.mechanics().stream()
            .map(mechanic -> mechanicName(mechanic, language)).toList());
        return language.text("magic.book.stages", order);
    }

    public static Strike strongestStrike(SpellDefinition spell) {
        int strongest = 0;
        double points = singleStrike(spell, 0);
        for (int i = 1; i < spell.mechanics().size(); i++) {
            double candidate = singleStrike(spell, i);
            if (candidate > points) {
                points = candidate;
                strongest = i;
            }
        }
        return new Strike(spell.mechanics().get(strongest), points);
    }

    private static String damageHeadline(SpellDefinition spell, Localize language) {
        Strike strike = strongestStrike(spell);
        return language.text(spell.superTier() ? "magic.book.damage_peak" : "magic.book.damage_hit",
            MagicHitFeedback.hearts(strike.healthPoints()), mechanicName(strike.mechanic(), language));
    }

    private static double singleStrike(SpellDefinition spell, int stage) {
        MagicMechanic mechanic = spell.mechanics().get(stage);
        double scale = switch (mechanic) {
            case DRAIN -> mechanic.damageScale() / drainPulses(spell, stage);
            case ECHO -> spell.superTier() ? mechanic.damageScale() : MagicMechanic.ECHO_FIRST_HIT;
            default -> mechanic.damageScale();
        };
        return spell.damage() * scale;
    }

    private static int drainPulses(SpellDefinition spell, int stage) {
        return spell.superTier() ? MagicMechanic.drainPulses(spell.behaviour().stages().get(stage).durationTicks()) : 1;
    }

    private static String damageDetail(SpellDefinition spell, int stage, Localize language) {
        MagicMechanic mechanic = spell.mechanics().get(stage);
        String hearts = MagicHitFeedback.hearts(singleStrike(spell, stage));
        return switch (mechanic) {
            case CHAIN -> language.text("magic.book.damage_chain", hearts, MagicHitFeedback.points(MagicMechanic.CHAIN_FALLOFF * 100));
            case METEOR -> language.text("magic.book.damage_meteor", hearts, MagicMechanic.METEOR_LANDING_TICK / 20.0);
            case MINE -> language.text("magic.book.damage_trap", hearts);
            case BLINK -> language.text("magic.book.damage_blink", hearts);
            case SHIELD -> language.text("magic.book.damage_counter", hearts, mechanic.hitInterval() / 20.0);
            case MARK -> language.text("magic.book.damage_mark", hearts, MagicMechanic.MARK_DETONATION_TICK / 20.0,
                MagicHitFeedback.hearts(spell.damage() * MagicMechanic.MARK_SPLASH));
            case DRAIN -> spell.superTier() ? language.text("magic.book.damage_drain", hearts, drainPulses(spell, stage),
                MagicMechanic.DRAIN_PULSE_INTERVAL / 20.0) : language.text("magic.book.damage_once", hearts);
            case ECHO -> {
                String pulses = language.text("magic.book.damage_echo_pulse", MagicHitFeedback.hearts(spell.damage() * mechanic.damageScale()),
                    MagicMechanic.ECHO_PULSES, MagicMechanic.ECHO_PULSE_INTERVAL / 20.0);
                yield spell.superTier() ? pulses : language.text("magic.book.damage_echo_first", hearts, pulses);
            }
            case ORBIT, VORTEX, WALL, SUMMON, CHANNEL, DOMAIN -> language.text("magic.book.damage_repeat", hearts, mechanic.hitInterval() / 20.0);
            default -> language.text("magic.book.damage_once", hearts);
        };
    }

    private static String mechanicName(MagicMechanic mechanic, Localize language) {
        return language.text("magic.spell.name", mechanic.zhName(), mechanic.enName());
    }

    private static void append(List<Line> lines, Tone tone, String text) {
        for (String paragraph : text.lines().toList()) {
            BreakIterator boundaries = BreakIterator.getLineInstance(Locale.ROOT);
            boundaries.setText(paragraph);
            int start = 0;
            while (start < paragraph.length()) {
                int end = start, width = 0;
                while (end < paragraph.length()) {
                    int point = paragraph.codePointAt(end);
                    int columns = point < 0x2E80 ? 1 : 2;
                    if (width + columns > LINE_COLUMNS) break;
                    width += columns;
                    end += Character.charCount(point);
                }
                if (end < paragraph.length() && !boundaries.isBoundary(end)) {
                    int boundary = boundaries.preceding(end);
                    if (boundary > start) end = boundary;
                }
                String line = paragraph.substring(start, end).strip();
                if (!line.isEmpty()) lines.add(new Line(line, tone));
                start = end;
                while (start < paragraph.length() && Character.isWhitespace(paragraph.codePointAt(start))) {
                    start += Character.charCount(paragraph.codePointAt(start));
                }
            }
        }
    }
}

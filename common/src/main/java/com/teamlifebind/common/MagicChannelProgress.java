package com.teamlifebind.common;

/** Channel age starts at 1 when this stage opens, independently of the original chant. */
public record MagicChannelProgress(SpellDefinition spell, int stage, int age) {
    public static final int DEFAULT_DURATION = 40;
    public static final int PAYMENT_INTERVAL = 10;
    public static final double MAX_DISTANCE_SQUARED = 3.0 * 3.0;

    public static int cost(SpellDefinition spell) { return 2 + spell.tier(); }

    public static boolean paymentDue(int age) {
        return age > 0 && age % PAYMENT_INTERVAL == 0;
    }

    public static boolean isChannel(SpellDefinition spell, int stage) {
        return stage >= 0 && stage < spell.mechanics().size()
            && spell.mechanics().get(stage) == MagicMechanic.CHANNEL;
    }

    public static int duration(SpellDefinition spell, int stage) {
        var stages = spell.behaviour().stages();
        return stages.isEmpty() ? DEFAULT_DURATION : stages.get(stage).durationTicks();
    }

    /** Zero-age, upcoming and expired stages must not produce an active timer. */
    public static MagicChannelProgress at(SpellDefinition spell, int stage, int age) {
        if (!isChannel(spell, stage) || age < 1 || age > duration(spell, stage)) return null;
        return new MagicChannelProgress(spell, stage, age);
    }

    /** Client countdown from the local caster's stage updates. Independent of renderer slots and frame rate. */
    public static final class Timer {
        private MagicChannelProgress sample;
        private long sceneId, receivedTick;

        public void update(long id, SpellDefinition spell, int age, long tick) {
            // Travel scenes use stage + 1 in the low byte. Ring, preview and impact IDs must not reset the timer.
            int stage = (int) (id & 255) - 1;
            MagicChannelProgress next = at(spell, stage, age);
            if (next == null || (sample != null && id < sceneId)) return;
            sample = next;
            sceneId = id;
            receivedTick = tick;
        }

        public MagicChannelProgress current(long tick) {
            if (sample == null) return null;
            long elapsed = tick - receivedTick;
            if (elapsed < 0 || elapsed >= sample.remainingTicks()) {
                clear();
                return null;
            }
            return new MagicChannelProgress(sample.spell(), sample.stage(), sample.age() + (int) elapsed);
        }

        public void remove(long id) { if (id == sceneId) clear(); }
        public void removeRun(long base) { if ((sceneId >>> 8) == (base >>> 8)) clear(); }
        public void clear() { sample = null; }
    }

    public int totalTicks() { return duration(spell, stage); }
    public int remainingTicks() { return totalTicks() - age + 1; }
    public int cost() { return cost(spell); }
}

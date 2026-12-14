package com.teamlifebind.common;

/**
 * Client cursor for the learned slots. A tick can contain several scroll events, but
 * only its final destination is sent. Mana, cooldowns and casts are never predicted.
 */
public final class MagicSelection {
    private static final int CONFIRM_TICKS = 20;
    private int confirmed;
    private int sent = -1;
    private int queued = -1;
    private int waitTicks;
    private double fraction;

    public int selected() { return queued >= 0 ? queued : sent >= 0 ? sent : confirmed; }

    public void sync(int slot, boolean spellsChanged) {
        if (spellsChanged) clearInput();
        confirmed = slot;
        // A periodic update or an older selection may arrive while the newest one is in flight.
        if (slot == sent) { sent = -1; waitTicks = 0; }
    }

    public void select(int slot, int count) {
        if (slot >= 0 && slot < count && slot != selected()) queued = slot;
    }

    public void scroll(double amount, int count) {
        if (count < 2 || !Double.isFinite(amount) || amount == 0) return;
        if (Math.signum(fraction) != Math.signum(amount)) fraction = 0;
        fraction += amount;
        int steps = (int) fraction;
        fraction -= steps;
        if (steps != 0) select(Math.floorMod(selected() - steps % count, count), count);
    }

    /** Returns -1 when the gesture did not change slots. */
    public int flush() {
        int destination = queued;
        queued = -1;
        if (destination < 0 || destination == selected()) return -1;
        sent = destination;
        waitTicks = CONFIRM_TICKS;
        return destination;
    }

    public void tick(boolean scrollHeld) {
        if (!scrollHeld) fraction = 0;
        if (waitTicks > 0 && --waitTicks == 0) sent = -1;
    }

    public void clearInput() {
        queued = sent = -1;
        waitTicks = 0;
        fraction = 0;
    }
}

package com.teamlifebind.neoforge;

import com.teamlifebind.common.MagicChannelProgress;
import com.teamlifebind.common.MagicHitFeedback;
import com.teamlifebind.common.MagicMechanic;
import com.teamlifebind.common.MagicSelection;
import com.teamlifebind.common.SpellBookText;
import com.teamlifebind.common.SpellCatalogue;
import com.teamlifebind.common.SpellDefinition;
import com.teamlifebind.common.SpellGeometry;
import com.teamlifebind.common.NativeHud;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/** The HUD only displays server state; GUI choices send slot intent, never spell power. */
public final class MagicClientPresentation {
    private static MagicSyncPayload snapshot = new MagicSyncPayload(100, 100, 0, 0, List.of(), List.of());
    private static Consumer<MagicInputPayload> sender = ignored -> {};
    private static Object level, player;
    private static final MagicSelection selection = new MagicSelection();
    private static boolean hadControl;
    private static int elapsed;
    private static float oldPose, castingPose;
    private static long animationAge;
    private static int castTotal;
    private static final MagicChannelProgress.Timer channelTimer = new MagicChannelProgress.Timer();
    private static final int[] cooldownTotals = new int[3];
    private MagicClientPresentation() {}
    public static void receiveScene(MagicScenePayload packet) {
        MagicShaderRenderer.accept(packet);
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.level == null || !packet.caster().equals(client.player.getUUID())
                || !packet.dimension().equals(client.level.dimension().identifier())) return;
        switch (packet.operation()) {
            case MagicScenePayload.CLEAR_CASTER -> channelTimer.clear();
            case MagicScenePayload.REMOVE_RUN -> channelTimer.removeRun(packet.sceneId());
            case MagicScenePayload.REMOVE -> channelTimer.remove(packet.sceneId());
            case MagicScenePayload.UPSERT -> {
                if (packet.phase() == SpellGeometry.Phase.TRAVEL.ordinal() && packet.mechanic() == MagicMechanic.CHANNEL.ordinal())
                    channelTimer.update(packet.sceneId(), SpellCatalogue.byId(packet.spellId()), (int) packet.ageTicks(), client.level.getGameTime());
            }
        }
    }
    public static void receive(MagicSyncPayload value) {
        if (value.learned().size() > 3 || value.learned().size() != value.cooldowns().size() || value.learned().stream().anyMatch(id -> SpellCatalogue.byId(id) == null)) return;
        if (value.selected() < 0 || value.selected() >= Math.max(1, value.learned().size())) return;
        selection.sync(value.selected(), !value.learned().equals(snapshot.learned()));
        int previousCast = Math.max(0, snapshot.castRemaining() - elapsed);
        if (value.castRemaining() == 0) castTotal = 0;
        else if (previousCast == 0 || value.selected() != snapshot.selected() || value.castRemaining() > previousCast + 2) castTotal = value.castRemaining();
        else castTotal = Math.max(castTotal, value.castRemaining());
        for (int slot = 0; slot < 3; slot++) {
            int remaining = slot < value.cooldowns().size() ? value.cooldowns().get(slot) : 0;
            boolean sameSpell = slot < snapshot.learned().size() && slot < value.learned().size()
                && snapshot.learned().get(slot).equals(value.learned().get(slot));
            cooldownTotals[slot] = remaining == 0 ? 0 : sameSpell ? Math.max(cooldownTotals[slot], remaining) : remaining;
        }
        snapshot = value; elapsed = 0;
    }
    public static void tick(Minecraft client, boolean channel, Consumer<MagicInputPayload> send) {
        sender = send;
        if (client.level != level || client.player != player) {
            if (hadControl && channel) send.accept(new MagicInputPayload(0, MagicInputPayload.CANCEL));
            snapshot = new MagicSyncPayload(100, 100, 0, 0, List.of(), List.of()); elapsed = 0;
            selection.sync(0, true);
            channelTimer.clear();
            level = client.level; player = client.player; hadControl = false;
            oldPose = castingPose = 0; animationAge = 0;
            castTotal = 0; java.util.Arrays.fill(cooldownTotals, 0);
        }
        elapsed++;
        // Opening the picker releases the mouse. This keeps the current chant alive
        // without enabling gameplay key bindings over any screen.
        boolean control = channel && (controls(client) || viewingWheel(client));
        if (control) {
            selection.tick(TeamMagicClient.SCROLL.isDown());
            flushSelection();
        } else {
            selection.clearInput();
            if (hadControl && channel) send.accept(new MagicInputPayload(0, MagicInputPayload.CANCEL));
        }
        hadControl = control;
        oldPose = castingPose;
        float desired = control && snapshot.castRemaining() > elapsed ? 1 : 0;
        castingPose += (desired - castingPose) * 0.28F;
        if (castingPose < 0.001F) castingPose = 0;
        animationAge++;
    }
    public static boolean focus(Minecraft client) { return client.player != null && !snapshot.learned().isEmpty(); }
    private static boolean available(Minecraft client) {
        return focus(client) && client.level != null && client.getConnection() != null && client.player.isAlive()
            && !client.player.isSpectator() && client.gui.overlay() == null && client.isWindowActive();
    }
    public static boolean controls(Minecraft client) {
        return client.gui.screen() == null && available(client) && client.mouseHandler.isMouseGrabbed();
    }
    static boolean viewingWheel(Minecraft client) {
        return client.gui.screen() instanceof MagicWheelScreen && available(client);
    }
    private static void flushSelection() {
        int slot = selection.flush();
        if (slot >= 0) sender.accept(new MagicInputPayload(slot, MagicInputPayload.SELECT));
    }
    public static void cast() {
        if (snapshot.learned().isEmpty()) return;
        flushSelection();
        sender.accept(new MagicInputPayload(selected(), MagicInputPayload.CAST));
    }
    public static void select(int slot) {
        selection.select(slot, snapshot.learned().size());
        flushSelection();
    }
    public static void scroll(double direction) { selection.scroll(direction, snapshot.learned().size()); }
    public static int selected() { return selection.selected(); }
    public static boolean shouldTransform(net.minecraft.world.item.ItemStack stack, net.minecraft.world.InteractionHand hand) {
        return hand == net.minecraft.world.InteractionHand.MAIN_HAND && castingPose > 0.001F
            && stack.getItem() instanceof TeamMagicItem item && item.kind() == TeamMagicItem.Kind.GRIMOIRE;
    }
    /** A server-synchronized chant gently raises the held book; no local animation authorizes a cast. */
    public static void transform(PoseStack pose, float partialTick) {
        Minecraft client = Minecraft.getInstance();
        SpellDefinition spell = at(snapshot.selected());
        if (client.player == null || spell == null) return;
        float amount = oldPose + (castingPose - oldPose) * Math.clamp(partialTick, 0, 1);
        double time = (animationAge + partialTick) / 20.0;
        double side = client.player.getMainArm() == net.minecraft.world.entity.HumanoidArm.RIGHT ? 1 : -1;
        SpellGeometry.Motion motion = spell.behaviour().visual().motion();
        double lift = switch (motion) { case RISE -> 0.02 * Math.sin(time * 2); case PULSE -> 0.012 * Math.cos(time * 3); default -> 0.004 * Math.sin(time * 2); };
        double turn = switch (motion) { case SPIN, ORBIT -> Math.sin(time * 2) * 4; case COUNTER_ROTATE -> Math.cos(time * 2) * 4; case FOLD -> Math.sin(time * 3) * 7; default -> Math.sin(time) * 1.5; };
        pose.translate(side * -0.12 * amount, (0.16 + lift) * amount, -0.10 * amount);
        pose.rotateDegrees(Axis.XP, (float) (-16 * amount));
        pose.rotateDegrees(Axis.ZP, (float) (side * turn * amount));
    }
    public static List<String> learned() { return snapshot.learned(); }
    public static SpellDefinition at(int slot) { return slot < 0 || slot >= snapshot.learned().size() ? null : SpellCatalogue.byId(snapshot.learned().get(slot)); }
    public static int cooldown(int slot) { return slot < 0 || slot >= snapshot.cooldowns().size() ? 0 : Math.max(0, snapshot.cooldowns().get(slot) - elapsed); }
    static String name(SpellDefinition spell) { return spell == null ? Component.translatable("magic.teamlifebind.empty_slot").getString() : Component.translatable("spell.teamlifebind." + spell.id()).getString(); }
    public static void renderHud(GuiGraphicsExtractor graphics) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.gui.hud.isHidden() || client.gui.screen() != null && !(client.gui.screen() instanceof com.teamlifebind.clientui.HudEditorScreen)
                || client.gui.overlay() != null || !client.player.isAlive() || client.player.isSpectator()) return;
        com.teamlifebind.clientui.ArchiveHud.magic(graphics, hudModel());
    }

    static NativeHud.Magic hudModel() {
        var slots = new java.util.ArrayList<NativeHud.Slot>(3);
        int progressRemaining = Math.max(0, snapshot.castRemaining() - elapsed);
        int chanting = progressRemaining > 0 ? snapshot.selected() : -1;
        Minecraft client = Minecraft.getInstance();
        var channel = progressRemaining == 0 && client.level != null && client.level == level && client.player == player
            ? channelTimer.current(client.level.getGameTime()) : null;
        int channelSlot = channel == null ? -1 : snapshot.learned().indexOf(channel.spell().id());
        for (int index = 0; index < 3; index++) {
            SpellDefinition spell = at(index);
            int remaining = cooldown(index);
            boolean affordable = spell != null && snapshot.mana() >= spell.manaCost();
            String state = spell == null ? "" : chanting == index ? NativeHudRenderer.text("casting")
                : channelSlot == index ? NativeHudRenderer.text("channeling")
                : remaining > 0 ? NativeHud.seconds(remaining)
                : snapshot.maximum() < spell.manaCost() ? NativeHudRenderer.text("mana_capacity", spell.manaCost())
                : affordable ? NativeHudRenderer.text("ready")
                : NativeHudRenderer.text("mana_missing", (int) Math.ceil(spell.manaCost() - snapshot.mana()));
            String detail = "";
            if (spell != null) {
                var strike = SpellBookText.strongestStrike(spell);
                detail = Component.translatable(spell.superTier() ? "magic.teamlifebind.slot_peak" : "magic.teamlifebind.slot_detail",
                    mechanicName(strike.mechanic()), MagicHitFeedback.hearts(strike.healthPoints()), NativeHud.seconds(spell.castTicks())).getString();
            }
            slots.add(new NativeHud.Slot(name(spell), state, spell == null ? NativeHud.QUIET : TeamMagicRuntime.color(spell.school()),
                spell == null ? 0 : spell.tier(), spell == null ? 0 : spell.manaCost(), remaining,
                Math.max(remaining, cooldownTotals[index]), spell != null, affordable, detail,
                spell != null && spell.mechanics().contains(MagicMechanic.CHANNEL) ? MagicChannelProgress.cost(spell) : 0));
        }
        int progressTotal = castTotal;
        String progressLabel = chanting < 0 ? "" : NativeHudRenderer.text("casting") + " · " + name(at(chanting));
        if (channelSlot >= 0) {
            String label = name(channel.spell());
            if (channel.spell().superTier()) label += " " + (channel.stage() + 1) + "/" + channel.spell().mechanics().size();
            progressLabel = NativeHudRenderer.text("channel_status", label, channel.cost());
            progressRemaining = channel.remainingTicks();
            progressTotal = channel.totalTicks();
        } else if (progressRemaining == 0) {
            var ritual = MagicShaderRenderer.localRitual(Minecraft.getInstance());
            if (ritual != null) {
                progressLabel = NativeHudRenderer.text("ritual_stage", ritual.stageNumber(), ritual.stageCount(),
                    mechanicName(ritual.mechanic()));
                progressRemaining = ritual.remainingTicks();
                progressTotal = ritual.stageTicks();
            }
        }
        return new NativeHud.Magic(NativeHudRenderer.text("mana"),
            NativeHudRenderer.text("mana"), snapshot.learned().isEmpty() ? NativeHudRenderer.text("unlearned_hint")
                : NativeHudRenderer.text("magic_hint", TeamMagicClient.CAST.getTranslatedKeyMessage(),
                    TeamMagicClient.WHEEL.getTranslatedKeyMessage()), progressLabel,
            snapshot.mana(), snapshot.maximum(), selected(), slots,
            progressRemaining, progressTotal, chanting, channelSlot);
    }

    private static Component mechanicName(MagicMechanic mechanic) {
        return Component.translatable("magic.teamlifebind.mechanic." + mechanic.name().toLowerCase(java.util.Locale.ROOT));
    }
}

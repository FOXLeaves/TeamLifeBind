package com.teamlifebind.probe;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.teamlifebind.common.MagicHitFeedback;
import com.teamlifebind.common.MagicState;
import com.teamlifebind.common.MagicProfileStore;
import net.minecraft.world.level.storage.LevelResource;
import com.teamlifebind.fabric.MagicSyncPayload;
import com.teamlifebind.fabric.MagicScenePayload;
import com.teamlifebind.common.SpellCatalogue;
import com.teamlifebind.fabric.MagicInputPayload;
import com.teamlifebind.fabric.TeamLifeBindFabric;
import com.teamlifebind.fabric.TeamMagicController;
import com.teamlifebind.fabric.TeamMagicItem;
import io.netty.channel.ChannelFutureListener;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;

/** Real command tree, controller, menu and Fabric HUD packets in an existing isolated server. */
public final class MagicTestStopProbe implements ModInitializer {
    private static final String MARKER = "TLB_MAGIC_TESTSTOP_PROBE";
    private final List<MagicSyncPayload> hud = new ArrayList<>();
    private final List<MagicScenePayload> scenes = new ArrayList<>();
    private final List<String> overlays = new ArrayList<>();
    private int hitMessages;
    private MinecraftServer server;
    private Object manager;
    private TeamMagicController magic;
    private ServerPlayer player;
    private boolean administrator = true;
    private int waited, assertions;

    @Override public void onInitialize() {
        ServerLifecycleEvents.SERVER_STARTED.register(value -> {
            Path world = value.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
            Path fixture = Path.of("").toAbsolutePath().normalize();
            if (world.equals(fixture.resolve("magic-profile-fixture"))
                    && fixture.getParent() != null && fixture.getParent().getParent() != null
                    && fixture.getParent().getParent().endsWith(Path.of(".tools", "magic-teststop-regression"))) {
                server = value;
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(value -> {
            if (server != null && ++waited == 20) {
                try { run(); } finally { server.halt(false); }
            }
        });
    }

    @SuppressWarnings("unchecked") private void run() {
        List<ServerPlayer> players = null;
        Map<UUID, ServerPlayer> byId = null;
        Path world = server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
        boolean passed = false;
        long oldClock = 0;
        try {
            check(world.equals(Path.of("magic-profile-fixture").toAbsolutePath().normalize()), "isolated fixture path");
            manager = field(TeamLifeBindFabric.class, null, "MANAGER");
            magic = (TeamMagicController) method(manager.getClass(), "magic").invoke(manager);
            oldClock = clock();
            players = (List<ServerPlayer>) field(PlayerList.class, server.getPlayerList(), "players");
            byId = (Map<UUID, ServerPlayer>) field(PlayerList.class, server.getPlayerList(), "playersByUUID");
            check(players.isEmpty(), "fixture has no connected players");
            ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION,
                Identifier.fromNamespaceAndPath("teamlifebind", "lobby_overworld")));
            check(level != null, "existing native lobby loaded");
            player = createPlayer(level);
            players.add(player);
            byId.put(player.getUUID(), player);
            Path persistence = world.resolve(MagicProfileStore.DIRECTORY).resolve(player.getUUID() + ".properties");
            check(!Files.exists(persistence), "fresh fixture player");
            regression();
            restartRegression(persistence);
            legitimateCapRegression();
            roundOnlyGrowthRegression(persistence);
            barehandRegression();
            channelRegression();
            storageFailureRegression(persistence);
            passed = true;
        } catch (Throwable error) {
            System.out.println(MARKER + " FAIL " + error);
            error.printStackTrace();
        } finally {
            try {
                if (magic != null && player != null) {
                    if (magic.developerTesting(player.getUUID())) magic.stopDeveloperTest(player);
                    magic.state().remove(player.getUUID());
                }
                if (player != null) {
                    player.closeContainer();
                    if (players != null) players.remove(player);
                    if (byId != null) byId.remove(player.getUUID());
                }
                if (manager != null) set(manager.getClass(), manager, "sharedStateTick", oldClock);
            } catch (Throwable error) {
                passed = false;
                System.out.println(MARKER + " FAIL cleanup " + error);
                error.printStackTrace();
            }
        }
        if (passed) System.out.println(MARKER + " PASS assertions=" + assertions
            + " hudPackets=" + hud.size() + " realCommandTree=true realMenus=true originalController=true");
    }

    private void regression() throws Exception {
        UUID id = player.getUUID();
        MagicState state = magic.state();
        check(state.learn(id, "fire_bolt").accepted(), "normal profile learns one spell");
        check(state.spendMana(id, 37, clock()), "normal profile pays mana before testing");
        MagicState.SavedPlayer initial = state.exportPlayer(id, clock());
        check(initial.mana() == 63 && initial.maxMana() == 100, "initial 63/100 profile");
        start();
        check(command("tlb magic teststop") == 1, "documented stop command succeeds");
        restored(initial, "documented stop");
        afterTicks(initial);

        // Obtain the larger cap through actual companion items, rather than assuming every user starts at 100.
        for (int index = 0; index < 2; index++) {
            step();
            ItemStack apple = magic.createCompanion(TeamMagicItem.Kind.MANA_APPLE, player);
            check(magic.useItem(player, apple, TeamMagicItem.Kind.MANA_APPLE) && apple.isEmpty(),
                "real mana apple is consumed " + index);
        }
        check(state.drainMana(id, 20, clock()) == 20, "spent mana remains paid after apples");
        MagicState.SavedPlayer withApples = state.exportPlayer(id, clock());
        check(withApples.mana() == 63 && withApples.maxMana() == 120, "apple profile is 63/120");
        start();
        check(command("tlb magic teststop") == 1, "documented stop succeeds with apple cap");
        restored(withApples, "apple profile stop");
        afterTicks(withApples);

        MagicState.SavedPlayer beforeRepeat = state.exportPlayer(id, clock());
        check(command("tlb magic teststop") == 0, "repeated stop reports no active test");
        check(state.exportPlayer(id, clock()).equals(beforeRepeat), "repeated stop leaves normal profile unchanged");

        start();
        check(command("tlb magic test stop") == 1, "nested stop command remains compatible");
        restored(withApples, "nested stop");

        administrator = false;
        denied("tlb magic test ice_beam 1");
        check(!magic.developerTesting(id) && state.exportPlayer(id, clock()).equals(withApples),
            "ordinary player cannot start a boosted test");
        administrator = true;
        start();
        administrator = false;
        denied("tlb magic teststop");
        check(magic.developerTesting(id) && state.maxMana(id) == 300, "stop command keeps its administrator guard");
        administrator = true;
        check(command("tlb magic teststop") == 1, "administrator can end the guarded test");
        restored(withApples, "permission control cleanup");

        start();
        method(manager.getClass(), "openMagicDevCategories", ServerPlayer.class).invoke(manager, player);
        player.containerMenu.clicked(48, 0, ContainerInput.PICKUP, player);
        restored(withApples, "explicit menu stop button");
    }
    private String local(String key, Object... args) throws Exception {
        return (String) method(magic.getClass(), "local", ServerPlayer.class, String.class, Object[].class)
            .invoke(magic, player, key, args);
    }

    private long feedbackCount(String feedback) {
        return overlays.stream().filter(line -> line.startsWith(feedback)).count();
    }

    private void barehandRegression()throws Exception{
        UUID id=player.getUUID();var state=magic.state();
        check(magic.testSpell(player,"fire_bolt",0),"prepare first learned spell");
        check(magic.testSpell(player,"ice_channel",1),"prepare second learned spell");
        player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,ItemStack.EMPTY);step();
        magic.acceptInput(player, new MagicInputPayload(0, MagicInputPayload.SELECT));
        magic.acceptInput(player, new MagicInputPayload(1, MagicInputPayload.SELECT));
        check(state.snapshot(id,clock()).selectedSlot()==1, "same-tick selections use the last valid slot");
        overlays.clear();
        var channel = com.teamlifebind.common.SpellCatalogue.byId("ice_channel");
        String release = local("magic.cast.released", local("magic.spell.name", channel.zhName(), channel.enName()));
        String switched = local("magic.cast.switched"), cancelled = local("magic.cast.interrupted");
        int before = state.mana(id, clock());
        magic.acceptInput(player, new MagicInputPayload(1, MagicInputPayload.CAST));
        var started = state.snapshot(id, clock());
        int cost = com.teamlifebind.common.SpellCatalogue.byId("ice_channel").manaCost();
        check(started.castRemainingTicks() > 0 && started.mana() == before - cost && latestHud().selected() == 1,
            "select then cast in the same tick starts the selected spell");
        magic.acceptInput(player, new MagicInputPayload(1, MagicInputPayload.CAST));
        check(state.snapshot(id, clock()).equals(started), "duplicate cast cannot debit twice");
        @SuppressWarnings("unchecked") var pending=(Map<UUID,?>)field(magic.getClass(),magic,"pending");
        step();
        magic.acceptInput(player, new MagicInputPayload(1, MagicInputPayload.SELECT));
        check(pending.containsKey(id), "confirming the current slot preserves the chant");
        check(feedbackCount(release) == 0 && feedbackCount(switched) == 0 && feedbackCount(cancelled) == 0,
            "no false release or interruption before completion");
        magic.acceptInput(player, new MagicInputPayload(0, MagicInputPayload.CAST));
        check(pending.containsKey(id) && state.snapshot(id, clock()).selectedSlot() == 1, "a rejected cast cannot change the chanting slot");
        player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,new ItemStack(net.minecraft.world.item.Items.STICK));step();
        check(pending.containsKey(id),"changing held item no longer interrupts a valid spell");
        int castTicks=com.teamlifebind.common.SpellCatalogue.byId("ice_channel").castTicks();
        for(int i=0;i<castTicks+2;i++)step();
        check(!pending.containsKey(id)&&magic.activeEffectCount()>0,"spell completes and its channel remains active without a grimoire");
        magic.acceptInput(player, new MagicInputPayload(1, MagicInputPayload.SELECT));
        check(magic.activeEffectCount() > 0, "confirming the current slot preserves a running channel");
        check(feedbackCount(release) == 1 && feedbackCount(switched) == 0 && feedbackCount(cancelled) == 0,
            "one named success, no interruption when reselecting");
        magic.acceptInput(player, new MagicInputPayload(0, MagicInputPayload.SELECT));
        check(magic.activeEffectCount() == 0, "changing spell still interrupts a channel");
        step();
        magic.acceptInput(player, new MagicInputPayload(0, MagicInputPayload.CAST));
        check(pending.containsKey(id), "second cast starts");
        magic.acceptInput(player, new MagicInputPayload(1, MagicInputPayload.SELECT));
        check(!pending.containsKey(id) && latestHud().castRemaining() == 0, "a real switch interrupts the chant and updates HUD");
        step();
        magic.acceptInput(player, new MagicInputPayload(1, MagicInputPayload.CAST));
        check(pending.containsKey(id), "third cast starts");
        magic.acceptInput(player, new MagicInputPayload(0, MagicInputPayload.CANCEL));
        check(!pending.containsKey(id) && latestHud().castRemaining() == 0, "explicit cancel still works");
        magic.acceptInput(player, new MagicInputPayload(0, MagicInputPayload.CANCEL));
        check(feedbackCount(switched) == 2 && feedbackCount(cancelled) == 1,
            "switch on a channel or chant gives one message, repeated cancel is silent");
        step();
        magic.acceptInput(player, new MagicInputPayload(1, MagicInputPayload.CAST));
        check(pending.containsKey(id), "movement test starts");
        var origin = player.position();
        player.setPos(origin.x + 4, origin.y, origin.z);
        step();
        player.setPos(origin.x, origin.y, origin.z);
        check(!pending.containsKey(id) && feedbackCount(local("magic.cast.moved")) == 1 && feedbackCount(cancelled) == 1,
            "movement still interrupts and gives only its specific explanation");
        step();
        int firstSync = hud.size();
        for (int i = 0; i < 12; i++) magic.acceptInput(player, new MagicInputPayload(i % 2, MagicInputPayload.SELECT));
        check(hud.size() == firstSync + 1, "coalesce repeated selection replies within a tick");
        step();
        check(latestHud().selected() == 1 && hud.size() == firstSync + 2, "deferred reply carries the final slot");
        magic.stopDeveloperTest(player);
        System.out.println("TLB_MAGIC_INPUT_PASS lastSlot=true castSameTick=true currentSlotPreserved=true explicitCancel=true");
        System.out.println("TLB_MAGIC_BAREHAND_PASS realInput=true selectedSecond=true heldItemIndependent=true channel=true");
    }

    /** Real survival payment, without the developer profile's per-tick mana top-up. */
    private void startChannel(String spell, int mana) throws Exception {
        var definition = SpellCatalogue.byId(spell);
        int recovered = Math.max(0, definition.castTicks() - MagicState.REGEN_DELAY_TICKS) / MagicState.REGEN_INTERVAL_TICKS;
        UUID id = player.getUUID();
        magic.cancel(id);
        magic.state().remove(id);
        step();
        check(!magic.developerTesting(id), "channel fixture must pay its own costs");
        check(magic.state().restorePlayer(id, new MagicState.SavedPlayer(List.of(spell), 0, mana, 300, Map.of()), clock()),
            "load channel fixture");
        scenes.clear();
        overlays.clear();
        magic.acceptInput(player, new MagicInputPayload(0, MagicInputPayload.CAST));
        for (int i = 0; i < definition.castTicks(); i++) step();
        check(magic.state().mana(id, clock()) == mana - definition.manaCost() + recovered,
            "initial debit and normal chant regeneration for " + spell);
    }

    private void channelRegression() throws Exception {
        UUID id = player.getUUID();
        var origin = player.position();
        var undo = magic.state().rollbackPoint(id);
        var spell = SpellCatalogue.byId("ice_channel");
        String name = local("magic.spell.name", spell.zhName(), spell.enName());
        String low = local("magic.channel.low", name, 1);
        String moved = local("magic.channel.moved", name);
        try {
            startChannel("ice_channel", 67);
            for (int i = 0; i < 9; i++) step();
            check(magic.activeEffectCount() > 0 && magic.state().mana(id, clock()) == 7, "no upkeep before tick ten");
            // A hit on tick nine is queued for the same action bar as the interruption.
            Object runtime = field(magic.getClass(), magic, "runtime");
            @SuppressWarnings("unchecked") var hits = (MagicHitFeedback<ServerLevel>) field(runtime.getClass(), runtime, "hitFeedback");
            hits.record(id, player.level(), spell, 0, UUID.randomUUID(), clock(), 3, 0);
            int priorHits = hitMessages;
            step();
            check(magic.activeEffectCount() == 0 && magic.state().mana(id, clock()) == 7, "failed upkeep stops without partial payment");
            check(feedbackCount(low) == 1, "missing one mana should explain why the channel stopped");
            check(latestHud().mana() == 7 && magic.state().cooldownRemaining(id, spell.id(), clock()) > 0,
                "channel interruption keeps the payment and cooldown");
            for (int i = 0; i < 15; i++) step();
            check(hitMessages == priorHits, "the pending hit should not cover the interruption");
            step();
            check(hitMessages == priorHits + 1, "the held hit should still be reported");
            check(feedbackCount(low) == 1, "low mana is reported only once");

            startChannel("ice_channel", 92);
            for (int i = 1; i <= 40; i++) {
                step();
                if (i == 1) check(scenes.stream().anyMatch(p -> p.caster().equals(id) && p.spellId().equals("ice_channel")
                    && (p.sceneId() & 255) == 1 && p.ageTicks() == 1 && p.durationTicks() == 40), "channel start reaches caster");
                if (i % 10 == 0) check(latestHud().mana() == 32 - 8 * (i / 10), "HUD reflects payment at tick " + i);
            }
            step();
            check(magic.activeEffectCount() == 0 && magic.state().mana(id, clock()) == 0
                && feedbackCount(moved) == 0 && feedbackCount(low) == 0, "exact payment through normal finish");

            startChannel("ice_channel", 100);
            step();
            player.setPos(origin.x + 3, origin.y, origin.z);
            step();
            check(magic.activeEffectCount() > 0 && feedbackCount(moved) == 0, "exactly three blocks is allowed");
            player.setPos(origin.x + 3.01, origin.y, origin.z);
            step();
            check(magic.activeEffectCount() == 0 && feedbackCount(moved) == 1
                && feedbackCount(local("magic.cast.moved")) == 0, "channel motion has its own single interruption reason");
            player.setPos(origin.x, origin.y, origin.z);

            // The initial cost is paid on input. Two points regenerate during the chant,
            // two during the vortex and one at the first channel payment.
            startChannel("black_hole_requiem", 204);
            for (int i = 0; i < 50; i++) step();
            check(magic.state().mana(id, clock()) == 18, "no channel payments during opening vortex");
            for (int i = 0; i < 10; i++) step();
            check(magic.state().mana(id, clock()) == 9 && latestHud().mana() == 9, "ritual channel costs ten per pulse");
            check(scenes.stream().anyMatch(p -> p.spellId().equals("black_hole_requiem")
                && (p.sceneId() & 255) == 2 && p.ageTicks() == 1 && p.durationTicks() == 50),
                "ritual channel uses the second stage and its own duration");
            for (int i = 0; i < 10; i++) step();
            var ritual = SpellCatalogue.byId("black_hole_requiem");
            check(feedbackCount(local("magic.channel.low", local("magic.spell.name", ritual.zhName(), ritual.enName()), 1)) == 1
                && magic.activeEffectCount() == 0, "ritual channel failure explains the deficit and drops the later stage");
            System.out.println("TLB_MAGIC_CHANNEL_PASS exactMana=true shortByOne=true movement=true ritual=true hitPriority=true");
        } finally {
            player.setPos(origin.x, origin.y, origin.z);
            magic.cancel(id);
            undo.run();
        }
    }

    private void start() throws Exception {
        check(command("tlb magic test ice_beam 1") == 1, "real test command starts temporary profile");
        check(magic.developerTesting(player.getUUID()) && magic.state().mana(player.getUUID(), clock()) == 300
            && magic.state().maxMana(player.getUUID()) == 300, "temporary profile is 300/300");
        MagicSyncPayload sync = latestHud();
        check(sync.mana() == 300 && sync.maximum() == 300, "HUD receives the temporary 300/300 state");
    }

    /** A fresh controller models lost process memory; the real join handler covers stale session recovery. */
    private void restartRegression(Path persistence) throws Exception {
        UUID id = player.getUUID();
        MagicState.SavedPlayer original = magic.state().exportPlayer(id, clock());
        start();
        java.util.Properties saved = new java.util.Properties();
        if (Files.exists(persistence)) try (var input = Files.newInputStream(persistence)) { saved.load(input); }
        String raw = saved.getProperty(id.toString(), "");
        String[] parts = raw.split("\\|", -1);
        MagicState.SavedPlayer exploration = new MagicState.SavedPlayer(original.learned(), original.selectedSlot(), 63, 100, original.cooldownRemaining());
        boolean checkpoint = parts.length == 6 && parts[1].equals("63") && parts[2].equals("100");
        System.out.println("MANA_RESTART_CHECKPOINT correct=" + checkpoint + " expected=63/100"
            + " stored=" + (parts.length == 6 ? parts[1] + "/" + parts[2] : "missing"));
        TeamMagicController fresh = (TeamMagicController) magic.getClass().getConstructor(manager.getClass()).newInstance(manager);
        fresh.load(server);
        boolean diskRestored = fresh.state().exportPlayer(id, clock()).equals(exploration);
        System.out.println("MANA_RESTART_FRESH_CONTROLLER mana=" + fresh.state().mana(id, clock()) + " max=" + fresh.state().maxMana(id));
        for (int slot = 30; slot <= 32; slot++) check(player.getInventory().getItem(slot).isEmpty(), "inventory fixture slot " + slot);
        ItemStack orphan = magic.createCompanion(TeamMagicItem.Kind.GRIMOIRE, player);
        net.minecraft.world.item.component.CustomData.update(net.minecraft.core.component.DataComponents.CUSTOM_DATA,
            orphan, tag -> tag.putString("tlb_magic_test_carrier", UUID.randomUUID().toString()));
        ItemStack normalFocus = magic.createCompanion(TeamMagicItem.Kind.GRIMOIRE, player);
        ItemStack unrelatedBook = magic.createBook("fire_bolt", player);
        net.minecraft.world.item.component.CustomData.update(net.minecraft.core.component.DataComponents.CUSTOM_DATA,
            unrelatedBook, tag -> tag.putString("tlb_magic_test_carrier", UUID.randomUUID().toString()));
        player.getInventory().setItem(30, orphan);
        player.getInventory().setItem(31, normalFocus);
        player.getInventory().setItem(32, unrelatedBook);
        method(manager.getClass(), "onPlayerJoin", ServerPlayer.class).invoke(manager, player);
        boolean joinedRestored = !magic.developerTesting(id) && magic.state().exportPlayer(id, clock()).equals(original);
        System.out.println("MANA_RESTART_JOIN testing=" + magic.developerTesting(id) + " mana=" + magic.state().mana(id, clock())
            + " max=" + magic.state().maxMana(id));
        if (magic.developerTesting(id)) magic.stopDeveloperTest(player);
        check(checkpoint, "persistent checkpoint keeps paid mana and clears round-only apple growth");
        check(diskRestored, "lost process memory reloads knowledge with the base mana cap");
        check(joinedRestored, "joining a world ends a leftover temporary test before the first HUD sync");
        check(player.getInventory().getItem(30).isEmpty(), "login removes an orphaned generated test focus");
        check(player.getInventory().getItem(31) == normalFocus, "login preserves an unmarked normal grimoire");
        check(player.getInventory().getItem(32) == unrelatedBook, "login does not delete other item types");
        player.getInventory().setItem(31, ItemStack.EMPTY);
        player.getInventory().setItem(32, ItemStack.EMPTY);
        restored(original, "restart/rejoin");

        start();
        magic.shutdown(server);
        magic.load(server);
        magic.sync(player);
        restored(exploration, "normal shutdown/load clears apple growth");

        start();
        @SuppressWarnings("unchecked") var players = (List<ServerPlayer>) field(PlayerList.class, server.getPlayerList(), "players");
        @SuppressWarnings("unchecked") var byId = (Map<UUID, ServerPlayer>) field(PlayerList.class, server.getPlayerList(), "playersByUUID");
        players.remove(player); byId.remove(id);
        try { magic.disconnect(id); }
        finally { players.add(player); byId.put(id, player); }
        magic.sync(player);
        restored(exploration, "exploration disconnect after player index removal");
    }

    private void legitimateCapRegression() throws Exception {
        for (int index = 0; index < 20; index++) {
            step();
            ItemStack apple = magic.createCompanion(TeamMagicItem.Kind.MANA_APPLE, player);
            check(magic.useItem(player, apple, TeamMagicItem.Kind.MANA_APPLE) && apple.isEmpty(),
                "legitimate cap growth consumes real apple " + index);
        }
        MagicState.SavedPlayer original = magic.state().exportPlayer(player.getUUID(), clock());
        check(original.maxMana() == 300 && original.mana() < 300, "legitimate 300 cap is distinguishable from a boosted test by session state");
        start();
        method(manager.getClass(), "onPlayerJoin", ServerPlayer.class).invoke(manager, player);
        restored(original, "legitimate 300 cap after login");
    }

    private void roundOnlyGrowthRegression(Path persistence) throws Exception {
        UUID id = player.getUUID();
        magic.beginMatch(server);
        check(magic.state().maxMana(id) == 100 && magic.state().mana(id, clock()) == 100,
            "new match starts with base mana");
        check(magic.state().learn(id, "fire_bolt").accepted(), "learn a spell inside the match");
        for (int index = 0; index < 2; index++) {
            step();
            ItemStack apple = magic.createCompanion(TeamMagicItem.Kind.MANA_APPLE, player);
            check(magic.useItem(player, apple, TeamMagicItem.Kind.MANA_APPLE) && apple.isEmpty(), "match apple is consumed");
        }
        MagicState.SavedPlayer duringMatch = magic.state().exportPlayer(id, clock());
        check(duringMatch.maxMana() == 120, "apple growth works during its match");
        start();
        check(command("tlb magic teststop") == 1, "end developer test during a match");
        restored(duringMatch, "developer test retains the current match's growth");
        magic.disconnect(id);
        method(manager.getClass(), "onPlayerJoin", ServerPlayer.class).invoke(manager, player);
        restored(duringMatch, "same match reconnect retains growth");
        magic.endMatch(server);
        check(magic.state().maxMana(id) == 100 && magic.state().mana(id, clock()) <= 100,
            "ending a match clears all apple growth");
        check(magic.state().learned(id).equals(List.of("fire_bolt")), "exploration learning survives the round boundary");
        magic.beginMatch(server);
        check(magic.state().maxMana(id) == 100, "next match cannot inherit a previous apple cap");
        magic.endMatch(server);

        java.util.Properties legacy = new java.util.Properties();
        Path legacyFile = server.getWorldPath(LevelResource.ROOT).resolve(MagicProfileStore.IMPORT_FILE);
        check(!Files.exists(legacyFile), "no stale legacy import");
        Files.move(persistence, persistence.resolveSibling("before-import.properties"));
        Files.move(persistence.resolveSibling(persistence.getFileName() + ".bak"), persistence.resolveSibling("before-import.bak"));
        legacy.setProperty(id.toString(), "0|243|300|" + System.currentTimeMillis() + "|fire_bolt|fire_bolt:20");
        try (var output = Files.newOutputStream(legacyFile)) { legacy.store(output, "legacy grown exploration fixture"); }
        TeamMagicController migrated = (TeamMagicController) magic.getClass().getConstructor(manager.getClass()).newInstance(manager);
        migrated.load(server);
        MagicState.SavedPlayer migratedState = migrated.state().exportPlayer(id, clock());
        check(migratedState.maxMana() == 100 && migratedState.mana() == 100, "legacy 243/300 exploration data resets to 100/100");
        check(migratedState.learned().equals(List.of("fire_bolt")) && migratedState.selectedSlot() == 0
            && migratedState.cooldownRemaining().getOrDefault("fire_bolt", 0L) > 0,
            "legacy cap migration retains learning, selection and remaining cooldown");
        System.out.println("MANA_ROUND_ONLY_GROWTH_PASS reconnectCap=120 endedCap=100 nextCap=100 migratedCap=100");
    }

    private void storageFailureRegression(Path file) throws Exception {
        magic.stopDeveloperTest(player);
        UUID id = player.getUUID();
        var before = magic.state().exportPlayer(id, clock());
        var backup = file.resolveSibling(file.getFileName() + ".bak");
        byte[] good = Files.readAllBytes(backup);
        Files.writeString(file, "truncated fixture");
        step();
        player.setShiftKeyDown(true);
        var book = magic.createBook("earth_bolt", player);
        check(!book.isEmpty() && !before.learned().contains("earth_bolt") && before.learned().size() < 3, "eligible book");
        check(!magic.useItem(player, book, TeamMagicItem.Kind.SPELL_BOOK) && book.getCount() == 1,
            "write conflict does not consume a book");
        check(magic.state().learned(id).equals(before.learned()), "write conflict rolls back learning");
        magic.disconnect(id);
        magic.login(player);
        magic.shutdown(server);
        check(Files.readString(file).equals("truncated fixture") && java.util.Arrays.equals(good, Files.readAllBytes(backup)),
            "failed login, disconnect and shutdown preserve primary and backup");
        System.out.println("TLB_MAGIC_PROFILE_FAILURE_PASS itemKept=true backupKept=true");
    }

    private void restored(MagicState.SavedPlayer expected, String label) throws Exception {
        check(!magic.developerTesting(player.getUUID()), label + " ends temporary session");
        check(magic.state().exportPlayer(player.getUUID(), clock()).equals(expected), label + " restores exact original profile");
        MagicSyncPayload sync = latestHud();
        check(sync.mana() == expected.mana() && sync.maximum() == expected.maxMana()
            && sync.learned().equals(expected.learned()) && sync.selected() == expected.selectedSlot(),
            label + " sends original mana, cap and knowledge to HUD");
    }

    private void afterTicks(MagicState.SavedPlayer expected) throws Exception {
        int before = hud.size();
        for (int index = 0; index < 35; index++) step();
        check(!magic.developerTesting(player.getUUID()) && magic.state().maxMana(player.getUUID()) == expected.maxMana()
            && magic.state().mana(player.getUUID(), clock()) == expected.mana(), "later controller ticks retain original mana and cap");
        check(hud.size() > before && hud.subList(before, hud.size()).stream()
            .allMatch(sync -> sync.maximum() == expected.maxMana() && sync.mana() <= expected.maxMana()),
            "subsequent HUD heartbeats cannot reapply the temporary 300 cap");
    }

    private int command(String text) throws CommandSyntaxException {
        int[] result = {Integer.MIN_VALUE};
        var source = player.createCommandSourceStack().withCallback((success, value) -> result[0] = value);
        var parsed = server.getCommands().parseBox().parse(text, net.minecraft.commands.ParseContext.of(source));
        parsed.unpack();
        net.minecraft.commands.Commands.performCommand(source, parsed, text);
        return result[0];
    }

    private void denied(String text) throws Exception {
        boolean rejected = false;
        try { command(text); }
        catch (CommandSyntaxException denied) { rejected = true; }
        check(rejected, "command requires administrator permission: " + text);
    }

    @SuppressWarnings("unchecked") private ServerPlayer createPlayer(ServerLevel level) throws Exception {
        ServerPlayer value = new ServerPlayer(server, level, new GameProfile(UUID.randomUUID(), "MagicStopProbe"),
            ClientInformation.createDefault()) {
            @Override public void sendSystemMessage(net.minecraft.network.chat.Component message, boolean overlay) {
                if (overlay) overlays.add(message.getString());
                super.sendSystemMessage(message, overlay);
            }
            @Override public PermissionSet permissions() {
                return administrator ? PermissionSet.ALL_PERMISSIONS : PermissionSet.NO_PERMISSIONS;
            }
        };
        Connection connection = new Connection(PacketFlow.SERVERBOUND) {
            @Override public void send(Packet<?> packet) { observe(packet); }
            @Override public void send(Packet<?> packet, ChannelFutureListener listener) { observe(packet); }
            @Override public void send(Packet<?> packet, ChannelFutureListener listener, boolean flush) { observe(packet); }
        };
        value.connection = new ServerGamePacketListenerImpl(server, connection, value,
            CommonListenerCookie.createInitial(value.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) { observe(packet); }
        };
        Object addon = net.fabricmc.fabric.impl.networking.server.ServerNetworkingImpl.getAddon(value.connection);
        Set<Identifier> channels = (Set<Identifier>) field(
            net.fabricmc.fabric.impl.networking.AbstractChanneledNetworkAddon.class, addon, "sendableChannels");
        channels.add(MagicSyncPayload.TYPE.id());
        channels.add(MagicScenePayload.TYPE.id());
        value.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        value.setPos(64.5, level.getMaxY() - 20, 64.5);
        value.setHealth(20);
        return value;
    }

    private void observe(Packet<?> packet) {
        if (packet instanceof ClientboundSetActionBarTextPacket) hitMessages++;
        if (packet instanceof ClientboundCustomPayloadPacket custom && custom.payload() instanceof MagicScenePayload scene)
            scenes.add(scene);
        if (packet instanceof ClientboundCustomPayloadPacket custom && custom.payload() instanceof MagicSyncPayload sync)
            hud.add(sync);
    }

    private MagicSyncPayload latestHud() {
        check(!hud.isEmpty(), "real Fabric magic HUD channel receives a payload");
        return hud.getLast();
    }

    private void step() throws Exception {
        set(manager.getClass(), manager, "sharedStateTick", clock() + 1);
        magic.tick(server);
    }

    private long clock() throws Exception { return (Long) field(manager.getClass(), manager, "sharedStateTick"); }
    private void check(boolean condition, String label) {
        assertions++;
        if (!condition) throw new AssertionError(label);
    }
    private static Object field(Class<?> type, Object target, String name) throws Exception {
        Field value = type.getDeclaredField(name); value.setAccessible(true); return value.get(target);
    }
    private static void set(Class<?> type, Object target, String name, Object value) throws Exception {
        Field field = type.getDeclaredField(name); field.setAccessible(true); field.set(target, value);
    }
    private static Method method(Class<?> type, String name, Class<?>... signature) throws Exception {
        Method value = type.getDeclaredMethod(name, signature); value.setAccessible(true); return value;
    }
}

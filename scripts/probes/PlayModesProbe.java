package com.teamlifebind.fabric;

import com.mojang.authlib.GameProfile;
import com.teamlifebind.common.CampaignRules;
import com.teamlifebind.common.MatchMode;
import com.teamlifebind.common.PlayMode;
import com.teamlifebind.common.PveDifficulty;
import net.minecraft.server.level.ServerBossEvent;
import com.teamlifebind.common.PveWaveState;
import com.teamlifebind.common.PveWaves;
import com.teamlifebind.common.RoundCampaignState;
import com.teamlifebind.common.MagicMechanic;
import com.teamlifebind.common.MagicHitFeedback;
import com.teamlifebind.common.MagicSound;
import com.teamlifebind.common.SpellBehaviour;
import com.teamlifebind.common.SpellBookText;
import com.teamlifebind.common.SpellCatalogue;
import com.teamlifebind.common.SpellGeometry;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;
import com.teamlifebind.common.TeamLifeBindEngine;
import com.teamlifebind.fabric.MagicSyncPayload;
import com.teamlifebind.fabric.TeamLifeBindFabric;
import com.teamlifebind.fabric.TeamLifeBindFabricManager;
import io.netty.channel.ChannelFutureListener;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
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
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Ravager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.EnchantmentInstance;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.entity.projectile.arrow.ThrownTrident;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.EnchantmentMenu;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.minecraft.world.level.entity.Visibility;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.LevelResource;

/** Real manager, Brigadier, registry-coded inventory, native mobs and death events in a disposable fixture. */
public final class PlayModesProbe implements ModInitializer {
    private static final String MARKER = "TLB_PLAY_MODES_PROBE";
    private MinecraftServer server;
    private TeamLifeBindFabricManager manager;
    private TeamLifeBindEngine engine;
    private Object campaign, pve;
    private PveWaveState waves;
    private List<ServerPlayer> online;
    private Map<UUID, ServerPlayer> byId;
    private final Map<UUID, List<MagicScenePayload>> spellScenes = new HashMap<>();
    private final Map<UUID, List<String>> spellReadouts = new HashMap<>();
    private final Map<UUID, List<ClientboundSoundPacket>> spellSounds = new HashMap<>();
    private final List<ServerPlayer> probes = new ArrayList<>();
    private final Map<ServerLevel, Map<BlockPos, BlockState>> blocks = new LinkedHashMap<>();
    private final Map<ServerLevel, Map<ChunkPos, Visibility>> visibility = new LinkedHashMap<>();
    private final Map<ServerLevel, Set<UUID>> baselineEntities = new LinkedHashMap<>();
    private final List<Mob> encounterEntities = new ArrayList<>();
    private final Map<UUID, List<String>> messages = new HashMap<>();
    private final Map<UUID, Integer> bossPackets = new HashMap<>();
    private final Map<UUID, Integer> dialogPackets = new HashMap<>();
    private final Map<WorldVfxPayload.Kind, Integer> worldVfx = new java.util.EnumMap<>(WorldVfxPayload.Kind.class);
    private final Map<UUID, Map<WorldVfxPayload.Kind, Integer>> worldVfxByPlayer = new HashMap<>();
    private ServerPlayer player;
    private int waited, assertions, realDeaths, replacements;
    private long previousClock;

    @Override public void onInitialize() {
        ServerLifecycleEvents.SERVER_STARTED.register(value -> server = value);
        ServerTickEvents.END_SERVER_TICK.register(value -> { if (server != null && ++waited == 20) run(); });
    }

    @SuppressWarnings("unchecked") private void run() {
        boolean passed = false;
        try {
            check(server.getServerDirectory().toAbsolutePath().normalize().toString().contains(".tools"), "isolated server only");
            online = (List<ServerPlayer>) field(PlayerList.class, server.getPlayerList(), "players");
            byId = (Map<UUID, ServerPlayer>) field(PlayerList.class, server.getPlayerList(), "playersByUUID");
            check(online.isEmpty(), "fixture contains no human players");
            manager = (TeamLifeBindFabricManager) field(TeamLifeBindFabric.class, null, "MANAGER");
            engine = (TeamLifeBindEngine) field(manager.getClass(), manager, "engine");
            campaign = field(manager.getClass(), manager, "campaign");
            pve = field(manager.getClass(), manager, "pve");
            waves = (PveWaveState) call(pve, "state");
            previousClock = clock();
            for (ServerLevel level : server.getAllLevels()) {
                Set<UUID> ids = new HashSet<>();
                for (Entity entity : level.getAllEntities()) ids.add(entity.getUUID());
                baselineEntities.put(level, ids);
            }
            check(rules().playMode() == PlayMode.SUR, "missing play-mode configuration defaults to SUR");
            directSurvivalEntry();
            player = createPlayer(lobby(), "ModeSolo");
            captureLobbyMenu();
            difficultyOptions();
            survival();
            survivalDeathBoundaries(false);
            survivalDeathBoundaries(true);
            survivalWorldIsolation();
            spellReference();
            arenaReset();
            pvpCompatibility();
            dungeon();
            roguelike();
            rogueCooperation();
            for (WorldVfxPayload.Kind kind : List.of(WorldVfxPayload.Kind.MANA_GROWTH, WorldVfxPayload.Kind.BOSS,
                    WorldVfxPayload.Kind.VICTORY, WorldVfxPayload.Kind.RELIC, WorldVfxPayload.Kind.ENCOUNTER_SPAWN,
                    WorldVfxPayload.Kind.WAVE_CLEAR, WorldVfxPayload.Kind.ROUTE_LOCK, WorldVfxPayload.Kind.BORDER_WARNING))
                check(worldVfx.getOrDefault(kind, 0) > 0, "actual gameplay emits world VFX " + kind);
            utilityVisuals();
            worldVfxContracts();
            paidCastCapacity();
            System.out.println("WORLD_VFX_GAMEPLAY=" + worldVfx);
            passed = true;
        } catch (Throwable error) {
            System.out.println(MARKER + " FAIL " + error); error.printStackTrace();
        } finally {
            try { cleanup(); }
            catch (Throwable error) { passed = false; System.out.println(MARKER + " FAIL cleanup " + error); error.printStackTrace(); }
        }
        if (passed) System.out.println(MARKER + " PASS assertions=" + assertions + " realDeaths=" + realDeaths
            + " replacements=" + replacements + " originalManager=true realCommands=true realMobs=true worldAndConfigRestoredByDriver=true");
    }

    private void paidCastCapacity() throws Exception {
        ServerPlayer caster = createPlayer(server.overworld(), "ReservedCast");
        ServerPlayer holder = createPlayer(server.overworld(), "CapacityHolder");
        var magic = manager.magic();
        var runtime = (TeamMagicRuntime) field(TeamMagicController.class, magic, "runtime");
        runtime.clear();
        long start = clock() + 100;
        try {
            set(manager.getClass(), manager, "sharedStateTick", start);
            var spell = SpellCatalogue.byId("fire_bolt");
            var mine = SpellCatalogue.byId("fire_mine");
            for (ServerPlayer player : List.of(caster, holder)) {
                check(magic.state().learn(player.getUUID(), spell.id()).accepted(), "capacity fixture learns fire bolt");
            }
            magic.acceptInput(caster, new MagicInputPayload(0, MagicInputPayload.CAST));
            var charging = magic.state().snapshot(caster.getUUID(), start);
            check(charging.mana() == 80 && charging.castRemainingTicks() == 6, "ordinary cast pays once and starts charging");
            for (int i = 0; i < 128; i++) runtime.launch(holder, mine);
            check(magic.activeEffectCount() == 127 && !runtime.canLaunch(spell), "live mines leave the promised effect slot free");
            magic.acceptInput(holder, new MagicInputPayload(0, MagicInputPayload.CAST));
            var rejected = magic.state().snapshot(holder.getUUID(), start);
            check(rejected.mana() == 100 && rejected.cooldownRemainingTicks() == 0 && rejected.castRemainingTicks() == 0,
                "full runtime rejects additional casters before taking mana or cooldown");

            long ready = start + spell.castTicks();
            set(manager.getClass(), manager, "sharedStateTick", ready);
            spellScenes.remove(caster.getUUID());
            spellScenes.remove(holder.getUUID());
            magic.tick(server);
            var completed = magic.state().snapshot(caster.getUUID(), ready);
            check(magic.activeEffectCount() == 128 && completed.mana() == 80 && completed.castRemainingTicks() == 0,
                "charged spell converts its reservation to the final live effect");
            check(spellScenes.getOrDefault(caster.getUUID(), List.of()).stream()
                    .anyMatch(scene -> scene.spellId().equals(spell.id()) && scene.phase() == SpellGeometry.Phase.CAST.ordinal()),
                "reserved spell emits a real cast scene at full capacity");
            check(spellScenes.getOrDefault(holder.getUUID(), List.of()).stream().noneMatch(scene -> scene.spellId().equals(spell.id())),
                "caster confirmation stays local when the broadcast budget is exhausted");
        } finally {
            magic.cancel(caster.getUUID());
            magic.cancel(holder.getUUID());
            runtime.clear();
            removePlayer(holder);
            removePlayer(caster);
        }
    }

    private void directSurvivalEntry() throws Exception {
        ServerPlayer first = createPlayer(server.overworld(), "DirectSurvivor");
        first.getInventory().setItem(7, new ItemStack(Items.DIAMOND, 3));
        first.getFoodData().setFoodLevel(12);
        double x = first.getX(), y = first.getY(), z = first.getZ();
        manager.onPlayerJoin(first);
        for (int tick = 0; tick < 8; tick++) manager.onServerTick(server);
        check(engine.isRunning() && engine.teamForPlayer(first.getUUID()) == 1, "first login starts default cooperative survival without a command");
        check(first.level() == server.overworld() && first.getX() == x && first.getY() == y && first.getZ() == z,
            "direct survival stays at the vanilla spawn/playerdata location");
        check(first.getInventory().getItem(7).is(Items.DIAMOND) && first.getInventory().getItem(7).getCount() == 3,
            "direct survival keeps the existing inventory");
        check(first.getFoodData().getFoodLevel() == 12, "direct survival keeps the existing hunger");
        manager.stop(server);
        check(!engine.isRunning() && first.level() == server.overworld(), "explicit stop leaves the player in survival");
        manager.onPlayerJoin(first);
        for (int tick = 0; tick < 8; tick++) manager.onServerTick(server);
        check(!engine.isRunning() && first.level() == server.overworld(), "explicit stop remains paused on rejoin");
        manager.onPlayerLeave(first.getUUID(), server);
        removePlayer(first);
        System.out.println("DIRECT_SUR_PASS firstJoin=true noLobby=true livePlayerdata=true explicitStop=true");
    }

    private void difficultyOptions() throws Exception {
        check(rules().pveDifficulty() == PveDifficulty.NORMAL, "missing difficulty defaults to original standard tuning");
        command("tlb pve HARD");
        check(rules().pveDifficulty() == PveDifficulty.HARD, "real PVE option command accepts mixed case");
        java.util.Properties saved = new java.util.Properties();
        call(campaign, "save", new Class<?>[] {java.util.Properties.class}, saved);
        check("HARD".equals(saved.getProperty("pve-difficulty")), "difficulty is included in persistent native settings");
        TeamCampaignController reloaded = new TeamCampaignController(manager); reloaded.load(saved);
        check(reloaded.rules().pveDifficulty() == PveDifficulty.HARD, "new campaign controller reloads saved difficulty");
        command("tlb mode pvp"); command("tlb mode LIMITED_LIVES"); command("tlb border off");
        check(rules().pveDifficulty() == PveDifficulty.HARD, "unrelated menu options and legacy variants preserve difficulty");
        command("tlb pve invalid");
        check(rules().pveDifficulty() == PveDifficulty.HARD, "invalid difficulty cannot silently reset the configured option");
        manager.openCampaignMenu(player);
        check(player.containerMenu.getSlot(6).getItem().isEmpty(), "PVP hides the unrelated wave difficulty");
        player.containerMenu.clicked(4,0,net.minecraft.world.inventory.ContainerInput.PICKUP,player);
        check(java.util.stream.IntStream.of(10,12,14,16).allMatch(slot->!player.containerMenu.getSlot(slot).getItem().isEmpty()),"real campaign picker offers four modes");
        player.containerMenu.clicked(12,0,net.minecraft.world.inventory.ContainerInput.PICKUP,player);
        check(rules().playMode()==PlayMode.PVE&&player.containerMenu.getSlot(6).getItem().is(Items.DIAMOND_SWORD), "real PVE campaign menu exposes its difficulty");
        player.containerMenu.clicked(6, 0, net.minecraft.world.inventory.ContainerInput.PICKUP, player);
        check(rules().pveDifficulty() == PveDifficulty.EASY, "actual menu click cycles difficulty and persists it");
        player.closeContainer();
        command("tlb mode DRAGON_HUNT"); command("tlb mode sur"); command("tlb pve normal");
    }

    private void survival() throws Exception {
        check(command("tlb mode SuR") == 1 && rules().playMode() == PlayMode.SUR, "real mode command accepts case-insensitive SUR");
        String started = manager.start(server);
        check(engine.isRunning(), "solo SUR starts through original manager: " + started);
        check(engine.configuredTeamCount() == 1 && engine.teamForPlayer(player.getUUID()) == 1, "solo uses one cooperative team");
        check(player.level() == server.overworld(), "SUR uses the persistent original overworld");
        check(field(manager.getClass(), manager, "pendingMatchObservations") instanceof Map<?, ?> observations && observations.isEmpty(),
            "SUR does not apply a temporary match observation lock");
        int liveProfiles = manager.magic().state().playerCount();
        for (int index = 0; index < 130; index++) {
            UUID visitor = UUID.randomUUID();
            check(manager.magic().state().learn(visitor, "fire_bolt").accepted(), "long SUR run admits transient profile " + index);
            manager.magic().disconnect(visitor);
            check(manager.magic().state().playerCount() == liveProfiles, "offline SUR profile releases live state capacity " + index);
        }
        check(manager.magic().state().playerCount() == liveProfiles, "130 transient SUR visitors do not exhaust live caster capacity");
        command("tlb mode pvp");
        check(rules().playMode() == PlayMode.SUR, "mode cannot change during a running survival session");

        ItemStack diamond = new ItemStack(Items.DIAMOND, 13);
        diamond.set(DataComponents.CUSTOM_NAME, Component.literal("Survival component sentinel"));
        CustomData.update(DataComponents.CUSTOM_DATA, diamond, tag -> tag.putString("tlb_mode_probe", "persistent"));
        ItemStack armor = new ItemStack(Items.DIAMOND_CHESTPLATE); armor.setDamageValue(17);
        ItemStack shield = new ItemStack(Items.SHIELD); shield.set(DataComponents.CUSTOM_NAME, Component.literal("Persistent shield"));
        player.getInventory().setItem(7, diamond.copy());
        player.getInventory().setSelectedSlot(7);
        player.setItemSlot(EquipmentSlot.CHEST, armor.copy());
        player.setItemSlot(EquipmentSlot.OFFHAND, shield.copy());
        player.experienceLevel = 20; player.totalExperience = 1234; player.experienceProgress = 0.375F;
        player.snapTo(player.getX() + 2.25D, player.getY() + 1D, player.getZ() + 3.25D, -65F, 15F);
        double x = player.getX(), y = player.getY(), z = player.getZ();
        BlockPos built = player.blockPosition().offset(2, 2, 0);
        change(server.overworld(), built, Blocks.OBSIDIAN.defaultBlockState());
        check(manager.magic().state().learn(player.getUUID(), "fire_bolt").accepted(), "SUR learns actual magic knowledge");
        for (int index = 0; index < 2; index++) {
            jumpTo(clock() + 10L);
            ItemStack apple = manager.magic().createCompanion(TeamMagicItem.Kind.MANA_APPLE, player);
            check(manager.magic().useItem(player, apple, TeamMagicItem.Kind.MANA_APPLE) && apple.isEmpty(), "SUR consumes a real mana apple");
        }
        check(manager.magic().state().maxMana(player.getUUID()) == 120, "SUR apple cap is 120 within this session");
        UUID returningId = player.getUUID();
        manager.onPlayerLeave(returningId, server);
        removePlayer(player);
        player = createPlayer(lobby(), "ModeSoloReturn", returningId);
        manager.onPlayerJoin(player);
        call(manager, "syncJoinedPlayer", new Class<?>[] {ServerPlayer.class, MinecraftServer.class}, player, server);
        check(manager.magic().state().maxMana(returningId) == 120, "same SUR session reconnect retains 120 apple cap");
        check(manager.magic().state().learned(returningId).contains("fire_bolt"), "same SUR reconnect retains learned magic");
        check(ItemStack.matches(diamond, player.getInventory().getItem(7)), "same SUR reconnect restores registered inventory snapshot");
        long seed = (Long) field(manager.getClass(), manager, "battleSeed");
        manager.stop(server);
        check(!engine.isRunning() && player.level() == server.overworld(), "SUR stop remains in survival");
        check(manager.magic().state().maxMana(player.getUUID()) == 100, "SUR stop clears apple growth to 100");
        var profile = server.getWorldPath(LevelResource.ROOT).resolve("data/teamlifebind-survival").resolve(player.getUUID() + ".dat");
        check(Files.isRegularFile(profile), "SUR stop writes a real per-world player snapshot");
        check(ItemStack.matches(diamond, player.getInventory().getItem(7)), "stopping SUR keeps the live survival inventory");
        manager.start(server);
        check(engine.isRunning() && player.level() == server.overworld(), "second SUR session starts in persistent overworld");
        check((Long) field(manager.getClass(), manager, "battleSeed") == seed, "SUR does not rotate the competition seed");
        check(ItemStack.matches(diamond, player.getInventory().getItem(7)), "main item count/name/custom components survive stop/start");
        check(ItemStack.matches(armor, player.getItemBySlot(EquipmentSlot.CHEST)), "armor durability survives");
        check(ItemStack.matches(shield, player.getItemBySlot(EquipmentSlot.OFFHAND)), "offhand components survive");
        check(player.getInventory().getSelectedSlot() == 7, "selected hotbar slot survives");
        check(player.experienceLevel == 20 && player.totalExperience == 1234 && player.experienceProgress == 0.375F, "XP state survives exactly");
        check(Math.abs(player.getX() - x) < .001D && Math.abs(player.getY() - y) < .001D && Math.abs(player.getZ() - z) < .001D,
            "survival position survives");
        check(player.getYRot() == -65F && player.getXRot() == 15F, "survival facing survives");
        check(server.overworld().getBlockState(built).is(Blocks.OBSIDIAN), "player construction is not regenerated at a new SUR session");
        check(manager.magic().state().learned(player.getUUID()).contains("fire_bolt"), "SUR learning survives stop/start");
        check(manager.magic().state().maxMana(player.getUUID()) == 100, "next SUR session cannot inherit apple growth");
        check(Files.isRegularFile(profile), "direct restart retains the checkpoint and keeps live playerdata authoritative");

        RoundCampaignState campaignState = (RoundCampaignState) field(campaign.getClass(), campaign, "state");
        check(campaignState.completeTask(1, RoundCampaignState.StageTask.CLAIM_SUPPLY), "existing SUR team completes a task");
        long cooldownAt = clock();
        check(campaignState.tryActivateSilence(player.getUUID(), cooldownAt), "existing team starts a real shared cooldown");
        ServerPlayer partner = createPlayer(server.overworld(), "ModePartner");
        partner.getInventory().setItem(7, diamond.copy());
        check(new TeamSurvivalProfiles().tryCapture(partner), "late join fixture writes an authentic survival checkpoint");
        var checkpoint = profile.resolveSibling(partner.getUUID() + ".dat");
        byte[] saved = Files.readAllBytes(checkpoint);
        check(partner.teleportTo(lobby(), partner.getX(), partner.getY(), partner.getZ(), Set.of(), 0, 0, false),
            "late join fixture returns from the lobby");
        partner.getInventory().setItem(7, new ItemStack(Items.GOLD_INGOT, 3));
        byte[] invalid = {1, 2, 3};
        Files.write(checkpoint, invalid);
        try {
            manager.onPlayerJoin(partner);
            call(manager, "syncJoinedPlayer", new Class<?>[] {ServerPlayer.class, MinecraftServer.class}, partner, server);
            check(engine.teamForPlayer(partner.getUUID()) == null && campaignState.teamForPlayer(partner.getUUID()) == null,
                "failed restore defers admission to both cooperative rosters");
            check(partner.level() == lobby() && partner.getInventory().getItem(7).is(Items.GOLD_INGOT)
                    && java.util.Arrays.equals(invalid, Files.readAllBytes(checkpoint)),
                "failed restore preserves the lobby inventory and checkpoint bytes");
        } finally { Files.write(checkpoint, saved); }
        manager.onPlayerJoin(partner);
        call(manager, "syncJoinedPlayer", new Class<?>[] {ServerPlayer.class, MinecraftServer.class}, partner, server);
        check(engine.teamForPlayer(partner.getUUID()) == 1 && partner.level() == server.overworld(), "new player joins a running SUR cooperative team");
        check(ItemStack.matches(diamond, partner.getInventory().getItem(7)) && Files.notExists(checkpoint),
            "successful retry restores and consumes the original checkpoint");
        check(campaignState.teamForPlayer(partner.getUUID()) == 1, "campaign roster includes the late joiner");
        check(campaignState.completedTasks(1).contains(RoundCampaignState.StageTask.CLAIM_SUPPLY), "late join does not reset tasks");
        check(campaignState.silenceCooldownRemainingTicks(1, cooldownAt) == RoundCampaignState.SILENCE_COOLDOWN_TICKS,
            "late join does not reset cooldowns");
        check(manager.shouldCancelFriendlyFire(player, partner), "SUR manager blocks friendly fire");
        check(manager.magic().state().learned(player.getUUID()).contains("fire_bolt"), "late join does not reset existing knowledge");
        manager.stop(server);
        removePlayer(partner);
        System.out.println("PLAY_SUR_PASS solo=true snapshotComponents=true xp=true position=true blocks=true midJoin=true transientProfiles=130");
    }


    private void survivalWorldIsolation() throws Exception {
        ServerLevel original = server.overworld();
        GameRules rules = original.getGameRules();
        rules.set(GameRules.SHOW_DEATH_MESSAGES, true, server);
        rules.set(GameRules.IMMEDIATE_RESPAWN, false, server);
        rules.set(GameRules.LOCATOR_BAR, true, server);
        rules.set(GameRules.MOB_GRIEFING, true, server);
        call(manager, "applyManagedWorldRules", new Class<?>[]{MinecraftServer.class}, server);
        check(rules.get(GameRules.SHOW_DEATH_MESSAGES), "managed rules preserve the original death-message rule");
        check(!rules.get(GameRules.IMMEDIATE_RESPAWN), "managed rules preserve the original death screen");
        check(rules.get(GameRules.LOCATOR_BAR), "managed rules preserve the original locator bar");
        command("tlb mode sur");
        command("tlb border on");
        command("tlb objectives on");
        manager.start(server);
        check(player.level() == original, "SUR enters the real overworld");
        survivalTreasure(original);
        check(((Map<?, ?>) field(campaign.getClass(), campaign, "savedBorders")).isEmpty(), "SUR never captures or drives vanilla borders");
        check(field(campaign.getClass(), campaign, "controlPoint") == null, "SUR has no arena objective");
        set(manager.getClass(), manager, "matchStartTick", clock() - 300000L);
        manager.onServerTick(server);
        check(!(Boolean) field(manager.getClass(), manager, "autoNetherPortalsSpawned"), "SUR suppresses automatic portals");
        check(!(Boolean) field(manager.getClass(), manager, "supplyDropsSpawned"), "SUR suppresses automatic supply drops");
        manager.stop(server);
        command("tlb border off");
        command("tlb objectives off");
        check(rules.get(GameRules.SHOW_DEATH_MESSAGES) && !rules.get(GameRules.IMMEDIATE_RESPAWN), "start/stop leaves SUR rules alone");
        System.out.println("SUR_WORLD_ISOLATION_PASS vanillaWorld=true timedEventsSkipped=true configuredBorderIgnored=true");
    }

    private void survivalTreasure(ServerLevel world) {
        BlockPos at = new BlockPos(63, world.getMaxY() - 22, 61);
        change(world, at, Blocks.CHEST.defaultBlockState());
        var chest = (net.minecraft.world.level.block.entity.ChestBlockEntity) world.getBlockEntity(at);
        chest.setLootTable(net.minecraft.world.level.storage.loot.BuiltInLootTables.ANCIENT_CITY, 43L);
        chest.unpackLootTable(player);
        int books = 0, apples = 0, vanilla = 0;
        for (int slot = 0; slot < chest.getContainerSize(); slot++) {
            ItemStack stack = chest.getItem(slot);
            if (stack.isEmpty()) continue;
            var spell = TeamMagicController.spell(stack);
            if (spell != null) {
                check(spell.tier() >= 5, "SUR treasure draws from the high-tier pool");
                books++;
                chest.setItem(slot, ItemStack.EMPTY);
            } else if (stack.getItem() instanceof TeamMagicItem item) {
                check(item.kind() == TeamMagicItem.Kind.MANA_APPLE, "SUR treasure has the expected companion");
                apples += stack.getCount();
                chest.setItem(slot, ItemStack.EMPTY);
            } else if (stack.getItem() instanceof com.teamlifebind.gear.GunModuleItem) {
                throw new AssertionError("SUR treasure must not contain a gun module");
            } else vanilla++;
        }
        check(books == 1 && apples == 2 && vanilla > 0, "actual SUR loot adds one spell and two apples to vanilla loot");
        chest.unpackLootTable(player);
        for (int slot = 0; slot < chest.getContainerSize(); slot++) {
            check(!(chest.getItem(slot).getItem() instanceof TeamMagicItem), "reopening an exhausted SUR chest cannot replenish magic");
        }
    }

    private void spellReference() throws Exception {
        var spell = SpellCatalogue.byId("hourglass_end");
        ItemStack book = manager.magic().createBook(spell, player);
        book.set(DataComponents.CUSTOM_NAME, Component.literal("Personal Time Book"));
        book.set(DataComponents.LORE, new net.minecraft.world.item.component.ItemLore(List.of(Component.literal("Legacy tooltip"))));
        player.getInventory().setItem(5, book);
        manager.magic().login(player);
        check(book.getHoverName().getString().equals("Personal Time Book")
            && book.get(DataComponents.LORE).lines().stream().anyMatch(line -> line.getString().contains("/tlb magic inspect")),
            "existing native books refresh their tooltip without rewriting their custom name");
        check(command("tlb magic inspect " + spell.id()) == 1, "the native command tree exposes spell inspection");
        String description = manager.text(player, "magic.book.description", spell.zhDescription(), spell.enDescription());
        check(messages.getOrDefault(player.getUUID(), List.of()).contains(description),
            "inspection returns the complete configured conditions and actions");
        player.getInventory().setItem(5, ItemStack.EMPTY);
    }

    private void arenaReset() throws Exception {
        command("tlb mode pve");
        changeClientLanguage(player, "zh_cn");
        manager.start(server);
        check(engine.isRunning(), "arena reset fixture starts a match");
        checkStartNotice("zh_cn");
        check(server.overworld().getGameRules().get(GameRules.MOB_GRIEFING), "PVE mob griefing cannot alter the vanilla rules");
        check(!server.overworld().getGameRules().get(GameRules.IMMEDIATE_RESPAWN), "PVE cannot change the vanilla death screen");
        var arena = player.level();
        var portal = ((net.minecraft.world.level.block.EndPortalBlock) Blocks.END_PORTAL)
            .getPortalDestination(arena, player, player.blockPosition());
        check(portal != null && portal.newLevel().dimension().equals(com.teamlifebind.arena.ArenaDimensions.END),
            "arena End portal prepares its platform only in the disposable End");
        BlockPos marker = new BlockPos(64, 110, 64);
        BlockPos chest = marker.above();
        Map<ResourceKey<Level>, ServerLevel> previous = new LinkedHashMap<>();
        Map<ResourceKey<Level>, UUID> dropped = new LinkedHashMap<>();
        for (String name : List.of("battle_overworld", "battle_nether", "battle_end")) {
            var key = ResourceKey.create(Registries.DIMENSION, Identifier.fromNamespaceAndPath("teamlifebind", name));
            ServerLevel old = server.getLevel(key);
            previous.put(key, old);
            change(old, marker, Blocks.DIAMOND_BLOCK.defaultBlockState());
            change(old, chest, Blocks.CHEST.defaultBlockState());
            ((net.minecraft.world.Container) old.getBlockEntity(chest)).setItem(0, new ItemStack(Items.DIAMOND, 4));
            var item = new net.minecraft.world.entity.item.ItemEntity(old, 64.5, 112, 64.5, new ItemStack(Items.EMERALD));
            check(old.addFreshEntity(item), "arena fixture spawned a previous-round entity");
            dropped.put(key, item.getUUID());
            check(old.getBlockState(marker).is(Blocks.DIAMOND_BLOCK), "fixture placed the previous round's marker");
        }
        change(server.overworld(), marker, Blocks.EMERALD_BLOCK.defaultBlockState());
        manager.stop(server);
        check(player.level() == lobby(), "stop sends the player out of the old arena");
        changeClientLanguage(player, "fr_fr");
        manager.start(server);
        check(engine.isRunning(), "arena reset fixture starts a second match in the same server");
        checkStartNotice("en_us");
        for (var entry : previous.entrySet()) {
            var next = server.getLevel(entry.getKey());
            check(next != entry.getValue(), "new match reused the previous ServerLevel for " + entry.getKey());
            check(!next.getBlockState(marker).is(Blocks.DIAMOND_BLOCK),
                "new round still contains the previous round's block at the same coordinates");
            check(!next.getBlockState(chest).is(Blocks.CHEST), "old inventory block was retained");
            check(next.getEntity(dropped.get(entry.getKey())) == null, "old arena entity was retained");
        }
        manager.onServerTick(server);
        check(server.overworld().getBlockState(marker).is(Blocks.EMERALD_BLOCK), "arena reset touched the persistent SUR overworld");
        manager.stop(server);
        command("tlb mode sur");
        changeClientLanguage(player, "en_us");
        System.out.println("ARENA_RESET_PASS sameServer=true threeLevels=true blockReset=true containerReset=true entityReset=true survivalIntact=true");
    }

    private void checkStartNotice(String language) throws Exception {
        var notices = (Map<?, ?>) field(manager.getClass(), manager, "importantNotices");
        Object notice = notices.get(player.getUUID());
        check(manager.effectiveLanguageCode(player).equals(language), "correct language for the arena HUD");
        check(notice != null && call(notice, "message").equals(manager.text(player, "match.notice.start.title")),
            "arena start notice follows the viewer's language");
    }

    private void pvpCompatibility() throws Exception {
        command("tlb mode pvp");
        command("tlb border on");
        check(rules().playMode() == PlayMode.PVP, "real command selects PVP");
        manager.start(server);
        check(!engine.isRunning(), "PVP retains the two-player/team threshold");
        ServerPlayer rival = createPlayer(lobby(), "ModeRival");
        manager.start(server);
        check(engine.isRunning() && engine.configuredTeamCount() == 2, "two-player PVP starts with two teams");
        check(!engine.teamForPlayer(player.getUUID()).equals(engine.teamForPlayer(rival.getUUID())), "PVP keeps separate teams");
        check(!manager.shouldCancelFriendlyFire(player, rival), "opposing PVP teams may fight");
        ((Map<?,?>)field(manager.getClass(),manager,"pendingMatchObservations")).clear();
        check(manager.utilityParticipant(player)&&manager.utilityParticipant(rival),"border fixture completes initial player observation");
        TeamCampaignController borderController=(TeamCampaignController)campaign;
        long roundStart=(Long)field(borderController.getClass(),borderController,"startTick");
        int warning=visuals(player,WorldVfxPayload.Kind.BORDER_WARNING),rivalWarning=visuals(rival,WorldVfxPayload.Kind.BORDER_WARNING);
        // Co-located opponents must each receive one own warning, not each other's events.
        rival.setPos(player.position());
        jumpTo(roundStart+com.teamlifebind.common.RoundCampaignState.BORDER_WARNING_TICKS-20);borderController.tick(server);
        check(visuals(player,WorldVfxPayload.Kind.BORDER_WARNING)==warning,"border warning does not fire early");
        jumpTo(clock()+20);borderController.tick(server);
        check(visuals(player,WorldVfxPayload.Kind.BORDER_WARNING)==warning+1&&visuals(rival,WorldVfxPayload.Kind.BORDER_WARNING)==rivalWarning+1,
            "border warning is sent once to each participant privately");
        jumpTo(clock()+20);borderController.tick(server);
        check(visuals(player,WorldVfxPayload.Kind.BORDER_WARNING)==warning+1,"repeated ticks cannot repeat the border warning");
        command("tlb mode sur");
        check(rules().playMode() == PlayMode.PVP, "running PVP rejects mode changes");
        manager.stop(server);
        command("tlb border off");
        command("tlb mode LIMITED_LIVES");
        check(rules().playMode() == PlayMode.PVP && rules().matchMode() == MatchMode.LIMITED_LIVES, "legacy sub-mode command preserves PVP");
        command("tlb mode DRAGON_HUNT");
        check(rules().playMode() == PlayMode.PVP && rules().matchMode() == MatchMode.DRAGON_HUNT, "legacy dragon sub-mode remains available");
        removePlayer(rival);
        System.out.println("PLAY_PVP_PASS threshold=true teams=true combat=true legacyMode=true");
    }

    private void survivalDeathBoundaries(boolean naturalDeath) throws Exception {
        manager.start(server);
        check(engine.isRunning() && rules().playMode() == PlayMode.SUR, "offline death regression starts a real SUR round");
        TeamSurvivalProfiles profiles = (TeamSurvivalProfiles) field(manager.getClass(), manager, "survivalProfiles");
        ServerPlayer offline = createPlayer(lobby(), "ModeOfflineVictim");
        manager.onPlayerJoin(offline);
        call(manager, "syncJoinedPlayer", new Class<?>[] {ServerPlayer.class, MinecraftServer.class}, offline, server);
        UUID id = offline.getUUID();
        var directory = server.getWorldPath(LevelResource.ROOT).resolve("data/teamlifebind-survival");
        var snapshot = directory.resolve(id + ".dat");
        var marker = directory.resolve(id + ".dead");
        ItemStack stale = new ItemStack(Items.EMERALD, 23);
        stale.set(DataComponents.CUSTOM_NAME, Component.literal("Offline death stale inventory sentinel"));
        offline.getInventory().setItem(6, stale.copy());
        offline.totalExperience = 4321; offline.experienceLevel = 30; offline.experienceProgress = .25F;
        manager.onPlayerLeave(id, server);
        removePlayer(offline);
        check(Files.isRegularFile(snapshot), "offline player has a genuine survival snapshot before a team wipe");
        int beforeRecap = messages.getOrDefault(player.getUUID(), List.of()).size();
        if (naturalDeath) {
            ServerLevel world = player.level();
            // Complete the normal client acknowledgement after the previous dimension transitions.
            player.hasChangedDimension();
            player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
            check(player.hurtServer(world, world.damageSources().genericKill(), Float.MAX_VALUE), "native SUR player receives lethal damage");
            check(player.isDeadOrDying(), "native SUR player actually dies");
            manager.onLivingDeath(player, world.damageSources().genericKill());
        } else {
            check(Boolean.TRUE.equals(call(manager, "campaignTeamWipe", new Class<?>[] {int.class, boolean.class}, 1, false)),
                "real SUR team wipe includes an offline teammate");
        }
        String trigger = naturalDeath ? player.getScoreboardName() : manager.text(player, "match.wipe.disconnect");
        check(messages.get(player.getUUID()).stream().skip(beforeRecap).anyMatch(line -> line.contains(trigger)
            && line.contains(manager.text(player, "match.wipe.respawn"))), "recap reports the triggering death or disconnect and actual respawn outcome");
        check(Files.isRegularFile(marker) && !Files.exists(snapshot), "offline team wipe persists a death marker and invalidates its inventory snapshot");
        manager.stop(server);
        check(!engine.isRunning() && Files.isRegularFile(marker), "offline death marker survives the round boundary");
        // The real player list replaces a dead entity. Stopping SUR no longer resets that entity in a lobby.
        if (player.isDeadOrDying()) {
            UUID survivor = player.getUUID();
            manager.onPlayerLeave(survivor, server);
            removePlayer(player);
            player = createPlayer(server.overworld(), "ModeRespawn", survivor);
            manager.onRespawn(player);
            check(player.level() == server.overworld(), "idle SUR keeps the vanilla respawn dimension");
        }
        manager.start(server);
        check(engine.isRunning(), "SUR restarts while an offline death marker is pending");
        offline = createPlayer(server.overworld(), "ModeOfflineVictimReturn", id);
        // Simulate vanilla playerdata loaded after the old campaign roster was cleared.
        offline.getInventory().setItem(6, stale.copy());
        offline.totalExperience = 4321; offline.experienceLevel = 30; offline.experienceProgress = .25F;
        manager.onPlayerJoin(offline);
        call(manager, "syncJoinedPlayer", new Class<?>[] {ServerPlayer.class, MinecraftServer.class}, offline, server);
        check(!Files.exists(marker), "successful rejoin consumes the persistent offline death marker");
        check(!ItemStack.matches(stale, offline.getInventory().getItem(6)), "next-round rejoin cannot resurrect stale vanilla inventory");
        check(offline.totalExperience == 0 && offline.experienceLevel == 0 && offline.experienceProgress == 0F,
            "next-round rejoin cannot resurrect stale vanilla XP");

        boolean keepInventory = server.overworld().getGameRules().get(GameRules.KEEP_INVENTORY);
        try {
            server.overworld().getGameRules().set(GameRules.KEEP_INVENTORY, true, server);
            offline.getInventory().setItem(6, stale.copy());
            offline.totalExperience = 321; offline.experienceLevel = 9; offline.experienceProgress = .5F;
            check(profiles.markOfflineDeath(server, id), "offline marker can be persisted for keepInventory semantics");
            check(new TeamSurvivalProfiles().applyOfflineDeath(offline), "a fresh helper applies the persisted marker");
            check(ItemStack.matches(stale, offline.getInventory().getItem(6)) && offline.totalExperience == 321,
                "offline death respects vanilla keepInventory when it is enabled");
        } finally { server.overworld().getGameRules().set(GameRules.KEEP_INVENTORY, keepInventory, server); }

        check(profiles.tryCapture(offline) && Files.isRegularFile(snapshot), "online pending-respawn regression starts with a valid snapshot");
        call(manager, "campaignPendingOfflineRespawn", new Class<?>[] {ServerPlayer.class}, offline);
        check(!Files.exists(snapshot) && offline.isSpectator(), "pending offline respawn invalidates the snapshot before spectator transition");
        @SuppressWarnings("unchecked") Map<UUID, ?> pending = (Map<UUID, ?>) field(manager.getClass(), manager, "pendingRespawns");
        pending.remove(id);
        offline.setGameMode(GameType.SURVIVAL);
        check(profiles.tryCapture(offline) && Files.isRegularFile(snapshot), "online lock regression starts with a valid snapshot");
        call(manager, "campaignLockPlayer", new Class<?>[] {ServerPlayer.class}, offline);
        check(!Files.exists(snapshot) && offline.isSpectator(), "permanent respawn lock invalidates the snapshot before spectator transition");
        manager.stop(server);
        removePlayer(offline);
        System.out.println("PLAY_SUR_DEATH_PASS naturalDeath=" + naturalDeath + " offlineWipe=true acrossRounds=true staleInventoryCleared=true staleXpCleared=true keepInventory=true pendingAndLockInvalidated=true");
    }

    private void dungeon() throws Exception {
        command("tlb mode pve"); command("tlb pve hard");
        manager.start(server);
        command("tlb pve easy");
        check(rules().pveDifficulty() == PveDifficulty.HARD && waves.difficulty() == PveDifficulty.HARD, "running PVE captures difficulty and rejects changes");
        check(engine.isRunning() && engine.configuredTeamCount() == 1, "solo PVE starts through original manager");
        ServerLevel arena = player.level();
        check(arena != server.overworld() && arena != lobby(), "PVE uses a separate competition dimension");
        check(!arena.getGameRules().get(GameRules.MOB_GRIEFING), "PVE disables destructive mob griefing");
        @SuppressWarnings("unchecked") Map<UUID, ?> observations = (Map<UUID, ?>) field(manager.getClass(), manager, "pendingMatchObservations");
        observations.clear();
        BlockPos base = player.blockPosition();
        int platformY = arena.getMaxY() - 12;
        for (int dx = -48; dx <= 48; dx++) for (int dz = -48; dz <= 48; dz++) {
            change(arena, new BlockPos(base.getX() + dx, platformY, base.getZ() + dz), Blocks.STONE.defaultBlockState());
        }
        int chunkX = base.getX() >> 4, chunkZ = base.getZ() >> 4;
        ensureVisible(arena, chunkX - 4, chunkX + 4, chunkZ - 4, chunkZ + 4);
        player.snapTo(base.getX() + .5D, platformY + 1D, base.getZ() + .5D);
        call(pve, "start");
        boolean originalMobGriefing = (Boolean) field(pve.getClass(), pve, "savedMobGriefing");
        check(waves.phase() == PveWaveState.Phase.WAITING, "PVE starts with an initial preparation period");
        check(manager.pveHud(player).contains(manager.text(player, PveWaves.nameKey(1))), "waiting HUD previews the next named stage");
        ServerPlayer spectator = createPlayer(lobby(), "ModeSpectator");
        manager.onPlayerJoin(spectator);
        call(manager, "syncJoinedPlayer", new Class<?>[] {ServerPlayer.class, MinecraftServer.class}, spectator, server);
        check(engine.teamForPlayer(spectator.getUUID()) == null && spectator.isSpectator(), "new mid-run PVE player spectates");

        Mob stranger = EntityTypes.ZOMBIE.create(arena, EntitySpawnReason.COMMAND);
        check(stranger != null, "real unrelated zombie is constructible");
        stranger.setPos(player.position().add(0D, 0D, 7D)); stranger.setNoAi(true);
        check(arena.addFreshEntity(stranger), "real unrelated zombie enters world");
        encounterEntities.add(stranger);
        int previous = waves.remaining();
        manager.onLivingDeath(stranger, arena.damageSources().generic());
        check(waves.remaining() == previous, "unregistered natural mob callback cannot advance a wave");

        List<Mob> finalEnemies = List.of();
        for (int wave = 1; wave <= PveWaves.TOTAL_WAVES; wave++) {
            int arrivals=visuals(player,WorldVfxPayload.Kind.ENCOUNTER_SPAWN),clears=visuals(player,WorldVfxPayload.Kind.WAVE_CLEAR);
            jumpTo(waves.nextWaveTick());
            call(pve, "tick", new Class<?>[] {MinecraftServer.class}, server);
            check(waves.wave() == wave && waves.phase() == PveWaveState.Phase.FIGHTING, "real encounter spawns for wave " + wave);
            Map<UUID, Mob> enemies = enemies();
            check(!enemies.isEmpty() && enemies.size() == waves.remaining(), "all wave slots hold real native mobs " + wave);
            long bosses = enemies.values().stream().filter(enemy -> enemy instanceof Ravager).count();
            check(bosses == (wave == 5 || wave == 10 ? 1L : 0L), "boss appears only at 5/10: " + wave);
            check(visuals(player,WorldVfxPayload.Kind.ENCOUNTER_SPAWN)==arrivals+3,"each wave caps ordinary arrival VFX at three: "+wave);
            if (wave == 1) check(enemies.values().stream().allMatch(mob -> Math.abs(mob.getMaxHealth() - 27.0F) < 0.01F), "hard difficulty changes actual first-wave max health to 27");
            if (wave == 5 || wave == 10) verifyBossBar(enemies.values().stream().filter(mob -> mob instanceof Ravager).findFirst().orElseThrow(), spectator);
            BlockPos pillar = wave == 5 ? verifySiegeCharge(enemies.values().stream().filter(mob -> mob instanceof Ravager).findFirst().orElseThrow()) : null;
            if (wave == 3) verifyRangedDamage(enemies.values().stream().filter(mob -> mob.getType() == EntityTypes.SKELETON).findFirst().orElseThrow());
            for (Mob mob : enemies.values()) {
                encounterEntities.add(mob);
                check(arena.getEntity(mob.getUUID()) == mob, "encounter entity is indexed in the real world");
                check(mob.entityTags().contains("tlb_pve_encounter"), "encounter entity has ownership marker");
                if (mob.getType() == EntityTypes.SKELETON || mob.getType() == EntityTypes.STRAY)
                    check(mob.getMainHandItem().is(Items.BOW), "ranged enemies have a bow");
            }
            if (wave == 1) {
                Mob removed = enemies.values().iterator().next();
                int remaining = waves.remaining();
                removed.discard();
                jumpTo(clock() + 10L);
                call(pve, "tick", new Class<?>[] {MinecraftServer.class}, server);
                check(waves.wave() == 1 && waves.remaining() == remaining && waves.phase() == PveWaveState.Phase.FIGHTING,
                    "a removed mob is replaced without kill credit or a free wave clear");
                check(!enemies().containsKey(removed.getUUID()) && enemies().size() == remaining, "missing slot receives a new real mob");
                check(visuals(player,WorldVfxPayload.Kind.ENCOUNTER_SPAWN)==arrivals+3,"replacement mob does not bypass the wave visual cap");
                replacements++;
            }
            List<Mob> active = List.copyOf(enemies().values());
            finalEnemies = active;
            for (Mob enemy : active) {
                check(enemy.hurtServer(arena, arena.damageSources().genericKill(), Float.MAX_VALUE), "real native damage accepts lethal hit");
                check(enemy.isDeadOrDying(), "native enemy actually died");
                manager.onLivingDeath(enemy, arena.damageSources().genericKill());
                realDeaths++;
            }
            check(waves.remaining() == 0, "real death callbacks clear exactly this wave " + wave);
            check(bossBars().isEmpty(), "death of the tracked boss removes its bar immediately");
            if (pillar != null) check(arena.getBlockState(pillar).isAir() && arena.getBlockState(pillar.above(2)).isAir(),
                "boss death removes the temporary three-block pillar");
            check(((Map<?, ?>) field(pve.getClass(), pve, "attackScales")).isEmpty(), "dead enemies retain no projectile strength records");
            check(waves.summary(clock()).defeats() == realDeaths, "team defeat total counts only actual accepted deaths");
            jumpTo(clock() + 10L);
            call(pve, "tick", new Class<?>[] {MinecraftServer.class}, server);
            check(visuals(player,WorldVfxPayload.Kind.WAVE_CLEAR)==clears+(wave<PveWaves.TOTAL_WAVES?1:0),
                "intermission shows one clear effect; final wave keeps its separate victory: "+wave);
            if (wave < PveWaves.TOTAL_WAVES) {
                check(waves.phase() == PveWaveState.Phase.WAITING && waves.wave() == wave, "wave clear enters intermission " + wave);
                check(waves.claimReward() == null, "controller has consumed the wave reward exactly once");
                List<ItemStack> after = inventory(player);
                int xp = player.totalExperience;
                for (Mob enemy : active) manager.onLivingDeath(enemy, arena.damageSources().genericKill());
                jumpTo(clock() + 10L);
                call(pve, "tick", new Class<?>[] {MinecraftServer.class}, server);
                check(matches(after, inventory(player)) && xp == player.totalExperience, "duplicate deaths/ticks cannot repeat rewards " + wave);
                check(visuals(player,WorldVfxPayload.Kind.WAVE_CLEAR)==clears+1,"duplicate reward processing emits no extra clear effect");
            }
        }
        check(waves.completed() && engine.isRunning() && player.level() == arena,
            "tenth clear preserves the live arena for the final reward presentation");
        check(waves.claimReward() == null, "final reward is consumed exactly once");
        List<ItemStack> finalInventory = inventory(player);
        int finalXp = player.totalExperience;
        PveWaveState.Summary summary = waves.summary(clock());
        check(summary.clearedWaves() == 10 && summary.defeats() == 78 && summary.difficulty() == PveDifficulty.HARD, "completion summary records the captured difficulty and whole run");
        String expectedSummary = manager.text(player, "play.pve.summary", manager.text(player, summary.difficulty().languageKey()), 10, 10, 78, summary.elapsedLabel());
        check(messages.get(player.getUUID()).stream().filter(expectedSummary::equals).count() == 1L, "the real completion message is emitted once");
        var previousDifficulty = arena.getDifficulty();
        try {
            command("difficulty peaceful"); jumpTo(clock() + 10L);
            call(pve, "tick", new Class<?>[] {MinecraftServer.class}, server);
            check(engine.isRunning() && waves.completed(), "a completed run cannot turn into a failure when world difficulty changes during extraction");
        } finally { command("difficulty " + previousDifficulty.name().toLowerCase(java.util.Locale.ROOT)); }
        long completedAt = (Long) field(pve.getClass(), pve, "completedAt");
        check(completedAt >= 0L, "final reward starts the extraction clock");
        for (Mob enemy : finalEnemies) manager.onLivingDeath(enemy, arena.damageSources().genericKill());
        jumpTo(completedAt + 390L);
        call(pve, "tick", new Class<?>[] {MinecraftServer.class}, server);
        check(engine.isRunning() && waves.completed(), "reward presentation remains open until the full twenty seconds");
        check(waves.summary(clock()).equals(summary), "completion elapsed time stops before the twenty-second showcase");
        check(messages.get(player.getUUID()).stream().filter(expectedSummary::equals).count() == 1L, "repeated completed ticks do not duplicate the result");
        check(matches(finalInventory, inventory(player)) && finalXp == player.totalExperience,
            "duplicate final deaths and presentation ticks cannot repeat rewards");
        jumpTo(completedAt + 400L);
        call(pve, "tick", new Class<?>[] {MinecraftServer.class}, server);
        check(!engine.isRunning() && player.level() == lobby(), "completed run returns to lobby after twenty seconds");
        check(enemies().isEmpty() && waves.phase() == PveWaveState.Phase.IDLE, "completed encounter is cleared");
        check(arena.getGameRules().get(GameRules.MOB_GRIEFING) == originalMobGriefing, "completion restores mob griefing rule");
        for (Mob enemy : finalEnemies) check(enemy.isRemoved() || enemy.isDeadOrDying(), "final boss group is no longer alive");
        check(stranger.isAlive() && !stranger.isRemoved(), "PVE cleanup preserves unrelated native creatures");
        removePlayer(spectator);
        System.out.println("PLAY_PVE_PASS waves=10 realDeaths=" + realDeaths + " missingReplacements=" + replacements + " rewardOnce=true finalPresentationTicks=400 finalCleanup=true");
    }

    @SuppressWarnings("unchecked") private Map<UUID, ServerBossEvent> bossBars() throws Exception { return (Map<UUID, ServerBossEvent>) field(pve.getClass(), pve, "bossBars"); }
    @SuppressWarnings("unchecked") private void roguelike() throws Exception {
        command("tlb mode rg"); command("tlb pve normal");
        int dialogs = dialogPackets.getOrDefault(player.getUUID(), 0);
        manager.openLobbyMenu(player);
        player.containerMenu.clicked(51, 0, net.minecraft.world.inventory.ContainerInput.PICKUP, player);
        check(dialogPackets.getOrDefault(player.getUUID(), 0) == dialogs + 1, "the lobby button opens the vanilla code input dialog");
        check(command("tlb rg replay FFFFFFFFFFFFFFFF") == 1 && command("tlb rg replay invalid") == 0, "replay command validates the unsigned code");
        manager.start(server);
        check(((TeamRogueController) call(pve, "rogue")).state().seed() == -1L, "the actual RG start consumes the selected seed");
        check(command("tlb rg replay 123") == 0, "an active encounter locks the next-code selection");
        check(rules().playMode() == PlayMode.RG && engine.isRunning(), "RG starts through the real mode command and manager");
        ((Map<?, ?>) field(manager.getClass(), manager, "pendingMatchObservations")).clear();
        ServerLevel arena = player.level(); BlockPos base = player.blockPosition(); int height = arena.getMaxY() - 12;
        for (int x = -48; x <= 48; x++) for (int z = -48; z <= 48; z++) change(arena, new BlockPos(base.getX() + x, height, base.getZ() + z), Blocks.STONE.defaultBlockState());
        ensureVisible(arena, (base.getX() >> 4) - 4, (base.getX() >> 4) + 4, (base.getZ() >> 4) - 4, (base.getZ() >> 4) + 4);
        player.snapTo(base.getX() + .5D, height + 1D, base.getZ() + .5D); call(pve, "start");
        TeamRogueController routes = (TeamRogueController) call(pve, "rogue");
        var run = routes.state();
        check(run.waitingForChoice() && player.containerMenu != player.inventoryMenu, "RG opens a real route inventory for the participant");
        long seed = coveringRogueSeed(); run.start(seed, 1, PveDifficulty.NORMAL); command("tlb rg");
        var staleMenu = player.containerMenu;
        ServerPlayer outsider = createPlayer(arena, "RogueOutsider"); outsider.setGameMode(GameType.SPECTATOR);
        check(!manager.rogueCommand(outsider, 1) && run.totalRelics() == 0, "unassigned spectator cannot choose or gain a relic");
        jumpTo(clock() + 1000); call(pve, "tick", new Class<?>[]{MinecraftServer.class}, server);
        check(waves.wave() == 0 && enemies().isEmpty() && run.waitingForChoice(), "encounters wait for a route even after the old countdown elapsed");
        var foreign = Identifier.fromNamespaceAndPath("probe", "unrelated_armor");
        var armor = player.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.ARMOR);
        armor.addTransientModifier(new net.minecraft.world.entity.ai.attributes.AttributeModifier(foreign, 1.25D, net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_VALUE));
        int kills = 0;
        for (int floor = 1; floor <= 10; floor++) {
            command("tlb rg"); var menu = player.containerMenu;
            List<ItemStack> before = inventory(player);
            menu.clicked(10, 0, net.minecraft.world.inventory.ContainerInput.QUICK_MOVE, player);
            check(run.waitingForChoice() && matches(before, inventory(player)), "route icons cannot be shift-clicked into the inventory");
            var choice = run.offers().stream().filter(route -> run.level(route.relic()) == 0).findFirst().orElse(run.offers().getFirst());
            int locked=visuals(player,WorldVfxPayload.Kind.ROUTE_LOCK);
            var arenaPosition=player.position();var choiceAnchor=manager.campaignCenter();
            player.setPos(net.minecraft.world.phys.Vec3.atCenterOf(choiceAnchor.pos()));outsider.setPos(player.position());
            menu.clicked(7 + choice.slot() * 3, 0, net.minecraft.world.inventory.ContainerInput.PICKUP, player);
            check(!run.waitingForChoice() && run.totalRelics() == floor, "real menu awards one shared relic on floor " + floor);
            check(visuals(player,WorldVfxPayload.Kind.ROUTE_LOCK)==locked+1,"accepted route choice emits one star map");
            check(visuals(outsider,WorldVfxPayload.Kind.ROUTE_LOCK)==0,"unassigned spectators receive no route star map");
            menu.clicked(7 + choice.slot() * 3, 0, net.minecraft.world.inventory.ContainerInput.PICKUP, player);
            check(run.totalRelics() == floor, "replayed native menu click grants no extra relic");
            check(visuals(player,WorldVfxPayload.Kind.ROUTE_LOCK)==locked+1,"replayed choice emits no extra star map");
            player.setPos(arenaPosition);
            verifyRogueModifiers(run, true);
            if (run.level(com.teamlifebind.common.RogueRun.Relic.MANA_SPRING) > 0) {
                jumpTo(((clock() + 39) / 20) * 20);
                manager.magic().state().drainMana(player.getUUID(), 40, clock());
                int mana = manager.magic().state().mana(player.getUUID(), clock()); routes.tick();
                int restored = manager.magic().state().mana(player.getUUID(), clock());
                check(restored == mana + 2 * run.level(com.teamlifebind.common.RogueRun.Relic.MANA_SPRING), "mana relic restores its actual extra mana");
                routes.tick(); check(manager.magic().state().mana(player.getUUID(), clock()) == restored, "same-tick relic update cannot farm mana");
            }
            var plan = run.plan(); jumpTo(waves.nextWaveTick()); call(pve, "tick", new Class<?>[]{MinecraftServer.class}, server);
            check(waves.phase() == PveWaveState.Phase.FIGHTING && enemies().size() == plan.spawns().size(), "chosen random route spawns its complete real encounter");
            check(plan.spawns().stream().map(PveWaves.Spawn::kind).sorted().toList().equals(enemies().values().stream()
                .map(mob -> PveWaves.Kind.valueOf(net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(mob.getType()).getPath().toUpperCase(java.util.Locale.ROOT))).sorted().toList()), "actual enemies match the selected theme and threat count");
            if (floor == 5 || floor == 10) check(bossBars().size() == 1, "RG boss uses the live boss bar");
            player.getInventory().clearContent();
            int tier = run.rewardTier(new PveWaveState.Reward(floor, plan.boss(), floor == 10, plan.rewardTier()));
            int provisions = run.level(com.teamlifebind.common.RogueRun.Relic.PROVISIONER);
            for (Mob enemy : List.copyOf(enemies().values())) { enemy.hurtServer(arena, arena.damageSources().genericKill(), Float.MAX_VALUE); manager.onLivingDeath(enemy, arena.damageSources().genericKill()); kills++; }
            jumpTo(clock() + 10); call(pve, "tick", new Class<?>[]{MinecraftServer.class}, server);
            check(waves.summary(clock()).defeats() == kills, "RG result counts the actual random enemy population");
            var books = inventory(player).stream().map(TeamMagicController::spell).filter(java.util.Objects::nonNull).toList();
            check(books.size() == 1 && books.getFirst().tier() == tier, "scholar modifies the real awarded book tier");
            int food = inventory(player).stream().filter(stack -> stack.is(Items.COOKED_BEEF)).mapToInt(ItemStack::getCount).sum();
            check(food == (plan.boss() ? 12 : 4) + 4 * provisions, "provisioner adds the expected real reward food");
            if (floor < 10) check(run.waitingForChoice() && run.floor() == floor + 1, "clear opens the next route exactly once");
        }
        check(run.relics().size() == 8 && run.totalRelics() == 10 && run.completed(), "full RG run exercises all eight relics");
        check(command("tlb rg replay " + Long.toUnsignedString(seed, 16)) == 1, "settlement accepts its replay action during extraction");
        long completedAt = (Long) field(pve.getClass(), pve, "completedAt"); jumpTo(completedAt + 400);
        call(pve, "tick", new Class<?>[]{MinecraftServer.class}, server);
        check(!engine.isRunning() && !run.active() && run.relics().isEmpty(), "RG completion returns to lobby and clears run growth");
        verifyRogueModifiers(run, false);
        check(armor.getModifier(foreign) != null, "RG cleanup preserves unrelated attribute modifiers"); armor.removeModifier(foreign);
        removePlayer(outsider);
        manager.start(server); ((Map<?, ?>) field(manager.getClass(), manager, "pendingMatchObservations")).clear();
        check(run.seed() == seed && routes.nextCode().isEmpty(), "replay survives settlement cleanup and is consumed only once");
        staleMenu.clicked(10, 0, net.minecraft.world.inventory.ContainerInput.PICKUP, player);
        check(run.totalRelics() == 0, "previous-run menu cannot award a relic in a new run");
        routes.chooseCurrent(player, 1);
        var campaignState = (RoundCampaignState) field(campaign.getClass(), campaign, "state");
        int credits = rules().respawnCredits();
        String failure = manager.text(player, "play.pve.failed");
        long failuresBefore = messages.get(player.getUUID()).stream().filter(failure::equals).count();
        for (int wipe = 1; wipe <= credits + 1; wipe++) {
            jumpTo(clock() + 20); call(campaign, "wipe", new Class<?>[]{int.class, boolean.class}, 1, false);
            if (wipe <= credits) check(engine.isRunning() && !campaignState.isEliminated(1) && campaignState.remainingRespawnCredits(1) == credits - wipe, "RG ordinary wipes spend the captured team respawn budget");
        }
        jumpTo(clock() + 10); call(campaign, "tick", new Class<?>[]{MinecraftServer.class}, server);
        check(!engine.isRunning() && !run.active(), "exhausted RG team finishes through the real campaign failure path");
        check(messages.get(player.getUUID()).stream().filter(failure::equals).count() == failuresBefore + 1, "RG exhaustion presents failure exactly once instead of a competitive draw");
        verifyRogueModifiers(run, false);
        check(run.offers().isEmpty() && player.containerMenu == player.inventoryMenu, "failed run closes route UI and clears pending choices");
        System.out.println("PLAY_RG_PASS floors=10 relicKinds=8 realDeaths=" + kills + " realMenus=true transientAttributes=true rewardTiers=true");
    }
    @SuppressWarnings("unchecked") private void rogueCooperation() throws Exception {
        ServerPlayer second = createPlayer(lobby(), "RogueSecond");
        ServerPlayer third = createPlayer(lobby(), "RogueThird");
        ServerPlayer fourth = createPlayer(lobby(), "RogueFourth");
        manager.start(server);
        ((Map<?, ?>) field(manager.getClass(), manager, "pendingMatchObservations")).clear();
        // This start chooses a new random arena. Prepare it just as the solo fixtures do;
        // otherwise an ocean seed can abort spawning before the UI assertion is reached.
        TeamCampaignController.Anchor cooperativeCenter=manager.campaignCenter();
        ServerLevel cooperativeWorld=server.getLevel(cooperativeCenter.dimension());
        BlockPos base=cooperativeCenter.pos();int floor=cooperativeWorld.getMaxY()-12;
        for(int x=-48;x<=48;x++)for(int z=-48;z<=48;z++)
            change(cooperativeWorld,new BlockPos(base.getX()+x,floor,base.getZ()+z),Blocks.STONE.defaultBlockState());
        ensureVisible(cooperativeWorld,(base.getX()>>4)-4,(base.getX()>>4)+4,(base.getZ()>>4)-4,(base.getZ()>>4)+4);
        for(ServerPlayer member:List.of(player,second,third,fourth))member.setPos(base.getX()+.5,floor+1,base.getZ()+.5);
        TeamRogueController routes = (TeamRogueController) call(pve, "rogue");
        var run = routes.state(); var ballot = routes.ballot();
        routes.open(player);
        var originalMenu = player.containerMenu;
        List<ItemStack> inventoryBefore = inventory(player);
        originalMenu.clicked(22, 0, net.minecraft.world.inventory.ContainerInput.PICKUP, player);
        check(player.containerMenu.getSlot(4).getItem().is(Items.COMPASS), "route summary opens the real full run panel");
        for (int slot = 19; slot <= 26; slot++) check(!player.containerMenu.getSlot(slot).getItem().isEmpty(), "run panel exposes every relic including unowned ranks");
        player.containerMenu.clicked(19, 0, net.minecraft.world.inventory.ContainerInput.QUICK_MOVE, player);
        player.containerMenu.clicked(19, 0, net.minecraft.world.inventory.ContainerInput.PICKUP, player);
        check(matches(inventoryBefore, inventory(player)), "run panel icons never become inventory items");
        player.containerMenu.clicked(40, 0, net.minecraft.world.inventory.ContainerInput.PICKUP, player);
        check(player.containerMenu.getSlot(4).getItem().is(Items.CLOCK), "panel back button returns to the current ballot");
        check(routes.chooseCurrent(player, 3) && ballot.participants() == 4 && run.totalRelics() == 0, "first of four votes does not grant a relic or start a wave");
        check(routes.chooseCurrent(player, 2) && ballot.submitted() == 1 && ballot.votesFor(3) == 0, "command vote changes replace the prior vote");
        check(player.containerMenu.getSlot(13).getItem().get(net.minecraft.core.component.DataComponents.LORE).lines().stream()
            .anyMatch(line -> line.getString().equals(manager.text(player, "rg.vote.yours"))), "open native menu refreshes its own-vote marker");
        routes.chooseCurrent(second, 1); routes.chooseCurrent(third, 1);
        UUID returningId = third.getUUID(); ServerLevel arena = player.level();
        removePlayer(third); jumpTo(((clock() + 39) / 20) * 20); routes.tick();
        check(ballot.participants() == 3 && ballot.submitted() == 2 && ballot.voteOf(returningId) == 0 && run.waitingForChoice(), "disconnect removes that player's vote without inventing a winner");
        third = createPlayer(arena, "RogueThirdReturn", returningId); manager.onPlayerJoin(third);
        ((Map<?, ?>) field(manager.getClass(), manager, "pendingMatchObservations")).clear();
        jumpTo(((clock() + 39) / 20) * 20); routes.tick();
        check(ballot.participants() == 4 && ballot.voteOf(returningId) == 0 && third.containerMenu != third.inventoryMenu, "reconnected participant gets the pending menu and a fresh vote");
        routes.chooseCurrent(third, 2); routes.chooseCurrent(fourth, 2);
        check(!run.waitingForChoice() && run.selected().slot() == 2 && run.totalRelics() == 1, "three of four matching votes resolve exactly one shared relic");
        long afterChoice = clock(); check(waves.nextWaveTick() >= afterChoice + 200, "resolved vote preserves the preparation delay");
        command("tlb rg"); var details = player.containerMenu;
        check(details.getSlot(4).getItem().is(Items.COMPASS) && details.getSlot(13).getItem().is(Items.MAP), "RG command shows current route and build after voting");
        jumpTo(waves.nextWaveTick()); call(pve, "tick", new Class<?>[]{MinecraftServer.class}, server);
        command("tlb rg"); details = player.containerMenu;
        String combatTitle = details.getSlot(4).getItem().getHoverName().getString();
        String expectedCombat = manager.text(player, "rg.details.fighting", waves.remaining());
        check(combatTitle.contains(expectedCombat), "combat panel reports the actual remaining encounter population: title=" + combatTitle + ", expected=" + expectedCombat + ", phase=" + waves.phase());
        details.clicked(40, 0, net.minecraft.world.inventory.ContainerInput.PICKUP, player);
        check(player.containerMenu == player.inventoryMenu, "combat panel close button returns control to the player");
        // Start a fresh encounter through its production controller for deadline and stale-view checks.
        call(pve, "clear"); call(pve, "start");
        originalMenu.clicked(10, 0, net.minecraft.world.inventory.ContainerInput.PICKUP, player);
        check(run.totalRelics() == 0 && ballot.submitted() == 0, "previous encounter inventory cannot cast into the new ballot");
        third.setGameMode(GameType.SPECTATOR); fourth.setGameMode(GameType.SPECTATOR);
        check(routes.open(third) && third.containerMenu.getSlot(4).getItem().is(Items.COMPASS), "original participants may inspect the build while spectating");
        check(!routes.chooseCurrent(third, 1), "spectating participants cannot vote");
        routes.chooseCurrent(player, 3); long voteAt = clock();
        jumpTo(voteAt + 380); routes.tick();
        check(run.waitingForChoice() && ballot.secondsRemaining(clock()) == 1, "one vote waits for the second active participant until the deadline");
        routes.chooseCurrent(player, 3);
        jumpTo(voteAt + 400); routes.tick();
        check(run.selected().slot() == 3 && run.totalRelics() == 1, "20-second timeout resolves an abstention and duplicate clicks cannot extend it");
        command("tlb rg"); var endedPanel = player.containerMenu;
        manager.stop(server);
        check(!run.active() && ballot.participants() == 0 && ballot.submitted() == 0 && player.containerMenu == player.inventoryMenu, "stop clears votes and closes build panels");
        check(!endedPanel.stillValid(player), "ended run panel is invalid after cleanup");
        removePlayer(second); removePlayer(third); removePlayer(fourth);
        System.out.println("PLAY_RG_COOP_PASS players=4 majority=true revote=true reconnect=true timeout=true livePanel=true readOnly=true");
    }
    private void verifyRogueModifiers(com.teamlifebind.common.RogueRun run, boolean active) {
        var relics = new com.teamlifebind.common.RogueRun.Relic[]{com.teamlifebind.common.RogueRun.Relic.BLADE, com.teamlifebind.common.RogueRun.Relic.ARMOR, com.teamlifebind.common.RogueRun.Relic.STRIDE, com.teamlifebind.common.RogueRun.Relic.FURY, com.teamlifebind.common.RogueRun.Relic.POISE};
        var attributes = List.of(net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE, net.minecraft.world.entity.ai.attributes.Attributes.ARMOR, net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED, net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_SPEED, net.minecraft.world.entity.ai.attributes.Attributes.KNOCKBACK_RESISTANCE);
        double[] perRank = {.12D, 2D, .06D, .1D, .1D};
        for (int index = 0; index < relics.length; index++) {
            var modifier = player.getAttribute(attributes.get(index)).getModifier(Identifier.fromNamespaceAndPath("teamlifebind", "rg_" + relics[index].name().toLowerCase(java.util.Locale.ROOT)));
            double expected = active ? run.level(relics[index]) * perRank[index] : 0D;
            check(expected == 0D ? modifier == null : modifier != null && Math.abs(modifier.amount() - expected) < 1E-9, "real relic modifier has expected strength or is absent after cleanup");
        }
    }
    private static long coveringRogueSeed() {
        for (long seed = 0; seed < 1000; seed++) {
            var sample = new com.teamlifebind.common.RogueRun(); sample.start(seed, 1, PveDifficulty.NORMAL);
            for (int floor = 1; floor <= 10; floor++) {
                var choice = sample.offers().stream().filter(route -> sample.level(route.relic()) == 0).findFirst().orElse(sample.offers().getFirst());
                sample.choose(choice.token(), choice.slot()); sample.advanceAfterWave(floor);
            }
            if (sample.relics().size() == 8) return seed;
        }
        throw new AssertionError("No fixture seed covers all relics");
    }
    private void verifyRangedDamage(Mob shooter) throws Exception {
        ServerLevel arena = player.level();
        Set<UUID> prior = new HashSet<>(); arena.getAllEntities().forEach(entity -> prior.add(entity.getUUID()));
        ((net.minecraft.world.entity.monster.skeleton.AbstractSkeleton) shooter).performRangedAttack(player, 1F);
        var arrows = iterable(arena.getAllEntities()).stream().filter(entity -> !prior.contains(entity.getUUID()))
            .filter(net.minecraft.world.entity.projectile.arrow.AbstractArrow.class::isInstance)
            .map(net.minecraft.world.entity.projectile.arrow.AbstractArrow.class::cast).toList();
        check(arrows.size() == 1 && arrows.getFirst().getOwner() == shooter, "actual ranged attack creates an owned native arrow");
        var arrow = arrows.getFirst();
        try {
            double expected = PveWaves.wave(3, 1, PveDifficulty.HARD).spawns().stream()
                .filter(spawn -> spawn.kind() == PveWaves.Kind.SKELETON).findFirst().orElseThrow().damageMultiplier();
            check(Math.abs(TeamLifeBindFabric.pveProjectileDamageScale(shooter) - expected) < 1E-9, "projectile strength uses the captured wave and difficulty");
            arrow.getRandom().setSeed(3751L); arrow.setBaseDamageFromMob(1F);
            double scaled = (Double) field(net.minecraft.world.entity.projectile.arrow.AbstractArrow.class, arrow, "baseDamage");
            arrow.setOwner(player); arrow.getRandom().setSeed(3751L); arrow.setBaseDamageFromMob(1F);
            double vanilla = (Double) field(net.minecraft.world.entity.projectile.arrow.AbstractArrow.class, arrow, "baseDamage");
            check(vanilla > 0 && Math.abs(scaled - vanilla * expected) < 1E-9, "real arrow mixin scales vanilla damage rather than the unrelated melee attribute");
            check(TeamLifeBindFabric.pveProjectileDamageScale(player) == 1D && TeamLifeBindFabric.pveProjectileDamageScale(null) == 1D, "players and ownerless arrows remain unscaled");
            arrow.setOwner(shooter); arrow.getRandom().setSeed(3751L); arrow.setBaseDamageFromMob(1F);
            check(Math.abs((Double) field(net.minecraft.world.entity.projectile.arrow.AbstractArrow.class, arrow, "baseDamage") - scaled) < 1E-9, "reinitializing mob damage never compounds its previous multiplier");
        } finally { arrows.forEach(Entity::discard); }
    }
    private void verifyBossBar(Mob boss, ServerPlayer outsider) throws Exception {
        check(bossBars().size() == 1 && !bossBars().containsKey(outsider.getUUID()), "only assigned same-world viewers receive a boss bar");
        ServerBossEvent first = bossBars().get(player.getUUID());
        check(first != null && first.getPlayers().contains(player) && first.getProgress() == 1F, "production boss bar starts at full actual health");
        int sent = bossPackets.getOrDefault(player.getUUID(), 0);
        check(sent > 0 && bossPackets.getOrDefault(outsider.getUUID(), 0) == 0, "boss add packets reach the assigned client only");
        call(pve, "updateBossBars", new Class<?>[] {MinecraftServer.class}, server);
        check(bossPackets.get(player.getUUID()) == sent, "unchanged boss bars do not send redundant network updates");
        check(first.getName().getString().contains(manager.text(player, "play.pve.boss." + waves.wave())), "boss bar name is localized");
        boss.setHealth(boss.getMaxHealth() / 2F);
        call(pve, "updateBossBars", new Class<?>[] {MinecraftServer.class}, server);
        check(Math.abs(first.getProgress() - .5F) < .001F, "actual boss damage updates visible progress");
        check(bossPackets.get(player.getUUID()) > sent, "actual boss damage sends a client update packet");
        sent = bossPackets.get(player.getUUID());
        ServerLevel arena = player.level(); var pos = player.position();
        player.teleportTo(lobby(), 64.5, 100, 64.5, Set.of(), 0F, 0F, false);
        call(pve, "updateBossBars", new Class<?>[] {MinecraftServer.class}, server);
        check(first.getPlayers().isEmpty() && bossBars().isEmpty(), "dimension exit detaches existing boss packets");
        check(bossPackets.get(player.getUUID()) > sent, "dimension exit sends a client removal packet");
        player.teleportTo(arena, pos.x, pos.y, pos.z, Set.of(), 0F, 0F, false);
        call(pve, "updateBossBars", new Class<?>[] {MinecraftServer.class}, server);
        check(bossBars().containsKey(player.getUUID()), "returning to the boss dimension restores the current bar");
        ServerBossEvent rejoined = bossBars().get(player.getUUID());
        int index = online.indexOf(player); online.remove(player);
        call(pve, "updateBossBars", new Class<?>[] {MinecraftServer.class}, server);
        check(rejoined.getPlayers().isEmpty() && bossBars().isEmpty(), "disconnected viewers leave no retained boss bar");
        online.add(index, player);
        call(pve, "updateBossBars", new Class<?>[] {MinecraftServer.class}, server);
    }

    private BlockPos verifySiegeCharge(Mob boss) throws Exception {
        ServerLevel world = player.level();
        BlockPos origin = boss.blockPosition();
        BlockPos pillar = BlockPos.betweenClosedStream(origin.offset(-12, -4, -12), origin.offset(12, 4, 12))
            .filter(pos -> world.getBlockState(pos).is(Blocks.CHISELED_STONE_BRICKS)
                && !world.getBlockState(pos.below()).is(Blocks.CHISELED_STONE_BRICKS)).findFirst().orElseThrow().immutable();
        var previous = player.position();
        boss.setPos(pillar.getX() - 4.5, pillar.getY(), pillar.getZ() + .5);
        player.setPos(pillar.getX() + 3.5, pillar.getY(), pillar.getZ() + .5);
        boss.setTarget(player);
        long first = clock() + 60;
        set(manager.getClass(), manager, "sharedStateTick", first);
        call(pve, "tick", new Class<?>[]{MinecraftServer.class}, server);
        check(boss.isNoAi() && messages.get(player.getUUID()).contains(manager.text(player, "play.pve.siege.warning")),
            "the boss locks its aim and announces the charge");
        player.setPos(pillar.getX() + 3.5, pillar.getY(), pillar.getZ() + 5.5);
        long stunned = 0;
        for (long tick = first + 1; tick <= first + 55; tick++) {
            set(manager.getClass(), manager, "sharedStateTick", tick);
            call(pve, "tick", new Class<?>[]{MinecraftServer.class}, server);
            if (messages.get(player.getUUID()).contains(manager.text(player, "play.pve.siege.stunned"))) { stunned = tick; break; }
        }
        check(stunned >= first + 32 && boss.getX() > pillar.getX() - 4.5, "committed charge moves along the warned route and hits the pillar after the dodge");
        set(manager.getClass(), manager, "sharedStateTick", stunned + 59);
        call(pve, "tick", new Class<?>[]{MinecraftServer.class}, server);
        check(boss.isNoAi(), "the boss cannot retaliate during the three-second counterattack window");
        set(manager.getClass(), manager, "sharedStateTick", stunned + 60);
        call(pve, "tick", new Class<?>[]{MinecraftServer.class}, server);
        check(!boss.isNoAi(), "the boss resumes hunting at the end of the stun");
        player.setPos(previous);
        return pillar;
    }

    @SuppressWarnings("unchecked") private Map<UUID, Mob> enemies() throws Exception { return (Map<UUID, Mob>) field(pve.getClass(), pve, "enemies"); }
    private CampaignRules rules() throws Exception { return (CampaignRules) call(campaign, "rules"); }
    private ServerLevel lobby() { return server.getLevel(ResourceKey.create(Registries.DIMENSION, Identifier.fromNamespaceAndPath("teamlifebind", "lobby_overworld"))); }
    private long clock() throws Exception { return (Long) field(manager.getClass(), manager, "sharedStateTick"); }
    private void jumpTo(long tick) throws Exception {
        set(manager.getClass(), manager, "sharedStateTick", ((Math.max(clock(), tick) + 9L) / 10L) * 10L);
        // This fixture simulates many manager ticks inside one real world tick.
        ((Map<?,?>)field(WorldVfx.class, null, "BUDGETS")).clear();
    }

    private void worldVfxContracts() throws Exception {
        ((Map<?,?>)field(WorldVfx.class, null, "BUDGETS")).clear();
        for (WorldVfxPayload.Kind kind : WorldVfxPayload.Kind.values()) {
            var point = player.position();
            WorldVfxPayload event = new WorldVfxPayload(17L, player.getUUID(), player.level().dimension().identifier(), kind.ordinal(),
                point.x, point.y, point.z, point.x, point.y + 1, point.z, 1.2F);
            var bytes = new net.minecraft.network.RegistryFriendlyByteBuf(io.netty.buffer.Unpooled.buffer(), server.registryAccess());
            try { WorldVfxPayload.CODEC.encode(bytes, event); check(event.equals(WorldVfxPayload.CODEC.decode(bytes)), "world event registry codec roundtrip " + kind); }
            finally { bytes.release(); }
            int before = worldVfx.getOrDefault(kind, 0);
            WorldVfx.player(player, kind, 1.2F);
            check(worldVfx.getOrDefault(kind, 0) > before, "nearby world event transport " + kind);
        }
        int before = worldVfx.values().stream().mapToInt(Integer::intValue).sum();
        WorldVfx.at(player.level(), WorldVfxPayload.Kind.EXPLOSION, new net.minecraft.world.phys.Vec3(Double.NaN, 0, 0), 1);
        check(worldVfx.values().stream().mapToInt(Integer::intValue).sum() == before, "invalid cosmetic coordinates never reach clients or interrupt gameplay");
        Object addon = net.fabricmc.fabric.impl.networking.server.ServerNetworkingImpl.getAddon(player.connection);
        @SuppressWarnings("unchecked") Set<Identifier> channels = (Set<Identifier>) field(net.fabricmc.fabric.impl.networking.AbstractChanneledNetworkAddon.class, addon, "sendableChannels");
        channels.remove(WorldVfxPayload.TYPE.id());
        Identifier legacy=Identifier.fromNamespaceAndPath("teamlifebind","world_vfx");
        channels.add(legacy);
        check(!WorldVfxPayload.TYPE.id().equals(legacy),"expanded VFX kinds advertise a separate capability from legacy clients");
        WorldVfx.player(player, WorldVfxPayload.Kind.MANA, 1);
        check(worldVfx.values().stream().mapToInt(Integer::intValue).sum() == before, "clients without the optional VFX channel receive no unsupported payload");
        WorldVfx.player(player, WorldVfxPayload.Kind.TOTEM_RESCUE, 1);
        check(worldVfx.values().stream().mapToInt(Integer::intValue).sum() == before, "legacy-only clients never decode unknown VFX kind IDs");
        channels.remove(legacy);
        Identifier v2=Identifier.fromNamespaceAndPath("teamlifebind","world_vfx_v2");channels.add(v2);
        check(!WorldVfxPayload.TYPE.id().equals(v2),"progression effects use a distinct v3 capability");
        WorldVfx.player(player,WorldVfxPayload.Kind.SPELL_LEARN,1);
        check(worldVfx.values().stream().mapToInt(Integer::intValue).sum()==before,"v2-only clients receive no new kind IDs");
        channels.remove(v2);
        channels.add(WorldVfxPayload.TYPE.id());
    }

    private void attackPresentation(ServerPlayer caster) throws Exception {
        var runtime = (TeamMagicRuntime) field(TeamMagicController.class, manager.magic(), "runtime");
        runtime.clear();
        long now = clock();
        runtime.tick(server, now);
        caster.setPos(64.5, caster.level().getMaxY() - 20, 64.5);
        caster.setYRot(0);
        caster.setXRot(0);
        BlockPos wall = BlockPos.containing(caster.getEyePosition().add(0, 0, 1));
        change(caster.level(), wall, Blocks.STONE.defaultBlockState());

        var bolt = com.teamlifebind.common.SpellCatalogue.byId("fire_bolt");
        check(bolt.mechanics().getFirst() == com.teamlifebind.common.MagicMechanic.BOLT, "fixture uses a real projectile spell");
        spellScenes.remove(caster.getUUID());
        runtime.launch(caster, bolt);
        runtime.tick(server, now + 1);
        var packets = spellScenes.getOrDefault(caster.getUUID(), List.of());
        check(packets.stream().anyMatch(p -> p.operation() == MagicScenePayload.UPSERT && p.phase() == 1),
            "a bolt stopped by the first block must still publish its attack trail");
        check(packets.stream().anyMatch(p -> p.operation() == MagicScenePayload.UPSERT && p.phase() == 2),
            "block contact must publish a separate impact");
        check(packets.stream().anyMatch(p -> p.operation() == MagicScenePayload.UPSERT && p.phase() == 3 && p.durationTicks() >= 20),
            "completed attack must publish a visible finish");

        change(caster.level(), wall, Blocks.AIR.defaultBlockState());
        var warded = EntityTypes.ZOMBIE.create(caster.level(), EntitySpawnReason.COMMAND);
        warded.setPos(64.5, caster.getY(), 65.6);
        warded.setPermanentlyInvulnerable(true);
        ensureVisible(caster.level(), 4, 4, 4, 4);
        check(caster.level().addFreshEntity(warded), "invulnerable contact fixture registered");
        spellScenes.remove(caster.getUUID());
        spellReadouts.remove(caster.getUUID());
        runtime.launch(caster, bolt);
        runtime.tick(server, now + 2);
        check(warded.getHealth() == warded.getMaxHealth() && spellScenes.getOrDefault(caster.getUUID(), List.of()).stream()
                .anyMatch(p -> p.operation() == MagicScenePayload.UPSERT && p.phase() == 2),
            "a blocked projectile still shows contact without dealing damage");
        check(spellScenes.getOrDefault(caster.getUUID(), List.of()).stream().noneMatch(p -> p.phase() == 2
                && (p.sceneId() & 255) >= MagicScenePayload.HEALTH_IMPACT_OFFSET), "invulnerability has no confirmed hit accent");
        warded.discard();

        var shield = com.teamlifebind.common.SpellCatalogue.all().stream()
            .filter(spell -> spell.mechanics().equals(List.of(com.teamlifebind.common.MagicMechanic.SHIELD))).findFirst().orElseThrow();
        spellScenes.remove(caster.getUUID());
        runtime.launch(caster, shield);
        for (long at = now + 3; at <= now + 170; at++) runtime.tick(server, at);
        check(spellReadouts.getOrDefault(caster.getUUID(), List.of()).isEmpty(), "blocked hits and passive wards do not report damage");
        check(spellScenes.getOrDefault(caster.getUUID(), List.of()).stream().anyMatch(p -> p.operation() == MagicScenePayload.UPSERT
                && p.phase() == 3 && Math.abs(p.originZ() - caster.getZ()) < 2),
            "a completed shield closes where it surrounded the player");
        runtime.clear();
    }

    private void magicCompletion(ServerPlayer caster) throws Exception {
        var runtime = (TeamMagicRuntime) field(TeamMagicController.class, manager.magic(), "runtime");
        var level = caster.level();
        int y = level.getMaxY() - 20;
        ensureVisible(level, 3, 5, 3, 6);
        for (int z = 63; z <= 85; z++)
            change(level, new BlockPos(64, y - 1, z), Blocks.STONE.defaultBlockState());
        caster.setPos(64.5, y, 64.5);
        caster.setYRot(0);
        caster.setXRot(0);
        var target = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.COMMAND);
        check(target != null, "native magic test target can be created");
        target.setNoAi(true);
        target.setNoGravity(true);
        target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(200);
        target.getAttribute(Attributes.ARMOR).setBaseValue(0);
        target.setHealth(200);
        target.setCustomName(Component.literal("Readout target"));
        target.setPos(64.5, y, 67.5);
        check(level.addFreshEntity(target), "native magic test target is indexed");
        final long start = clock() + 200;
        List<String> missing = new ArrayList<>();
        try {
            runtime.clear();
            runtime.tick(server, start);
            var fireBolt = SpellCatalogue.byId("fire_bolt");
            spellReadouts.remove(caster.getUUID());
            runtime.launch(caster, fireBolt);
            for (long tick = start + 1; tick <= start + 6; tick++) runtime.tick(server, tick);
            if (200 - target.getHealth() <= fireBolt.damage() + 0.1) missing.add("fire bolt lost its finishing splash");
            if (target.damageCooldownTime <= 10) missing.add("finishing splash modified native cooldown");
            var readout = spellReadouts.getOrDefault(caster.getUUID(), List.of());
            check(readout.size() == 1 && readout.getFirst().contains("−" + MagicHitFeedback.hearts(200 - target.getHealth()) + " ❤")
                    && readout.getFirst().contains("Readout target"),
                "caster sees the named target and coalesced damage in hearts: " + readout);
            runtime.clear();
            target.removeAllEffects();
            target.clearFire();
            target.damageCooldownTime = 0;
            target.setHealth(200);
            target.setPos(64.5, y, 64.9);
            runtime.launch(caster, SpellCatalogue.byId("water_bolt"));
            runtime.tick(server, start + 7);
            if (target.getHealth() >= 200) missing.add("water bolt missed a point-blank target");

            runtime.clear();
            target.removeAllEffects();
            target.damageCooldownTime = 0;
            target.setHealth(200);
            target.setPos(64.5, y, 70.5);
            caster.setXRot(25);
            runtime.launch(caster, SpellCatalogue.byId("ice_wave"));
            for (long tick = start + 8; tick <= start + 34; tick++) runtime.tick(server, tick);
            if (target.getHealth() >= 200) missing.add("ground wave fired into the floor instead of reaching its target");

            runtime.clear();
            target.removeAllEffects();
            target.damageCooldownTime = 0;
            target.setHealth(200);
            target.setPos(68.5, y, 80.5);
            caster.setXRot(30);
            runtime.launch(caster, SpellCatalogue.byId("fire_mine"));
            Object mine = ((List<?>) field(TeamMagicRuntime.class, runtime, "effects")).getFirst();
            Vec3 anchor = (Vec3) field(mine.getClass(), mine, "target");
            BlockPos wall = BlockPos.containing(anchor).offset(0, 1, 1);
            change(level, wall, Blocks.STONE.defaultBlockState());
            change(level, wall.below(), Blocks.STONE.defaultBlockState());
            target.setPos(anchor.x, y, wall.getZ() + 0.5);
            for (long tick = start + 35; tick <= start + 51; tick++) runtime.tick(server, tick);
            if (manager.magic().activeEffectCount() == 0 || target.getHealth() != 200) missing.add("mine triggered through a wall");
            change(level, wall, Blocks.AIR.defaultBlockState());
            change(level, wall.below(), Blocks.AIR.defaultBlockState());
            runtime.tick(server, start + 52);
            if (target.getHealth() >= 200) missing.add("armed mine did not hit the exposed target");

            runtime.clear();
            target.removeAllEffects();
            target.clearFire();
            target.damageCooldownTime = 0;
            target.setHealth(200);
            target.setPos(64.5, y, 67.5);
            caster.setXRot(0);
            runtime.launch(caster, SpellCatalogue.byId("lightning_chain"));
            runtime.tick(server, start + 53);
            if (!target.hasEffect(MobEffects.WEAKNESS)) missing.add("silence had no effect on a vanilla target");
            Object status = ((Map<?, ?>) field(TeamMagicRuntime.class, runtime, "statuses")).get(target.getUUID());
            if (status == null || (int) field(status.getClass(), status, "arcaneStacks") == 0)
                missing.add("mana burn had no armor or magic vulnerability effect on a vanilla target");
            check(missing.isEmpty(), String.join("; ", missing));
            System.out.println("TLB_MAGIC_COMPLETENESS PASS splash, close contact, ground wave, cover, PvE status");
            spellCatalogueSweep(caster, target, runtime, y, start + 54);
            ritualChannelInterruption(caster, target, runtime, y);
            ritualContinuations(caster, target, runtime, y);
            confirmedDamageAndWarning(caster, target, runtime, y);
            ritualFinalHit(caster, target, runtime, y);
            survivalEnchantments(caster, target, y);
            cometAndEclipse(caster, target, runtime, y);
            steamAndRicochet(caster, target, runtime, y);
        } finally {
            runtime.clear();
            target.discard();
        }
    }

    private void survivalEnchantments(ServerPlayer caster, Mob target, int y) throws Exception {
        var level = caster.level();
        var registry = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        var tablePos = new BlockPos(72, y, 72);
        var access = ContainerLevelAccess.create(level, tablePos);
        change(level, tablePos, Blocks.ENCHANTING_TABLE.defaultBlockState());
        for (BlockPos offset : net.minecraft.world.level.block.EnchantingTableBlock.BOOKSHELF_OFFSETS)
            change(level, tablePos.offset(offset), Blocks.BOOKSHELF.defaultBlockState());
        int previousLevel = caster.experienceLevel, previousSeed = caster.getEnchantmentSeed();
        ItemStack held = caster.getMainHandItem();
        var bookItems = Set.of(Items.SHIELD, Items.ELYTRA, Items.BRUSH, Items.SHEARS, Items.IRON_HORSE_ARMOR,
                Items.WOLF_ARMOR, Items.GOAT_HORN, Items.IRON_NAUTILUS_ARMOR, Items.HARNESS.white(), Items.SPYGLASS);
        var samples = new ArrayList<Item>(bookItems);
        samples.addAll(List.of(Items.IRON_SWORD, Items.BOW, Items.IRON_PICKAXE, Items.IRON_BOOTS, Items.IRON_LEGGINGS,
                Items.CROSSBOW, Items.IRON_AXE, Items.TRIDENT, Items.MACE, Items.IRON_CHESTPLATE, Items.IRON_HELMET,
                Items.FISHING_ROD, Items.IRON_HOE, Items.IRON_SPEAR, Items.IRON_SHOVEL));
        var cases = registry.keySet().stream().filter(id -> id.getNamespace().equals("teamlifebind")).sorted().toList();
        check(cases.size() == 200, "all 200 survival enchantments loaded");
        var guide = (net.minecraft.server.dialog.DialogListDialog) level.registryAccess().lookupOrThrow(Registries.DIALOG)
                .getOrThrow(ResourceKey.create(Registries.DIALOG, Identifier.fromNamespaceAndPath("teamlifebind", "field_guide"))).value();
        var equipmentPages = guide.dialogs().stream().filter(page ->
            page.unwrapKey().orElseThrow().identifier().getPath().startsWith("guide/")).toList();
        check(equipmentPages.size() == samples.size() && equipmentPages.stream()
                .mapToInt(page -> page.value().common().body().size() - 1).sum() == cases.size(), "all 25 equipment pages still cover the 200 enchantments");
        var combinations = Map.of("builds/control", 2, "builds/roads", 2, "builds/farming", 3);
        var firstPages = guide.dialogs().stream().limit(3).toList();
        check(guide.dialogs().size() == samples.size() + combinations.size()
            && firstPages.stream().map(page -> page.unwrapKey().orElseThrow().identifier().getPath()).collect(java.util.stream.Collectors.toSet()).equals(combinations.keySet()),
            "all three playable combinations are reachable first from the field guide");
        for (var page : firstPages) {
            var dialog = (net.minecraft.server.dialog.NoticeDialog) page.value();
            check(dialog.common().body().size() == 2 + combinations.get(page.unwrapKey().orElseThrow().identifier().getPath())
                && dialog.action().action().isPresent(), "the registry decoded instructions, each field book and a working return action");
        }
        Map<String, ItemStack> equipment = new HashMap<>();
        Map<Item, Map<Integer, Integer>> clueSeeds = new HashMap<>();
        Map<Item, Integer> lastSeed = new HashMap<>();
        List<String> bookOnly = new ArrayList<>();
        try {
            check(!caster.hasInfiniteMaterials(), "enchanting fixture uses survival experience and lapis");
            // The synthetic login skips PlayerList's inventory listener registration.
            caster.initInventoryMenu();
            caster.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.LAPIS_BLOCK));
            caster.inventoryMenu.broadcastChanges();
            caster.setItemSlot(EquipmentSlot.MAINHAND, held);
            for (var entry : cases) {
                caster.setExperienceLevels(50);
                String id = entry.getPath();
                var enchantment = registry.getOrThrow(ResourceKey.create(Registries.ENCHANTMENT, entry));
                var matches = samples.stream().filter(i -> enchantment.value().canEnchant(new ItemStack(i))).toList();
                check(matches.size() == 1, "exactly one equipment category for " + id);
                var plain = new ItemStack(matches.getFirst());
                if (plain.is(Items.GOAT_HORN)) {
                    var instrument = level.registryAccess().lookupOrThrow(Registries.INSTRUMENT)
                            .getOrThrow(net.minecraft.world.item.Instruments.PONDER_GOAT_HORN);
                    plain = net.minecraft.world.item.InstrumentItem.create(Items.GOAT_HORN, instrument);
                }
                boolean needsBook = !plain.isEnchantable();
                check(needsBook == bookItems.contains(plain.getItem()), "documented table route for " + id);
                ItemStack tableInput = needsBook ? new ItemStack(Items.BOOK) : plain;
                if (needsBook) {
                    var direct = new EnchantmentMenu(0, caster.getInventory(), access);
                    direct.getSlot(0).set(plain.copy());
                    check(java.util.Arrays.stream(direct.costs).allMatch(cost -> cost == 0), "no direct table offer for " + id);
                    bookOnly.add(id);
                }
                ItemStack obtained = ItemStack.EMPTY;
                // Other offers on the same equipment can be replayed without scanning the whole pool again.
                Item type = tableInput.getItem();
                var seen = clueSeeds.computeIfAbsent(type, ignored -> new HashMap<>());
                int firstSeed = seen.getOrDefault(registry.getId(enchantment.value()), lastSeed.getOrDefault(type, 0) + 1);
                for (int seed = firstSeed; seed <= 16384 && obtained.isEmpty(); seed++) {
                    set(net.minecraft.world.entity.player.Player.class, caster, "enchantmentSeed", seed);
                    var menu = new EnchantmentMenu(0, caster.getInventory(), access);
                    menu.getSlot(1).set(new ItemStack(Items.LAPIS_LAZULI, 3));
                    menu.getSlot(0).set(tableInput.copy());
                    lastSeed.merge(type, seed, Math::max);
                    for (int clue : menu.enchantClue) seen.putIfAbsent(clue, seed);
                    for (int slot = 0; slot < 3; slot++) {
                        if (menu.enchantClue[slot] != registry.getId(enchantment.value())) continue;
                        int clue = menu.levelClue[slot], xp = caster.experienceLevel;
                        check(menu.clickMenuButton(caster, slot), "survival table accepts offer for " + id);
                        obtained = menu.getSlot(0).getItem().copy();
                        check(EnchantmentHelper.getEnchantmentsForCrafting(obtained).getLevel(enchantment) == clue
                                && menu.getGoldCount() == 2 - slot && caster.experienceLevel == xp - slot - 1,
                                "table result matches the clue, lapis and XP cost for " + id);
                        break;
                    }
                }
                check(!obtained.isEmpty(), "actual survival enchanting table offers " + id);
                if (needsBook) {
                    check(obtained.is(Items.ENCHANTED_BOOK), "the survival table produced an enchanted book for " + id);
                    int naturalLevel = EnchantmentHelper.getEnchantmentsForCrafting(obtained).getLevel(enchantment);
                    var transfer = new AnvilMenu(0, caster.getInventory(), access);
                    transfer.getSlot(0).set(new ItemStack(Items.DIRT));
                    transfer.getSlot(1).set(obtained.copy());
                    check(transfer.getSlot(2).getItem().isEmpty(), "anvil rejects the book on dirt: " + id);
                    transfer.getSlot(0).set(plain.copy());
                    var resultSlot = transfer.getSlot(2);
                    int xp = caster.experienceLevel, cost = transfer.getCost();
                    check(resultSlot.mayPickup(caster) && cost > 0
                                    && EnchantmentHelper.getItemEnchantmentLevel(enchantment, resultSlot.getItem()) == naturalLevel,
                            "the naturally rolled book transfers to the right equipment: " + id);
                    resultSlot.onTake(caster, resultSlot.remove(1));
                    check(caster.experienceLevel == xp - cost && transfer.getSlot(1).getItem().isEmpty(),
                            "taking the anvil result spends the book and levels: " + id);
                }
                int max = enchantment.value().getMaxLevel();
                var book = craftFieldBook(caster, id, access);
                check(EnchantmentHelper.getEnchantmentsForCrafting(book).getLevel(enchantment) == 1, "fixed recipe yields tier I: " + id);
                for (int tier = 2; tier <= max; tier++) {
                    var upgrade = new AnvilMenu(0, caster.getInventory(), access);
                    upgrade.getSlot(0).set(book.copy());
                    upgrade.getSlot(1).set(book.copy());
                    book = upgrade.getSlot(2).getItem().copy();
                    check(EnchantmentHelper.getEnchantmentsForCrafting(book).getLevel(enchantment) == tier, "upgrade crafted books: " + id);
                }
                var anvil = new AnvilMenu(0, caster.getInventory(), access);
                anvil.getSlot(0).set(plain.copy());
                anvil.getSlot(1).set(book);
                anvil.createResult();
                ItemStack item = anvil.getSlot(2).getItem().copy();
                check(EnchantmentHelper.getItemEnchantmentLevel(enchantment, item) == max, "book combines on a real anvil: " + id);
                equipment.put(id, item);
                switch (id) {
                    case "starbrand" -> {
                        target.removeEffect(MobEffects.GLOWING);
                        EnchantmentHelper.doPostAttackEffectsWithItemSource(level, target, caster.damageSources().playerAttack(caster), item);
                        check(target.hasEffect(MobEffects.GLOWING) && target.getEffect(MobEffects.GLOWING).getDuration() == 140,
                                "Starbrand III reveals for seven seconds");
                    }
                    case "lightchaser" -> {
                        var arrow = new net.minecraft.world.entity.projectile.arrow.Arrow(level, caster, new ItemStack(Items.ARROW), item);
                        var source = caster.damageSources().arrow(arrow, caster);
                        target.removeEffect(MobEffects.GLOWING);
                        float plainHit = EnchantmentHelper.modifyDamage(level, item, target, source, 4);
                        target.addEffect(new MobEffectInstance(MobEffects.GLOWING, 100, 0));
                        check(plainHit == 4 && EnchantmentHelper.modifyDamage(level, item, target, source, 4) == 7
                                && EnchantmentHelper.modifyDamage(level, item, target, caster.damageSources().playerAttack(caster), 4) == 4,
                                "Lightchaser III boosts only arrows against glowing targets");
                    }
                    case "prospectors_reach" -> {
                        double before = caster.getAttributeValue(Attributes.BLOCK_INTERACTION_RANGE);
                        caster.setItemSlot(EquipmentSlot.MAINHAND, item);
                        caster.doTick();
                        check(Math.abs(caster.getAttributeValue(Attributes.BLOCK_INTERACTION_RANGE) - before - 1.5) < 0.001,
                                "pickaxe adds 1.5 blocks of reach: " + before + " -> " + caster.getAttributeValue(Attributes.BLOCK_INTERACTION_RANGE));
                        caster.setItemSlot(EquipmentSlot.MAINHAND, held);
                        caster.doTick();
                        check(Math.abs(caster.getAttributeValue(Attributes.BLOCK_INTERACTION_RANGE) - before) < 0.001, "reach ends on unequip");
                    }
                }
            }
            for (var pair : List.of(List.of("smoke_rider", "wing_buffer"), List.of("river_angler", "raincaller"),
                    List.of("signal_arrow", "lightchaser"))) {
                var anvil = new AnvilMenu(0, caster.getInventory(), access);
                anvil.getSlot(0).set(equipment.get(pair.getFirst()).copy());
                anvil.getSlot(1).set(equipment.get(pair.getLast()).copy());
                var combined = anvil.getSlot(2).getItem().copy();
                for (String id : pair) {
                    var key = ResourceKey.create(Registries.ENCHANTMENT, Identifier.fromNamespaceAndPath("teamlifebind", id));
                    var enchantment = registry.getOrThrow(key);
                    check(EnchantmentHelper.getItemEnchantmentLevel(enchantment, combined) == enchantment.value().getMaxLevel(),
                            "survival anvil preserves both enchantments in " + pair);
                }
                equipment.put(pair.getFirst(), combined);
            }
            combatEnchantments(caster, target, equipment);
            fieldEnchantments(caster, equipment, new BlockPos(75, y, 68));
            shieldAndSpearEnchantments(caster, target, equipment);
            expeditionEnchantments(caster, equipment, new BlockPos(80, y, 72));
            signalArrows(caster, equipment.get("signal_arrow"), new BlockPos(80, y, 76));
            caravanEnchantments(level, equipment, new BlockPos(84, y, 84));
            System.out.println("TLB_SURVIVAL_ENCHANTMENTS PASS " + cases.size() + " survival enchantments and crafting recipes, book-only " + bookOnly.size());
        } finally {
            caster.setExperienceLevels(previousLevel);
            set(net.minecraft.world.entity.player.Player.class, caster, "enchantmentSeed", previousSeed);
            caster.setItemSlot(EquipmentSlot.MAINHAND, held);
            target.removeEffect(MobEffects.GLOWING);
        }
    }

    private ItemStack craftFieldBook(ServerPlayer player, String id, ContainerLevelAccess access) {
        var key = ResourceKey.create(Registries.RECIPE, Identifier.fromNamespaceAndPath("teamlifebind", "books/" + id));
        check(player.getRecipeBook().contains(key), "obtaining lapis unlocks " + id);
        var recipe = (ShapedRecipe) player.level().recipeAccess().byKey(key).orElseThrow().value();
        var menu = new CraftingMenu(0, player.getInventory(), access);
        for (int i = 0; i < 9; i++) {
            var ingredient = recipe.getIngredients().get(i);
            if (ingredient.isPresent())
                menu.getSlot(i + 1).set(new ItemStack(ingredient.get().items().findFirst().orElseThrow()));
        }
        var result = menu.getSlot(0);
        ItemStack book = result.getItem().copy();
        check(book.is(Items.ENCHANTED_BOOK) && book.getCount() == 1, "workbench matches " + id);
        result.onTake(player, result.remove(1));
        check(menu.getSlot(4).getItem().isEmpty() && menu.getSlot(5).getItem().isEmpty() && menu.getSlot(6).getItem().isEmpty()
                && menu.getSlot(0).getItem().isEmpty(), "craft consumes book and lapis exactly once: " + id);
        return book;
    }

    private void enchantmentProjectile(ServerPlayer player, Mob target, AbstractArrow projectile) {
        target.damageCooldownTime = 0;
        projectile.setPos(target.getX(), target.getEyeY() - 0.2, target.getZ() - 1.6);
        projectile.setDeltaMovement(0, 0, 2.4);
        try {
            check(player.level().addFreshEntity(projectile), "vanilla projectile joins the world");
            float before = target.getHealth();
            projectile.tick();
            check(target.getHealth() < before, "vanilla projectile struck the test mob");
        } finally {
            projectile.discard();
        }
    }

    private void combatEnchantments(ServerPlayer caster, Mob target, Map<String, ItemStack> items) {
        ServerLevel level = caster.level();
        var melee = caster.damageSources().playerAttack(caster);
        var crossbow = items.get("froststring");
        var axe = items.get("rimecleaver");
        var trident = items.get("tidal_surge");
        var mace = items.get("impact_guard");
        resetMagicTarget(target);
        EnchantmentHelper.doPostAttackEffectsWithItemSource(level, target, melee, crossbow);
        check(!target.hasEffect(MobEffects.SLOWNESS) && EnchantmentHelper.modifyDamage(level, axe, target, melee, 6) == 6,
                "unmarked axe hits and melee swings with a crossbow give no bonus");
        enchantmentProjectile(caster, target, new Arrow(level, caster, new ItemStack(Items.ARROW), crossbow));
        check(target.hasEffect(MobEffects.SLOWNESS) && target.getEffect(MobEffects.SLOWNESS).getDuration() == 120
                        && EnchantmentHelper.modifyDamage(level, axe, target, melee, 6) == 10,
                "Froststring III sets up Rimecleaver II with a real crossbow bolt");
        var registry = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        var edge = registry.getOrThrow(ResourceKey.create(Registries.ENCHANTMENT, Identifier.fromNamespaceAndPath("teamlifebind", "rimecleaver")));
        var guard = registry.getOrThrow(ResourceKey.create(Registries.ENCHANTMENT, Identifier.fromNamespaceAndPath("teamlifebind", "impact_guard")));
        check(!net.minecraft.world.item.enchantment.Enchantment.areCompatible(edge, registry.getOrThrow(Enchantments.SHARPNESS))
                && !net.minecraft.world.item.enchantment.Enchantment.areCompatible(guard, registry.getOrThrow(Enchantments.WIND_BURST)),
                "the alternative axe and mace builds respect their exclusions");
        caster.removeEffect(MobEffects.DOLPHINS_GRACE);
        caster.removeEffect(MobEffects.RESISTANCE);
        EnchantmentHelper.doPostAttackEffectsWithItemSource(level, target, melee, trident);
        EnchantmentHelper.doPostAttackEffectsWithItemSource(level, target, melee, mace);
        check(!caster.hasEffect(MobEffects.DOLPHINS_GRACE) && !caster.hasEffect(MobEffects.RESISTANCE), "ordinary melee cannot claim a throw or smash reward");
        enchantmentProjectile(caster, target, new ThrownTrident(level, caster, trident));
        check(caster.hasEffect(MobEffects.DOLPHINS_GRACE) && caster.getEffect(MobEffects.DOLPHINS_GRACE).getDuration() == 100, "a trident hit gives its thrower five seconds of Dolphin's Grace");
        EnchantmentHelper.doPostAttackEffectsWithItemSource(level, target, caster.damageSources().mace(caster), mace);
        check(caster.hasEffect(MobEffects.RESISTANCE) && caster.getEffect(MobEffects.RESISTANCE).getDuration() == 80, "smash damage gives the attacker four seconds of Resistance");
        caster.removeEffect(MobEffects.DOLPHINS_GRACE);
        caster.removeEffect(MobEffects.RESISTANCE);
        var previousChest = caster.getItemBySlot(EquipmentSlot.CHEST);
        var previousPose = caster.getPose();
        try {
            caster.setItemSlot(EquipmentSlot.CHEST, items.get("counterguard"));
            caster.setPose(Pose.STANDING);
            var incoming = level.damageSources().mobAttack(target);
            EnchantmentHelper.doPostAttackEffects(level, caster, incoming);
            check(!target.hasEffect(MobEffects.WEAKNESS), "standing chestplate wearer does not weaken the attacker");
            caster.setPose(Pose.CROUCHING);
            var incomingArrow = new Arrow(level, target, new ItemStack(Items.ARROW), new ItemStack(Items.BOW));
            EnchantmentHelper.doPostAttackEffects(level, caster, level.damageSources().arrow(incomingArrow, target));
            check(!target.hasEffect(MobEffects.WEAKNESS), "the crouching counter requires direct damage");
            EnchantmentHelper.doPostAttackEffects(level, caster, incoming);
            check(target.hasEffect(MobEffects.WEAKNESS) && target.getEffect(MobEffects.WEAKNESS).getDuration() == 100,
                    "Counterguard II weakens the melee attacker");
        } finally {
            caster.setPose(previousPose);
            caster.setItemSlot(EquipmentSlot.CHEST, previousChest);
            resetMagicTarget(target);
        }
    }

    private void fieldEnchantments(ServerPlayer player, Map<String, ItemStack> items, BlockPos pos) {
        ServerLevel level = player.level();
        Vec3 previous = player.position();
        var priorPose = player.getPose();
        boolean priorGround = player.onGround();
        int previousTick = player.tickCount;
        float previousRain = level.getRainLevel(1);
        var hand = player.getMainHandItem();
        var head = player.getItemBySlot(EquipmentSlot.HEAD);
        var feet = player.getItemBySlot(EquipmentSlot.FEET);
        var rod = items.get("raincaller");
        var hoe = items.get("first_bloom");
        try {
            change(level, pos.below(), Blocks.STONE.defaultBlockState());
            change(level, pos, Blocks.AIR.defaultBlockState());
            change(level, pos.above(), Blocks.AIR.defaultBlockState());
            player.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
            player.setOnGround(true);
            var pick = items.get("miners_insight");
            check(EnchantmentHelper.processBlockExperience(level, pick, 4) == 8 && EnchantmentHelper.processBlockExperience(level, pick, 0) == 0,
                    "Miner's Insight II doubles existing block experience");
            level.setRainLevel(0);
            check(EnchantmentHelper.getFishingLuckBonus(level, rod, player) == 0, "no rain bonus under a clear sky");
            level.setRainLevel(1);
            check(EnchantmentHelper.getFishingLuckBonus(level, rod, player) == 2, "rain and open sky give two fishing luck");
            change(level, pos.above(3), Blocks.STONE.defaultBlockState());
            awaitBlockLight(level, pos);
            check(!level.canSeeSky(pos) && EnchantmentHelper.getFishingLuckBonus(level, rod, player) == 0, "a roof blocks Raincaller once skylight updates");
            change(level, pos.above(3), Blocks.AIR.defaultBlockState());

            player.setItemSlot(EquipmentSlot.FEET, items.get("wayfarer"));
            EnchantmentHelper.runLocationChangedEffects(level, player);
            double base = player.getAttributeValue(Attributes.MOVEMENT_SPEED);
            for (var road : List.of(Blocks.STONE_BRICKS, Blocks.BRICKS, Blocks.DIRT_PATH)) {
                change(level, pos.below(), road.defaultBlockState());
                player.setPos(pos.getX() + 0.5, pos.getY() - (road == Blocks.DIRT_PATH ? 0.0625 : 0), pos.getZ() + 0.5);
                player.setOnGround(true);
                EnchantmentHelper.runLocationChangedEffects(level, player);
                check(Math.abs(player.getAttributeValue(Attributes.MOVEMENT_SPEED) - base * 1.3) < 0.00001, "Wayfarer activates on " + road);
            }
            change(level, pos.below(), Blocks.STONE.defaultBlockState());
            player.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
            EnchantmentHelper.runLocationChangedEffects(level, player);
            check(Math.abs(player.getAttributeValue(Attributes.MOVEMENT_SPEED) - base) < 0.00001, "road speed ends back on stone");

            player.removeEffect(MobEffects.NIGHT_VISION);
            player.setItemSlot(EquipmentSlot.HEAD, items.get("divers_lantern"));
            player.tickCount = 40;
            EnchantmentHelper.tickEffects(level, player);
            check(!player.hasEffect(MobEffects.NIGHT_VISION), "the dry helmet gives no night vision");
            change(level, pos, Blocks.WATER.defaultBlockState());
            change(level, pos.above(), Blocks.WATER.defaultBlockState());
            player.doTick();
            player.tickCount = 40;
            EnchantmentHelper.tickEffects(level, player);
            check(player.hasEffect(MobEffects.NIGHT_VISION) && player.getEffect(MobEffects.NIGHT_VISION).getDuration() == 240,
                    "the helmet refreshes twelve seconds of night vision in real water");
            player.removeEffect(MobEffects.NIGHT_VISION);
            change(level, pos.above(), Blocks.AIR.defaultBlockState());

            change(level, pos.below(), Blocks.FARMLAND.defaultBlockState());
            player.setPos(pos.getX() + 0.5, pos.getY() - 0.0625, pos.getZ() + 0.5);
            player.setOnGround(true);
            player.setItemSlot(EquipmentSlot.MAINHAND, hoe);
            player.setPose(Pose.STANDING);
            change(level, pos, Blocks.WHEAT.defaultBlockState());
            EnchantmentHelper.tickEffects(level, player);
            check(hoe.getDamageValue() == 0, "standing over a new crop spends no durability");
            player.setPose(Pose.CROUCHING);
            player.tickCount = 39;
            EnchantmentHelper.tickEffects(level, player);
            check(hoe.getDamageValue() == 0, "growth waits for the two-second pulse");
            player.tickCount = 40;
            for (var block : List.of(Blocks.WHEAT, Blocks.CARROTS, Blocks.POTATOES, Blocks.BEETROOTS)) {
                CropBlock crop = (CropBlock) block;
                change(level, pos, crop.getStateForAge(0));
                int wear = hoe.getDamageValue();
                EnchantmentHelper.tickEffects(level, player);
                check(crop.getAge(level.getBlockState(pos)) == 2 && hoe.getDamageValue() == wear + 1, "First Bloom advances and charges once for " + crop);
                EnchantmentHelper.tickEffects(level, player);
                check(crop.getAge(level.getBlockState(pos)) == 2 && hoe.getDamageValue() == wear + 1, "older crops do not spend durability");
            }
        } finally {
            level.setRainLevel(previousRain);
            player.tickCount = previousTick;
            player.setPose(priorPose);
            player.setPos(previous);
            player.setOnGround(priorGround);
            player.setItemSlot(EquipmentSlot.MAINHAND, hand);
            player.setItemSlot(EquipmentSlot.HEAD, head);
            player.setItemSlot(EquipmentSlot.FEET, feet);
            EnchantmentHelper.runLocationChangedEffects(level, player);
        }
    }

    private void shieldAndSpearEnchantments(ServerPlayer player, Mob target, Map<String, ItemStack> items) {
        var level = player.level();
        var hand = player.getMainHandItem();
        var offhand = player.getOffhandItem();
        var chest = player.getItemBySlot(EquipmentSlot.CHEST);
        var pose = player.getPose();
        var targetPos = target.position();
        var horse = EntityTypes.HORSE.create(level, EntitySpawnReason.COMMAND);
        check(horse != null, "a mount exists for the spear encounter");
        try {
            var arrow = new Arrow(level, target, new ItemStack(Items.ARROW), new ItemStack(Items.BOW));
            var shot = level.damageSources().arrow(arrow, target);
            var melee = level.damageSources().mobAttack(target);
            player.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
            player.setPose(Pose.CROUCHING);
            player.setItemSlot(EquipmentSlot.MAINHAND, items.get("arrow_ward"));
            float plain = EnchantmentHelper.getDamageProtection(level, player, shot);
            player.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            player.setItemSlot(EquipmentSlot.OFFHAND, items.get("arrow_ward"));
            check(EnchantmentHelper.getDamageProtection(level, player, shot) == plain + 6,
                    "crouching with Arrow Ward II in the offhand adds six projectile protection points");
            player.setPose(Pose.STANDING);
            check(EnchantmentHelper.getDamageProtection(level, player, shot) == plain, "standing ends the shield stance");
            float plainMelee = EnchantmentHelper.getDamageProtection(level, player, melee);
            player.setPose(Pose.CROUCHING);
            check(EnchantmentHelper.getDamageProtection(level, player, melee) == plainMelee, "the shield stance excludes melee");
            player.setPose(Pose.STANDING);
            player.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.ELYTRA));
            var wall = level.damageSources().flyIntoWall();
            float plainWall = EnchantmentHelper.getDamageProtection(level, player, wall);
            float plainFall = EnchantmentHelper.getDamageProtection(level, player, level.damageSources().fall());
            player.setItemSlot(EquipmentSlot.CHEST, items.get("wing_buffer"));
            check(EnchantmentHelper.getDamageProtection(level, player, wall) == plainWall + 8
                            && EnchantmentHelper.getDamageProtection(level, player, level.damageSources().fall()) == plainFall,
                    "Wing Buffer II gives eight protection points against gliding collisions only");

            horse.setPos(targetPos);
            check(level.addFreshEntity(horse) && target.startRiding(horse, true, false), "the test mob mounts a real horse");
            player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SPEAR));
            target.damageCooldownTime = 0;
            check(player.stabAttack(EquipmentSlot.MAINHAND, target, 4, true, false, false) && target.getVehicle() == horse,
                    "an ordinary damaging spear jab leaves the rider mounted");
            player.setItemSlot(EquipmentSlot.MAINHAND, items.get("unseat"));
            EnchantmentHelper.doPostAttackEffectsWithItemSource(level, target, shot, player.getMainHandItem());
            check(target.getVehicle() == horse, "indirect damage leaves the rider mounted");
            target.damageCooldownTime = 0;
            check(player.stabAttack(EquipmentSlot.MAINHAND, target, 4, true, false, false) && !target.isPassenger()
                    && horse.isAlive(), "Unseat dismounts a living rider on an actual spear jab");
            var marker = EntityTypes.INTERACTION.create(level, EntitySpawnReason.COMMAND);
            check(marker != null, "the vanilla dismount-exempt interaction entity exists");
            try {
                marker.setPos(horse.position());
                check(level.addFreshEntity(marker) && marker.startRiding(horse, true, false), "a map interaction can ride the mount");
                EnchantmentHelper.doPostAttackEffectsWithItemSource(level, marker, player.damageSources().playerAttack(player), items.get("unseat"));
                check(marker.getVehicle() == horse, "the spear respects vanilla dismount exemptions");
            } finally {
                marker.discard();
            }
        } finally {
            target.stopRiding();
            horse.discard();
            target.setPos(targetPos);
            resetMagicTarget(target);
            player.setPose(pose);
            player.setItemSlot(EquipmentSlot.MAINHAND, hand);
            player.setItemSlot(EquipmentSlot.OFFHAND, offhand);
            player.setItemSlot(EquipmentSlot.CHEST, chest);
        }
    }

    private void expeditionEnchantments(ServerPlayer player, Map<String, ItemStack> items, BlockPos pos) {
        var level = player.level();
        var previous = player.position();
        var velocity = player.getDeltaMovement();
        var hand = player.getMainHandItem();
        var chest = player.getItemBySlot(EquipmentSlot.CHEST);
        var feet = player.getItemBySlot(EquipmentSlot.FEET);
        var pose = player.getPose();
        boolean grounded = player.onGround(), flying = player.isFallFlying();
        int tick = player.tickCount;
        float pitch = player.getXRot();
        try {
            player.setPos(Vec3.atBottomCenterOf(pos));
            player.setXRot(0);
            player.setItemSlot(EquipmentSlot.CHEST, items.get("smoke_rider"));
            var fire = Blocks.SOUL_CAMPFIRE.defaultBlockState();
            change(level, pos.below(3), fire);
            change(level, pos.below(2), Blocks.AIR.defaultBlockState());
            change(level, pos.below(), Blocks.AIR.defaultBlockState());
            player.stopFallFlying();
            player.setDeltaMovement(Vec3.ZERO);
            EnchantmentHelper.tickEffects(level, player);
            check(player.getDeltaMovement().equals(Vec3.ZERO), "campfire smoke cannot launch a standing player");
            player.setOnGround(false);
            player.startFallFlying();
            EnchantmentHelper.tickEffects(level, player);
            var lift = player.getDeltaMovement();
            check(Math.abs(lift.y - 0.26) < 0.0001 && Math.abs(lift.x) + Math.abs(lift.z) < 0.0001,
                    "Smoke Rider II gives a gliding player vertical lift above a lit soul campfire");
            change(level, pos.below(3), fire.setValue(net.minecraft.world.level.block.CampfireBlock.LIT, false));
            EnchantmentHelper.tickEffects(level, player);
            check(lift.equals(player.getDeltaMovement()), "an extinguished campfire gives no lift");
            change(level, pos.below(3), Blocks.CAMPFIRE.defaultBlockState());
            change(level, pos.below(), Blocks.STONE.defaultBlockState());
            EnchantmentHelper.tickEffects(level, player);
            check(lift.equals(player.getDeltaMovement()), "a roof separated from the fire blocks the updraft");
            player.stopFallFlying();
            player.setOnGround(true);
            player.setItemSlot(EquipmentSlot.CHEST, chest);
            trailAndCanopy(player, items, pos);
            buriedRelics(player, items.get("relic_echo"), pos);
            berryHarvest(player, items.get("hedge_harvest"), pos);
            riverFishing(player, items.get("river_angler"), pos);
        } finally {
            player.removeEffect(MobEffects.JUMP_BOOST);
            player.setItemSlot(EquipmentSlot.MAINHAND, hand);
            player.setItemSlot(EquipmentSlot.CHEST, chest);
            player.setItemSlot(EquipmentSlot.FEET, feet);
            if (flying) player.startFallFlying(); else player.stopFallFlying();
            player.setPose(pose);
            player.setXRot(pitch);
            player.setPos(previous);
            player.setDeltaMovement(velocity);
            player.setOnGround(grounded);
            player.tickCount = tick;
            EnchantmentHelper.runLocationChangedEffects(level, player);
        }
    }

    private void trailAndCanopy(ServerPlayer player, Map<String, ItemStack> items, BlockPos pos) {
        var level = player.level();
        var shovel = items.get("trailblazer");
        var ground = pos.below();
        for (var cell : BlockPos.betweenClosed(ground.offset(-2, 0, -2), ground.offset(2, 0, 2))) {
            change(level, cell, Blocks.DIRT.defaultBlockState());
            change(level, cell.above(), Blocks.AIR.defaultBlockState());
        }
        change(level, ground.west(), Blocks.GRASS_BLOCK.defaultBlockState());
        change(level, ground.south(), Blocks.COARSE_DIRT.defaultBlockState());
        change(level, ground.east(), Blocks.FARMLAND.defaultBlockState());
        change(level, pos.north(), Blocks.SHORT_GRASS.defaultBlockState());
        player.setItemSlot(EquipmentSlot.MAINHAND, shovel);
        player.tickCount = 40;
        player.setPose(Pose.STANDING);
        EnchantmentHelper.tickEffects(level, player);
        check(level.getBlockState(ground).is(Blocks.DIRT) && shovel.getDamageValue() == 0, "walking normally leaves soil intact");
        player.setPose(Pose.CROUCHING);
        var originalMode = player.gameMode.getGameModeForPlayer();
        try {
            player.setGameMode(GameType.ADVENTURE);
            EnchantmentHelper.tickEffects(level, player);
            check(level.getBlockState(ground).is(Blocks.DIRT) && shovel.getDamageValue() == 0, "adventure maps cannot be paved");
        } finally {
            player.setGameMode(originalMode);
        }
        EnchantmentHelper.tickEffects(level, player);
        check(level.getBlockState(ground).is(Blocks.DIRT_PATH) && level.getBlockState(ground.west()).is(Blocks.DIRT_PATH)
                && level.getBlockState(ground.south()).is(Blocks.DIRT_PATH) && shovel.getDamageValue() == 1,
                "Trailblazer paves dirt, grass and coarse dirt for one base durability per patch");
        check(level.getBlockState(ground.east()).is(Blocks.FARMLAND) && level.getBlockState(ground.north()).is(Blocks.DIRT)
                && level.getBlockState(pos.north()).is(Blocks.SHORT_GRASS) && level.getBlockState(ground.west(2)).is(Blocks.DIRT),
                "farmland, covered ground and soil outside the radius survive paving");
        player.setPos(player.getX(), pos.getY() - 0.0625, player.getZ());
        EnchantmentHelper.tickEffects(level, player);
        check(shovel.getDamageValue() == 1, "standing on the finished path costs no extra durability");
        player.setItemSlot(EquipmentSlot.FEET, ItemStack.EMPTY);
        EnchantmentHelper.runLocationChangedEffects(level, player);
        double speed = player.getAttributeValue(Attributes.MOVEMENT_SPEED);
        player.setItemSlot(EquipmentSlot.FEET, items.get("wayfarer"));
        EnchantmentHelper.runLocationChangedEffects(level, player);
        check(Math.abs(player.getAttributeValue(Attributes.MOVEMENT_SPEED) - speed * 1.3) < 0.00001,
                "the new road immediately activates existing Wayfarer II boots");

        player.setPos(Vec3.atBottomCenterOf(pos));
        player.setPose(Pose.STANDING);
        player.setItemSlot(EquipmentSlot.MAINHAND, items.get("branchbound"));
        player.removeEffect(MobEffects.JUMP_BOOST);
        EnchantmentHelper.tickEffects(level, player);
        check(!player.hasEffect(MobEffects.JUMP_BOOST), "an open path gives no tree-climbing boost");
        change(level, pos.west(), Blocks.BIRCH_LOG.defaultBlockState());
        EnchantmentHelper.tickEffects(level, player);
        check(player.hasEffect(MobEffects.JUMP_BOOST) && player.getEffect(MobEffects.JUMP_BOOST).getAmplifier() == 1
                && player.getEffect(MobEffects.JUMP_BOOST).getDuration() == 40, "a nearby trunk gives two seconds of Jump Boost II");
        player.removeEffect(MobEffects.JUMP_BOOST);
        change(level, pos.west(), Blocks.AIR.defaultBlockState());
        change(level, ground, Blocks.OAK_LOG.defaultBlockState());
        EnchantmentHelper.tickEffects(level, player);
        check(player.hasEffect(MobEffects.JUMP_BOOST), "standing atop a log also enables canopy travel");
        player.removeEffect(MobEffects.JUMP_BOOST);
    }

    private void buriedRelics(ServerPlayer player, ItemStack brush, BlockPos pos) {
        var level = player.level();
        player.setItemSlot(EquipmentSlot.MAINHAND, brush);
        player.setPose(Pose.CROUCHING);
        String chime = "minecraft:block.amethyst_block.chime";
        long before = soundCount(player, chime);
        for (int depth = 1; depth <= 5; depth++) change(level, pos.below(depth), Blocks.SANDSTONE.defaultBlockState());
        change(level, pos.below(4), Blocks.SUSPICIOUS_SAND.defaultBlockState());
        EnchantmentHelper.tickEffects(level, player);
        check(soundCount(player, chime) == before, "a relic four blocks down is beyond brush range");
        for (var sample : List.of(Map.entry(1, Blocks.SUSPICIOUS_SAND), Map.entry(3, Blocks.SUSPICIOUS_GRAVEL))) {
            var buried = pos.below(sample.getKey());
            change(level, buried, sample.getValue().defaultBlockState());
            player.tickCount = 39;
            EnchantmentHelper.tickEffects(level, player);
            player.tickCount = 40;
            player.setPose(Pose.STANDING);
            EnchantmentHelper.tickEffects(level, player);
            check(soundCount(player, chime) == before, "Relic Echo waits for both the search stance and its two-second pulse");
            player.setPose(Pose.CROUCHING);
            EnchantmentHelper.tickEffects(level, player);
            check(soundCount(player, chime) == ++before && brush.getDamageValue() == 0 && level.getBlockState(buried).is(sample.getValue()),
                    "the brush signals an intact relic at depth " + sample.getKey());
            change(level, buried, Blocks.SANDSTONE.defaultBlockState());
        }
    }

    private void signalArrows(ServerPlayer player, ItemStack bow, BlockPos wall) {
        var level = player.level();
        var zombie = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.COMMAND);
        var raider = EntityTypes.PILLAGER.create(level, EntitySpawnReason.COMMAND);
        var far = EntityTypes.CREEPER.create(level, EntitySpawnReason.COMMAND);
        var cow = EntityTypes.COW.create(level, EntitySpawnReason.COMMAND);
        check(zombie != null && raider != null && far != null && cow != null, "signal arrow encounter mobs exist");
        var mobs = List.of(zombie, raider, far, cow);
        try {
            change(level, wall, Blocks.STONE.defaultBlockState());
            change(level, wall.north(), Blocks.AIR.defaultBlockState());
            change(level, wall.north(2), Blocks.AIR.defaultBlockState());
            var positions = List.of(wall.south(2), wall.east(3), wall.south(7), wall.west(2));
            for (int i = 0; i < mobs.size(); i++) {
                var mob = mobs.get(i);
                mob.setPos(Vec3.atBottomCenterOf(positions.get(i)));
                check(level.addFreshEntity(mob), "signal target joins the world");
            }
            for (ItemStack weapon : List.of(new ItemStack(Items.BOW), bow)) {
                var arrow = new Arrow(level, player, new ItemStack(Items.ARROW), weapon);
                try {
                    arrow.setPos(wall.getX() + 0.5, wall.getY() + 0.5, wall.getZ() - 1.5);
                    arrow.setDeltaMovement(0, 0, 2.5);
                    check(level.addFreshEntity(arrow), "a scouting arrow is fired at the wall");
                    arrow.tick();
                    if (weapon.getEnchantments().isEmpty()) {
                        check(!zombie.hasEffect(MobEffects.GLOWING) && !raider.hasEffect(MobEffects.GLOWING),
                                "an ordinary arrow striking the same wall leaves the encounter unmarked");
                        continue;
                    }
                    check(zombie.hasEffect(MobEffects.GLOWING) && zombie.getEffect(MobEffects.GLOWING).getDuration() == 80
                            && raider.hasEffect(MobEffects.GLOWING), "wall impact reveals nearby hostiles for four seconds");
                    check(!cow.hasEffect(MobEffects.GLOWING) && !far.hasEffect(MobEffects.GLOWING),
                            "the scouting pulse excludes livestock and hostiles beyond five blocks");
                    var source = level.damageSources().arrow(arrow, player);
                    check(EnchantmentHelper.modifyDamage(level, bow, zombie, source, 4) == 7,
                            "the marked target activates Lightchaser III on the same bow");
                    zombie.removeEffect(MobEffects.GLOWING);
                    arrow.tick();
                    check(!zombie.hasEffect(MobEffects.GLOWING), "a lodged arrow cannot repeatedly reveal the room");
                } finally {
                    arrow.discard();
                }
            }
        } finally {
            mobs.forEach(Entity::discard);
        }
    }

    private void berryHarvest(ServerPlayer player, ItemStack shears, BlockPos pos) {
        var level = player.level();
        var age = net.minecraft.world.level.block.SweetBerryBushBlock.AGE;
        var bush = Blocks.SWEET_BERRY_BUSH.defaultBlockState();
        var cropArea = new net.minecraft.world.phys.AABB(pos).inflate(2);
        var dropType = net.minecraft.world.entity.item.ItemEntity.class;
        var fruit = Items.SWEET_BERRIES;
        boolean originalDrops = level.getGameRules().get(GameRules.BLOCK_DROPS);
        try {
            level.getGameRules().set(GameRules.BLOCK_DROPS, true, server);
            for (var at : List.of(pos.east(), pos.west(), pos.north(), pos.south(), pos.north().east())) {
                change(level, at.below(), Blocks.DIRT.defaultBlockState());
                change(level, at, bush.setValue(age, 3));
            }
            change(level, pos.north(), bush.setValue(age, 2));
            change(level, pos.south(), bush.setValue(age, 0));
            change(level, pos.below(), Blocks.DIRT_PATH.defaultBlockState());
            player.setPos(pos.getX() + 0.5, pos.getY() - 0.0625, pos.getZ() + 0.5);
            player.setOnGround(true);
            player.setItemSlot(EquipmentSlot.MAINHAND, shears);
            player.setPose(Pose.STANDING);
            player.tickCount = 40;
            EnchantmentHelper.tickEffects(level, player);
            player.setPose(Pose.CROUCHING);
            player.tickCount = 39;
            EnchantmentHelper.tickEffects(level, player);
            check(level.getBlockState(pos.east()).getValue(age) == 3, "a hedge waits for crouching and a one-second pulse");
            player.tickCount = 40;
            EnchantmentHelper.tickEffects(level, player);
            check(level.getBlockState(pos.east()).getValue(age) == 1 && level.getBlockState(pos.west()).getValue(age) == 1
                    && level.getBlockState(pos.north()).getValue(age) == 2 && level.getBlockState(pos.south()).getValue(age) == 0
                    && level.getBlockState(pos.north().east()).getValue(age) == 3, "only mature adjacent bushes are harvested from the path");
            int berries = level.getEntitiesOfClass(dropType, cropArea, item -> item.getItem().is(fruit)).stream()
                    .mapToInt(item -> item.getItem().getCount()).sum();
            check(berries >= 4 && berries <= 6, "two mature bushes produce their native berry drops: " + berries);
            EnchantmentHelper.tickEffects(level, player);
            check(level.getEntitiesOfClass(dropType, cropArea, item -> item.getItem().is(fruit)).stream()
                    .mapToInt(item -> item.getItem().getCount()).sum() == berries, "a second harvest cannot duplicate berries");
            change(level, pos.east(), bush.setValue(age, 3));
            level.getGameRules().set(GameRules.BLOCK_DROPS, false, server);
            EnchantmentHelper.tickEffects(level, player);
            check(level.getBlockState(pos.east()).getValue(age) == 1 && shears.getDamageValue() == 0
                    && level.getEntitiesOfClass(dropType, cropArea, item -> item.getItem().is(fruit)).stream()
                    .mapToInt(item -> item.getItem().getCount()).sum() == berries, "harvesting respects the vanilla block drops rule");
        } finally {
            level.getGameRules().set(GameRules.BLOCK_DROPS, originalDrops, server);
            level.getEntitiesOfClass(dropType, cropArea, item -> item.getItem().is(fruit)).forEach(Entity::discard);
        }
    }

    private void riverFishing(ServerPlayer player, ItemStack rod, BlockPos pos) {
        var level = player.level();
        var commandSource = server.createCommandSourceStack().withLevel(level).withSuppressedOutput();
        var cell = new BlockPos(pos.getX() & ~3, pos.getY() & ~3, pos.getZ() & ~3);
        String coords = cell.getX() + " " + cell.getY() + " " + cell.getZ();
        String fill = "fillbiome " + coords + " " + coords + " ";
        var original = level.getNoiseBiome(cell.getX() >> 2, cell.getY() >> 2, cell.getZ() >> 2);
        try {
            server.getCommands().performPrefixedCommand(commandSource, fill + "minecraft:river");
            // A neighboring cell can already be a river. Select a block that follows both edits.
            var candidates = BlockPos.betweenClosedStream(cell, cell.offset(3, 3, 3))
                    .filter(p -> level.getBiome(p).is(net.minecraft.world.level.biome.Biomes.RIVER)).map(BlockPos::immutable).toList();
            server.getCommands().performPrefixedCommand(commandSource, fill + "minecraft:frozen_river");
            var riverBlock = candidates.stream().filter(p -> level.getBiome(p).is(net.minecraft.world.level.biome.Biomes.FROZEN_RIVER))
                    .findFirst().orElseThrow();
            player.setPos(Vec3.atBottomCenterOf(riverBlock));
            for (String biome : List.of("river", "frozen_river", "plains")) {
                server.getCommands().performPrefixedCommand(commandSource, fill + "minecraft:" + biome);
                check(level.getBiome(player.blockPosition()).getRegisteredName().equals("minecraft:" + biome)
                        && EnchantmentHelper.getFishingTimeReduction(level, rod, player) == (biome.equals("plains") ? 0 : 4),
                        "River Angler II chooses the casting player's biome: " + biome);
            }
        } finally {
            server.getCommands().performPrefixedCommand(commandSource, fill + original.getRegisteredName());
        }
    }

    private void caravanEnchantments(ServerLevel level, Map<String, ItemStack> items, BlockPos pos) throws Exception {
        ServerPlayer rider = createPlayer(level, "CaravanRider");
        ServerPlayer listener = createPlayer(level, "CaravanListener");
        try {
            companionArmor(rider, items, pos);
            tunnelAndAir(rider, items, pos.south(5));
            hornAndShield(rider, listener, items, pos.east(3));
            airborneCombat(rider, listener, items, pos.north(4));
            fieldBookBuilds(rider, listener, items, pos.south(8));
            plantingCircuit(rider, items, pos.east(8));
        } finally {
            removePlayer(listener);
            removePlayer(rider);
        }
    }

    private ItemStack combineGear(ServerPlayer player, ItemStack left, ItemStack right) {
        var anvil = new AnvilMenu(0, player.getInventory(), ContainerLevelAccess.create(player.level(), player.blockPosition()));
        anvil.getSlot(0).set(left.copy());
        anvil.getSlot(1).set(right.copy());
        return anvil.getSlot(2).getItem().copy();
    }

    private void fieldBookBuilds(ServerPlayer player, ServerPlayer listener, Map<String, ItemStack> items, BlockPos pos) {
        var level = player.level();
        var registry = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        var mob = EntityTypes.PILLAGER.create(level, EntitySpawnReason.COMMAND);
        var ghast = EntityTypes.HAPPY_GHAST.create(level, EntitySpawnReason.COMMAND);
        var hook = new net.minecraft.world.entity.projectile.FishingHook(player, level, 0, 0);
        try {
            change(level, pos.below(), Blocks.STONE.defaultBlockState());
            change(level, pos, Blocks.AIR.defaultBlockState());
            player.setPos(Vec3.atBottomCenterOf(pos));
            player.setPose(Pose.STANDING);
            player.setXRot(0);
            player.setYRot(0);
            player.removeAllEffects();
            player.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
            mob.setPos(player.position().add(0, 0, 2));
            check(level.addFreshEntity(mob), "field book target spawns");
            var sword = combineGear(player, items.get("adder_fang"), items.get("venom_twist"));
            var melee = level.damageSources().playerAttack(player);
            check(!sword.isEmpty() && EnchantmentHelper.modifyDamage(level, sword, mob, melee, 6) == 6, "no initial venom bonus");
            EnchantmentHelper.doPostAttackEffectsWithItemSource(level, mob, melee, sword);
            check(mob.hasEffect(MobEffects.POISON) && EnchantmentHelper.modifyDamage(level, sword, mob, melee, 6) == 8,
                    "Adder Fang primes Venom Twist on the same sword");
            for (var pair : List.of(List.of("adder_fang", "wind_requiem"), List.of("froststring", "hex_bolt"),
                    List.of("rally_call", "shepherd_song"), List.of("jetstream", "wing_brake"))) {
                for (int side = 0; side < 2; side++) {
                    var other = registry.getOrThrow(ResourceKey.create(Registries.ENCHANTMENT,
                            Identifier.fromNamespaceAndPath("teamlifebind", pair.get(1 - side))));
                    check(combineGear(player, items.get(pair.get(side)), EnchantmentHelper.createBook(
                            new EnchantmentInstance(other, 1))).isEmpty(), "book exclusions in both directions: " + pair);
                }
            }
            var bolt = new Arrow(level, player, new ItemStack(Items.ARROW), items.get("suspension_bolt"));
            enchantmentProjectile(player, mob, bolt);
            check(EnchantmentHelper.modifyDamage(level, items.get("sky_reaper"), mob, melee, 6) == 10,
                    "a legacy levitation bolt primes the new sword");
            var arrowSource = level.damageSources().arrow(bolt, player);
            var longshot = items.get("longshot");
            mob.setPos(player.position().add(23, 0, 0));
            check(EnchantmentHelper.modifyDamage(level, longshot, mob, arrowSource, 2) == 2, "inside Longshot range");
            mob.setPos(player.position().add(24, 0, 0));
            check(EnchantmentHelper.modifyDamage(level, longshot, mob, arrowSource, 2) == 4, "Longshot boundary");
            mob.setPos(player.position().add(0, 0, 2));
            EnchantmentHelper.doPostAttackEffectsWithItemSource(level, mob, level.damageSources().mace(player), items.get("glacier_ring"));
            check(mob.hasEffect(MobEffects.SLOWNESS) && !player.hasEffect(MobEffects.SLOWNESS), "ice ring only catches monsters");

            var bow = items.get("forked_string");
            check(EnchantmentHelper.processProjectileCount(level, bow, player, 1) == 1, "standing shot");
            player.setPose(Pose.CROUCHING);
            check(EnchantmentHelper.processProjectileCount(level, bow, player, 1) == 3
                    && EnchantmentHelper.processProjectileSpread(level, bow, player, 0) == 14, "sneaking fan shot");
            var piercing = new Arrow(level, player, new ItemStack(Items.ARROW), items.get("needle_string"));
            check(piercing.getPierceLevel() == 2, "vanilla bow arrow inherits piercing");
            var rail = items.get("split_rail").copy();
            rail.enchant(registry.getOrThrow(Enchantments.MULTISHOT), 1);
            check(EnchantmentHelper.processProjectileSpread(level, rail, player, 0) == 5, "spread composes with Multishot");
            player.setItemSlot(EquipmentSlot.MAINHAND, items.get("backstep"));
            player.setOnGround(true);
            player.setDeltaMovement(Vec3.ZERO);
            EnchantmentHelper.doPostPiercingAttackEffects(level, player);
            check(player.getDeltaMovement().z < -.7 && items.get("backstep").getDamageValue() == 1, "spear jab retreats with wear");

            player.setPose(Pose.STANDING);
            player.setItemSlot(EquipmentSlot.CHEST, items.get("jetstream"));
            player.setDeltaMovement(Vec3.ZERO);
            player.setOnGround(false);
            player.startFallFlying();
            player.tickCount = 40;
            player.setLastClientInput(net.minecraft.world.entity.player.Input.EMPTY);
            EnchantmentHelper.tickEffects(level, player);
            check(player.getDeltaMovement().equals(Vec3.ZERO), "free glide without thrust");
            player.setLastClientInput(new net.minecraft.world.entity.player.Input(false, false, false, false, false, true, false));
            EnchantmentHelper.tickEffects(level, player);
            check(player.getDeltaMovement().z > .65 && items.get("jetstream").getDamageValue() == 1, "input drives wing thrust");
            player.stopFallFlying();
            player.setLastClientInput(net.minecraft.world.entity.player.Input.EMPTY);
            player.setDeltaMovement(Vec3.ZERO);
            player.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);

            var fishing = net.minecraft.advancements.triggers.CriteriaTriggers.FISHING_ROD_HOOKED;
            fishing.trigger(player, items.get("puffer_elixir"), hook, List.of(new ItemStack(Items.COD)));
            check(!player.hasEffect(MobEffects.WATER_BREATHING), "wrong catch cannot give breathing");
            fishing.trigger(player, items.get("puffer_elixir"), hook, List.of(new ItemStack(Items.PUFFERFISH)));
            check(player.hasEffect(MobEffects.WATER_BREATHING) && player.getEffect(MobEffects.WATER_BREATHING).getDuration() == 1200,
                    "pufferfish catch grants one minute");

            player.setItemSlot(EquipmentSlot.MAINHAND, items.get("scout_lens"));
            mob.setPos(player.position().add(0, 0, 12));
            player.gameMode.useItem(player, level, player.getMainHandItem(), net.minecraft.world.InteractionHand.MAIN_HAND);
            tickUsingPlayer(player, 22);
            player.stopUsingItem();
            check(mob.hasEffect(MobEffects.GLOWING), "the active spyglass reveals an enemy downrange");

            ghast.setPos(player.position().add(1, 3, 1));
            check(level.addFreshEntity(ghast), "happy ghast joins");
            player.setItemSlot(EquipmentSlot.MAINHAND, items.get("cloud_ferry").copy());
            player.interactOn(ghast, net.minecraft.world.InteractionHand.MAIN_HAND, Vec3.ZERO);
            check(!ghast.getItemBySlot(EquipmentSlot.BODY).getEnchantments().isEmpty(), "equipping a harness keeps its enchantments");
            check(player.startRiding(ghast, true, false) && listener.startRiding(ghast, true, false), "two passengers mount");
            listener.removeEffect(MobEffects.SLOW_FALLING);
            ghast.tickCount = 20;
            EnchantmentHelper.tickEffects(level, ghast);
            check(player.hasEffect(MobEffects.SLOW_FALLING) && listener.hasEffect(MobEffects.SLOW_FALLING), "both passengers get slow falling");
        } finally {
            player.stopRiding();
            listener.stopRiding();
            hook.discard();
            ghast.discard();
            mob.discard();
        }
    }

    private void plantingCircuit(ServerPlayer player, Map<String, ItemStack> items, BlockPos pos) {
        var level = player.level();
        change(level, pos.below(), Blocks.DIRT.defaultBlockState());
        change(level, pos, Blocks.AIR.defaultBlockState());
        change(level, pos.east(), Blocks.GLOWSTONE.defaultBlockState());
        awaitBlockLight(level, pos);
        var hoe = combineGear(player, items.get("furrow"), items.get("seed_drill"));
        player.setPos(Vec3.atBottomCenterOf(pos));
        player.setOnGround(true);
        player.setPose(Pose.CROUCHING);
        player.setItemSlot(EquipmentSlot.MAINHAND, hoe);
        player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.WHEAT_SEEDS, 2));
        player.tickCount = 10;
        EnchantmentHelper.tickEffects(level, player);
        check(level.getBlockState(pos.below()).is(Blocks.FARMLAND) && hoe.getDamageValue() == 1, "till one dirt block");
        player.setPos(Vec3.atBottomCenterOf(pos).add(0, -.0625, 0));
        player.tickCount = 15;
        EnchantmentHelper.tickEffects(level, player);
        check(level.getBlockState(pos).is(Blocks.WHEAT) && player.getOffhandItem().getCount() == 1, "sow exactly one seed");
        EnchantmentHelper.tickEffects(level, player);
        check(player.getOffhandItem().getCount() == 1, "an occupied planting site spends nothing");
        var reaper = items.get("harvest_walk");
        player.setItemSlot(EquipmentSlot.MAINHAND, reaper);
        player.tickCount = 20;
        EnchantmentHelper.tickEffects(level, player);
        check(level.getBlockState(pos).is(Blocks.WHEAT) && reaper.getDamageValue() == 0, "preserve immature crop");
        change(level, pos, ((CropBlock) Blocks.WHEAT).getStateForAge(7));
        EnchantmentHelper.tickEffects(level, player);
        check(level.getBlockState(pos).isAir() && reaper.getDamageValue() == 1, "harvest mature wheat");
        player.setItemSlot(EquipmentSlot.MAINHAND, hoe);
        EnchantmentHelper.tickEffects(level, player);
        check(level.getBlockState(pos).is(Blocks.WHEAT) && player.getOffhandItem().isEmpty(), "replant with the last seed");
    }

    private void companionArmor(ServerPlayer rider, Map<String, ItemStack> items, BlockPos pos) {
        var level = rider.level();
        var horse = EntityTypes.HORSE.create(level, EntitySpawnReason.COMMAND);
        var wolf = EntityTypes.WOLF.create(level, EntitySpawnReason.COMMAND);
        check(horse != null && wolf != null, "caravan companions exist");
        try {
            var bank = pos.below();
            change(level, bank, Blocks.STONE.defaultBlockState());
            for (var edge : List.of(bank.east(), bank.east(2), bank.east(3), bank.west(), bank.south())) {
                change(level, edge, Blocks.WATER.defaultBlockState());
                change(level, edge.above(), Blocks.AIR.defaultBlockState());
            }
            change(level, pos.west(), Blocks.STONE.defaultBlockState());
            change(level, bank.south(), Blocks.WATER.defaultBlockState().setValue(net.minecraft.world.level.block.LiquidBlock.LEVEL, 4));
            horse.setPos(Vec3.atBottomCenterOf(pos));
            horse.setOnGround(true);
            horse.setItemSlot(EquipmentSlot.BODY, items.get("frost_ferry"));
            check(level.addFreshEntity(horse), "an armored horse stands on the riverbank");
            EnchantmentHelper.runLocationChangedEffects(level, horse);
            check(level.getBlockState(bank.east()).is(Blocks.WATER), "a riderless horse leaves the river open");
            rider.setPos(horse.position());
            check(rider.startRiding(horse, true, false), "a survival player mounts the horse");
            EnchantmentHelper.runLocationChangedEffects(level, horse);
            check(level.getBlockState(bank.east()).is(Blocks.FROSTED_ICE) && level.getBlockState(bank.east(2)).is(Blocks.FROSTED_ICE),
                    "Frost Ferry II forms temporary ice on exposed source water");
            check(level.getBlockState(bank.east(3)).is(Blocks.WATER) && level.getBlockState(bank.west()).is(Blocks.WATER)
                    && level.getBlockState(bank.south()).is(Blocks.WATER) && !level.getFluidState(bank.south()).isSource(),
                    "range, covers and flowing water limit the ice crossing");
            rider.stopRiding();

            BlockPos bed = pos.north(3);
            change(level, bed.below(), Blocks.WOOL.red().defaultBlockState());
            change(level, bed, Blocks.AIR.defaultBlockState());
            wolf.tame(rider);
            wolf.setNoAi(true);
            wolf.setPos(Vec3.atBottomCenterOf(bed));
            wolf.setOnGround(true);
            check(level.addFreshEntity(wolf), "the tamed wolf joins its owner");
            rider.setItemSlot(EquipmentSlot.MAINHAND, items.get("den_rest").copy());
            rider.interactOn(wolf, net.minecraft.world.InteractionHand.MAIN_HAND, Vec3.ZERO);
            check(!wolf.getItemBySlot(EquipmentSlot.BODY).getEnchantments().isEmpty(), "the owner equips the enchanted wolf armor");
            wolf.setHealth(8);
            wolf.tickCount = 100;
            EnchantmentHelper.tickEffects(level, wolf);
            check(!wolf.hasEffect(MobEffects.INSTANT_HEALTH), "a standing wolf on wool receives no rest pulse");
            wolf.setOrderedToSit(true);
            wolf.setInSittingPose(true);
            change(level, bed.below(), Blocks.STONE.defaultBlockState());
            EnchantmentHelper.tickEffects(level, wolf);
            check(!wolf.hasEffect(MobEffects.INSTANT_HEALTH), "a stone floor cannot serve as a wool bed");
            for (boolean carpet : List.of(false, true)) {
                change(level, bed.below(), carpet ? Blocks.STONE.defaultBlockState() : Blocks.WOOL.red().defaultBlockState());
                change(level, bed, carpet ? Blocks.CARPET.blue().defaultBlockState() : Blocks.AIR.defaultBlockState());
                wolf.setPos(bed.getX() + 0.5, bed.getY() + (carpet ? 0.0625 : 0), bed.getZ() + 0.5);
                wolf.setOnGround(true);
                wolf.tickCount = 99;
                EnchantmentHelper.tickEffects(level, wolf);
                check(!wolf.hasEffect(MobEffects.INSTANT_HEALTH), "healing waits for the five-second pulse");
                wolf.tickCount = 100;
                EnchantmentHelper.tickEffects(level, wolf);
                float before = wolf.getHealth();
                wolf.tickCount = 101;
                wolf.tick();
                check(wolf.getHealth() == before + 4 && !wolf.hasEffect(MobEffects.INSTANT_HEALTH),
                        "the resting wolf recovers exactly two hearts on " + (carpet ? "carpet" : "wool"));
            }
        } finally {
            rider.stopRiding();
            wolf.discard();
            horse.discard();
        }
    }

    private void awaitBlockLight(ServerLevel level, BlockPos pos) {
        // Fixtures edit the roof and light sources inside a single server tick.
        var lighting = level.getChunkSource().getLightEngine();
        var done = lighting.waitForPendingTasks(pos.getX() >> 4, pos.getZ() >> 4)
                .orTimeout(8, java.util.concurrent.TimeUnit.SECONDS);
        server.managedBlock(() -> {
            lighting.tryScheduleUpdate();
            return done.isDone();
        });
        done.join();
    }

    private void tunnelAndAir(ServerPlayer miner, Map<String, ItemStack> items, BlockPos pos) {
        var level = miner.level();
        for (var side : List.of(pos.west(), pos.east(), pos.north(), pos.south())) {
            for (int y = -1; y <= 1; y++) change(level, side.offset(0, y, 0), Blocks.STONE.defaultBlockState());
        }
        change(level, pos.below(2), Blocks.STONE.defaultBlockState());
        change(level, pos.below(), Blocks.STONE.defaultBlockState());
        change(level, pos.above(2), Blocks.STONE.defaultBlockState());
        change(level, pos, Blocks.AIR.defaultBlockState());
        change(level, pos.above(), Blocks.AIR.defaultBlockState());
        change(level, pos.north(), Blocks.GLOWSTONE.defaultBlockState());
        miner.setPos(Vec3.atBottomCenterOf(pos));
        miner.setOnGround(true);
        miner.setItemSlot(EquipmentSlot.MAINHAND, items.get("tunnel_light"));
        var torches = new ItemStack(Items.TORCH, 2);
        var name = Component.literal("Trail stock");
        torches.set(DataComponents.CUSTOM_NAME, name);
        miner.setItemSlot(EquipmentSlot.OFFHAND, torches);
        miner.setPose(Pose.CROUCHING);
        miner.tickCount = 40;
        awaitBlockLight(level, pos);
        EnchantmentHelper.tickEffects(level, miner);
        check(level.getMaxLocalRawBrightness(pos) > 5 && level.getBlockState(pos).isAir(), "a lit passage does not need a torch");
        change(level, pos.north(), Blocks.STONE.defaultBlockState());
        change(level, pos.below(), Blocks.AIR.defaultBlockState());
        awaitBlockLight(level, pos);
        EnchantmentHelper.tickEffects(level, miner);
        check(level.getMaxLocalRawBrightness(pos) <= 5 && level.getBlockState(pos).isAir() && miner.getOffhandItem().getCount() == 2,
                "a dark but unsupported torch cannot spend the offhand stack");
        change(level, pos.below(), Blocks.STONE.defaultBlockState());
        miner.setGameMode(GameType.ADVENTURE);
        EnchantmentHelper.tickEffects(level, miner);
        miner.setGameMode(GameType.SURVIVAL);
        miner.setPose(Pose.STANDING);
        EnchantmentHelper.tickEffects(level, miner);
        check(level.getBlockState(pos).isAir() && miner.getOffhandItem().getCount() == 2, "adventure and standing leave the floor alone");
        miner.setPose(Pose.CROUCHING);
        EnchantmentHelper.tickEffects(level, miner);
        EnchantmentHelper.tickEffects(level, miner);
        check(level.getBlockState(pos).is(Blocks.TORCH) && miner.getOffhandItem().getCount() == 1
                        && name.equals(miner.getOffhandItem().get(DataComponents.CUSTOM_NAME)),
                "a single placed torch spends one from the actual named offhand stack");
        change(level, pos, Blocks.AIR.defaultBlockState());
        awaitBlockLight(level, pos);
        miner.setGameMode(GameType.CREATIVE);
        EnchantmentHelper.tickEffects(level, miner);
        check(level.getBlockState(pos).is(Blocks.TORCH) && miner.getOffhandItem().getCount() == 1, "creative builds without consuming the torch");
        miner.setGameMode(GameType.SURVIVAL);
        change(level, pos, Blocks.AIR.defaultBlockState());
        awaitBlockLight(level, pos);
        EnchantmentHelper.tickEffects(level, miner);
        check(level.getBlockState(pos).is(Blocks.TORCH) && miner.getOffhandItem().isEmpty(),
                "placing the last survival torch empties the offhand");

        miner.setItemSlot(EquipmentSlot.HEAD, items.get("air_reserve"));
        miner.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        change(level, pos, Blocks.WATER.defaultBlockState());
        EnchantmentHelper.tickEffects(level, miner);
        check(!miner.hasEffect(MobEffects.WATER_BREATHING), "ordinary water alone does not fill the reserve");
        for (boolean down : List.of(true, false)) {
            change(level, pos, Blocks.BUBBLE_COLUMN.defaultBlockState().setValue(net.minecraft.world.level.block.BubbleColumnBlock.DRAG_DOWN, down));
            EnchantmentHelper.tickEffects(level, miner);
            check(miner.hasEffect(MobEffects.WATER_BREATHING) && miner.getEffect(MobEffects.WATER_BREATHING).getDuration() == 320,
                    "both kinds of bubble columns fill Air Reserve II for sixteen seconds");
            miner.removeEffect(MobEffects.WATER_BREATHING);
        }
        miner.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
        miner.setPose(Pose.STANDING);
    }

    private static void tickUsingPlayer(ServerPlayer user, int ticks) {
        // The server normally advances tickCount immediately before ticking its player.
        int start = user.tickCount;
        for (int i = 1; i <= ticks; i++) {
            user.tickCount = start + i;
            user.doTick();
        }
    }

    private void hornAndShield(ServerPlayer user, ServerPlayer listener, Map<String, ItemStack> items, BlockPos pos) {
        var level = user.level();
        var main = net.minecraft.world.InteractionHand.MAIN_HAND;
        var off = net.minecraft.world.InteractionHand.OFF_HAND;
        for (var floor : BlockPos.betweenClosed(pos.offset(-1, -1, -1), pos.offset(1, -1, 3)))
            change(level, floor, Blocks.STONE.defaultBlockState());
        user.setPos(Vec3.atBottomCenterOf(pos));
        listener.setPos(Vec3.atBottomCenterOf(pos.east(7)));
        var horn = items.get("rally_call");
        var ordinary = new ItemStack(Items.GOAT_HORN);
        ordinary.set(DataComponents.INSTRUMENT, horn.get(DataComponents.INSTRUMENT));
        user.setItemInHand(main, ordinary);
        user.setItemInHand(off, horn);
        user.gameMode.useItem(user, level, ordinary, main);
        check(user.isUsingItem(), "the plain horn plays with the enchanted horn idle in the other hand");
        tickUsingPlayer(user, 12);
        check(!listener.hasEffect(MobEffects.SPEED), "the unused horn cannot rally a neighbor");
        user.stopUsingItem();
        user.getCooldowns().removeCooldown(user.getCooldowns().getCooldownGroup(ordinary));
        user.gameMode.useItem(user, level, horn, off);
        tickUsingPlayer(user, 12);
        check(user.hasEffect(MobEffects.SPEED) && listener.hasEffect(MobEffects.SPEED) && listener.getEffect(MobEffects.SPEED).getDuration() == 60,
                "playing the enchanted offhand horn rallies its user and a player seven blocks away");
        listener.removeEffect(MobEffects.SPEED);
        listener.setPos(Vec3.atBottomCenterOf(pos.east(10)));
        tickUsingPlayer(user, 12);
        check(!listener.hasEffect(MobEffects.SPEED), "the horn aura ends outside its eight-block reach");
        listener.setPos(Vec3.atBottomCenterOf(pos.east(7)));
        tickUsingPlayer(user, 12);
        check(listener.hasEffect(MobEffects.SPEED), "a listener re-entering during the same horn note catches a later pulse");
        user.stopUsingItem();

        var attacker = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.COMMAND);
        check(attacker != null, "the shield attacker exists");
        try {
            user.setPos(Vec3.atBottomCenterOf(pos));
            user.setYRot(0);
            user.setXRot(0);
            attacker.setPos(Vec3.atBottomCenterOf(pos.south(2)));
            check(level.addFreshEntity(attacker), "shield attacker stands in front of the defender");
            var riposte = items.get("shield_riposte");
            user.setItemInHand(main, new ItemStack(Items.SHIELD));
            user.setItemInHand(off, riposte);
            for (var hand : List.of(main, off)) {
                user.startUsingItem(hand);
                tickUsingPlayer(user, 8);
                var used = user.getItemInHand(hand);
                int wear = used.getDamageValue();
                float health = user.getHealth();
                user.damageCooldownTime = 0;
                check(user.isBlocking(), "the active shield has finished its raise delay");
                user.hurtServer(level, level.damageSources().mobAttack(attacker), 8);
                check(user.getHealth() == health && used.getDamageValue() > wear, "a frontal hit is blocked and wears the active shield");
                check(user.hasEffect(MobEffects.STRENGTH) == (hand == off), "only a block wearing the enchanted shield grants Riposte");
                user.stopUsingItem();
            }
            check(user.getEffect(MobEffects.STRENGTH).getDuration() == 60, "Riposte grants three seconds of Strength I");
        } finally {
            user.stopUsingItem();
            attacker.discard();
        }
    }

    private void airborneCombat(ServerPlayer archer, ServerPlayer wearer, Map<String, ItemStack> items, BlockPos pos) {
        var level = archer.level();
        var registry = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        var bolt = registry.getOrThrow(ResourceKey.create(Registries.ENCHANTMENT, Identifier.fromNamespaceAndPath("teamlifebind", "suspension_bolt")));
        var frost = registry.getOrThrow(ResourceKey.create(Registries.ENCHANTMENT, Identifier.fromNamespaceAndPath("teamlifebind", "froststring")));
        for (var first : List.of(bolt, frost)) {
            var other = first.equals(bolt) ? frost : bolt;
            var anvil = new AnvilMenu(0, archer.getInventory(), ContainerLevelAccess.create(level, pos));
            var weapon = new ItemStack(Items.CROSSBOW);
            weapon.enchant(first, 1);
            anvil.getSlot(0).set(weapon);
            anvil.getSlot(1).set(EnchantmentHelper.createBook(new EnchantmentInstance(other, 1)));
            check(anvil.getSlot(2).getItem().isEmpty(), "the anvil enforces the crossbow choice in either order");
        }

        var target = EntityTypes.HUSK.create(level, EntitySpawnReason.COMMAND);
        var shulker = EntityTypes.SHULKER.create(level, EntitySpawnReason.COMMAND);
        check(target != null && shulker != null, "the crossbow target and a shulker exist");
        var boots = items.get("ground_anchor");
        try {
            var crossbow = items.get("suspension_bolt");
            target.setPos(Vec3.atBottomCenterOf(pos));
            check(level.addFreshEntity(target), "a living bolt target joins the encounter");
            EnchantmentHelper.doPostAttackEffectsWithItemSource(level, target, level.damageSources().playerAttack(archer), crossbow);
            var firework = EntityTypes.FIREWORK_ROCKET.create(level, EntitySpawnReason.COMMAND);
            EnchantmentHelper.doPostAttackEffectsWithItemSource(level, target, level.damageSources().fireworks(firework, archer), crossbow);
            check(!target.hasEffect(MobEffects.LEVITATION), "melee and fireworks cannot grant bolt levitation");
            enchantmentProjectile(archer, target, new Arrow(level, archer, new ItemStack(Items.ARROW), crossbow));
            check(target.hasEffect(MobEffects.LEVITATION) && target.getEffect(MobEffects.LEVITATION).getDuration() == 60,
                    "a real Suspension Bolt II hit levitates the target for three seconds");

            var victimPos = pos.east(4);
            change(level, victimPos.below(), Blocks.STONE.defaultBlockState());
            change(level, victimPos, Blocks.AIR.defaultBlockState());
            change(level, victimPos.above(), Blocks.AIR.defaultBlockState());
            wearer.setPos(Vec3.atBottomCenterOf(victimPos));
            wearer.doTick();
            wearer.setItemSlot(EquipmentSlot.FEET, boots);
            wearer.setLastClientInput(net.minecraft.world.entity.player.Input.EMPTY);
            shulker.setPos(Vec3.atBottomCenterOf(victimPos.south(3)));
            check(level.addFreshEntity(shulker), "the shulker joins the encounter");
            var bullet = new net.minecraft.world.entity.projectile.ShulkerBullet(level, shulker, wearer, net.minecraft.core.Direction.Axis.Y);
            try {
                wearer.damageCooldownTime = 0;
                float health = wearer.getHealth();
                bullet.setPos(wearer.getX(), wearer.getY() + 1, wearer.getZ() - 0.45);
                bullet.setDeltaMovement(0, 0, 0.65);
                check(level.addFreshEntity(bullet), "the shulker homing bullet enters the world");
                for (int i = 0; i < 4 && !bullet.isRemoved(); i++) bullet.tick();
                check(wearer.hasEffect(MobEffects.LEVITATION),
                        "the native shulker hit supplies levitation before any boot effect; health=" + health + "->" + wearer.getHealth()
                                + ", projectile removed=" + bullet.isRemoved() + ", player=" + wearer.position() + ", bullet=" + bullet.position());
            } finally {
                bullet.discard();
            }
            int wearAfterImpact = boots.getDamageValue();
            EnchantmentHelper.tickEffects(level, wearer);
            check(wearer.hasEffect(MobEffects.LEVITATION) && !wearer.hasEffect(MobEffects.SLOW_FALLING)
                            && boots.getDamageValue() == wearAfterImpact,
                    "a shulker bullet levitates the wearer until they request a descent");
            wearer.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, 180, 0));
            wearer.setOnGround(false);
            var sneak = new net.minecraft.world.entity.player.Input(false, false, false, false, false, true, false);
            wearer.connection.handlePlayerInput(new net.minecraft.network.protocol.game.ServerboundPlayerInputPacket(sneak));
            EnchantmentHelper.tickEffects(level, wearer);
            check(!wearer.hasEffect(MobEffects.LEVITATION) && wearer.hasEffect(MobEffects.NIGHT_VISION)
                            && wearer.hasEffect(MobEffects.SLOW_FALLING) && wearer.getEffect(MobEffects.SLOW_FALLING).getDuration() == 120
                            && boots.getDamageValue() == wearAfterImpact + 1, "the airborne sneak input trades only levitation for six seconds of slow falling");
            wearer.removeEffect(MobEffects.SLOW_FALLING);
            EnchantmentHelper.tickEffects(level, wearer);
            check(!wearer.hasEffect(MobEffects.SLOW_FALLING) && boots.getDamageValue() == wearAfterImpact + 1,
                    "holding sneak during ordinary flight cannot renew slow falling or spend durability");
        } finally {
            wearer.setLastClientInput(net.minecraft.world.entity.player.Input.EMPTY);
            target.discard();
            shulker.discard();
        }
    }

    private void cometAndEclipse(ServerPlayer caster, Mob target, TeamMagicRuntime runtime, int y) throws Exception {
        runtime.clear();
        resetMagicTarget(target);
        caster.setPos(64.5, y, 64.5);
        caster.setYRot(0);
        caster.setXRot(0);
        target.setPos(64.5, y, 67.5);
        var guns = (TeamGunController) field(manager.getClass(), manager, "guns");
        var gun = guns.create(com.teamlifebind.common.GunProfile.TACTICAL_SMG);
        var rune = net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(Identifier.fromNamespaceAndPath("teamlifebind", "comet_rune"));
        var oldHand = caster.getMainHandItem();
        var oldOffhand = caster.getOffhandItem();
        try {
            caster.setItemSlot(EquipmentSlot.OFFHAND, gun);
            caster.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(rune));
            rune.use(caster.level(), caster, net.minecraft.world.InteractionHand.MAIN_HAND);
            check(com.teamlifebind.gear.GunModule.installed(gun, com.teamlifebind.gear.GunModule.Socket.RUNE) == com.teamlifebind.gear.GunModule.COMET_RUNE,
                    "Comet Rune fits through its survival use action");
            caster.setItemSlot(EquipmentSlot.OFFHAND, oldOffhand);
            caster.setItemSlot(EquipmentSlot.MAINHAND, gun);
            UUID serial = UUID.fromString(gun.get(DataComponents.CUSTOM_DATA).copyTag().getStringOr("tlb_gun_serial", ""));
            long now = clock() + 1;
            spellReadouts.clear();
            target.addEffect(new MobEffectInstance(MobEffects.ABSORPTION, 600, 4));
            double before = target.getAbsorptionAmount();
            check(guns.acceptInput(caster, new GunInputPayload(serial, true, true)), "server accepts fire input from an equipped player");
            guns.tick(server);
            guns.acceptInput(caster, new GunInputPayload(serial, false, false));
            for (int t = 0; t < 6; t++) { set(manager.getClass(), manager, "sharedStateTick", ++now); guns.tick(server); }
            check(target.hasEffect(MobEffects.GLOWING) && target.getEffect(MobEffects.GLOWING).getDuration() == 60, "confirmed direct gun hit applies three seconds of Glowing");
            var lines = spellReadouts.getOrDefault(caster.getUUID(), List.of());
            check(lines.size() == 1 && lines.getFirst().contains("−" + MagicHitFeedback.hearts(before - target.getAbsorptionAmount()))
                    && (lines.getFirst().contains("shield") || lines.getFirst().contains("护盾")), "gun reports measured shield loss once: " + lines);
            target.removeEffect(MobEffects.ABSORPTION);
            target.setAbsorptionAmount(0);
            var spell = SpellCatalogue.byId("shadow_meteor");
            double[] loss = new double[2];
            for (int attempt = 0; attempt < 2; attempt++) {
                runtime.clear();
                target.setHealth(target.getMaxHealth());
                target.damageCooldownTime = 0;
                spellReadouts.clear();
                tickMagic(runtime, ++now);
                runtime.launch(caster, spell);
                for (int age = 0; age < MagicMechanic.METEOR_LANDING_TICK; age++) tickMagic(runtime, ++now);
                loss[attempt] = target.getMaxHealth() - target.getHealth();
                for (int age = 0; age < 5; age++) tickMagic(runtime, ++now);
                var readouts = spellReadouts.getOrDefault(caster.getUUID(), List.of());
                boolean eclipse = readouts.stream().anyMatch(s -> s.contains("蚀光") || s.contains("Eclipse"));
                check(eclipse == (attempt == 0) && !target.hasEffect(MobEffects.GLOWING), "Eclipse consumes and reports the mark once: " + readouts);
            }
            check(loss[1] > 0 && Math.abs(loss[0] - loss[1] * 1.25) < 0.01, "Eclipse adds exactly 25% to the marked spell strike");
        } finally {
            guns.cancel(caster.getUUID());
            caster.setItemSlot(EquipmentSlot.MAINHAND, oldHand);
            caster.setItemSlot(EquipmentSlot.OFFHAND, oldOffhand);
            runtime.clear();
        }
    }

    private void steamAndRicochet(ServerPlayer caster, Mob target, TeamMagicRuntime runtime, int y) throws Exception {
        var level = caster.level();
        var second = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.COMMAND);
        second.setNoAi(true);
        second.setNoGravity(true);
        second.getAttribute(Attributes.ARMOR).setBaseValue(0);
        var guns = (TeamGunController) field(manager.getClass(), manager, "guns");
        ItemStack hand = caster.getMainHandItem(), offhand = caster.getOffhandItem();
        try {
            caster.setPos(64.5, y, 64.5);
            caster.setYRot(0);
            caster.setXRot(0);
            target.setPos(64.5, y, 68.5);
            second.setPos(66.8, y, 68.5);
            check(level.addFreshEntity(second), "second target indexed for steam and echo");
            runtime.clear();
            resetMagicTarget(target);
            long now = clock() + 1;
            tickMagic(runtime, now);
            runtime.launch(caster, SpellCatalogue.byId("water_bolt"));
            for (int age = 0; age < 7; age++) tickMagic(runtime, ++now);
            target.damageCooldownTime = 0;
            spellReadouts.clear();
            runtime.launch(caster, SpellCatalogue.byId("fire_bolt"));
            for (int age = 0; age < 7; age++) tickMagic(runtime, ++now);
            check(!target.isOnFire() && second.hasEffect(MobEffects.BLINDNESS) && second.hasEffect(MobEffects.SLOWNESS)
                    && !caster.hasEffect(MobEffects.BLINDNESS), "water then fire controls nearby enemies: burning=" + target.isOnFire()
                    + " nearbyBlind=" + second.hasEffect(MobEffects.BLINDNESS) + " nearbySlow=" + second.hasEffect(MobEffects.SLOWNESS)
                    + " casterBlind=" + caster.hasEffect(MobEffects.BLINDNESS) + " reports=" + spellReadouts.get(caster.getUUID()));
            check(spellReadouts.getOrDefault(caster.getUUID(), List.of()).stream().anyMatch(s -> s.contains("蒸幕") || s.contains("Steam")),
                    "steam reaction appears with the confirmed fire hit");
            second.removeAllEffects();
            target.damageCooldownTime = 0;
            runtime.launch(caster, SpellCatalogue.byId("fire_bolt"));
            for (int age = 0; age < 7; age++) tickMagic(runtime, ++now);
            check(target.isOnFire() && !second.hasEffect(MobEffects.BLINDNESS), "spent wetness must be set up again");

            resetMagicTarget(target);
            second.setHealth(second.getMaxHealth());
            var gun = guns.create(com.teamlifebind.common.GunProfile.TACTICAL_SMG);
            var rune = net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(Identifier.fromNamespaceAndPath("teamlifebind", "echo_rune"));
            caster.setItemSlot(EquipmentSlot.OFFHAND, gun);
            caster.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(rune));
            rune.use(level, caster, net.minecraft.world.InteractionHand.MAIN_HAND);
            caster.setItemSlot(EquipmentSlot.OFFHAND, offhand);
            caster.setItemSlot(EquipmentSlot.MAINHAND, gun);
            UUID serial = UUID.fromString(gun.get(DataComponents.CUSTOM_DATA).copyTag().getStringOr("tlb_gun_serial", ""));
            spellReadouts.clear();
            check(guns.acceptInput(caster, new GunInputPayload(serial, true, true)), "echo loadout accepts normal fire");
            for (int i = 0; i < 2; i++) { set(manager.getClass(), manager, "sharedStateTick", ++now); guns.tick(server); }
            check(second.getHealth() == second.getMaxHealth(), "first two direct shots do not ricochet");
            double hp = target.getHealth();
            set(manager.getClass(), manager, "sharedStateTick", ++now);
            guns.tick(server);
            double direct = hp - target.getHealth(), ricochet = second.getMaxHealth() - second.getHealth();
            check(direct > 0 && Math.abs(ricochet - Math.min(6, direct * 0.5)) < 0.01, "third shot ricochets once for half the confirmed damage: " + direct + "/" + ricochet);
            guns.acceptInput(caster, new GunInputPayload(serial, false, false));
            for (int i = 0; i < 6; i++) { set(manager.getClass(), manager, "sharedStateTick", ++now); guns.tick(server); }
            var reports = spellReadouts.getOrDefault(caster.getUUID(), List.of());
            check(reports.size() == 1 && (reports.getFirst().contains("回声") || reports.getFirst().contains("Echo"))
                    && (reports.getFirst().contains("2 个目标") || reports.getFirst().contains("2 targets")), "three shots and the ricochet share a private two-target report: " + reports);
            resetMagicTarget(target);
            second.setHealth(second.getMaxHealth());
            var wall = new BlockPos(65, y, 68);
            change(level, wall, Blocks.STONE.defaultBlockState());
            change(level, wall.above(), Blocks.STONE.defaultBlockState());
            try {
                guns.acceptInput(caster, new GunInputPayload(serial, true, true));
                for (int i = 0; i < 3; i++) { set(manager.getClass(), manager, "sharedStateTick", ++now); guns.tick(server); }
                check(target.getHealth() < target.getMaxHealth() && second.getHealth() == second.getMaxHealth(), "echo respects cover between targets");
            } finally {
                change(level, wall, Blocks.AIR.defaultBlockState());
                change(level, wall.above(), Blocks.AIR.defaultBlockState());
            }
        } finally {
            guns.cancel(caster.getUUID());
            caster.setItemSlot(EquipmentSlot.MAINHAND, hand);
            caster.setItemSlot(EquipmentSlot.OFFHAND, offhand);
            second.discard();
            runtime.clear();
        }
    }

    private void confirmedDamageAndWarning(ServerPlayer caster, Mob target, TeamMagicRuntime runtime, int y) throws Exception {
        runtime.clear();
        resetMagicTarget(target);
        target.setPos(64.5, y, 67.5);
        target.addEffect(new MobEffectInstance(MobEffects.ABSORPTION, 200, 4));
        double absorption = target.getAbsorptionAmount();
        caster.setXRot(0);
        caster.setYRot(0);
        long now = Math.max(clock(), (long) field(TeamMagicRuntime.class, runtime, "tick")) + 1;
        tickMagic(runtime, now);
        spellScenes.remove(caster.getUUID());
        spellReadouts.clear();
        spellSounds.clear();
        runtime.launch(caster, SpellCatalogue.byId("water_bolt"));
        for (int age = 0; age < 6; age++) tickMagic(runtime, ++now);
        check(target.getHealth() == target.getMaxHealth() && target.getAbsorptionAmount() < absorption,
            "damage feedback fixture absorbs the entire bolt");
        var line = spellReadouts.getOrDefault(caster.getUUID(), List.of());
        check(spellReadouts.size() == 1 && line.size() == 1
                && line.getFirst().contains("−" + MagicHitFeedback.hearts(absorption - target.getAbsorptionAmount()))
                && (line.getFirst().contains("shield") || line.getFirst().contains("护盾")),
            "only the caster sees shield-only damage: " + line);
        check(spellScenes.getOrDefault(caster.getUUID(), List.of()).stream().anyMatch(packet -> packet.phase() == 2
                && (packet.sceneId() & 255) == MagicScenePayload.SHIELD_IMPACT_OFFSET), "absorbed hits publish the shield facet accent");
        check(soundCount(caster, "minecraft:item.shield.block") == 1 && soundCount(caster, "minecraft:entity.shulker_bullet.hit") == 0,
            "one shield impact reaches the real player sound channel without a health hit cue");

        runtime.clear();
        resetMagicTarget(target);
        spellScenes.remove(caster.getUUID());
        var meteor = SpellCatalogue.byId("fire_meteor");
        runtime.launch(caster, meteor);
        tickMagic(runtime, ++now);
        var warning = spellScenes.getOrDefault(caster.getUUID(), List.of()).stream().filter(packet ->
                packet.phase() == 1 && (packet.sceneId() & 255) == MagicScenePayload.TELEGRAPH_OFFSET).findFirst();
        check(warning.isPresent() && Math.abs(warning.orElseThrow().radius() - meteor.radius()) < 0.01
                && warning.orElseThrow().durationTicks() == 26, "meteor projects its damage radius and time before it lands");
        for (int age = 2; age <= 25; age++) tickMagic(runtime, ++now);
        check(target.getHealth() == target.getMaxHealth(), "meteor warning precedes the real impact");
        tickMagic(runtime, ++now);
        check(Math.abs(target.getMaxHealth() - target.getHealth() - SpellBookText.strongestStrike(meteor).healthPoints()) < 0.01,
            "meteor deals its displayed base strike on the warning's final tick against an unprotected target");

        runtime.clear();
        spellScenes.clear();
        BlockPos cover = BlockPos.containing(caster.getEyePosition().add(0, 0, 2));
        change(caster.level(), cover, Blocks.STONE.defaultBlockState());
        runtime.previewCast(caster, meteor, 3);
        var aim = spellScenes.getOrDefault(caster.getUUID(), List.of()).stream()
            .filter(scene -> scene.operation() == MagicScenePayload.UPSERT && (scene.sceneId() & 255) == MagicScenePayload.AIM_OFFSET).findFirst().orElseThrow();
        check(Math.abs(aim.originZ() - cover.getZ()) < 0.001, "chant marker uses the visible side of cover instead of the enemy behind it");
        check(spellScenes.entrySet().stream().allMatch(entry -> entry.getKey().equals(caster.getUUID())
            || entry.getValue().stream().noneMatch(scene -> scene.sceneId() == aim.sceneId())), "the aim marker is caster-only");
        runtime.cancelPreparing(caster.getUUID());
        check(spellScenes.get(caster.getUUID()).stream().anyMatch(scene -> scene.sceneId() == aim.sceneId()
            && scene.operation() == MagicScenePayload.REMOVE), "interrupting the chant immediately removes the aim marker");
        change(caster.level(), cover, Blocks.AIR.defaultBlockState());
        System.out.println("TLB_MAGIC_DAMAGE_READOUT PASS caster-only heart and shield totals, named target, private aim and grounded impact");
    }

    private void ritualFinalHit(ServerPlayer caster, Mob target, TeamMagicRuntime runtime, int y) throws Exception {
        runtime.clear();
        resetMagicTarget(target);
        caster.setPos(64.5, y, 64.5);
        caster.setYRot(0);
        caster.setXRot(0);
        target.setPos(64.5, y, 67.5);
        var spell = SpellCatalogue.byId("oceanic_judgement");
        var magic = manager.magic();
        check(magic.testSpell(caster, spell.id(), 0), "real ritual can be placed in the selected test slot");
        messages.remove(caster.getUUID());
        try {
            spellSounds.clear();
            spellReadouts.clear();
            long ready = clock() + spell.castTicks();
            magic.acceptInput(caster, new MagicInputPayload(0, MagicInputPayload.CAST));
            for (long tick = clock() + 1; tick < ready; tick++) {
                set(manager.getClass(), manager, "sharedStateTick", tick);
                magic.tick(server);
            }
            check(soundCount(caster, MagicSound.RITUAL_CHARGE.event()) == 1
                && soundCount(caster, MagicSound.RITUAL_RELEASE.event()) == 0, "the ritual sends one charge cue before release");
            set(manager.getClass(), manager, "sharedStateTick", ready);
            magic.tick(server);
            check(soundCount(caster, MagicSound.RITUAL_RELEASE.event()) == 1
                && soundCount(caster, MagicSound.release(spell).event()) == 1, "release sends both the ritual and school layers");
            target.setPos(64.5, y, 91.5);
            long lastStageEnd = ready + spell.behaviour().stages().stream().mapToInt(SpellBehaviour.Stage::durationTicks).sum();
            for (long tick = ready + 1; tick < lastStageEnd; tick++) tickMagic(runtime, tick);
            check(soundCount(caster, MagicSound.RITUAL_IMPACT.event()) == 0, "a super cast makes no health impact cue while it misses");
            target.setPos(64.5, y, 67.5);
            for (long tick = lastStageEnd; tick <= lastStageEnd + 3; tick++) tickMagic(runtime, tick);
            var readouts = spellReadouts.getOrDefault(caster.getUUID(), List.of());
            check(readouts.size() == 1 && readouts.getFirst().contains("[3/3]")
                && readouts.getFirst().contains("−" + MagicHitFeedback.hearts(spell.damage()) + " ❤"),
                "the final hit keeps its stage and real hearts after the ritual closes: " + readouts);
            var totals = messages.getOrDefault(caster.getUUID(), List.of()).stream().filter(s -> s.contains("✦")).toList();
            check(totals.size() == 1 && totals.getFirst().contains("−" + MagicHitFeedback.hearts(spell.damage()) + " ❤")
                    && totals.getFirst().contains("−0 ❤"), "a completed ritual sends one private cumulative report: " + totals);
            var sounds = spellSounds.getOrDefault(caster.getUUID(), List.of());
            check(soundCount(caster, MagicSound.RITUAL_IMPACT.event()) == 1 && sounds.stream().anyMatch(sound ->
                sound.getSound().value().location().toString().equals(MagicSound.RITUAL_IMPACT.event())
                    && Math.abs(sound.getZ() - target.getZ()) < 0.2), "a single impact accent comes from the struck mob");
            System.out.println("TLB_MAGIC_RITUAL_AUDIO PASS charge, layered release, confirmed last-stage hit, spatial cue");
        } finally {
            magic.stopDeveloperTest(caster);
            spellSounds.clear();
        }
    }

    private long soundCount(ServerPlayer caster, String event) {
        return spellSounds.getOrDefault(caster.getUUID(), List.of()).stream()
            .filter(sound -> sound.getSound().value().location().toString().equals(event)).count();
    }

    private void ritualContinuations(ServerPlayer caster, Mob target, TeamMagicRuntime runtime, int y) throws Exception {
        runtime.clear();
        var level = caster.level();
        var other = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.COMMAND);
        check(other != null, "ritual continuation target can be created");
        other.setNoAi(true);
        other.setNoGravity(true);
        other.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1000);
        other.getAttribute(Attributes.ARMOR).setBaseValue(0);
        other.setPos(80.5, y, 64.5);
        check(level.addFreshEntity(other), "ritual continuation target is indexed");
        long now = Math.max(clock(), (long) field(TeamMagicRuntime.class, runtime, "tick")) + 1;
        try {
            target.setPos(66.5, y, 70.5);
            resetMagicTarget(target);
            caster.setPos(64.5, y, 64.5);
            caster.setYRot(0);
            caster.setXRot(15);
            spellScenes.remove(caster.getUUID());
            tickMagic(runtime, now);
            runtime.launch(caster, SpellCatalogue.byId("absolute_winter"));
            for (int age = 1; age <= 135; age++) {
                target.damageCooldownTime = 0;
                tickMagic(runtime, ++now);
            }
            double before = target.getHealth();
            target.damageCooldownTime = 0;
            tickMagic(runtime, ++now);
            check(target.getHealth() < before, "ritual echo damages the recorded area without a fresh ray hit");
            check(spellScenes.getOrDefault(caster.getUUID(), List.of()).stream().anyMatch(packet ->
                packet.operation() == MagicScenePayload.UPSERT && packet.phase() == SpellGeometry.Phase.TRAVEL.ordinal()
                    && packet.mechanic() == MagicMechanic.ECHO.ordinal() && Math.abs(packet.originX() - 66.5) < 0.1),
                "ritual echo is visible at the prior off-axis hit point");

            runtime.clear();
            resetMagicTarget(target);
            resetMagicTarget(other);
            target.setPos(64.5, y, 67.5);
            caster.setXRot(0);
            runtime.launch(caster, SpellCatalogue.byId("heavenly_thundercourt"));
            for (int age = 1; age <= 110; age++) {
                if (age == 37) {
                    target.setPos(66.5, y, 67.5);
                    other.setPos(64.5, y, 66.5);
                }
                target.damageCooldownTime = other.damageCooldownTime = 0;
                tickMagic(runtime, ++now);
            }
            double brandedHealth = target.getHealth();
            double unbrandedHealth = other.getHealth();
            target.damageCooldownTime = other.damageCooldownTime = 0;
            tickMagic(runtime, ++now);
            check(brandedHealth - target.getHealth() > unbrandedHealth - other.getHealth()
                && other.getHealth() < unbrandedHealth, "thunder court starts on the prior brand before chaining to the decoy");

            runtime.clear();
            resetMagicTarget(target);
            resetMagicTarget(other);
            target.setPos(64.5, y, 67.5);
            other.setPos(68.5, y, 64.5);
            runtime.launch(caster, SpellCatalogue.byId("dawn_resurrection"));
            for (int age = 1; age <= 110; age++) tickMagic(runtime, ++now);
            before = target.getHealth();
            target.damageCooldownTime = 0;
            tickMagic(runtime, ++now);
            double firstPulse = before - target.getHealth();
            check(firstPulse > 0 && firstPulse < SpellCatalogue.byId("dawn_resurrection").damage() * 0.4,
                "ritual siphon deals a fraction of its damage on the first pulse");
            caster.setYRot(-90);
            before = other.getHealth();
            for (int age = 1; age < 10; age++) tickMagic(runtime, ++now);
            check(other.getHealth() == before, "ritual siphon waits until the next pulse");
            other.damageCooldownTime = 0;
            tickMagic(runtime, ++now);
            check(other.getHealth() < before, "ritual siphon follows the changed aim on the second pulse");
            caster.setYRot(0);
            before = target.getHealth();
            for (int age = 1; age < 10; age++) tickMagic(runtime, ++now);
            target.damageCooldownTime = 0;
            tickMagic(runtime, ++now);
            check(target.getHealth() < before, "ritual siphon releases its third pulse");

            runtime.clear();
            resetMagicTarget(target);
            resetMagicTarget(other);
            other.setPos(66.5, y, 67.5);
            caster.setYRot(0);
            runtime.launch(caster, SpellCatalogue.byId("water_bolt"));
            for (int age = 1; age <= 4; age++) tickMagic(runtime, ++now);
            BlockPos cover = new BlockPos(65, y, 67);
            change(level, cover, Blocks.STONE.defaultBlockState());
            change(level, cover.above(), Blocks.STONE.defaultBlockState());
            try {
                target.damageCooldownTime = other.damageCooldownTime = 0;
                before = other.getHealth();
                runtime.launch(caster, SpellCatalogue.byId("lightning_beam"));
                tickMagic(runtime, ++now);
                check(other.getHealth() == before, "lightning from a wet target stops at solid cover");
            } finally {
                change(level, cover, Blocks.AIR.defaultBlockState());
                change(level, cover.above(), Blocks.AIR.defaultBlockState());
            }
            target.damageCooldownTime = 0;
            runtime.launch(caster, SpellCatalogue.byId("lightning_beam"));
            tickMagic(runtime, ++now);
            check(other.getHealth() < before, "lightning from the same wet target arcs once cover is removed");
            System.out.println("TLB_MAGIC_RITUAL_CONTINUATIONS PASS echo, branded chain, aimed siphon pulses, lightning cover");
        } finally {
            runtime.clear();
            other.discard();
        }
    }

    private static void resetMagicTarget(Mob target) {
        target.removeAllEffects();
        target.clearFire();
        target.setTicksFrozen(0);
        target.setAbsorptionAmount(0);
        target.setHealth(target.getMaxHealth());
        target.damageCooldownTime = 0;
        target.setDeltaMovement(Vec3.ZERO);
    }

    private void spellCatalogueSweep(ServerPlayer caster, Mob target, TeamMagicRuntime runtime, int y, long tick)
            throws Exception {
        target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1000);
        int damageSpells = 0, stageCount = 0, ritualStages = 0, supportedMobRules = 0;
        List<String> incomplete = new ArrayList<>();
        for (var spell : SpellCatalogue.all()) {
            runtime.clear();
            target.removeAllEffects();
            target.clearFire();
            target.damageCooldownTime = 0;
            target.setTicksFrozen(0);
            target.setHealth(1000);
            target.setAbsorptionAmount(0);
            target.setDeltaMovement(Vec3.ZERO);
            target.setPos(64.5, y, 67.5);

            caster.removeAllEffects();
            caster.clearFire();
            caster.setHealth(caster.getMaxHealth());
            caster.setAbsorptionAmount(0);
            caster.damageCooldownTime = 0;
            caster.setDeltaMovement(Vec3.ZERO);
            caster.setPos(64.5, y, 64.5);
            caster.setYRot(0);
            caster.setXRot(0);
            var magic = manager.magic();
            magic.state().restoreMana(caster.getUUID(), 300, tick);
            spellScenes.remove(caster.getUUID());

            tickMagic(runtime, tick++);
            runtime.launch(caster, spell);
            boolean shield = spell.mechanics().contains(MagicMechanic.SHIELD);
            boolean wardApplied = false;
            for (int age = 1; age <= 640 && magic.activeEffectCount() > 0; age++) {
                // Advance native immunity the way Minecraft's entity tick does.
                if (target.damageCooldownTime > 0) target.damageCooldownTime--;
                if (caster.damageCooldownTime > 0) caster.damageCooldownTime--;
                if (shield && age == 3)
                    caster.hurtServer(caster.level(), caster.damageSources().mobAttack(target), 2);
                tickMagic(runtime, tick++);
                wardApplied |= caster.hasEffect(MobEffects.ABSORPTION);
            }
            if (magic.activeEffectCount() != 0) incomplete.add(spell.id() + " did not finish");
            var packets = spellScenes.getOrDefault(caster.getUUID(), List.of()).stream()
                .filter(packet -> packet.operation() == MagicScenePayload.UPSERT && packet.spellId().equals(spell.id())).toList();
            for (var mechanic : spell.mechanics()) {
                if (packets.stream().noneMatch(packet -> packet.mechanic() == mechanic.ordinal()
                        && packet.phase() == SpellGeometry.Phase.TRAVEL.ordinal()
                        && (packet.sceneId() & 255) < MagicScenePayload.HEALTH_IMPACT_OFFSET))
                    incomplete.add(spell.id() + " lacked a released stage for " + mechanic);
                else stageCount++;
            }
            if (spell.superTier()) for (int stage = 0; stage < spell.mechanics().size(); stage++) {
                final int offset = MagicScenePayload.RITUAL_OFFSET + stage;
                final int mechanic = spell.mechanics().get(stage).ordinal();
                if (packets.stream().noneMatch(packet -> packet.phase() == 1 && packet.mechanic() == mechanic && (packet.sceneId() & 255) == offset))
                    incomplete.add(spell.id() + " lacked ritual presentation for stage " + (stage + 1));
                else ritualStages++;
            }
            if (packets.stream().noneMatch(packet -> packet.phase() == SpellGeometry.Phase.FINISH.ordinal()))
                incomplete.add(spell.id() + " lacked a finish scene");
            if (target.getHealth() < 1000) {
                damageSpells++;
                if (packets.stream().noneMatch(packet -> packet.phase() == SpellGeometry.Phase.IMPACT.ordinal()))
                    incomplete.add(spell.id() + " took health without an impact scene");
            } else if (!wardApplied && caster.getZ() <= 65) {
                incomplete.add(spell.id() + " produced no observed damage, movement or ward");
            }
            var plan = SpellBehaviour.byId(spell.id());
            if (plan.hasAction(SpellBehaviour.Action.SILENCE) || plan.hasAction(SpellBehaviour.Action.BURN_MANA))
                supportedMobRules++;
        }
        check(incomplete.isEmpty(), String.join("; ", incomplete));
        System.out.println("TLB_MAGIC_CATALOGUE_RUNTIME PASS spells=" + SpellCatalogue.all().size()
            + " travelStages=" + stageCount + " ritualPresentations=" + ritualStages + " damageSpells=" + damageSpells + " mobActionPlans=" + supportedMobRules);
    }

    private void ritualChannelInterruption(ServerPlayer caster, Mob target, TeamMagicRuntime runtime, int y)
            throws Exception {
        runtime.clear();
        caster.removeAllEffects();
        caster.setHealth(caster.getMaxHealth());
        caster.setAbsorptionAmount(0);
        caster.setPos(64.5, y, 64.5);
        caster.damageCooldownTime = 0;
        target.setPos(64.5, y, 67.5);
        long now = clock() + 1;
        tickMagic(runtime, now);
        manager.magic().state().restoreMana(caster.getUUID(), 300, now);
        spellScenes.remove(caster.getUUID());
        var ritual = SpellCatalogue.byId("black_hole_requiem");
        runtime.launch(caster, ritual);
        tickMagic(runtime, ++now);
        manager.magic().interruptCasting(caster);
        check(manager.magic().activeEffectCount() >= 3, "incoming damage canceled a channel that had not yet begun");
        for (int age = 0; age < 50; age++) tickMagic(runtime, ++now);
        var scenes = spellScenes.getOrDefault(caster.getUUID(), List.of());
        check(scenes.stream().anyMatch(packet -> packet.operation() == MagicScenePayload.UPSERT
                && packet.spellId().equals(ritual.id()) && packet.mechanic() == MagicMechanic.CHANNEL.ordinal()),
            "channel stage begins after the vortex");
        caster.damageCooldownTime = 0;
        manager.magic().interruptCasting(caster);
        check(manager.magic().activeEffectCount() == 0, "damage must still cancel the active channel and its remaining stages");
        System.out.println("TLB_MAGIC_RITUAL_CHANNEL PASS cancels only once the channel begins");
    }

    private void tickMagic(TeamMagicRuntime runtime, long tick) throws Exception {
        set(manager.getClass(), manager, "sharedStateTick", tick);
        runtime.tick(server, tick);
    }

    private void utilityVisuals() throws Exception {
        if (engine.isRunning()) manager.stop(server);
        ServerPlayer utilityPlayer = createPlayer(lobby(), "VfxUtility");
        command("tlb mode pve"); ((TeamCampaignController)campaign).change(player, "objectives", "on");
        manager.setHealthSyncEnabled(false); manager.start(server);
        check(engine.isRunning(), "world VFX utility fixture starts a cooperative arena");
        ((Map<?, ?>) field(manager.getClass(), manager, "pendingMatchObservations")).clear();
        TeamUtilityController utilities = (TeamUtilityController) field(manager.getClass(), manager, "utilities");
        utilityPlayer.setHealth(utilityPlayer.getMaxHealth() * 0.5F);
        utilityPlayer.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, utilities.item(utilityPlayer, false));
        int healing = worldVfx.getOrDefault(WorldVfxPayload.Kind.HEAL, 0);
        jumpTo(clock() + 10); utilities.use(utilityPlayer, net.minecraft.world.InteractionHand.MAIN_HAND);
        check(utilities.hasChannel(utilityPlayer), "actual bandage starts a channel: participant=" + manager.utilityParticipant(utilityPlayer)
            + ", team=" + manager.utilityTeam(utilityPlayer) + ", health=" + utilityPlayer.getHealth() + "/" + utilityPlayer.getMaxHealth()
            + ", canHeal=" + manager.utilityCanHeal(utilityPlayer) + ", item=" + utilityPlayer.getMainHandItem());
        jumpTo(clock() + com.teamlifebind.common.TeamUtilityState.BANDAGE_CHANNEL_TICKS + 10);
        utilities.tick(server);
        check(worldVfx.getOrDefault(WorldVfxPayload.Kind.HEAL, 0) > healing, "successful real bandage emits healing VFX");
        utilityPlayer.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        BlockPos drop = utilityPlayer.blockPosition().offset(1, 0, 0);
        change(utilityPlayer.level(), drop, Blocks.BARREL.defaultBlockState());
        int beacons = worldVfx.getOrDefault(WorldVfxPayload.Kind.BEACON, 0);
        utilities.registerSupply(utilityPlayer.level(), drop, 1);
        check(worldVfx.getOrDefault(WorldVfxPayload.Kind.BEACON, 0) > beacons, "registered air drop emits its beacon");
        int opened = worldVfx.getOrDefault(WorldVfxPayload.Kind.SUPPLY_OPEN, 0);
        utilities.useSupply(utilityPlayer, drop);
        check(utilities.hasChannel(utilityPlayer), "actual supply claim starts a channel");
        jumpTo(clock() + com.teamlifebind.common.TeamUtilityState.SUPPLY_CLAIM_TICKS + 10); utilities.tick(server);
        check(!utilities.locked(utilityPlayer.level(), drop) && worldVfx.getOrDefault(WorldVfxPayload.Kind.SUPPLY_OPEN, 0) > opened,
            "successful supply claim unlocks loot and emits its opening VFX");
        cooperativeVisuals(utilityPlayer, utilities);
        magicProgressVisuals(utilityPlayer);
        attackPresentation(utilityPlayer);
        magicCompletion(utilityPlayer);
        manager.stop(server); removePlayer(utilityPlayer);
    }
    private void magicProgressVisuals(ServerPlayer user) throws Exception {
        TeamMagicController magic=manager.magic();
        var spell=com.teamlifebind.common.SpellCatalogue.byId("fire_bolt");
        ItemStack book=magic.createBook(spell,user);
        int learned=visuals(user,WorldVfxPayload.Kind.SPELL_LEARN);
        user.setShiftKeyDown(false);jumpTo(clock()+10);magic.useItem(user,book,TeamMagicItem.Kind.SPELL_BOOK);
        check(!book.isEmpty()&&visuals(user,WorldVfxPayload.Kind.SPELL_LEARN)==learned,"viewing learning instructions emits no success effect");
        user.setShiftKeyDown(true);jumpTo(clock()+10);
        check(magic.useItem(user,book,TeamMagicItem.Kind.SPELL_BOOK)&&book.isEmpty(),"actual learning consumes the selected spell book");
        check(visuals(user,WorldVfxPayload.Kind.SPELL_LEARN)==learned+1,"successful learning emits the book effect");
        ItemStack duplicate=magic.createBook(spell,user);jumpTo(clock()+10);
        check(!magic.useItem(user,duplicate,TeamMagicItem.Kind.SPELL_BOOK)&&!duplicate.isEmpty()
            &&visuals(user,WorldVfxPayload.Kind.SPELL_LEARN)==learned+1,"duplicate learning neither consumes nor emits");
        user.setShiftKeyDown(false);jumpTo(clock()+10);
        int growth=visuals(user,WorldVfxPayload.Kind.MANA_GROWTH),maximum=magic.state().maxMana(user.getUUID());
        ItemStack apple=magic.createCompanion(TeamMagicItem.Kind.MANA_APPLE,user);
        check(magic.useItem(user,apple,TeamMagicItem.Kind.MANA_APPLE)&&magic.state().maxMana(user.getUUID())==maximum+10,
            "actual apple increases capacity before growth presentation");
        check(visuals(user,WorldVfxPayload.Kind.MANA_GROWTH)==growth+1,"growth effect accompanies a real capacity increase");
        for(int i=0;i<30&&magic.state().maxMana(user.getUUID())<300;i++)magic.state().increaseMaxMana(user.getUUID(),clock());
        jumpTo(clock()+10);ItemStack capped=magic.createCompanion(TeamMagicItem.Kind.MANA_APPLE,user);
        check(!magic.useItem(user,capped,TeamMagicItem.Kind.MANA_APPLE)&&!capped.isEmpty()
            &&visuals(user,WorldVfxPayload.Kind.MANA_GROWTH)==growth+1,"capacity cap emits no false growth effect");
        magic.state().drainMana(user.getUUID(),40,clock());jumpTo(clock()+1);
        int refill=visuals(user,WorldVfxPayload.Kind.MANA);
        check(magic.useItem(user,magic.createCompanion(TeamMagicItem.Kind.MANA_POTION,user),TeamMagicItem.Kind.MANA_POTION),"actual mana potion restores mana");
        check(visuals(user,WorldVfxPayload.Kind.MANA)==refill+1&&visuals(user,WorldVfxPayload.Kind.MANA_GROWTH)==growth+1,
            "a refill retains its own effect without claiming capacity growth");
    }
    private int visuals(ServerPlayer viewer, WorldVfxPayload.Kind kind) {
        return worldVfxByPlayer.getOrDefault(viewer.getUUID(), Map.of()).getOrDefault(kind, 0);
    }
    private void cooperativeVisuals(ServerPlayer user, TeamUtilityController utilities) throws Exception {
        ServerPlayer outsider=createPlayer(user.level(), "VfxOutsider");
        outsider.setPos(user.getX(),user.getY(),user.getZ());
        check(manager.utilityTeam(outsider)==null,"visual observer is outside the active team");
        var hand=net.minecraft.world.InteractionHand.MAIN_HAND;
        user.setXRot(40);user.setItemInHand(hand,utilities.item(user,true));
        int before=visuals(user,WorldVfxPayload.Kind.TEAM_SIGNAL);
        utilities.use(user,hand);
        check(visuals(user,WorldVfxPayload.Kind.TEAM_SIGNAL)>before,"successful whistle emits a team signal");
        check(visuals(outsider,WorldVfxPayload.Kind.TEAM_SIGNAL)==0,"whistle target is not broadcast to outsiders");
        before=visuals(user,WorldVfxPayload.Kind.TEAM_SIGNAL);utilities.use(user,hand);
        check(visuals(user,WorldVfxPayload.Kind.TEAM_SIGNAL)==before,"whistle cooldown emits no duplicate signal");
        TeamCampaignController controller=(TeamCampaignController)campaign;
        user.setItemInHand(hand,controller.item(user,false));jumpTo(clock()+10);
        controller.use(user,hand);
        check(visuals(user,WorldVfxPayload.Kind.SCOUT_PULSE)>0,"successful scout emits radar pulse");
        check(visuals(outsider,WorldVfxPayload.Kind.SCOUT_PULSE)==0,"scout pulse remains team-only");
        before=visuals(user,WorldVfxPayload.Kind.SCOUT_PULSE);user.setItemInHand(hand,controller.item(user,false));
        jumpTo(clock()+10);controller.use(user,hand);
        check(visuals(user,WorldVfxPayload.Kind.SCOUT_PULSE)==before&&!user.getMainHandItem().isEmpty(),"scout cooldown neither consumes nor emits");
        user.setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND,new ItemStack(Items.TOTEM_OF_UNDYING));
        before=visuals(user,WorldVfxPayload.Kind.TOTEM_RESCUE);
        check(manager.tryUseTeamTotem(user,user.getHealth()+user.getAbsorptionAmount()+100),"real lethal rescue consumes a team totem");
        check(visuals(user,WorldVfxPayload.Kind.TOTEM_RESCUE)>before,"successful totem rescue emits protective wings");

        // Queue a normal owned-bed interaction, then observe the real post-placement completion.
        ((Map<?,?>)field(manager.getClass(),manager,"teamBeds")).clear();
        ((Map<?,?>)field(manager.getClass(),manager,"placedTeamBedOwners")).clear();
        ItemStack bed=(ItemStack)call(manager,"createOwnedTeamBedItem",new Class<?>[]{int.class},manager.utilityTeam(user));
        user.setItemInHand(hand,bed);
        BlockPos foot=user.blockPosition().offset(3,0,0),support=foot.below();
        change(user.level(),support,Blocks.STONE.defaultBlockState());
        var hit=new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(support),net.minecraft.core.Direction.UP,support,false);
        check(manager.onUseBlock(user,hand,hit)==net.minecraft.world.InteractionResult.PASS,"owned team bed enters normal placement queue");
        BlockState bedState=((net.minecraft.world.item.BlockItem)TeamLifeBindFabric.TEAM_BED_ITEM).getBlock().defaultBlockState();
        var facing=bedState.getValue(net.minecraft.world.level.block.BedBlock.FACING);
        change(user.level(),foot,bedState.setValue(net.minecraft.world.level.block.BedBlock.PART,net.minecraft.world.level.block.state.properties.BedPart.FOOT));
        change(user.level(),foot.relative(facing),bedState.setValue(net.minecraft.world.level.block.BedBlock.PART,net.minecraft.world.level.block.state.properties.BedPart.HEAD));
        call(manager,"processPendingBedPlacements",new Class<?>[]{MinecraftServer.class},server);
        check(visuals(user,WorldVfxPayload.Kind.TEAM_ANCHOR)>0,"confirmed bed registration emits anchor gates");
        check(visuals(outsider,WorldVfxPayload.Kind.TEAM_ANCHOR)==0,"bed location remains team-only");

        TeamCampaignController.Anchor point=(TeamCampaignController.Anchor)field(controller.getClass(),controller,"controlPoint");
        check(point!=null&&rules().controlPointEnabled(),"objective fixture has a real enabled control point");
        user.setPos(point.pos().getX()+.5,point.pos().getY()+.2,point.pos().getZ()+.5);
        jumpTo(((clock()+39)/20)*20);controller.tick(server);
        check(visuals(user,WorldVfxPayload.Kind.CONTROL_POINT)>0,"active objective emits its persistent range ring");
        jumpTo(clock()+com.teamlifebind.common.RoundCampaignState.CONTROL_CAPTURE_TICKS+20);controller.tick(server);
        check(visuals(user,WorldVfxPayload.Kind.CONTROL_CAPTURE)>0,"completed capture emits ascending victory chevrons");
        before=visuals(user,WorldVfxPayload.Kind.CONTROL_CAPTURE);jumpTo(clock()+20);controller.tick(server);
        check(visuals(user,WorldVfxPayload.Kind.CONTROL_CAPTURE)==before,"capture reward VFX does not repeat every tick");
        removePlayer(outsider);
    }
    private int command(String text) throws Exception { return server.getCommands().getDispatcher().execute(text, player.createCommandSourceStack()); }

    /** Capture the actual populated lobby, including its legacy decorative border. */
    private void captureLobbyMenu() throws Exception {
        ClientInformation previous = player.clientInformation();
        check(manager.effectiveLanguageCode(player).equals("en_us"), "English client UI starts in English");
        manager.openLobbyMenu(player);
        var englishMenu = player.containerMenu;
        changeClientLanguage(player, "zh_cn");
        check(manager.effectiveLanguageCode(player).equals("zh_cn"), "server menus follow the game language");
        check(player.containerMenu != englishMenu, "changing game language refreshes an open mod menu");
        changeClientLanguage(player, "fr_fr");
        check(manager.effectiveLanguageCode(player).equals("en_us"), "unsupported game language falls back to English");
        changeClientLanguage(player, "zh_cn");
        try {
            manager.openLobbyMenu(player);
            check(player.containerMenu instanceof net.minecraft.world.inventory.ChestMenu, "actual lobby uses a chest protocol menu");
            var menu = (net.minecraft.world.inventory.ChestMenu) player.containerMenu;
            var result = new com.google.gson.JsonObject();
            result.addProperty("kind", "lobby"); result.addProperty("title", "TLB 控制面板"); result.addProperty("rows", menu.getRowCount());
            var entries = new com.google.gson.JsonArray();
            for (int slot = 0; slot < menu.getRowCount() * 9; slot++) {
                var item = menu.getSlot(slot).getItem(); if (item.isEmpty()) continue;
                var entry = new com.google.gson.JsonObject(); entry.addProperty("slot", slot);
                entry.addProperty("item", net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item.getItem()).toString());
                entry.addProperty("name", item.getHoverName().getString());
                var data = item.get(DataComponents.CUSTOM_DATA);
                entry.addProperty("action", data == null ? "" : data.copyTag().getStringOr("tlb_menu_action", ""));
                var lines = new com.google.gson.JsonArray(); var lore = item.get(DataComponents.LORE);
                if (lore != null) for (Component line : lore.lines()) lines.add(line.getString());
                entry.add("lore", lines); entries.add(entry);
            }
            result.add("entries", entries);
            var output = server.getServerDirectory().toAbsolutePath().normalize().getParent().getParent()
                .resolve("play-modes-regression/lobby-menu.json");
            Files.writeString(output, new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(result));
            check(entries.size() > 30, "capture includes real lobby decoration rather than an idealized sparse menu");
            System.out.println("NATIVE_LOBBY_CAPTURE_PASS slots=" + entries.size() + " source=productionServerMenu");
        } finally {
            player.closeContainer();
            player.updateOptions(previous);
        }
    }

    private static void changeClientLanguage(ServerPlayer player, String language) {
        ClientInformation options = player.clientInformation();
        player.updateOptions(new ClientInformation(language, options.viewDistance(), options.chatVisibility(), options.chatColors(),
            options.modelCustomisation(), options.mainHand(), options.textFilteringEnabled(), options.allowsListing(), options.particleStatus()));
    }

    @SuppressWarnings("unchecked") private ServerPlayer createPlayer(ServerLevel level, String name) throws Exception {
        return createPlayer(level, name, UUID.randomUUID());
    }
    @SuppressWarnings("unchecked") private ServerPlayer createPlayer(ServerLevel level, String name, UUID id) throws Exception {
        check(level != null, "native lobby exists");
        ServerPlayer value = new ServerPlayer(server, level, new GameProfile(id, name), ClientInformation.createDefault()) {
            @Override public PermissionSet permissions() { return PermissionSet.ALL_PERMISSIONS; }
            @Override public void sendSystemMessage(Component message) { messages.computeIfAbsent(getUUID(), ignored -> new ArrayList<>()).add(message.getString()); }
            @Override public void sendSystemMessage(Component message, boolean overlay) { if (!overlay) sendSystemMessage(message); }
        };
        Connection connection = new Connection(PacketFlow.SERVERBOUND) {
            @Override public void send(Packet<?> packet) { }
            @Override public void send(Packet<?> packet, ChannelFutureListener listener) { }
            @Override public void send(Packet<?> packet, ChannelFutureListener listener, boolean flush) { }
        };
        value.connection = new ServerGamePacketListenerImpl(server, connection, value, CommonListenerCookie.createInitial(value.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {
                if (packet instanceof ClientboundSetActionBarTextPacket overlay && overlay.text().getString().contains("−"))
                    spellReadouts.computeIfAbsent(value.getUUID(), ignored -> new ArrayList<>()).add(overlay.text().getString());
                if (packet instanceof ClientboundSoundPacket sound && sound.getSource() == net.minecraft.sounds.SoundSource.PLAYERS)
                    spellSounds.computeIfAbsent(value.getUUID(), ignored -> new ArrayList<>()).add(sound);
                if (packet instanceof net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket custom
                        && custom.payload() instanceof MagicScenePayload scene)
                    spellScenes.computeIfAbsent(value.getUUID(), ignored -> new ArrayList<>()).add(scene);
                if (packet instanceof net.minecraft.network.protocol.game.ClientboundBossEventPacket) bossPackets.merge(value.getUUID(), 1, Integer::sum);
                if (packet instanceof net.minecraft.network.protocol.common.ClientboundShowDialogPacket) dialogPackets.merge(value.getUUID(), 1, Integer::sum);
                if (packet instanceof net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket custom && custom.payload() instanceof WorldVfxPayload visual) {
                    worldVfx.merge(WorldVfxPayload.Kind.values()[visual.kind()], 1, Integer::sum);
                    worldVfxByPlayer.computeIfAbsent(value.getUUID(),ignored->new java.util.EnumMap<>(WorldVfxPayload.Kind.class))
                        .merge(WorldVfxPayload.Kind.values()[visual.kind()],1,Integer::sum);
                }
            }
        };
        Object addon = net.fabricmc.fabric.impl.networking.server.ServerNetworkingImpl.getAddon(value.connection);
        Set<Identifier> channels = (Set<Identifier>) field(net.fabricmc.fabric.impl.networking.AbstractChanneledNetworkAddon.class, addon, "sendableChannels");
        channels.add(MagicSyncPayload.TYPE.id());
        channels.add(MagicScenePayload.TYPE.id());
        channels.add(WorldVfxPayload.TYPE.id());
        value.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        value.setPos(64.5D, level.getMaxY() - 20D, 64.5D);
        value.setHealth(20F); value.setGameMode(GameType.SURVIVAL);
        online.add(value); byId.put(value.getUUID(), value); probes.add(value);
        level.addNewPlayer(value);
        return value;
    }

    private void removePlayer(ServerPlayer value) {
        online.remove(value); byId.remove(value.getUUID());
        value.level().removePlayerImmediately(value, Entity.RemovalReason.DISCARDED);
    }
    private void change(ServerLevel level, BlockPos at, BlockState state) {
        blocks.computeIfAbsent(level, ignored -> new LinkedHashMap<>()).putIfAbsent(at.immutable(), level.getBlockState(at));
        level.setBlock(at, state, 3);
    }
    @SuppressWarnings("unchecked") private void ensureVisible(ServerLevel level, int minX, int maxX, int minZ, int maxZ) throws Exception {
        PersistentEntitySectionManager<Entity> index = (PersistentEntitySectionManager<Entity>) field(ServerLevel.class, level, "entityManager");
        var statuses = (it.unimi.dsi.fastutil.longs.Long2ObjectMap<Visibility>) field(index.getClass(), index, "chunkVisibility");
        Map<ChunkPos, Visibility> saved = visibility.computeIfAbsent(level, ignored -> new HashMap<>());
        for (int x = minX; x <= maxX; x++) for (int z = minZ; z <= maxZ; z++) {
            ChunkPos chunk = new ChunkPos(x, z); level.getChunk(x, z);
            saved.putIfAbsent(chunk, statuses.getOrDefault(chunk.pack(), Visibility.HIDDEN));
            index.updateChunkStatus(chunk, Visibility.TICKING);
        }
    }

    private void cleanup() throws Exception {
        if (manager != null && engine != null && engine.isRunning()) manager.stop(server);
        for (Mob mob : encounterEntities) if (!mob.isRemoved()) mob.discard();
        for (ServerPlayer value : probes) {
            value.closeContainer();
            if (online != null) online.remove(value);
            if (byId != null) byId.remove(value.getUUID());
            value.level().removePlayerImmediately(value, Entity.RemovalReason.DISCARDED);
            Files.deleteIfExists(server.getWorldPath(LevelResource.ROOT).resolve("data/teamlifebind-survival").resolve(value.getUUID() + ".dat"));
            Files.deleteIfExists(server.getWorldPath(LevelResource.ROOT).resolve("data/teamlifebind-survival").resolve(value.getUUID() + ".dead"));
            Files.deleteIfExists(server.getWorldPath(LevelResource.ROOT).resolve("data/teamlifebind-survival").resolve(value.getUUID() + ".dead.tmp"));
            if (manager != null) {
                manager.magic().state().remove(value.getUUID());
            }
        }
        for (var world : baselineEntities.entrySet()) if (server.getLevel(world.getKey().dimension()) == world.getKey())
            for (Entity entity : List.copyOf(iterable(world.getKey().getAllEntities())))
            if (!(entity instanceof ServerPlayer) && !world.getValue().contains(entity.getUUID())) entity.discard();
        for (var world : blocks.entrySet()) if (server.getLevel(world.getKey().dimension()) == world.getKey())
            for (var entry : world.getValue().entrySet()) world.getKey().setBlock(entry.getKey(), entry.getValue(), 3);
        for (var world : visibility.entrySet()) {
            if (server.getLevel(world.getKey().dimension()) != world.getKey()) continue;
            @SuppressWarnings("unchecked") PersistentEntitySectionManager<Entity> index = (PersistentEntitySectionManager<Entity>) field(ServerLevel.class, world.getKey(), "entityManager");
            for (var entry : world.getValue().entrySet()) index.updateChunkStatus(entry.getKey(), entry.getValue());
        }
        if (manager != null) set(manager.getClass(), manager, "sharedStateTick", previousClock);
    }
    private static <T> List<T> iterable(Iterable<T> source) { List<T> values = new ArrayList<>(); source.forEach(values::add); return values; }
    private static List<ItemStack> inventory(ServerPlayer player) { List<ItemStack> values = new ArrayList<>(); for (int i = 0; i < player.getInventory().getContainerSize(); i++) values.add(player.getInventory().getItem(i).copy()); return values; }
    private static boolean matches(List<ItemStack> left, List<ItemStack> right) { if (left.size() != right.size()) return false; for (int i = 0; i < left.size(); i++) if (!ItemStack.matches(left.get(i), right.get(i))) return false; return true; }
    private void check(boolean condition, String message) { assertions++; if (!condition) throw new AssertionError(message); }
    private static Object field(Class<?> type, Object target, String name) throws Exception { Field field = type.getDeclaredField(name); field.setAccessible(true); return field.get(target); }
    private static void set(Class<?> type, Object target, String name, Object value) throws Exception { Field field = type.getDeclaredField(name); field.setAccessible(true); field.set(target, value); }
    private static Object call(Object target, String name) throws Exception { return call(target, name, new Class<?>[0]); }
    private static Object call(Object target, String name, Class<?>[] types, Object... args) throws Exception { Method method = target.getClass().getDeclaredMethod(name, types); method.setAccessible(true); return method.invoke(target, args); }
}

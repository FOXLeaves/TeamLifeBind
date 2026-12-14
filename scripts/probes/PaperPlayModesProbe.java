import com.teamlifebind.common.*;
import com.mojang.authlib.GameProfile;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.logging.Level;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

/** Real Paper entities, registered players, menus and survival files; no graphical client. */
public final class PaperPlayModesProbe extends JavaPlugin {
    private JavaPlugin target;
    private TeamLifeBindEngine engine;
    private Object campaign, magic, profiles, pve, originalMagic;
    private MagicState mana;
    private Field magicField, tickField, activeWorldField;
    private long originalTick, clock;
    private int assertions, bosses;
    private final Map<UUID, Integer> bossPackets = new HashMap<>();
    private final Map<UUID, Integer> dialogPackets = new HashMap<>();
    private final Map<UUID, List<String>> spellReadouts = new HashMap<>();
    private final Map<UUID, List<ClientboundSoundPacket>> spellSounds = new HashMap<>();
    private final Map<UUID, List<String>> spellReferences = new HashMap<>();
    private final Map<UUID, Integer> fireCastBursts = new HashMap<>();
    private final List<ServerPlayer> players = new ArrayList<>();
    private List<ServerPlayer> nativePlayers;
    private Map<UUID, ServerPlayer> byId;
    private World arena, survival;
    private String config;
    private final Map<Path, byte[]> files = new HashMap<>();
    private final Map<World, Set<UUID>> entities = new HashMap<>();

    @Override public void onEnable() { Bukkit.getScheduler().runTaskLater(this, this::run, 20); }
    @SuppressWarnings("unchecked") private void run() {
        Throwable problem = null;
        try {
            check(Bukkit.isPrimaryThread() && Bukkit.getOnlinePlayers().isEmpty(), "isolated main thread without connected users");
            check(getDataFolder().toPath().toAbsolutePath().toString().contains(".tools"), "prepared isolated fixture");
            target = (JavaPlugin) Bukkit.getPluginManager().getPlugin("TeamLifeBind");
            check(target != null && target.isEnabled(), "production plugin enabled");
            config = target.getConfig().saveToString();
            engine = (TeamLifeBindEngine) field(target, "engine").get(target);
            check(!engine.isRunning(), "idle fixture");
            tickField = field(target, "sharedStateTick"); originalTick = tickField.getLong(target); clock = originalTick;
            activeWorldField = field(target, "activeMatchWorldName");
            campaign = call(target, "campaigns"); profiles = field(target, "survivalProfiles").get(target); pve = call(target, "pve");
            magicField = field(target, "magicController"); originalMagic = magicField.get(target);
            var constructor = originalMagic.getClass().getDeclaredConstructor(target.getClass()); constructor.setAccessible(true);
            magic = constructor.newInstance(target); magicField.set(target, magic); mana = (MagicState) call(magic, "state");
            arena = Bukkit.getWorlds().getFirst();
            check(arena.getWorldFolder().toPath().toAbsolutePath().toString().contains(".tools"), "isolated arena");
            survival = Bukkit.getWorld("tlb_survival");
            if (survival == null) survival = new WorldCreator("tlb_survival").type(WorldType.FLAT).generateStructures(false).createWorld();
            check(survival != null, "persistent survival world available");
            entities.put(arena, ids(arena)); entities.put(survival, ids(survival));
            var server = ((org.bukkit.craftbukkit.CraftServer) Bukkit.getServer()).getServer();
            nativePlayers = (List<ServerPlayer>) inherited(server.getPlayerList().getClass(), "players").get(server.getPlayerList());
            byId = (Map<UUID, ServerPlayer>) inherited(server.getPlayerList().getClass(), "playersByUUID").get(server.getPlayerList());
            Player player = create(survival, "ModesProbe");
            directSurvivalEntry(player);
            survivalTreasure(player);
            spellReference(player);
            barehandMagic(player);
            magicContinuations(player);
            movementCollision(player);
            modes(player);
            survival(player);
            encounters(player);
            roguelike(player);
            rogueCooperation(player);
            paidCastCapacity();
        } catch (Throwable error) { problem = unwrap(error); }
        finally {
            try {
                if (pve != null) call(pve, "clear");
                if (engine != null) engine.stop();
                if (campaign != null) call(campaign, "clear");
                if (activeWorldField != null) activeWorldField.set(target, null);
                for (ServerPlayer handle : players) {
                    Player player = handle.getBukkitEntity();
                    if (profiles != null) call(profiles, "forget", player.getUniqueId());
                    if (nativePlayers != null) nativePlayers.remove(handle);
                    if (byId != null) byId.remove(handle.getUUID());
                    ((org.bukkit.craftbukkit.CraftWorld) player.getWorld()).getHandle().removePlayerImmediately(handle, net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
                }
                for (var entry : entities.entrySet()) for (Entity entity : entry.getKey().getEntities())
                    if (!(entity instanceof Player) && !entry.getValue().contains(entity.getUniqueId())) entity.remove();
                if (magicField != null) magicField.set(target, originalMagic);
                if (tickField != null) tickField.setLong(target, originalTick);
                if (config != null) target.getConfig().loadFromString(config);
                for (var entry : files.entrySet()) if (entry.getValue() == null) Files.deleteIfExists(entry.getKey()); else Files.write(entry.getKey(), entry.getValue());
                check(Bukkit.getOnlinePlayers().isEmpty(), "native player list restored");
            } catch (Throwable error) { if (problem == null) problem = unwrap(error); else problem.addSuppressed(unwrap(error)); }
        }
        if (problem == null) getLogger().info("TLB_PAPER_PLAY_MODES_PROBE PASS assertions=" + assertions + " bosses=" + bosses + " actualEntities=true actualPlayer=true realSurvivalFiles=true clientRendered=false");
        else getLogger().log(Level.SEVERE, "TLB_PAPER_PLAY_MODES_PROBE FAIL assertions=" + assertions, problem);
    }

    private void directSurvivalEntry(Player player) throws Exception {
        check((Boolean) call(target, "directSurvival"), "missing Paper play-mode defaults to SUR");
        check(Bukkit.getWorld(target.getConfig().getString("lobby-world-directory", "tlb_lobby")) == null,
            "Paper default startup does not load a lobby");
        Location before = player.getLocation();
        player.getInventory().setItem(7, new ItemStack(Material.DIAMOND, 3));
        player.setFoodLevel(12);
        call(target, "handlePlayerJoin", player);
        check(engine.isRunning() && engine.teamForPlayer(player.getUniqueId()) == 1, "Paper first login starts SUR");
        check(player.getLocation().equals(before), "Paper reconnect to SUR keeps its vanilla playerdata location");
        check(player.getInventory().getItem(7).getAmount() == 3 && player.getFoodLevel() == 12, "Paper direct SUR preserves backpack and food");
        call(target, "stopMatch", Bukkit.getConsoleSender());
        check(!engine.isRunning() && player.getWorld() == survival, "Paper stop stays in the survival world");
        call(target, "handlePlayerJoin", player);
        check(!engine.isRunning() && player.getWorld() == survival, "Paper pause persists on rejoin");
        System.out.println("PAPER_DIRECT_SUR_PASS firstJoin=true noLobby=true livePlayerdata=true explicitStop=true");
    }

    private void modes(Player player) throws Exception {
        target.getConfig().set("gameplay.play-mode", null);
        target.getConfig().set("gameplay.pve-difficulty", null);
        check(((CampaignRules) call(campaign, "configuredRules")).pveDifficulty() == PveDifficulty.NORMAL, "legacy Paper settings default to standard PVE");
        check(((CampaignRules) call(campaign, "configuredRules")).playMode() == PlayMode.SUR, "old configuration without top mode now defaults to survival");
        check((Integer) call(target, "sessionTeamCount") == 1 && (Boolean) call(target, "hasEnoughOnlinePlayers", List.of(player)), "survival admits one player in one cooperative team");
        var executor = target.getCommand("tlb").getExecutor();
        executor.onCommand(player, target.getCommand("tlb"), "tlb", new String[]{"pve", "HaRd"});
        check(((CampaignRules) call(campaign, "configuredRules")).pveDifficulty() == PveDifficulty.HARD, "real Paper difficulty command and saved config select hard");
        target.reloadConfig();
        check(((CampaignRules) call(campaign, "configuredRules")).pveDifficulty() == PveDifficulty.HARD, "difficulty persists through actual configuration reload");
        executor.onCommand(player, target.getCommand("tlb"), "tlb", new String[]{"pve", "invalid"});
        check(((CampaignRules) call(campaign, "configuredRules")).pveDifficulty() == PveDifficulty.HARD, "invalid difficulty preserves prior config");
        call(campaign, "openMenu", player);
        check(player.getOpenInventory().getTopInventory().getItem(6) == null, "SUR hides the unrelated wave difficulty");
        campaignClick(player,4);
        check(java.util.stream.IntStream.of(10,12,14,16).allMatch(slot->player.getOpenInventory().getTopInventory().getItem(slot)!=null),"Paper picker offers all four modes");
        campaignClick(player,12);
        check(((CampaignRules)call(campaign,"configuredRules")).playMode()==PlayMode.PVE,"Paper mode picker selects PVE");
        call(campaign,"openMenu",player); // The real menu refresh is scheduled for the following server tick.
        check(player.getOpenInventory().getTopInventory().getItem(6).getType() == Material.DIAMOND_SWORD, "PVE menu contains its selectable difficulty option");
        var click = new org.bukkit.event.inventory.InventoryClickEvent(player.getOpenInventory(), org.bukkit.event.inventory.InventoryType.SlotType.CONTAINER,
            6, org.bukkit.event.inventory.ClickType.LEFT, org.bukkit.event.inventory.InventoryAction.PICKUP_ALL);
        call(campaign, "menuClick", click);
        check(click.isCancelled() && ((CampaignRules) call(campaign, "configuredRules")).pveDifficulty() == PveDifficulty.EASY, "menu cycles difficulty without taking its preview item");
        player.closeInventory();
        check(executor.onCommand(player, target.getCommand("tlb"), "tlb", new String[]{"mode", "pvp"}), "real pvp command handled");
        check(((CampaignRules) call(campaign, "configuredRules")).playMode() == PlayMode.PVP, "pvp selection retained");
        check(!(Boolean) call(target, "hasEnoughOnlinePlayers", List.of(player)), "pvp still needs configured team count");
        executor.onCommand(player, target.getCommand("tlb"), "tlb", new String[]{"mode", "pve"});
        executor.onCommand(player, target.getCommand("tlb"), "tlb", new String[]{"mode", "RANDOM_GRIMOIRE"});
        CampaignRules modified = (CampaignRules) call(campaign, "configuredRules");
        check(modified.pveDifficulty() == PveDifficulty.EASY, "mode and variant commands retain chosen PVE difficulty");
        check(modified.playMode() == PlayMode.PVE && modified.matchMode() == MatchMode.RANDOM_GRIMOIRE, "old match variant does not erase the selected top-level mode");
        var completions = target.getCommand("tlb").getTabCompleter().onTabComplete(player, target.getCommand("tlb"), "tlb", new String[]{"mode", ""});
        check(completions.containsAll(List.of("sur", "pve", "pvp", "DRAGON_HUNT", "LIMITED_LIVES", "RANDOM_GRIMOIRE")), "real completion includes all new and old modes");
        target.getConfig().set("gameplay.play-mode", "SUR"); target.getConfig().set("gameplay.match-mode", "DRAGON_HUNT");
        target.getConfig().set("gameplay.border-enabled", false); target.getConfig().set("gameplay.control-point-enabled", false);
    }

    private void survivalTreasure(Player player) throws Exception {
        var block = survival.getBlockAt(63, survival.getMaxHeight() - 22, 61);
        block.setType(Material.CHEST, false);
        var level = ((org.bukkit.craftbukkit.CraftWorld) survival).getHandle();
        var chest = (net.minecraft.world.level.block.entity.ChestBlockEntity) level.getBlockEntity(
            new net.minecraft.core.BlockPos(block.getX(), block.getY(), block.getZ()));
        var opener = ((org.bukkit.craftbukkit.entity.CraftPlayer) player).getHandle();
        chest.setLootTable(net.minecraft.world.level.storage.loot.BuiltInLootTables.ANCIENT_CITY, 43L);
        chest.unpackLootTable(opener);
        var inventory = ((org.bukkit.block.Chest) block.getState()).getBlockInventory();
        int books = 0, apples = 0, vanilla = 0;
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (stack == null || stack.getType().isAir()) continue;
            SpellDefinition spell = (SpellDefinition) call(magic, "spell", stack);
            if (spell != null) {
                check(spell.tier() >= 5, "Paper SUR treasure draws from the high-tier pool");
                check(stack.getItemMeta().getLore().stream().anyMatch(line -> line.contains("❤")),
                    "actual loot books state the base strike in hearts");
                books++;
                inventory.clear(slot);
            } else if ((boolean) call(magic, "isMagicItem", stack)) {
                check(stack.getType() == Material.APPLE, "Paper SUR treasure has the expected companion");
                apples += stack.getAmount();
                inventory.clear(slot);
            } else vanilla++;
        }
        check(books == 1 && apples == 2 && vanilla > 0, "Paper adds one high-tier book and two apples to actual vanilla chest loot");
        chest.unpackLootTable(opener);
        for (ItemStack stack : inventory.getContents()) {
            check(!(boolean) call(magic, "isMagicItem", stack), "Paper SUR chest does not replenish on reopen");
        }
        block.setType(Material.AIR, false);
    }

    private void spellReference(Player player) throws Exception {
        SpellDefinition spell = SpellCatalogue.byId("dawn_resurrection");
        var item = (ItemStack) call(magic, "createBook", spell, player);
        var meta = item.getItemMeta();
        meta.setDisplayName("Personal Ward Book");
        meta.setLore(List.of("Legacy long tooltip"));
        item.setItemMeta(meta);
        player.getInventory().setItem(5, item);
        call(magic, "login", player);
        ItemStack refreshed = player.getInventory().getItem(5);
        check(refreshed.getItemMeta().getDisplayName().equals("Personal Ward Book")
            && refreshed.getItemMeta().getLore().stream().anyMatch(line -> line.contains("/tlb magic inspect")),
            "Paper renews recognized old inventory lore while keeping the player's name");
        var cmd = target.getCommand("tlb");
        spellReferences.remove(player.getUniqueId());
        var learned = mana.learned(player.getUniqueId());
        cmd.getExecutor().onCommand(player, cmd, "tlb", new String[]{"magic", "inspect", spell.id()});
        String description = (String) call(target, "text", player, "magic.book.description",
            new Object[]{spell.zhDescription(), spell.enDescription()});
        check(spellReferences.getOrDefault(player.getUniqueId(), List.of()).contains(description),
            "Paper spell inspection sends the full rules through the actual command");
        check(spellReferences.getOrDefault(player.getUniqueId(), List.of()).stream()
            .anyMatch(line -> line.startsWith("3/3") && line.contains("12.8 ❤")),
            "Paper spell inspection displays the individual siphon pulse in hearts");
        check(mana.learned(player.getUniqueId()).equals(learned) && player.getInventory().getItem(5).equals(refreshed),
            "looking up a spell does not consume its book or alter learned spells");
        player.getInventory().clear(5);
        spellReferences.remove(player.getUniqueId());
    }

    private void campaignClick(Player player,int slot)throws Exception{
        var event=new org.bukkit.event.inventory.InventoryClickEvent(player.getOpenInventory(),org.bukkit.event.inventory.InventoryType.SlotType.CONTAINER,slot,org.bukkit.event.inventory.ClickType.LEFT,org.bukkit.event.inventory.InventoryAction.PICKUP_ALL);
        call(campaign,"menuClick",event);check(event.isCancelled(),"campaign previews cannot be taken as items");
    }

    private void barehandMagic(Player player)throws Exception{
        check((Boolean)call(magic,"startTest",player,"fire_bolt",0),"Paper learns first test spell");
        check((Boolean)call(magic,"startTest",player,"ice_beam",1),"Paper learns second test spell");
        player.getInventory().setItemInMainHand(new org.bukkit.inventory.ItemStack(Material.AIR));
        check((Boolean)call(magic,"swap",player)&&mana.snapshot(player.getUniqueId(),clock).selectedSlot()==0,"Paper F selects another spell without a grimoire");
        tickField.setLong(target,++clock);player.setSneaking(true);
        check((Boolean)call(magic,"swap",player),"Paper sneak F handles barehand casting");player.setSneaking(false);
        var pending=(Map<?,?>)field(magic,"pending").get(magic);check(pending.containsKey(player.getUniqueId()),"Paper empty-handed cast starts its native pending action");
        player.getInventory().setItemInMainHand(new org.bukkit.inventory.ItemStack(Material.STICK));tickField.setLong(target,++clock);call(magic,"tick",clock);
        check(pending.containsKey(player.getUniqueId()),"Holding an ordinary item does not interrupt Paper casting");
        call(magic,"stopTest",player,false);player.getInventory().setItemInMainHand(new org.bukkit.inventory.ItemStack(Material.AIR));
        check(!(Boolean)call(magic,"swap",player),"F remains available for ordinary offhand swapping without learned spells");
        System.out.println("TLB_PAPER_BAREHAND_PASS F=select sneakF=cast emptyHand=true heldItemIndependent=true");
    }

    private void magicContinuations(Player caster) throws Exception {
        Object runtime = field(magic, "runtime").get(magic);
        Location previous = caster.getLocation();
        World world = previous.getWorld();
        int y = world.getMaxHeight() - 20;
        for (int z = 64; z <= 80; z++) world.getBlockAt(64, y - 1, z).setType(Material.STONE, false);
        caster.teleport(new Location(world, 64.5, y, 64.5));
        Zombie enemy = magicTarget(new Location(world, 64.5, y, 67.5));
        enemy.setCustomName("Readout target");
        Zombie other = magicTarget(new Location(world, 76.5, y, 64.5));
        try {
            call(runtime, "clear");
            call(runtime, "tick", ++clock);
            spellReadouts.clear();
            var bolt = SpellCatalogue.byId("fire_bolt");
            call(runtime, "launch", caster, bolt);
            for (int age = 1; age <= 5; age++) call(runtime, "tick", ++clock);
            check(1000 - enemy.getHealth() > bolt.damage() + 0.1 && enemy.getNoDamageTicks() > 0,
                "Paper fire bolt adds its finishing splash and preserves ordinary hit immunity");
            var report = spellReadouts.getOrDefault(caster.getUniqueId(), List.of());
            check(spellReadouts.size() == 1 && report.size() == 1
                    && report.getFirst().contains("−" + MagicHitFeedback.hearts(1000 - enemy.getHealth()) + " ❤")
                    && report.getFirst().contains("Readout target"),
                "Paper coalesces actual damage in hearts and identifies the struck target: " + report);

            call(runtime, "clear");
            resetMagicTarget(enemy);
            enemy.teleport(new Location(world, 64.5, y, 64.9));
            call(runtime, "launch", caster, SpellCatalogue.byId("water_bolt"));
            call(runtime, "tick", ++clock);
            check(enemy.getHealth() < 1000, "Paper bolt hits a point-blank enemy");

            call(runtime, "clear");
            resetMagicTarget(enemy);
            enemy.teleport(new Location(world, 64.5, y, 67.5));
            enemy.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.ABSORPTION, 200, 6));
            double preHitShield = enemy.getAbsorptionAmount();
            check(preHitShield > 0, "Paper absorption fixture has real absorption hearts");
            spellReadouts.clear();
            spellSounds.clear();
            call(runtime, "launch", caster, SpellCatalogue.byId("lightning_chain"));
            call(runtime, "tick", ++clock);
            check(enemy.hasPotionEffect(org.bukkit.potion.PotionEffectType.WEAKNESS), "Paper silence weakens mobs");
            Object status = ((Map<?, ?>) field(runtime, "statuses").get(runtime)).get(enemy.getUniqueId());
            check(status != null && field(status, "arcaneStacks").getInt(status) > 0, "Paper mana burn marks mobs with magic vulnerability");
            for (int age = 0; age < 3; age++) call(runtime, "tick", ++clock);
            report = spellReadouts.getOrDefault(caster.getUniqueId(), List.of());
            check(report.size() == 1 && report.getFirst().contains("−" + MagicHitFeedback.hearts(preHitShield - enemy.getAbsorptionAmount()))
                    && (report.getFirst().contains("shield") || report.getFirst().contains("护盾")),
                "Paper separates actual shield loss from HP: " + report);
            check(soundCount(caster, "minecraft:item.shield.block") == 1 && soundCount(caster, "minecraft:entity.shulker_bullet.hit") == 0,
                "Paper sends one shield sound for the absorbed hit through the player category");

            call(runtime, "clear");
            resetMagicTarget(enemy);
            caster.setRotation(0, 25);
            enemy.teleport(new Location(world, 64.5, y, 70.5));
            call(runtime, "launch", caster, SpellCatalogue.byId("ice_wave"));
            for (int age = 1; age <= 26; age++) call(runtime, "tick", ++clock);
            check(enemy.getHealth() < 1000, "Paper ground wave reaches the target while looking down");

            call(runtime, "clear");
            resetMagicTarget(enemy);
            caster.setRotation(0, 0);
            enemy.teleport(new Location(world, 64.5, y, 67.5));
            call(runtime, "launch", caster, SpellCatalogue.byId("fire_summon"));
            call(runtime, "tick", ++clock);
            double firstWispHit = enemy.getHealth();
            check(firstWispHit < 1000, "Paper wisp attacks a nearby target at the start of its volley");
            for (int age = 2; age < 12; age++) {
                enemy.setNoDamageTicks(0);
                call(runtime, "tick", ++clock);
            }
            check(enemy.getHealth() == firstWispHit, "Paper wisp does not apply damage between its permitted hits");
            call(runtime, "tick", ++clock);
            check(enemy.getHealth() < firstWispHit, "Paper wisp finds its target again at the next volley");

            call(runtime, "clear");
            resetMagicTarget(enemy);
            caster.setRotation(0, 26);
            enemy.teleport(new Location(world, 64.5, y, 69.05));
            var lower = world.getBlockAt(64, y, 68);
            var upper = world.getBlockAt(64, y + 1, 68);
            call(runtime, "launch", caster, SpellCatalogue.byId("fire_mine"));
            lower.setType(Material.STONE, false);
            upper.setType(Material.STONE, false);
            try {
                for (int age = 1; age <= 15; age++) call(runtime, "tick", ++clock);
                check((int) call(runtime, "effectCount") > 0 && enemy.getHealth() == 1000,
                    "Paper trap stays armed while the target is behind cover");
            } finally {
                lower.setType(Material.AIR, false);
                upper.setType(Material.AIR, false);
            }
            call(runtime, "tick", ++clock);
            check(enemy.getHealth() < 1000, "Paper trap strikes the same target once exposed");

            call(runtime, "clear");
            resetMagicTarget(enemy);
            enemy.teleport(new Location(world, 66.5, y, 70.5));
            caster.setRotation(0, 15);
            var winter = SpellCatalogue.byId("absolute_winter");
            int firstStage = winter.behaviour().stages().getFirst().durationTicks();
            call(runtime, "launch", caster, winter);
            for (int age = 1; age <= 135; age++) {
                enemy.setNoDamageTicks(0);
                call(runtime, "tick", ++clock);
                if (age == 1 || age == firstStage + 1) {
                    var progress = (MagicRitualProgress) call(runtime, "ritual", caster.getUniqueId());
                    int index = age == 1 ? 0 : 1;
                    check(progress != null && progress.index() == index && progress.mechanic() == winter.mechanics().get(index)
                        && progress.remainingTicks() == progress.stageTicks(), "Paper readout follows the real super-tier stage clock");
                }
            }
            double before = enemy.getHealth();
            enemy.setNoDamageTicks(0);
            call(runtime, "tick", ++clock);
            check(enemy.getHealth() < before, "Paper ritual echo pulses at its prior hit outside the original ray");

            call(runtime, "clear");
            resetMagicTarget(enemy);
            resetMagicTarget(other);
            enemy.teleport(new Location(world, 64.5, y, 67.5));
            caster.setRotation(0, 0);
            call(runtime, "launch", caster, SpellCatalogue.byId("heavenly_thundercourt"));
            for (int age = 1; age <= 110; age++) {
                if (age == 37) {
                    Object run = ((List<?>) field(runtime, "casts").get(runtime)).getFirst();
                    check(enemy.getUniqueId().equals(field(run, "branded").get(run)), "Paper stores the target of the detonated brand");
                    enemy.teleport(new Location(world, 66.5, y, 67.5));
                    check(other.teleport(new Location(world, 64.5, y, 66.5)) && other.isValid(),
                        "Paper decoy moves into the linked spell's area");
                }
                enemy.setNoDamageTicks(0);
                other.setNoDamageTicks(0);
                call(runtime, "tick", ++clock);
            }
            before = enemy.getHealth();
            double unbranded = other.getHealth();
            enemy.setNoDamageTicks(0);
            other.setNoDamageTicks(0);
            call(runtime, "tick", ++clock);
            check(before - enemy.getHealth() > unbranded - other.getHealth() && other.getHealth() < unbranded,
                "Paper thunder court starts on its earlier brand before hitting the decoy: branded damage="
                    + (before - enemy.getHealth()) + ", decoy damage=" + (unbranded - other.getHealth()));

            call(runtime, "clear");
            resetMagicTarget(enemy);
            resetMagicTarget(other);
            enemy.teleport(new Location(world, 64.5, y, 67.5));
            other.teleport(new Location(world, 68.5, y, 64.5));
            call(runtime, "launch", caster, SpellCatalogue.byId("dawn_resurrection"));
            for (int age = 1; age <= 110; age++) call(runtime, "tick", ++clock);
            before = enemy.getHealth();
            enemy.setNoDamageTicks(0);
            call(runtime, "tick", ++clock);
            check(enemy.getHealth() < before, "Paper ritual siphon hits the original aim on the first pulse");
            caster.setRotation(-90, 0);
            before = other.getHealth();
            for (int age = 1; age < 10; age++) call(runtime, "tick", ++clock);
            check(other.getHealth() == before, "Paper ritual siphon waits between pulses");
            other.setNoDamageTicks(0);
            call(runtime, "tick", ++clock);
            check(other.getHealth() < before, "Paper ritual siphon follows the new aim on the second pulse");

            call(runtime, "clear");
            resetMagicTarget(enemy);
            enemy.teleport(new Location(world, 64.5, y, 67.5));
            caster.setRotation(0, 0);
            call(runtime, "launch", caster, SpellCatalogue.byId("black_hole_requiem"));
            call(runtime, "tick", ++clock);
            call(magic, "interruptCasting", caster);
            check((int) call(runtime, "effectCount") >= 3, "Paper interruption preserves a ritual before the channel starts");
            for (int age = 1; age <= 50; age++) call(runtime, "tick", ++clock);
            call(magic, "interruptCasting", caster);
            check((int) call(runtime, "effectCount") == 0, "Paper interruption cancels an active channel and its remaining stages");
            call(runtime, "clear");
            resetMagicTarget(enemy);
            resetMagicTarget(other);
            caster.teleport(new Location(world, 64.5, y, 64.5));
            enemy.teleport(new Location(world, 64.5, y, 68.5));
            other.teleport(new Location(world, 66.8, y, 68.5));
            call(runtime, "tick", ++clock);
            call(runtime, "launch", caster, SpellCatalogue.byId("water_bolt"));
            for (int age = 0; age < 7; age++) call(runtime, "tick", ++clock);
            enemy.setNoDamageTicks(0);
            spellReadouts.clear();
            call(runtime, "launch", caster, SpellCatalogue.byId("fire_bolt"));
            for (int age = 0; age < 7; age++) call(runtime, "tick", ++clock);
            check(enemy.getFireTicks() <= 0 && other.hasPotionEffect(org.bukkit.potion.PotionEffectType.BLINDNESS)
                    && other.hasPotionEffect(org.bukkit.potion.PotionEffectType.SLOWNESS)
                    && spellReadouts.getOrDefault(caster.getUniqueId(), List.of()).stream().anyMatch(s -> s.contains("蒸幕") || s.contains("Steam")),
                    "Paper resolves steam: fire=" + enemy.getFireTicks() + " effects=" + other.getActivePotionEffects()
                            + " reports=" + spellReadouts.get(caster.getUniqueId()));
            other.remove();
            spellCatalogueSweep(caster, enemy, runtime, y);
            ritualFinalHit(caster, enemy, runtime, y);
            eclipse(caster, enemy, runtime, y);
            System.out.println("TLB_PAPER_MAGIC_CONTINUATIONS PASS splash, contact, wave, cover, PvE status, echo, branded chain, aimed siphon pulses, interruption");
        } finally {
            call(runtime, "clear");
            enemy.remove();
            other.remove();
            caster.teleport(previous);
        }
    }

    private void eclipse(Player caster, Zombie enemy, Object runtime, int y) throws Exception {
        var glow = org.bukkit.potion.PotionEffectType.GLOWING;
        caster.teleport(new Location(caster.getWorld(), 64.5, y, 64.5));
        enemy.teleport(new Location(caster.getWorld(), 64.5, y, 67.5));
        resetMagicTarget(enemy);
        enemy.addPotionEffect(new org.bukkit.potion.PotionEffect(glow, 200, 0));
        double[] loss = new double[3];
        try {
            for (int i = 0; i < loss.length; i++) {
                call(runtime, "clear");
                enemy.setInvulnerable(i == 0);
                enemy.setHealth(1000);
                enemy.setNoDamageTicks(0);
                spellReadouts.clear();
                call(runtime, "tick", ++clock);
                call(runtime, "launch", caster, SpellCatalogue.byId("shadow_meteor"));
                for (int t = 0; t < com.teamlifebind.common.MagicMechanic.METEOR_LANDING_TICK; t++) call(runtime, "tick", ++clock);
                loss[i] = 1000 - enemy.getHealth();
                for (int t = 0; t < 5; t++) call(runtime, "tick", ++clock);
                var readouts = spellReadouts.getOrDefault(caster.getUniqueId(), List.of());
                check(readouts.stream().anyMatch(s -> s.contains("Eclipse") || s.contains("蚀光")) == (i == 1)
                        && enemy.hasPotionEffect(glow) == (i == 0), "Paper reports and consumes Glowing only on an accepted hit: " + readouts);
            }
            check(loss[0] == 0 && loss[2] > 0 && Math.abs(loss[1] - loss[2] * 1.25) < 0.01,
                    "Paper Eclipse increases only the first confirmed strike: " + java.util.Arrays.toString(loss));
        } finally {
            enemy.setInvulnerable(false);
            call(runtime, "clear");
        }
    }

    private void ritualFinalHit(Player caster, Zombie enemy, Object runtime, int y) throws Exception {
        call(runtime, "clear");
        resetMagicTarget(enemy);
        World world = caster.getWorld();
        caster.teleport(new Location(world, 64.5, y, 64.5));
        enemy.teleport(new Location(world, 64.5, y, 67.5));
        var spell = SpellCatalogue.byId("oceanic_judgement");
        tickField.setLong(target, clock);
        check((Boolean) call(magic, "startTest", caster, spell.id(), 0), "Paper can select the full ritual for testing");
        spellReferences.remove(caster.getUniqueId());
        try {
            spellSounds.clear();
            spellReadouts.clear();
            long ready = clock + spell.castTicks();
            call(magic, "cast", caster);
            for (clock++; clock < ready; clock++) {
                tickField.setLong(target, clock);
                call(magic, "tick", clock);
            }
            check(soundCount(caster, MagicSound.RITUAL_CHARGE.event()) == 1
                && soundCount(caster, MagicSound.RITUAL_RELEASE.event()) == 0, "Paper sends the ritual charge sound once before release");
            tickField.setLong(target, clock);
            call(magic, "tick", clock);
            check(soundCount(caster, MagicSound.RITUAL_RELEASE.event()) == 1
                && soundCount(caster, MagicSound.release(spell).event()) == 1, "Paper sends both release layers");
            enemy.teleport(new Location(world, 64.5, y, 91.5));
            long lastStageEnd = clock + spell.behaviour().stages().stream().mapToInt(SpellBehaviour.Stage::durationTicks).sum();
            for (clock++; clock < lastStageEnd; clock++) call(runtime, "tick", clock);
            check(soundCount(caster, MagicSound.RITUAL_IMPACT.event()) == 0, "Paper misses do not trigger the ritual hit cue");
            enemy.teleport(new Location(world, 64.5, y, 67.5));
            for (; clock <= lastStageEnd + 3; clock++) call(runtime, "tick", clock);
            var readouts = spellReadouts.getOrDefault(caster.getUniqueId(), List.of());
            check(readouts.size() == 1 && readouts.getFirst().contains("[3/3]")
                && readouts.getFirst().contains("−" + MagicHitFeedback.hearts(spell.damage()) + " ❤"),
                "Paper retains the final stage in the readout after its HUD progress is gone: " + readouts);
            var totals = spellReferences.getOrDefault(caster.getUniqueId(), List.of()).stream().filter(s -> s.contains("✦")).toList();
            check(totals.size() == 1 && totals.getFirst().contains("−" + MagicHitFeedback.hearts(spell.damage()) + " ❤")
                    && totals.getFirst().contains("−0 ❤"), "Paper sends one cumulative ritual report to the caster: " + totals);
            var sounds = spellSounds.getOrDefault(caster.getUniqueId(), List.of());
            check(soundCount(caster, MagicSound.RITUAL_IMPACT.event()) == 1 && sounds.stream().anyMatch(sound ->
                sound.getSound().value().location().toString().equals(MagicSound.RITUAL_IMPACT.event())
                    && Math.abs(sound.getZ() - enemy.getZ()) < 0.2), "Paper sends one spatial hit accent from the target");
            System.out.println("TLB_PAPER_MAGIC_RITUAL_AUDIO PASS charge, layered release, confirmed last-stage hit, spatial cue");
        } finally {
            tickField.setLong(target, clock);
            call(magic, "stopTest", caster, false);
            spellSounds.clear();
        }
    }

    private long soundCount(Player caster, String event) {
        return spellSounds.getOrDefault(caster.getUniqueId(), List.of()).stream()
            .filter(sound -> sound.getSound().value().location().toString().equals(event)).count();
    }

    private void spellCatalogueSweep(Player caster, Zombie enemy, Object runtime, int y) throws Exception {
        World world = caster.getWorld();
        for (int z = 81; z <= 90; z++) world.getBlockAt(64, y - 1, z).setType(Material.STONE, false);
        Location start = new Location(world, 64.5, y, 64.5);
        Location anchor = new Location(world, 64.5, y, 67.5);
        Method advance = runtime.getClass().getDeclaredMethod("tick", long.class);
        advance.setAccessible(true);
        Field effects = field(runtime, "effects");
        Field casts = field(runtime, "casts");
        Field actions = field(runtime, "scheduled");
        UUID id = caster.getUniqueId();
        MagicState.SavedPlayer original = mana.exportPlayer(id, clock);
        List<String> unresolved = new ArrayList<>();
        int stages = 0, damage = 0, moves = 0, wards = 0;
        try {
            for (SpellDefinition spell : SpellCatalogue.all()) {
                call(runtime, "clear");
                resetMagicTarget(enemy);
                Location targetAt = !spell.superTier() && spell.primaryMechanic() == MagicMechanic.ORBIT
                    ? start.clone().add(0, 0, spell.radius()) : anchor;
                enemy.teleport(targetAt);
                caster.teleport(start);
                caster.getActivePotionEffects().forEach(effect -> caster.removePotionEffect(effect.getType()));
                caster.setHealth(caster.getAttribute(Attribute.MAX_HEALTH).getValue());
                caster.setAbsorptionAmount(0);
                caster.setNoDamageTicks(0);
                caster.setFireTicks(0);
                caster.setVelocity(new org.bukkit.util.Vector());
                mana.remove(id);
                check(mana.restorePlayer(id, new MagicState.SavedPlayer(List.of(spell.id()), 0, 300, 300, Map.of()), clock),
                    spell.id() + " has a funded caster");
                var liveEffects = (List<?>) effects.get(runtime);
                var liveCasts = (List<?>) casts.get(runtime);
                var queued = (List<?>) actions.get(runtime);
                tickField.setLong(target, ++clock);
                advance.invoke(runtime, clock);
                call(runtime, "launch", caster, spell);
                List<?> sequence = List.copyOf(liveEffects);
                boolean ward = false;
                for (int age = 1; age <= 640 && (!liveEffects.isEmpty() || !liveCasts.isEmpty() || !queued.isEmpty()); age++) {
                    enemy.setNoDamageTicks(Math.max(0, enemy.getNoDamageTicks() - 1));
                    caster.setNoDamageTicks(Math.max(0, caster.getNoDamageTicks() - 1));
                    tickField.setLong(target, ++clock);
                    advance.invoke(runtime, clock);
                    ward |= caster.getAbsorptionAmount() > 0;
                }
                if (!liveEffects.isEmpty() || !liveCasts.isEmpty() || !queued.isEmpty())
                    unresolved.add(spell.id() + " remained active");
                if (sequence.size() != spell.mechanics().size())
                    unresolved.add(spell.id() + " scheduled " + sequence.size() + " stages");
                for (Object stage : sequence) {
                    if (field(stage, "opened").getBoolean(stage)) stages++;
                    else unresolved.add(spell.id() + " skipped " + field(stage, "mechanic").get(stage));
                }
                boolean hurt = enemy.getHealth() < 1000;
                boolean moved = caster.getLocation().distanceSquared(start) > 0.25;
                if (hurt) damage++;
                if (moved) moves++;
                if (ward) wards++;
                if (!hurt && !moved && !ward) unresolved.add(spell.id() + " produced no damage, movement or ward");
            }
        } finally {
            call(runtime, "clear");
            mana.remove(id);
            if (!original.learned().isEmpty()) mana.restorePlayer(id, original, clock);
            spellReadouts.remove(id);
        }
        check(unresolved.isEmpty(), String.join("; ", unresolved));
        getLogger().info("PAPER_MAGIC_CATALOGUE_RUNTIME PASS spells=" + SpellCatalogue.TOTAL_COUNT + " stages=" + stages
            + " damageSpells=" + damage + " movementSpells=" + moves + " wardSpells=" + wards);
    }

    private void movementCollision(Player caster) throws Exception {
        Object runtime = field(magic, "runtime").get(magic);
        Location previous = caster.getLocation();
        World world = previous.getWorld();
        int y = world.getMaxHeight() - 20;
        Location start = new Location(world, 64.5, y, 64.5, 0, 0);
        var dash = SpellCatalogue.byId("fire_dash");
        var blink = SpellCatalogue.byId("fire_blink");
        var dashWall = world.getBlockAt(64, y, 68);
        var blinkWall = world.getBlockAt(64, y, (int) Math.floor(start.getZ() + Math.min(blink.range(), 24) - 0.7));
        Zombie nearby = magicTarget(start.clone().add(0, 0, 3));
        Zombie landing = magicTarget(start.clone().add(0, 0, Math.min(blink.range(), 24) - 0.7));
        for (int z = 64; z <= 90; z++) world.getBlockAt(64, y - 1, z).setType(Material.STONE, false);
        try {
            check(caster.teleport(start), "Paper movement spell fixture reaches a clear platform");
            dashWall.setType(Material.STONE, false);
            call(runtime, "clear");
            call(runtime, "launch", caster, dash);
            call(runtime, "tick", ++clock);
            check(caster.getLocation().getZ() > 66 && caster.getBoundingBox().getMaxZ() <= dashWall.getZ(),
                "Paper dash stops in front of a low wall below the eye ray: " + caster.getBoundingBox());
            dashWall.setType(Material.AIR, false);
            caster.teleport(start);
            call(runtime, "clear");
            call(runtime, "launch", caster, dash);
            call(runtime, "tick", ++clock);
            check(caster.getLocation().getZ() > 73, "Paper dash still travels its normal distance along a clear path");

            caster.teleport(start);
            blinkWall.setType(Material.STONE, false);
            call(runtime, "clear");
            call(runtime, "launch", caster, blink);
            call(runtime, "tick", ++clock);
            check(caster.getLocation().getZ() > blinkWall.getZ() - 3 && caster.getBoundingBox().getMaxZ() <= blinkWall.getZ(),
                "Paper blink shortens its landing to stand clear of a solid block: " + caster.getBoundingBox());
            blinkWall.setType(Material.AIR, false);
            check(caster.teleport(start), "Paper returns to the movement test start");
            int[] vetoes = {0};
            var veto = new org.bukkit.event.Listener() {
                @org.bukkit.event.EventHandler
                public void cancelSpellTeleport(org.bukkit.event.player.PlayerTeleportEvent event) {
                    if (event.getPlayer().equals(caster) && event.getCause() == org.bukkit.event.player.PlayerTeleportEvent.TeleportCause.PLUGIN) {
                        vetoes[0]++;
                        event.setCancelled(true);
                    }
                }
            };
            Bukkit.getPluginManager().registerEvents(veto, this);
            try {
                List<String> ghostHits = new ArrayList<>();
                for (SpellDefinition spell : List.of(dash, blink, SpellCatalogue.byId("ice_blink"), SpellCatalogue.byId("void_event_horizon"))) {
                    resetMagicTarget(nearby);
                    resetMagicTarget(landing);
                    call(runtime, "clear");
                    call(runtime, "launch", caster, spell);
                    call(runtime, "tick", ++clock);
                    if (nearby.getHealth() < 1000 || landing.getHealth() < 1000) ghostHits.add(spell.id());
                    check((int) call(runtime, "effectCount") == 0, "a denied movement cancels " + spell.id() + " and its follow-up stages");
                }
                check(vetoes[0] == 4 && caster.getLocation().equals(start), "all movement spell teleports are vetoed by the actual Bukkit event");
                check(ghostHits.isEmpty(), "vetoed movement must not damage enemies along an imaginary path or landing: " + ghostHits);
            } finally { org.bukkit.event.HandlerList.unregisterAll(veto); }

            Location redirected = start.clone().add(2, 0, 0);
            var redirect = new org.bukkit.event.Listener() {
                @org.bukkit.event.EventHandler
                public void redirectSpellTeleport(org.bukkit.event.player.PlayerTeleportEvent event) {
                    if (event.getPlayer().equals(caster)) event.setTo(redirected);
                }
            };
            Bukkit.getPluginManager().registerEvents(redirect, this);
            try {
                resetMagicTarget(nearby);
                call(runtime, "launch", caster, dash);
                call(runtime, "tick", ++clock);
                check(caster.getLocation().equals(redirected) && nearby.getHealth() == 1000 && (int) call(runtime, "effectCount") == 0,
                    "a redirected teleport cannot execute the original dash path");
            } finally { org.bukkit.event.HandlerList.unregisterAll(redirect); }
        } finally {
            dashWall.setType(Material.AIR, false);
            blinkWall.setType(Material.AIR, false);
            nearby.remove();
            landing.remove();
            call(runtime, "clear");
            caster.teleport(previous);
        }
    }

    private void paidCastCapacity() throws Exception {
        Player caster = create(survival, "ReservedCast");
        Player holder = create(survival, "CapacityHolder");
        var spell = SpellCatalogue.byId("fire_bolt");
        var mine = SpellCatalogue.byId("fire_mine");
        Object runtime = field(magic, "runtime").get(magic);
        call(runtime, "clear");
        try {
            tickField.setLong(target, ++clock);
            check(mana.learn(caster.getUniqueId(), spell.id()).accepted() && mana.learn(holder.getUniqueId(), spell.id()).accepted(),
                "Paper capacity fixture learns fire bolt");
            call(magic, "cast", caster);
            var charging = mana.snapshot(caster.getUniqueId(), clock);
            check(charging.mana() == 80 && charging.castRemainingTicks() == 6, "Paper starts a paid cast");
            for (int index = 0; index < MagicCastCapacity.MAX_EFFECTS; index++) call(runtime, "launch", holder, mine);
            check((int) call(runtime, "effectCount") == 127, "Paper preserves the promised slot while other effects fill the runtime");
            call(magic, "cast", holder);
            var rejected = mana.snapshot(holder.getUniqueId(), clock);
            check(rejected.mana() == 100 && rejected.cooldownRemainingTicks() == 0 && rejected.castRemainingTicks() == 0,
                "Paper full runtime rejects another cast before taking mana or cooldown");
            clock += spell.castTicks();
            tickField.setLong(target, clock);
            fireCastBursts.clear();
            call(magic, "tick", clock);
            check((int) call(runtime, "effectCount") == 128 && mana.mana(caster.getUniqueId(), clock) == 80,
                "Paper commits the promised live effect without a second charge");
            var effects = (List<?>) field(runtime, "effects").get(runtime);
            check(spell.equals(field(effects.getLast(), "spell").get(effects.getLast())), "Paper releases the exact spell that was paid for");
            check(fireCastBursts.getOrDefault(caster.getUniqueId(), 0) == 1 && !fireCastBursts.containsKey(holder.getUniqueId()),
                "Paper sends a local cast confirmation when the shared particle budget runs out");
        } finally {
            call(magic, "cancel", caster.getUniqueId());
            call(magic, "cancel", holder.getUniqueId());
            call(runtime, "clear");
        }
    }

    private static Zombie magicTarget(Location location) {
        Zombie zombie = location.getWorld().spawn(location, Zombie.class, mob -> {
            mob.setAI(false);
            mob.setGravity(false);
            mob.getAttribute(Attribute.MAX_HEALTH).setBaseValue(1000);
            mob.getAttribute(Attribute.ARMOR).setBaseValue(0);
            mob.setHealth(1000);
        });
        zombie.setAdult();
        zombie.getEquipment().clear();
        return zombie;
    }

    private static void resetMagicTarget(Zombie enemy) {
        enemy.getActivePotionEffects().forEach(effect -> enemy.removePotionEffect(effect.getType()));
        enemy.setFireTicks(0);
        enemy.setFreezeTicks(0);
        enemy.setAbsorptionAmount(0);
        enemy.setHealth(1000);
        enemy.setNoDamageTicks(0);
        enemy.setVelocity(new org.bukkit.util.Vector());
    }

    private void survival(Player player) throws Exception {
        Path profile = target.getDataFolder().toPath().resolve("survival-playerdata/" + player.getUniqueId() + ".yml"); remember(profile);
        player.getInventory().clear(); player.getInventory().setItem(0, new ItemStack(Material.DIAMOND, 17));
        player.getInventory().setItem(1, (ItemStack) call(magic, "createBook", SpellCatalogue.byId("fire_bolt"), player));
        player.setTotalExperience(99); player.setLevel(7); player.setExp(0.4f);
        player.teleport(new Location(survival, 80.5, survival.getHighestBlockYAt(80, 80) + 1, 80.5));
        check((Boolean) call(profiles, "save", player) && Files.isRegularFile(profile), "real survival inventory is saved atomically");
        byte[] savedProfile = Files.readAllBytes(profile);
        World lobby = (World) call(target, "ensureLobbyWorld");
        check(player.teleport(lobby.getSpawnLocation()), "returning player waits in the actual lobby");
        Location waiting = player.getLocation();
        player.getInventory().clear(); player.setLevel(0); player.setExp(0);
        player.getInventory().setItem(0, new ItemStack(Material.GOLD_INGOT, 3));
        Location fallback = new Location(survival, 61.5, survival.getHighestBlockYAt(61, 61) + 1, 61.5);
        int[] vetoes = {0};
        var veto = new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler
            public void cancelCheckpointTeleport(org.bukkit.event.player.PlayerTeleportEvent event) {
                if (event.getPlayer().equals(player) && event.getTo().getWorld() == survival && event.getTo().getBlockX() == 80) {
                    vetoes[0]++;
                    event.setCancelled(true);
                }
            }
        };
        Bukkit.getPluginManager().registerEvents(veto, this);
        try {
            check(!(boolean) call(target, "enterSurvival", player, fallback) && vetoes[0] == 1, "Paper reports a cancelled checkpoint teleport as failed");
            check(player.getLocation().equals(waiting) && player.getInventory().getItem(0).getType() == Material.GOLD_INGOT,
                "Paper leaves the player and current inventory in the lobby after a veto");
            check((boolean) call(profiles, "save", player) && Arrays.equals(savedProfile, Files.readAllBytes(profile)),
                "an ordinary save after the veto keeps the original file byte for byte");
        } finally { org.bukkit.event.HandlerList.unregisterAll(veto); }
        var profileConstructor = profiles.getClass().getDeclaredConstructor(target.getClass()); profileConstructor.setAccessible(true);
        check((boolean) call(target, "enterSurvival", player, fallback) && player.getWorld() == survival
                && player.getLocation().getBlockX() == 80, "retry reaches the saved location after removing the veto");
        check(player.getInventory().getItem(0).getType() == Material.DIAMOND && player.getInventory().getItem(0).getAmount() == 17, "survival backpack restored");
        check(player.getInventory().getItem(1).hasItemMeta() && player.getLevel() == 7 && Math.abs(player.getExp() - 0.4) < 0.001, "magic item metadata and experience restored");
        check(Files.notExists(profile) && call(profileConstructor.newInstance(target), "restore", player) == SurvivalRestoreResult.MISSING,
            "restored snapshot cannot be replayed by a fresh helper");
        check((Boolean) call(profiles, "save", player), "second survival checkpoint saved");
        call(target, "invalidateSurvival", player);
        check(!Files.exists(profile), "survival death invalidation removes the checkpoint");

        Field directory = field(profiles, "directory"); Path normal = (Path) directory.get(profiles);
        Path blocked = target.getDataFolder().toPath().resolve("modes-save-failure.fixture"); remember(blocked); Files.writeString(blocked, "not a directory");
        directory.set(profiles, blocked);
        try {
            check(!(Boolean) call(profiles, "save", player), "real file failure is reported");
            call(target, "teleportToLobby", player);
            check(player.getWorld() == survival && player.getInventory().getItem(0).getAmount() == 17, "failed survival save does not clear inventory or teleport to lobby");
        } finally { directory.set(profiles, normal); }

        engine.start(List.of(player.getUniqueId()), new GameOptions(1, HealthPreset.ONE_HEART));
        activeWorldField.set(target, survival.getName());
        call(campaign, "startRound");
        mana.learn(player.getUniqueId(), "fire_bolt"); call(magic, "startSurvivalSession");
        mana.increaseMaxMana(player.getUniqueId(), clock); mana.increaseMaxMana(player.getUniqueId(), clock);
        call(magic, "disconnect", player); call(magic, "login", player);
        check(mana.maxMana(player.getUniqueId()) == 120 && mana.learned(player.getUniqueId()).contains("fire_bolt"), "same survival session reconnect keeps growth and exploration learning");
        Player joined = create(survival, "ModesJoin");
        call(target, "handlePlayerJoin", joined);
        check(engine.teamForPlayer(joined.getUniqueId()) == 1 && ((RoundCampaignState) call(campaign, "state")).teamForPlayer(joined.getUniqueId()) == 1, "new survival player joins the live cooperative team");
        check((Boolean) call(target, "shouldCancelFriendlyFire", player, joined), "survival blocks player friendly fire");
        call(magic, "resetRound");
        check(mana.maxMana(player.getUniqueId()) == 100 && mana.learned(player.getUniqueId()).contains("fire_bolt"), "ending survival session resets cap without erasing exploration spells");
        var magicConstructor = magic.getClass().getDeclaredConstructor(target.getClass()); magicConstructor.setAccessible(true);
        Object reloadedMagic = magicConstructor.newInstance(target); call(reloadedMagic, "login", player);
        MagicState reloadedMana = (MagicState) call(reloadedMagic, "state");
        check(reloadedMana.maxMana(player.getUniqueId()) == 100 && reloadedMana.learned(player.getUniqueId()).contains("fire_bolt"), "fresh magic controller reload retains learning and baseline cap");
        check((Boolean) call(profiles, "save", player) && Files.exists(profile), "checkpoint before offline life-bind death exists");
        call(target, "campaignQueueRespawn", player);
        check(!Files.exists(profile), "offline life-bind respawn invalidates old survival inventory checkpoint");
        ((Map<?, ?>) field(target, "pendingRespawns").get(target)).clear();
        check((Boolean) call(profiles, "save", player) && Files.exists(profile), "checkpoint before permanent lock exists");
        call(target, "campaignLockTeam", 1);
        check(!Files.exists(profile), "permanent lock invalidates old survival inventory checkpoint");
        ((Set<?>) field(target, "noRespawnLockedPlayers").get(target)).clear();
        Boolean keepInventory = survival.getGameRuleValue(GameRule.KEEP_INVENTORY);
        Path tombstone = profile.resolveSibling(player.getUniqueId() + ".dead"); remember(tombstone);
        try {
            survival.setGameRule(GameRule.KEEP_INVENTORY, false);
            player.getInventory().setItem(0, new ItemStack(Material.DIAMOND, 19)); player.setLevel(8);
            check((Boolean) call(profiles, "save", player), "checkpoint for absent teammate exists");
            byId.remove(((org.bukkit.craftbukkit.entity.CraftPlayer) player).getHandle().getUUID());
            try { call(target, "campaignPrepareOfflineWipe", 1); }
            finally { byId.put(player.getUniqueId(), ((org.bukkit.craftbukkit.entity.CraftPlayer) player).getHandle()); }
            check(Files.isRegularFile(tombstone) && !Files.exists(profile), "real offline team-wipe path persists death marker before removing checkpoint");
            Object afterRestart = profileConstructor.newInstance(target);
            check((Boolean) call(afterRestart, "applyOfflineDeath", player) && !player.getInventory().contains(Material.DIAMOND) && player.getLevel() == 0,
                "new helper after restart applies offline death to original playerdata inventory");
            player.getInventory().setItem(0, new ItemStack(Material.DIAMOND, 2));
            check((Boolean) call(afterRestart, "applyOfflineDeath", player) && player.getInventory().contains(Material.DIAMOND) && !Files.exists(tombstone),
                "consumed offline death marker cannot clear a second inventory");
            survival.setGameRule(GameRule.KEEP_INVENTORY, true); player.setLevel(9);
            check((Boolean) call(profiles, "save", player) && (Boolean) call(profiles, "markOfflineDeath", player.getUniqueId(), false), "keepInventory offline death marker is saved using checkpoint world rule");
            check((Boolean) call(profileConstructor.newInstance(target), "applyOfflineDeath", player)
                && player.getInventory().getItem(0).getAmount() == 2 && player.getLevel() == 9 && !Files.exists(tombstone),
                "offline death after restart honors keepInventory without restoring a stale snapshot");
        } finally { survival.setGameRule(GameRule.KEEP_INVENTORY, keepInventory); }
        engine.stop(); call(campaign, "clear"); activeWorldField.set(target, null);
    }

    @SuppressWarnings("unchecked") private void encounters(Player player) throws Exception {
        target.getConfig().set("gameplay.play-mode", "PVE");
        target.getConfig().set("gameplay.pve-difficulty", "HARD");
        player.teleport(arena.getSpawnLocation()); player.setGameMode(GameMode.SURVIVAL);
        engine.start(List.of(player.getUniqueId()), new GameOptions(1, HealthPreset.ONE_HEART)); activeWorldField.set(target, arena.getName());
        Map<Integer, Location> spawns = (Map<Integer, Location>) field(target, "matchTeamSpawns").get(target); spawns.put(1, player.getLocation());
        call(campaign, "startRound"); call(magic, "startRound");
        Player newcomer = create(arena, "PveNew");
        call(target, "handlePlayerJoin", newcomer);
        check(engine.teamForPlayer(newcomer.getUniqueId()) == null && newcomer.getGameMode() == GameMode.SPECTATOR, "mid-run new pve arrivals spectate");
        call(pve, "equip", player);
        check(player.getInventory().contains(Material.IRON_SWORD) && player.getInventory().contains(Material.BOW) && player.getInventory().contains(Material.BREAD), "pve has playable initial equipment");
        Boolean grief = arena.getGameRuleValue(GameRule.MOB_GRIEFING);
        call(pve, "start", arena, player.getLocation());
        check(Boolean.FALSE.equals(arena.getGameRuleValue(GameRule.MOB_GRIEFING)), "pve monsters cannot grief the arena");
        PveWaveState progress = (PveWaveState) call(pve, "state");
        target.getCommand("tlb").getExecutor().onCommand(player, target.getCommand("tlb"), "tlb", new String[]{"pve", "easy"});
        check(progress.difficulty() == PveDifficulty.HARD && "HARD".equals(target.getConfig().getString("gameplay.pve-difficulty")), "running Paper PVE rejects difficulty changes");
        List<String> preview = new ArrayList<>(); call(pve, "sidebar", player, preview);
        String previewName = (String) call(target, "text", player, PveWaves.nameKey(1), new Object[]{});
        check(preview.stream().anyMatch(line -> line.contains(previewName)), "Paper sidebar previews the named next stage");
        Map<UUID, Mob> enemies = (Map<UUID, Mob>) field(pve, "enemies").get(pve);
        clock += PveWaveState.INITIAL_DELAY_TICKS; tickField.setLong(target, clock); call(pve, "tick", clock);
        check(progress.wave() == 1 && enemies.size() == 4, "first actual encounter contains its four registered mobs");
        check(enemies.values().stream().allMatch(mob -> Math.abs(mob.getAttribute(Attribute.MAX_HEALTH).getValue() - 27D) < .01D), "hard tuning changes real Paper zombie health to 27");
        int remaining = progress.remaining();
        Mob natural = (Mob) arena.spawnEntity(player.getLocation().clone().add(3, 0, 0), EntityType.ZOMBIE); natural.setHealth(0);
        check(progress.remaining() == remaining, "natural mob deaths never give encounter kill credit");
        Mob removed = enemies.values().iterator().next(); UUID removedId = removed.getUniqueId(); removed.remove();
        clock++; tickField.setLong(target, clock); call(pve, "tick", clock);
        check(progress.remaining() == remaining && enemies.size() == remaining && !enemies.containsKey(removedId), "removed or unloaded encounter mob is replaced without free progress");
        for (int wave = 1; wave <= PveWaves.TOTAL_WAVES; wave++) {
            check(progress.wave() == wave && !enemies.isEmpty(), "wave " + wave + " is actually populated");
            org.bukkit.block.Block pillar = null;
            if (wave == 3) verifyRangedDamage(enemies.values().stream().filter(mob -> mob.getType() == EntityType.SKELETON).findFirst().orElseThrow(), player);
            if (wave == 5 || wave == 10) {
                Mob boss = enemies.values().stream().filter(Entity::isGlowing).findFirst().orElseThrow();
                verifyBossBar(boss, player, newcomer);
                if (wave == 5) pillar = verifySiegeCharge(boss, player);
                check(boss.getType() == EntityType.RAVAGER && boss.getAttribute(Attribute.MAX_HEALTH).getValue() >= 300, "actual scaled boss on wave " + wave); bosses++;
            }
            // The production twenty-second rest naturally clears corpses. This synchronous probe
            // advances the controller clock, so remove bodies after their real death events fired.
            for (Mob mob : List.copyOf(enemies.values())) { mob.setAI(false); mob.setHealth(0); mob.remove(); }
            check(progress.remaining() == 0 && enemies.isEmpty(), "real death events clear wave " + wave);
            if (pillar != null) check(pillar.getType().isAir() && pillar.getRelative(0, 2, 0).getType().isAir(),
                "Paper removes its temporary pillar when the boss dies");
            check(((Map<?, ?>) field(pve, "bossBars").get(pve)).isEmpty(), "boss death immediately clears the displayed Paper bar");
            check(((Map<?, ?>) field(pve, "attackScales").get(pve)).isEmpty(), "Paper deaths release projectile scaling records");
            clock++; tickField.setLong(target, clock); call(pve, "tick", clock);
            if (wave != PveWaves.TOTAL_WAVES) {
                check(progress.phase() == PveWaveState.Phase.WAITING && player.getInventory().contains(Material.APPLE), "cleared wave grants real items and waits");
                clock = progress.nextWaveTick(); tickField.setLong(target, clock); call(pve, "tick", clock);
            }
        }
        check(engine.isRunning() && progress.completed(), "final wave keeps the victory showcase session alive");
        var result = progress.summary(clock);
        check(result.defeats() == 78 && result.clearedWaves() == 10 && result.difficulty() == PveDifficulty.HARD, "Paper result totals exclude natural deaths and missing replacements");
        ItemStack[] rewardInventory = Arrays.stream(player.getInventory().getContents()).map(item -> item == null ? null : item.clone()).toArray(ItemStack[]::new);
        clock++; tickField.setLong(target, clock); call(pve, "tick", clock);
        check(Arrays.equals(rewardInventory, player.getInventory().getContents()), "victory showcase cannot repeat final rewards");
        check(progress.summary(clock + 400).equals(result), "Paper result duration excludes extraction time");
        clock += 400; tickField.setLong(target, clock); call(pve, "tick", clock);
        check(!engine.isRunning() && enemies.isEmpty() && Objects.equals(grief, arena.getGameRuleValue(GameRule.MOB_GRIEFING)), "extraction after twenty seconds stops the run and restores world griefing");
        check(Bukkit.getWorld("tlb_survival") == survival && Files.isDirectory(survival.getWorldFolder().toPath()), "cooperative survival world survives another mode's cleanup");
    }

    @SuppressWarnings("unchecked") private void roguelike(Player player) throws Exception {
        var executor = target.getCommand("tlb").getExecutor();
        executor.onCommand(player, target.getCommand("tlb"), "tlb", new String[]{"mode", "rg"});
        check(((CampaignRules) call(campaign, "configuredRules")).playMode() == PlayMode.RG, "Paper mode command accepts RG");
        String code = Long.toUnsignedString(coveringRogueSeed(), 16);
        int dialogs = dialogPackets.getOrDefault(player.getUniqueId(), 0);
        executor.onCommand(player, target.getCommand("tlb"), "tlb", new String[]{"rg", "replay"});
        check(dialogPackets.getOrDefault(player.getUniqueId(), 0) == dialogs + 1, "Paper serves the vanilla text input without an optional resource pack");
        executor.onCommand(player, target.getCommand("tlb"), "tlb", new String[]{"rg", "replay", code});
        target.getConfig().set("gameplay.pve-difficulty", "NORMAL");
        player.teleport(arena.getSpawnLocation()); player.setGameMode(GameMode.SURVIVAL);
        engine.start(List.of(player.getUniqueId()), new GameOptions(1, HealthPreset.ONE_ROW)); activeWorldField.set(target, arena.getName());
        ((Map<Integer, Location>) field(target, "matchTeamSpawns").get(target)).put(1, player.getLocation());
        call(campaign, "startRound"); call(magic, "startRound"); call(pve, "equip", player); call(pve, "start", arena, player.getLocation());
        Object routes = call(pve, "rogue"); RogueRun run = (RogueRun) call(routes, "state"); PveWaveState waves = (PveWaveState) call(pve, "state");
        check(run.waitingForChoice() && player.getOpenInventory().getTopInventory().getSize() == 27, "Paper RG opens its real route menu");
        check(run.seed() == coveringRogueSeed() && "".equals(call(routes, "nextCode")), "Paper consumes the selected code through a real round start");
        executor.onCommand(player, target.getCommand("tlb"), "tlb", new String[]{"rg"});
        long originalToken = run.offers().getFirst().token();
        Player outsider = Bukkit.getOnlinePlayers().stream().filter(viewer -> viewer != player).findFirst().orElseThrow();
        check(!(Boolean) call(routes, "chooseCurrent", outsider, 1) && run.totalRelics() == 0, "Paper outsider cannot choose a party route");
        clock += 1000; tickField.setLong(target, clock); call(pve, "tick", clock);
        Map<UUID, Mob> enemies = (Map<UUID, Mob>) field(pve, "enemies").get(pve);
        check(enemies.isEmpty() && waves.wave() == 0 && run.waitingForChoice(), "Paper RG waits indefinitely for an actual route selection");
        NamespacedKey foreign = new NamespacedKey("probe", "foreign_armor");
        player.getAttribute(Attribute.ARMOR).addModifier(new org.bukkit.attribute.AttributeModifier(foreign, 1.25D, org.bukkit.attribute.AttributeModifier.Operation.ADD_NUMBER, org.bukkit.inventory.EquipmentSlotGroup.ANY));
        int kills = 0;
        for (int floor = 1; floor <= 10; floor++) {
            executor.onCommand(player, target.getCommand("tlb"), "tlb", new String[]{"rg"});
            var view = player.getOpenInventory();
            var shift = new org.bukkit.event.inventory.InventoryClickEvent(view, org.bukkit.event.inventory.InventoryType.SlotType.CONTAINER,
                10, org.bukkit.event.inventory.ClickType.SHIFT_LEFT, org.bukkit.event.inventory.InventoryAction.MOVE_TO_OTHER_INVENTORY);
            Bukkit.getPluginManager().callEvent(shift);
            check(shift.isCancelled() && run.waitingForChoice(), "real Paper route listener blocks shift-click item extraction");
            var choice = run.offers().stream().filter(route -> run.level(route.relic()) == 0).findFirst().orElse(run.offers().getFirst());
            var click = new org.bukkit.event.inventory.InventoryClickEvent(view, org.bukkit.event.inventory.InventoryType.SlotType.CONTAINER,
                7 + choice.slot() * 3, org.bukkit.event.inventory.ClickType.LEFT, org.bukkit.event.inventory.InventoryAction.PICKUP_ALL);
            Bukkit.getPluginManager().callEvent(click);
            check(click.isCancelled() && run.totalRelics() == floor && !run.waitingForChoice(), "Paper menu chooses exactly one route and relic");
            call(routes, "choose", player, choice.token(), choice.slot());
            check(run.totalRelics() == floor, "Paper replayed route cannot grant another relic");
            verifyRogueModifiers(player, run, true);
            if (run.level(RogueRun.Relic.MANA_SPRING) > 0) {
                clock = ((clock + 39) / 20) * 20; tickField.setLong(target, clock);
                mana.drainMana(player.getUniqueId(), 40, clock); int before = mana.mana(player.getUniqueId(), clock);
                call(routes, "tick", clock); int after = mana.mana(player.getUniqueId(), clock);
                check(after == before + 2 * run.level(RogueRun.Relic.MANA_SPRING), "Paper mana relic restores real mana");
                call(routes, "tick", clock); check(mana.mana(player.getUniqueId(), clock) == after, "Paper same-tick mana pulse is idempotent");
            }
            var plan = run.plan(); clock = waves.nextWaveTick(); tickField.setLong(target, clock); call(pve, "tick", clock);
            check(waves.phase() == PveWaveState.Phase.FIGHTING && enemies.size() == plan.spawns().size(), "Paper selected route creates all real enemies");
            check(plan.spawns().stream().map(PveWaves.Spawn::kind).sorted().toList().equals(enemies.values().stream()
                .map(mob -> PveWaves.Kind.valueOf(mob.getType().name())).sorted().toList()), "Paper enemy composition matches its selected theme");
            if (floor == 5 || floor == 10) check(!((Map<?, ?>) field(pve, "bossBars").get(pve)).isEmpty(), "Paper RG boss has a live boss bar");
            player.getInventory().clear();
            int tier = run.rewardTier(new PveWaveState.Reward(floor, plan.boss(), floor == 10, plan.rewardTier()));
            int provisions = run.level(RogueRun.Relic.PROVISIONER);
            for (Mob mob : List.copyOf(enemies.values())) { mob.setAI(false); mob.setHealth(0); mob.remove(); kills++; }
            clock++; tickField.setLong(target, clock); call(pve, "tick", clock);
            check(waves.summary(clock).defeats() == kills, "Paper RG summary counts its actual random population");
            List<SpellDefinition> books = new ArrayList<>();
            for (ItemStack stack : player.getInventory().getContents()) { var spell = (SpellDefinition) call(magic, "spell", stack); if (spell != null) books.add(spell); }
            check(books.size() == 1 && books.getFirst().tier() == tier, "Paper scholar modifies the actual reward book");
            int food = Arrays.stream(player.getInventory().getContents()).filter(Objects::nonNull).filter(stack -> stack.getType() == Material.BREAD).mapToInt(ItemStack::getAmount).sum();
            check(food == (plan.boss() ? 12 : 6) + 4 * provisions, "Paper provisioner increases the real food reward");
            if (floor < 10) check(run.waitingForChoice() && run.floor() == floor + 1, "Paper clear opens only the next floor choices");
        }
        check(run.completed() && run.relics().size() == 8 && run.totalRelics() == 10, "Paper full run exercises all eight relics");
        executor.onCommand(player, target.getCommand("tlb"), "tlb", new String[]{"rg", "replay", code});
        clock += 400; tickField.setLong(target, clock); call(pve, "tick", clock);
        check(!engine.isRunning() && !run.active() && run.relics().isEmpty(), "Paper victory cleans run-only growth");
        verifyRogueModifiers(player, run, false);
        check(player.getAttribute(Attribute.ARMOR).getModifiers().stream().anyMatch(mod -> mod.getKey().equals(foreign)), "Paper RG cleanup preserves foreign modifiers");
        // Model saved playerdata after an interrupted server process, then exercise the real login path.
        player.getAttribute(Attribute.ARMOR).addModifier(new org.bukkit.attribute.AttributeModifier(new NamespacedKey("teamlifebind", "rg_armor"), 6D,
            org.bukkit.attribute.AttributeModifier.Operation.ADD_NUMBER, org.bukkit.inventory.EquipmentSlotGroup.ANY));
        call(target, "handlePlayerJoin", player); verifyRogueModifiers(player, run, false);
        check(player.getAttribute(Attribute.ARMOR).getModifiers().stream().anyMatch(mod -> mod.getKey().equals(foreign)), "login removes stale RG growth without removing other plugins' modifiers");
        for (var mod : List.copyOf(player.getAttribute(Attribute.ARMOR).getModifiers())) if (mod.getKey().equals(foreign)) player.getAttribute(Attribute.ARMOR).removeModifier(mod);
        player.teleport(arena.getSpawnLocation()); player.setGameMode(GameMode.SURVIVAL);
        engine.start(List.of(player.getUniqueId()), new GameOptions(1, HealthPreset.ONE_ROW)); activeWorldField.set(target, arena.getName());
        ((Map<Integer, Location>) field(target, "matchTeamSpawns").get(target)).put(1, player.getLocation());
        call(campaign, "startRound"); call(pve, "start", arena, player.getLocation());
        check(!(Boolean) call(routes, "choose", player, originalToken, 1) && run.totalRelics() == 0, "previous-run Paper menu token is rejected");
        check(run.seed() == coveringRogueSeed() && "".equals(call(routes, "nextCode")), "Paper retains the settlement choice until the next RG starts");
        call(routes, "chooseCurrent", player, 1);
        RoundCampaignState campaignState = (RoundCampaignState) call(campaign, "state");
        int credits = ((CampaignRules) call(campaign, "rules")).respawnCredits();
        for (int wipe = 1; wipe <= credits + 1; wipe++) {
            clock += 20; tickField.setLong(target, clock); call(campaign, "wipe", 1, false);
            if (wipe <= credits) check(engine.isRunning() && !campaignState.isEliminated(1) && campaignState.remainingRespawnCredits(1) == credits - wipe, "Paper RG spends its team respawn credits even with a separate round variant");
        }
        clock++; tickField.setLong(target, clock); call(campaign, "tick", clock);
        check(!engine.isRunning() && !run.active(), "Paper RG exhaustion ends the actual campaign");
        verifyRogueModifiers(player, run, false);
        check(run.offers().isEmpty(), "Paper failed-run cleanup clears route choices");
        getLogger().info("PLAY_RG_PAPER_PASS floors=10 relicKinds=8 realDeaths=" + kills + " realMenus=true orphanModifierLoginCleanup=true");
    }
    @SuppressWarnings("unchecked") private void rogueCooperation(Player player) throws Exception {
        Player second = create(arena, "RogueSecond"), third = create(arena, "RogueThird"), fourth = create(arena, "RogueFourth");
        player.teleport(arena.getSpawnLocation()); player.setGameMode(GameMode.SURVIVAL);
        engine.start(List.of(player.getUniqueId(), second.getUniqueId(), third.getUniqueId(), fourth.getUniqueId()), new GameOptions(1, HealthPreset.ONE_ROW));
        activeWorldField.set(target, arena.getName());
        ((Map<Integer, Location>) field(target, "matchTeamSpawns").get(target)).put(1, player.getLocation());
        call(campaign, "startRound"); call(magic, "startRound"); call(pve, "start", arena, player.getLocation());
        Object routes = call(pve, "rogue"); RogueRun run = (RogueRun) call(routes, "state");
        RogueBallot ballot = (RogueBallot) call(routes, "ballot"); PveWaveState waves = (PveWaveState) call(pve, "state");
        call(routes, "open", player); var originalView = player.getOpenInventory();
        ItemStack[] before = Arrays.stream(player.getInventory().getContents()).map(stack -> stack == null ? null : stack.clone()).toArray(ItemStack[]::new);
        clickRogueMenu(player, 22, org.bukkit.event.inventory.ClickType.LEFT);
        check(player.getOpenInventory().getTopInventory().getSize() == 45, "Paper route summary navigates to the full panel through a scheduled inventory click");
        for (int slot = 19; slot <= 26; slot++) check(player.getOpenInventory().getTopInventory().getItem(slot) != null, "Paper panel lists every owned and unowned relic");
        clickRogueMenu(player, 19, org.bukkit.event.inventory.ClickType.SHIFT_LEFT);
        clickRogueMenu(player, 19, org.bukkit.event.inventory.ClickType.LEFT);
        check(Arrays.equals(before, player.getInventory().getContents()), "Paper build panel cannot insert its icons into a player inventory");
        clickRogueMenu(player, 40, org.bukkit.event.inventory.ClickType.LEFT);
        check(player.getOpenInventory().getTopInventory().getSize() == 27, "Paper panel back button restores the route ballot");
        check((Boolean) call(routes, "chooseCurrent", player, 3) && ballot.participants() == 4 && run.totalRelics() == 0, "Paper first of four votes grants nothing yet");
        call(routes, "chooseCurrent", player, 2);
        check(ballot.submitted() == 1 && ballot.votesFor(3) == 0, "Paper revote replaces rather than duplicates the vote");
        check(player.getOpenInventory().getTopInventory().getItem(13).getItemMeta().getLore().stream()
            .anyMatch(line -> line.equals(callText(player, "rg.vote.yours"))), "Paper open menu updates its own-vote marker");
        call(routes, "chooseCurrent", second, 1); call(routes, "chooseCurrent", third, 1);
        UUID returningId = third.getUniqueId();
        ServerPlayer oldHandle = ((org.bukkit.craftbukkit.entity.CraftPlayer) third).getHandle();
        nativePlayers.remove(oldHandle); byId.remove(returningId);
        ((org.bukkit.craftbukkit.CraftWorld) third.getWorld()).getHandle().removePlayerImmediately(oldHandle, net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
        clock = ((clock + 39) / 20) * 20; tickField.setLong(target, clock); call(routes, "tick", clock);
        check(ballot.participants() == 3 && ballot.submitted() == 2 && ballot.voteOf(returningId) == 0 && run.waitingForChoice(), "Paper disconnect drops the departed vote");
        third = create(arena, "RogueThirdReturn", returningId); call(target, "handlePlayerJoin", third);
        clock += 20; tickField.setLong(target, clock); call(routes, "tick", clock);
        check(ballot.participants() == 4 && ballot.voteOf(returningId) == 0 && third.getOpenInventory().getTopInventory().getSize() == 27, "Paper real login reopens voting for a returning original participant");
        call(routes, "chooseCurrent", third, 2);
        Set<Integer> priorTasks = pendingTaskIds();
        call(routes, "chooseCurrent", fourth, 2);
        check(!run.waitingForChoice() && run.selected().slot() == 2 && run.totalRelics() == 1, "Paper majority resolves one party relic");
        check(waves.nextWaveTick() >= clock + 200, "Paper majority keeps the preparation countdown");
        var executor = target.getCommand("tlb").getExecutor();
        executor.onCommand(player, target.getCommand("tlb"), "tlb", new String[]{"rg"});
        runNewMenuTasks(priorTasks);
        check(player.getOpenInventory().getTopInventory().getSize() == 45, "delayed closing of the old vote cannot close a newly opened build panel");
        clock = waves.nextWaveTick(); tickField.setLong(target, clock); call(pve, "tick", clock);
        executor.onCommand(player, target.getCommand("tlb"), "tlb", new String[]{"rg"});
        check(player.getOpenInventory().getTopInventory().getItem(4).getItemMeta().getDisplayName().contains(
            (String) call(target, "text", player, "rg.details.fighting", new Object[]{waves.remaining()})), "Paper combat panel displays the real enemy count");
        clickRogueMenu(player, 40, org.bukkit.event.inventory.ClickType.LEFT);
        check(!(Boolean) call(routes, "isMenu", player.getOpenInventory().getTopInventory()), "Paper combat panel closes through its actual button");
        call(pve, "clear"); call(pve, "start", arena, player.getLocation());
        var oldClick = new org.bukkit.event.inventory.InventoryClickEvent(originalView, org.bukkit.event.inventory.InventoryType.SlotType.CONTAINER,
            10, org.bukkit.event.inventory.ClickType.LEFT, org.bukkit.event.inventory.InventoryAction.PICKUP_ALL);
        Bukkit.getPluginManager().callEvent(oldClick);
        check(oldClick.isCancelled() && run.totalRelics() == 0 && ballot.submitted() == 0, "Paper stale encounter inventory cannot vote into a fresh ballot");
        third.setGameMode(GameMode.SPECTATOR); fourth.setGameMode(GameMode.SPECTATOR);
        check((Boolean) call(routes, "open", third) && third.getOpenInventory().getTopInventory().getSize() == 45, "Paper original spectator can still inspect the build");
        check(!(Boolean) call(routes, "chooseCurrent", third, 1), "Paper spectator cannot vote");
        call(routes, "chooseCurrent", player, 3); long voteAt = clock;
        clock = voteAt + 380; tickField.setLong(target, clock); call(routes, "tick", clock);
        check(run.waitingForChoice() && ballot.secondsRemaining(clock) == 1, "Paper ballot waits until its twenty-second deadline");
        call(routes, "chooseCurrent", player, 3);
        clock = voteAt + 400; tickField.setLong(target, clock); call(routes, "tick", clock);
        check(run.selected().slot() == 3 && run.totalRelics() == 1, "Paper timeout resolves despite abstention and repeated clicks");
        executor.onCommand(player, target.getCommand("tlb"), "tlb", new String[]{"rg"});
        call(target, "finishPve", false);
        check(!run.active() && ballot.participants() == 0 && ballot.submitted() == 0 && !(Boolean) call(routes, "isMenu", player.getOpenInventory().getTopInventory()), "Paper stop clears the ballot and build panel");
        getLogger().info("PLAY_RG_COOP_PAPER_PASS players=4 majority=true revote=true reconnect=true timeout=true livePanel=true readOnly=true deferredMenus=true");
    }
    private String callText(Player player, String key) {
        try { return (String) call(target, "text", player, key, new Object[0]); }
        catch (Exception error) { throw new RuntimeException(error); }
    }
    private Set<Integer> pendingTaskIds() {
        return Bukkit.getScheduler().getPendingTasks().stream().map(org.bukkit.scheduler.BukkitTask::getTaskId).collect(java.util.stream.Collectors.toSet());
    }
    private void runNewMenuTasks(Set<Integer> previous) {
        // The probe itself runs on the server thread. Dispatch only newly queued menu callbacks,
        // leaving normal world/engine jobs alone; production callbacks also guard against replay.
        for (var task : Bukkit.getScheduler().getPendingTasks()) if (task.getOwner() == target && !previous.contains(task.getTaskId())) ((Runnable) task).run();
    }
    private void clickRogueMenu(Player player, int slot, org.bukkit.event.inventory.ClickType clickType) {
        Set<Integer> previous = pendingTaskIds();
        var click = new org.bukkit.event.inventory.InventoryClickEvent(player.getOpenInventory(), org.bukkit.event.inventory.InventoryType.SlotType.CONTAINER,
            slot, clickType, clickType == org.bukkit.event.inventory.ClickType.SHIFT_LEFT ? org.bukkit.event.inventory.InventoryAction.MOVE_TO_OTHER_INVENTORY : org.bukkit.event.inventory.InventoryAction.PICKUP_ALL);
        Bukkit.getPluginManager().callEvent(click); check(click.isCancelled(), "RG inventory interaction is cancelled by the real listener");
        runNewMenuTasks(previous);
    }
    private void verifyRogueModifiers(Player player, RogueRun run, boolean active) {
        var relics = new RogueRun.Relic[]{RogueRun.Relic.BLADE, RogueRun.Relic.ARMOR, RogueRun.Relic.STRIDE, RogueRun.Relic.FURY, RogueRun.Relic.POISE};
        var attributes = new Attribute[]{Attribute.ATTACK_DAMAGE, Attribute.ARMOR, Attribute.MOVEMENT_SPEED, Attribute.ATTACK_SPEED, Attribute.KNOCKBACK_RESISTANCE};
        double[] perRank = {.12D, 2D, .06D, .1D, .1D};
        for (int index = 0; index < relics.length; index++) {
            NamespacedKey key = new NamespacedKey("teamlifebind", "rg_" + relics[index].name().toLowerCase(Locale.ROOT));
            var mod = player.getAttribute(attributes[index]).getModifiers().stream().filter(value -> value.getKey().equals(key)).findFirst().orElse(null);
            double expected = active ? run.level(relics[index]) * perRank[index] : 0D;
            check(expected == 0D ? mod == null : mod != null && Math.abs(mod.getAmount() - expected) < 1E-9, "Paper relic modifier matches the current run or was removed");
        }
    }
    private static long coveringRogueSeed() {
        for (long seed = 0; seed < 1000; seed++) {
            RogueRun sample = new RogueRun(); sample.start(seed, 1, PveDifficulty.NORMAL);
            for (int floor = 1; floor <= 10; floor++) {
                var choice = sample.offers().stream().filter(route -> sample.level(route.relic()) == 0).findFirst().orElse(sample.offers().getFirst());
                sample.choose(choice.token(), choice.slot()); sample.advanceAfterWave(floor);
            }
            if (sample.relics().size() == 8) return seed;
        }
        throw new AssertionError("No fixture seed covers all relics");
    }

    private void verifyRangedDamage(Mob shooter, Player targetPlayer) throws Exception {
        Map<UUID, Double> baseDamage = new HashMap<>();
        org.bukkit.event.Listener observer = new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.LOWEST)
            public void shot(org.bukkit.event.entity.EntityShootBowEvent event) {
                if (event.getProjectile() instanceof AbstractArrow arrow) baseDamage.put(arrow.getUniqueId(), arrow.getDamage());
            }
        };
        Bukkit.getPluginManager().registerEvents(observer, this);
        Mob natural = null;
        try {
            var handle = (net.minecraft.world.entity.monster.skeleton.AbstractSkeleton) ((org.bukkit.craftbukkit.entity.CraftLivingEntity) shooter).getHandle();
            handle.performRangedAttack(((org.bukkit.craftbukkit.entity.CraftPlayer) targetPlayer).getHandle(), 1F);
            AbstractArrow shot = arena.getEntitiesByClass(AbstractArrow.class).stream().filter(arrow -> baseDamage.containsKey(arrow.getUniqueId())).findFirst().orElseThrow();
            check(shot.getShooter() == shooter && baseDamage.get(shot.getUniqueId()) > 0, "actual Paper skeleton fires a real arrow through the bow event");
            double multiplier = PveWaves.wave(3, 1, PveDifficulty.HARD).spawns().stream()
                .filter(spawn -> spawn.kind() == PveWaves.Kind.SKELETON).findFirst().orElseThrow().damageMultiplier();
            check(Math.abs(shot.getDamage() - baseDamage.get(shot.getUniqueId()) * multiplier) < 1E-9, "real Paper bow event scales ranged damage by captured encounter strength");
            natural = (Mob) arena.spawnEntity(targetPlayer.getLocation().clone().add(4, 0, 0), EntityType.SKELETON);
            natural.setAI(false); natural.getEquipment().setItemInMainHand(new ItemStack(Material.BOW));
            var nativeNatural = (net.minecraft.world.entity.monster.skeleton.AbstractSkeleton) ((org.bukkit.craftbukkit.entity.CraftLivingEntity) natural).getHandle();
            nativeNatural.performRangedAttack(((org.bukkit.craftbukkit.entity.CraftPlayer) targetPlayer).getHandle(), 1F);
            AbstractArrow naturalArrow = arena.getEntitiesByClass(AbstractArrow.class).stream()
                .filter(arrow -> baseDamage.containsKey(arrow.getUniqueId()) && arrow != shot).findFirst().orElseThrow();
            check(naturalArrow.getDamage() == baseDamage.get(naturalArrow.getUniqueId()), "natural skeleton arrows retain vanilla damage");
            double before = naturalArrow.getDamage(); call(pve, "bowShot", targetPlayer, naturalArrow);
            check(naturalArrow.getDamage() == before, "player arrows are not affected by PVE difficulty");
        } finally {
            org.bukkit.event.HandlerList.unregisterAll(observer);
            arena.getEntitiesByClass(AbstractArrow.class).stream().filter(arrow -> baseDamage.containsKey(arrow.getUniqueId())).forEach(Entity::remove);
            if (natural != null) natural.remove();
        }
    }

    @SuppressWarnings("unchecked") private void verifyBossBar(Mob boss, Player viewer, Player outsider) throws Exception {
        Map<UUID, org.bukkit.boss.BossBar> bars = (Map<UUID, org.bukkit.boss.BossBar>) field(pve, "bossBars").get(pve);
        check(bars.size() == 1 && !bars.containsKey(outsider.getUniqueId()), "Paper boss bars only include assigned viewers");
        var first = bars.get(viewer.getUniqueId());
        check(first != null && first.getPlayers().contains(viewer) && first.getProgress() == 1D, "real Paper boss bar starts full");
        int sent = bossPackets.getOrDefault(viewer.getUniqueId(), 0);
        check(sent > 0 && bossPackets.getOrDefault(outsider.getUniqueId(), 0) == 0, "Paper boss add packets reach the assigned client only");
        call(pve, "updateBossBars");
        check(bossPackets.get(viewer.getUniqueId()) == sent, "unchanged Paper boss bars do not resend packets");
        boss.setHealth(boss.getAttribute(Attribute.MAX_HEALTH).getValue() / 2D); call(pve, "updateBossBars");
        check(Math.abs(first.getProgress() - .5D) < .001D, "Paper boss health changes update visible progress");
        check(bossPackets.get(viewer.getUniqueId()) > sent, "Paper boss damage sends a real client update");
        boss.setHealth(boss.getAttribute(Attribute.MAX_HEALTH).getValue() / 3D); call(pve, "updateBossBars");
        check(Math.abs(first.getProgress() - 1D / 3D) < .001D, "Paper boss progress supports fractional health");
        sent = bossPackets.get(viewer.getUniqueId()); call(pve, "updateBossBars");
        check(bossPackets.get(viewer.getUniqueId()) == sent, "Paper float rounding does not trigger repeated client updates");
        sent = bossPackets.get(viewer.getUniqueId());
        Location previous = viewer.getLocation(); viewer.teleport(survival.getSpawnLocation()); call(pve, "updateBossBars");
        check(bars.isEmpty() && first.getPlayers().isEmpty(), "Paper dimension exit removes boss viewers");
        check(bossPackets.get(viewer.getUniqueId()) > sent, "Paper dimension exit sends a client removal packet");
        viewer.teleport(previous); call(pve, "updateBossBars");
        check(bars.containsKey(viewer.getUniqueId()), "Paper return restores boss presentation");
    }

    private org.bukkit.block.Block verifySiegeCharge(Mob boss, Player player) throws Exception {
        Object siege = field(pve, "siege").get(pve);
        Field installed = SiegeBeast.class.getDeclaredField("pillars");
        installed.setAccessible(true);
        SiegeBeast.Pillar column = (SiegeBeast.Pillar) ((List<?>) installed.get(siege)).getFirst();
        var pillar = arena.getBlockAt(column.x(), column.y(), column.z());
        check(pillar.getType() == Material.CHISELED_STONE_BRICKS, "Paper boss placed a real chiseled stone pillar");
        Location old = player.getLocation(), base = pillar.getLocation().add(.5, 0, .5);
        // Give the short approach a level floor even when the fixture has rough terrain.
        for (int x = -6; x <= -1; x++) for (int z = -1; z <= 1; z++) {
            pillar.getRelative(x, -1, z).setType(Material.STONE, false);
            for (int dy = 0; dy < 3; dy++) pillar.getRelative(x, dy, z).setType(Material.AIR, false);
        }
        boss.teleport(base.clone().add(-5, 0, 0));
        player.teleport(base.clone().add(4, 0, 0)); boss.setTarget(player);
        clock += 60; tickField.setLong(target, clock); call(pve, "tick", clock);
        check(!boss.hasAI(), "Paper locks the boss during its warning");
        player.teleport(base.clone().add(4, 0, 5));
        long start = clock;
        String stun = (String) call(target, "text", player, "play.pve.siege.stunned", new Object[]{});
        while (clock < start + 55 && spellReferences.get(player.getUniqueId()).stream().noneMatch(line -> line.contains(stun))) {
            tickField.setLong(target, ++clock); call(pve, "tick", clock);
        }
        check(clock >= start + 32 && clock < start + 55 && boss.getLocation().getX() > base.getX() - 5,
            "Paper boss charges the locked lane and hits the pillar after the player dodges");
        clock += 59; tickField.setLong(target, clock); call(pve, "tick", clock);
        check(!boss.hasAI(), "Paper preserves the entire vulnerability window");
        tickField.setLong(target, ++clock); call(pve, "tick", clock);
        check(boss.hasAI(), "Paper restores normal AI when the stun expires");
        player.teleport(old);
        return pillar;
    }

    private Player create(World world, String name) throws Exception {
        return create(world, name, UUID.randomUUID());
    }
    private Player create(World world, String name, UUID id) throws Exception {
        Path profile = survival.getWorldFolder().toPath().resolve(MagicProfileStore.DIRECTORY).resolve(id + ".properties");
        remember(profile);
        remember(profile.resolveSibling(profile.getFileName() + ".bak"));
        var server = ((org.bukkit.craftbukkit.CraftServer) Bukkit.getServer()).getServer();
        var level = ((org.bukkit.craftbukkit.CraftWorld) world).getHandle();
        ServerPlayer handle = new ServerPlayer(server, level, new GameProfile(id, name), ClientInformation.createDefault()) {
            @Override public void sendSystemMessage(net.minecraft.network.chat.Component message, boolean overlay) {
                if (!overlay) sendSystemMessage(message);
            }
            @Override public void sendSystemMessage(net.minecraft.network.chat.Component message) {
                spellReferences.computeIfAbsent(id, ignored -> new ArrayList<>()).add(message.getString());
            }
            @Override public void sendOverlayMessage(net.minecraft.network.chat.Component message) { }
        };
        handle.connection = new ServerGamePacketListenerImpl(server, new Connection(PacketFlow.SERVERBOUND), handle, CommonListenerCookie.createInitial(handle.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {
                if (packet instanceof ClientboundSystemChatPacket overlay && overlay.overlay() && overlay.content().getString().contains("−"))
                    spellReadouts.computeIfAbsent(id, ignored -> new ArrayList<>()).add(overlay.content().getString());
                if (packet instanceof ClientboundSoundPacket sound && sound.getSource() == net.minecraft.sounds.SoundSource.PLAYERS)
                    spellSounds.computeIfAbsent(id, ignored -> new ArrayList<>()).add(sound);
                if (packet instanceof ClientboundSystemChatPacket chat && !chat.overlay())
                    spellReferences.computeIfAbsent(id, ignored -> new ArrayList<>()).add(chat.content().getString());
                if (packet instanceof ClientboundLevelParticlesPacket particles && particles.count() == 8
                        && particles.particle() == net.minecraft.core.particles.ParticleTypes.FLAME) fireCastBursts.merge(id, 1, Integer::sum);
                if (packet instanceof net.minecraft.network.protocol.game.ClientboundBossEventPacket) bossPackets.merge(handle.getUUID(), 1, Integer::sum);
                if (packet instanceof net.minecraft.network.protocol.common.ClientboundShowDialogPacket) dialogPackets.merge(handle.getUUID(), 1, Integer::sum);
            }
        };
        handle.connection.handleAcceptPlayerLoad(new net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket());
        Location at = world.getSpawnLocation(); handle.setPos(at.getX(), at.getY(), at.getZ());
        nativePlayers.add(handle); byId.put(handle.getUUID(), handle); level.addNewPlayer(handle); players.add(handle);
        Player result = handle.getBukkitEntity(); result.addAttachment(this, "teamlifebind.admin", true);
        result.getAttribute(Attribute.MAX_HEALTH).setBaseValue(1000); result.setHealth(1000); result.setGameMode(GameMode.SURVIVAL);
        return result;
    }
    private Set<UUID> ids(World world) { return new HashSet<>(world.getEntities().stream().map(Entity::getUniqueId).toList()); }
    private void remember(Path path) throws Exception {
        // Null means absent before the fixture. A reconnect must not replace that snapshot.
        if (!files.containsKey(path)) files.put(path, Files.exists(path) ? Files.readAllBytes(path) : null);
    }
    private void check(boolean condition, String message) { assertions++; if (!condition) throw new AssertionError(message); }
    private static Field field(Object owner, String name) throws Exception { return inherited(owner.getClass(), name); }
    private static Field inherited(Class<?> type, String name) throws Exception {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) try { Field value = current.getDeclaredField(name); value.setAccessible(true); return value; } catch (NoSuchFieldException ignored) { }
        throw new NoSuchFieldException(name);
    }
    private static Throwable unwrap(Throwable value) { while (value instanceof InvocationTargetException wrapper && wrapper.getCause() != null) value = wrapper.getCause(); return value; }
    private static Object call(Object owner, String name, Object... args) throws Exception {
        for (Method method : owner.getClass().getDeclaredMethods()) {
            if (!method.getName().equals(name) || method.getParameterCount() != args.length) continue;
            boolean matches = true;
            for (int index = 0; index < args.length; index++) {
                Class<?> type = method.getParameterTypes()[index];
                if (type.isPrimitive()) type = type == int.class ? Integer.class : type == long.class ? Long.class : type == boolean.class ? Boolean.class : type == double.class ? Double.class : type;
                if (args[index] != null && !type.isInstance(args[index])) matches = false;
            }
            if (matches) { method.setAccessible(true); return method.invoke(owner, args); }
        }
        throw new NoSuchMethodException(name);
    }
}

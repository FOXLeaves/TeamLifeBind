package com.teamlifebind.paper;

import com.teamlifebind.common.MagicLootRules;
import com.teamlifebind.common.MagicHitFeedback;
import com.teamlifebind.common.MagicState;
import com.teamlifebind.common.MagicChannelProgress;
import com.teamlifebind.common.MagicProfileStore;
import com.teamlifebind.common.MagicSchool;
import com.teamlifebind.common.MagicSound;
import com.teamlifebind.common.MatchMode;
import com.teamlifebind.common.SpellBookText;
import com.teamlifebind.common.SpellCatalogue;
import com.teamlifebind.common.SpellDefinition;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Container;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.world.LootGenerateEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

/** Paper transport for immutable books, three learned slots and server-authoritative mana. */
final class TeamMagicController {
    private static final NamespacedKey KIND = new NamespacedKey("teamlifebind", "magic_kind");
    private static final NamespacedKey SPELL = new NamespacedKey("teamlifebind", "tlb_spellid");
    private static final NamespacedKey PREVIEW = new NamespacedKey("teamlifebind", "magic_preview");
    private static final NamespacedKey ACTION = new NamespacedKey("teamlifebind", "magic_action");
    private static final NamespacedKey TEST_FOCUS = new NamespacedKey("teamlifebind", "magic_test_focus");
    private static final NamespacedKey NATURAL = new NamespacedKey("teamlifebind", "magic_natural_rolled");
    private static final List<String> COMPANIONS = List.of("arcane_grimoire", "mana_potion", "greater_mana_potion", "mana_apple", "amnesia_tome");
    private static final int PAGE_SIZE = 45;
    private final TeamLifeBindPaperPlugin plugin;
    private final MagicState state = new MagicState();
    private final TeamMagicRuntime runtime = new TeamMagicRuntime(this);
    private final Map<UUID, Pending> pending = new HashMap<>();
    private final Map<UUID, Long> feedbackDisplayUntil = new HashMap<>();
    private final Map<UUID, Long> lastUse = new HashMap<>();
    private final Map<UUID, Long> lastCastKey = new HashMap<>();
    private final Map<UUID, Long> lastFocusRecovery = new HashMap<>();
    private final Map<UUID, SavedSession> roundPlayers = new HashMap<>();
    private final Map<UUID, SavedSession> testPlayers = new HashMap<>();
    private final java.util.Random random = new java.util.Random();
    private final MagicProfileStore profiles;
    private boolean round;
    private boolean survivalSession;

    TeamMagicController(TeamLifeBindPaperPlugin plugin) {
        this.plugin = plugin;
        // The lobby and disposable challenge dimensions share one permanent SUR world.
        profiles = new MagicProfileStore(Bukkit.getWorldContainer().toPath().resolve(SurvivalProfiles.WORLD_NAME),
            state, plugin.getLogger()::warning, plugin::utilityTick);
    }
    MagicState state() { return state; }
    int activeEffectCount() { return runtime.effectCount(); }
    boolean allowed(Player player) {
        return player != null && player.isOnline() && !player.isDead() && player.getGameMode() != GameMode.SPECTATOR
            && (!plugin.hasActiveMatchSession() || plugin.isUtilityParticipant(player));
    }
    boolean pvpAllowed(Player caster, Player target) {
        return allowed(caster) && allowed(target) && plugin.isUtilityParticipant(caster) && plugin.isUtilityParticipant(target)
            && !plugin.shouldCancelFriendlyFire(caster, target);
    }
    boolean holdsFocus(Player player) { return "arcane_grimoire".equals(kind(player.getInventory().getItemInMainHand())); }
    private static String kind(ItemStack stack) {
        if (stack == null || stack.getType().isAir() || !stack.hasItemMeta()) return null;
        var data = stack.getItemMeta().getPersistentDataContainer();
        if (data.has(PREVIEW, PersistentDataType.BYTE)) return null;
        String kind = data.get(KIND, PersistentDataType.STRING);
        return kind != null && ("spell_book".equals(kind) || COMPANIONS.contains(kind)) ? kind : null;
    }
    static boolean isMagicItem(ItemStack stack) {
        return stack != null && stack.hasItemMeta() && stack.getItemMeta().getPersistentDataContainer().has(KIND, PersistentDataType.STRING);
    }
    static boolean isTestFocus(ItemStack stack) { return stack != null && stack.hasItemMeta() && stack.getItemMeta().getPersistentDataContainer().has(TEST_FOCUS, PersistentDataType.STRING); }
    static SpellDefinition spell(ItemStack stack) {
        if (!"spell_book".equals(kind(stack)) || stack.getType() != Material.BOOK) return null;
        return SpellCatalogue.byId(stack.getItemMeta().getPersistentDataContainer().get(SPELL, PersistentDataType.STRING));
    }
    ItemStack createBook(SpellDefinition spell, Player viewer) {
        if (spell == null) return null;
        ItemStack item = new ItemStack(Material.BOOK); ItemMeta meta = item.getItemMeta();
        meta.setMaxStackSize(1); meta.setItemModel(new NamespacedKey("teamlifebind", "spell_book"));
        var model = meta.getCustomModelDataComponent(); model.setFloats(List.of((float) spell.tier()));
        model.setColors(List.of(org.bukkit.Color.fromRGB(TeamMagicRuntime.color(spell.school())))); meta.setCustomModelDataComponent(model);
        meta.getPersistentDataContainer().set(KIND, PersistentDataType.STRING, "spell_book");
        meta.getPersistentDataContainer().set(SPELL, PersistentDataType.STRING, spell.id());
        meta.setDisplayName(ChatColor.LIGHT_PURPLE + plugin.text(viewer, "magic.book.name", spell.zhName(), spell.enName()));
        meta.setLore(bookLore(spell, viewer));
        item.setItemMeta(meta); return item;
    }

    private List<String> bookLore(SpellDefinition spell, Player viewer) {
        return SpellBookText.lore(spell, (key, args) -> plugin.text(viewer, key, args)).stream()
            .map(line -> switch (line.tone()) {
                case STATS, RITUAL -> ChatColor.GOLD;
                case DETAIL -> ChatColor.GRAY;
                case INSTRUCTION -> ChatColor.AQUA;
            } + line.text()).toList();
    }

    void refreshBooks(Player viewer) {
        var inventory = viewer.getInventory();
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            ItemStack item = inventory.getItem(slot);
            SpellDefinition spell = spell(item);
            if (spell == null) continue;
            ItemMeta meta = item.getItemMeta();
            meta.setLore(bookLore(spell, viewer));
            if (item.setItemMeta(meta)) inventory.setItem(slot, item);
        }
    }
    ItemStack createCompanion(String kind, Player viewer) {
        if (kind == null || !COMPANIONS.contains(kind)) return null;
        Material material = switch (kind) { case "mana_potion", "greater_mana_potion" -> Material.POTION; case "mana_apple" -> Material.APPLE; default -> Material.BOOK; };
        ItemStack item = new ItemStack(material); ItemMeta meta = item.getItemMeta();
        meta.setItemModel(new NamespacedKey("teamlifebind", kind)); meta.setMaxStackSize("arcane_grimoire".equals(kind) || "amnesia_tome".equals(kind) ? 1 : 16);
        meta.getPersistentDataContainer().set(KIND, PersistentDataType.STRING, kind);
        meta.setDisplayName(ChatColor.AQUA + plugin.text(viewer, "item." + kind + ".name"));
        meta.setLore(java.util.Arrays.stream(plugin.text(viewer, "item." + kind + ".lore").split("\n")).map(line -> ChatColor.GRAY + line).toList());
        item.setItemMeta(meta); return item;
    }
    private void give(Player player, ItemStack item) {
        if (item == null) return;
        for (ItemStack leftover : player.getInventory().addItem(item).values()) player.getWorld().dropItemNaturally(player.getLocation(), leftover);
    }
    private void message(Player player, String key, Object... args) { plugin.utilityActionBar(player, key, args); }

    void showRitualTotal(Player player, SpellDefinition spell, MagicHitFeedback.RitualTotal total) {
        player.sendMessage(ChatColor.GOLD + total.format(spell, (key, args) -> plugin.text(player, key, args)));
    }

    void showHit(Player player, MagicHitFeedback.Report<World> hit, long tick) {
        SpellDefinition spell = hit.spell();
        String name = spell == null ? plugin.text(player, "magic.hit.mixed") : plugin.text(player, "magic.spell.name", spell.zhName(), spell.enName());
        if (spell != null && hit.stageIndex() != MagicHitFeedback.NO_STAGE)
            name = plugin.text(player, "magic.ritual.hit", name, hit.stageNumber(), spell.mechanics().size());
        StringBuilder line = new StringBuilder();
        for (var reaction : hit.reactions()) line.append("  ·  ").append(ChatColor.LIGHT_PURPLE).append(plugin.text(player, reaction.labelKey));
        if (hit.health() > 0) line.append("  ·  ").append(ChatColor.RED).append(plugin.text(player, "magic.hit.health_hearts", MagicHitFeedback.hearts(hit.health())));
        if (hit.absorption() > 0) line.append("  ·  ").append(ChatColor.GOLD).append(plugin.text(player, "magic.hit.shield_hearts", MagicHitFeedback.hearts(hit.absorption())));
        if (hit.singleTarget() != null && Bukkit.getEntity(hit.singleTarget()) instanceof org.bukkit.entity.LivingEntity entity && entity.getWorld() == hit.level()) {
            line.append("  ·  ").append(ChatColor.GRAY).append(MagicHitFeedback.shortName(ChatColor.stripColor(entity.getName())));
        }
        if (hit.targets() > 1) line.append("  ·  ").append(ChatColor.GRAY).append(plugin.text(player, "magic.hit.targets", hit.targetCount()));
        var channel = runtime.channel(player.getUniqueId());
        if (channel != null) line.append("  ·  ").append(ChatColor.AQUA).append(channelStatus(player, channel));
        feedbackDisplayUntil.put(player.getUniqueId(), tick + (channel == null ? 30 : 4));
        message(player, "magic.hit.format", name, line.toString());
    }

    void movementBlocked(Player player) {
        feedbackDisplayUntil.put(player.getUniqueId(), plugin.utilityTick() + 30);
        message(player, "magic.move.blocked");
    }

    boolean use(Player player, EquipmentSlot hand, ItemStack eventItem) {
        if (!isMagicItem(eventItem)) return false;
        if (hand != EquipmentSlot.HAND) return true;
        ItemStack stack = player.getInventory().getItemInMainHand(); String kind = kind(stack);
        if (kind == null || !stack.isSimilar(eventItem)) return true;
        if (testPlayers.containsKey(player.getUniqueId()) && !"arcane_grimoire".equals(kind)) stopTest(player, true);
        if (!allowed(player)) { message(player, "magic.unavailable"); return true; }
        long now = plugin.utilityTick(); UUID id = player.getUniqueId();
        if (lastUse.getOrDefault(id, -1L) == now || (lastUse.size() >= MagicState.MAX_PLAYERS && !lastUse.containsKey(id))) return true;
        lastUse.put(id, now);
        if (!round && !profiles.open(id, now)) { message(player, "magic.profile.unavailable"); return true; }
        Runnable rollback = round ? null : state.rollbackPoint(id);
        Runnable feedback;
        switch (kind) {
            case "spell_book" -> {
                if (!player.isSneaking()) { message(player, "magic.book.learn"); return true; }
                SpellDefinition spell = spell(stack);
                MagicState.LearnResult result = state.learn(id, spell == null ? "" : spell.id());
                if (!result.accepted()) { message(player, "magic.reason." + result.reason().name()); return true; }
                feedback = () -> message(player, "magic.learned", plugin.text(player, "magic.spell.name", spell.zhName(), spell.enName()));
            }
            case "arcane_grimoire" -> {
                if (player.isSneaking()) openSelection(player); else cast(player);
                showHud(player);
                return true;
            }
            case "mana_potion", "greater_mana_potion" -> {
                int recovered = state.restoreMana(id, kind.equals("mana_potion") ? 40 : 100, now);
                if (recovered == 0) { message(player, "magic.mana.full", 0); return true; }
                feedback = () -> message(player, "magic.mana.restored", recovered);
            }
            case "mana_apple" -> {
                if (!state.increaseMaxMana(id, now)) { message(player, "magic.mana.cap", state.maxMana(id)); return true; }
                feedback = () -> message(player, "magic.mana.increased", state.maxMana(id));
            }
            case "amnesia_tome" -> {
                if (!player.isSneaking()) { message(player, "magic.amnesia.confirm"); return true; }
                if (!state.forget(id, state.snapshot(id, now).selectedSlot())) { message(player, "magic.no_spell"); return true; }
                feedback = () -> { interrupt(player); message(player, "magic.forgotten"); };
            }
            default -> { return true; }
        }
        if (!commit(player, rollback)) return true;
        stack.setAmount(stack.getAmount() - 1);
        player.getInventory().setItemInMainHand(stack.getAmount() > 0 ? stack : null);
        feedback.run();
        showHud(player);
        return true;
    }
    private boolean commit(Player player, Runnable rollback) {
        if (rollback == null || saveExploration(player)) return true;
        rollback.run();
        message(player, "magic.profile.unavailable");
        return false;
    }
    boolean swap(Player player) {
        if (state.learned(player.getUniqueId()).isEmpty()) return false;
        if (!allowed(player)) { message(player, "magic.unavailable"); return true; }
        long now = plugin.utilityTick(); UUID id = player.getUniqueId();
        if (player.isSneaking()) {
            if (lastCastKey.getOrDefault(id, -1L) == now
                    || (lastCastKey.size() >= MagicState.MAX_PLAYERS && !lastCastKey.containsKey(id))) return true;
            lastCastKey.put(id, now);
            cast(player);
            return true;
        }
        List<String> learned = state.learned(id);
        if (learned.isEmpty()) { message(player, "magic.no_spell"); return true; }
        select(player, (state.snapshot(id, now).selectedSlot() + 1) % learned.size()); return true;
    }
    boolean select(Player player, int slot) {
        UUID id = player.getUniqueId();
        int previous = state.snapshot(id, plugin.utilityTick()).selectedSlot();
        if (!allowed(player) || !state.selectSlot(id, slot)) { message(player, "magic.no_spell"); return false; }
        if (previous == slot) return true;
        if (interruptCasting(player, "magic.cast.switched")) return true;
        SpellDefinition spell = SpellCatalogue.byId(state.selected(id));
        message(player, "magic.selected", plugin.text(player, "magic.spell.name", spell.zhName(), spell.enName())); return true;
    }
    void cast(Player player) {
        if (testPlayers.containsKey(player.getUniqueId()) && !player.hasPermission("teamlifebind.admin")) stopTest(player, false);
        if (!allowed(player)) { message(player, "magic.unavailable"); return; }
        SpellDefinition spell = SpellCatalogue.byId(state.selected(player.getUniqueId()));
        if (spell == null) { message(player, "magic.no_spell"); return; }
        UUID id = player.getUniqueId();
        if (pending.containsKey(id)) { message(player, "magic.reason.ALREADY_CASTING"); return; }
        if (!runtime.reserveCast(id, spell)) { message(player, "magic.reason.LIMIT_REACHED"); return; }
        MagicState.CastResult result = state.beginCast(id, spell.id(), plugin.utilityTick(), allowed(player));
        if (!result.accepted()) {
            runtime.releaseCast(id);
            long now = plugin.utilityTick();
            if (result.reason() == MagicState.Reason.NO_MANA) {
                if (state.maxMana(id) < spell.manaCost()) message(player, "magic.mana.capacity_needed", spell.manaCost());
                else message(player, "magic.mana.missing", spell.manaCost() - state.mana(id, now));
            } else if (result.reason() == MagicState.Reason.COOLDOWN) {
                message(player, "magic.cooldown.remaining", state.cooldownRemaining(id, spell.id(), now) / 20.0);
            } else message(player, "magic.reason." + result.reason().name());
            return;
        }
        pending.put(id, new Pending(result.token(), player.getWorld(), player.getLocation().toVector()));
        plugin.utilities().interrupt(player);
        showHud(player);
    }
    void interrupt(Player player) { if (player != null) cancel(player.getUniqueId()); }
    void interruptCasting(Player player) { interruptCasting(player, "magic.cast.interrupted"); }
    private boolean interruptCasting(Player player, String feedback) {
        if (player == null) return false;
        UUID id = player.getUniqueId();
        boolean interrupted = pending.remove(id) != null;
        state.cancel(id);
        runtime.releaseCast(id);
        interrupted |= runtime.cancelChannels(id);
        if (interrupted) castFeedback(player, feedback);
        return interrupted;
    }
    private void castFeedback(Player player, String key, Object... args) {
        feedbackDisplayUntil.put(player.getUniqueId(), plugin.utilityTick() + 16);
        message(player, key, args);
    }
    void cancel(UUID id) { pending.remove(id); feedbackDisplayUntil.remove(id); state.cancel(id); runtime.cancel(id); }
    void channelMoved(Player player, SpellDefinition spell) {
        castFeedback(player, "magic.channel.moved", plugin.text(player, "magic.spell.name", spell.zhName(), spell.enName()));
    }

    boolean payChannel(Player player, SpellDefinition spell) {
        long tick = plugin.utilityTick();
        int cost = MagicChannelProgress.cost(spell);
        boolean paid = state.spendMana(player.getUniqueId(), cost, tick);
        if (!paid) {
            int missing = cost - state.mana(player.getUniqueId(), tick);
            if (missing > 0) castFeedback(player, "magic.channel.low",
                plugin.text(player, "magic.spell.name", spell.zhName(), spell.enName()), missing);
            else castFeedback(player, "magic.cast.interrupted");
        }
        return paid;
    }
    void drainMana(Player caster, Player victim, int amount) { int removed = state.drainMana(victim.getUniqueId(), amount, plugin.utilityTick()); state.restoreMana(caster.getUniqueId(), removed, plugin.utilityTick()); }
    void accelerate(Player caster, int ticks) { state.accelerateCooldowns(caster.getUniqueId(), ticks, plugin.utilityTick()); }
    void tick(long now) {
        feedbackDisplayUntil.values().removeIf(until -> until <= now);
        runtime.tick(now);
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (testPlayers.containsKey(player.getUniqueId()) && (!player.hasPermission("teamlifebind.admin") || !allowed(player))) stopTest(player, false);
            if (testPlayers.containsKey(player.getUniqueId())) { state.restoreMana(player.getUniqueId(), MagicState.MAX_MANA, now); state.accelerateCooldowns(player.getUniqueId(), Integer.MAX_VALUE, now); }
            Pending cast = pending.get(player.getUniqueId());
            if (cast != null) {
                if (!allowed(player) || player.getWorld() != cast.world) cancel(player.getUniqueId());
                else if (player.getLocation().toVector().distanceSquared(cast.position) > 9) {
                    interruptCasting(player, "magic.cast.moved");
                } else if (!cast.token.spellId().equals(state.selected(player.getUniqueId()))) interruptCasting(player);
                else if (now >= cast.token.readyAt()) {
                    MagicState.CastResult result = state.completeCast(player.getUniqueId(), cast.token, now); pending.remove(player.getUniqueId());
                    if (!result.accepted()) runtime.releaseCast(player.getUniqueId());
                    else if (!runtime.launchReserved(player, result.spell())) {
                        runtime.releaseCast(player.getUniqueId());
                        message(player, "magic.reason.LIMIT_REACHED");
                    } else {
                        castFeedback(player, "magic.cast.released",
                            plugin.text(player, "magic.spell.name", result.spell().zhName(), result.spell().enName()));
                    }
                } else {
                    var spell = SpellCatalogue.byId(cast.token.spellId());
                    if (spell != null) {
                        if (spell.superTier() && cast.token.readyAt() - now == MagicSound.RITUAL_CHARGE_LEAD_TICKS)
                            runtime.chargeRitual(player);
                        if (now % 3 == 0) runtime.preparing(player, spell, (int) (now - cast.token.startedAt()));
                    }
                }
            }
            if (!allowed(player)) cancel(player.getUniqueId());
            state.tick(player.getUniqueId(), now);
            UUID id = player.getUniqueId();
            var channel = runtime.channel(id);
            boolean refresh = channel != null ? channel.age() == 1 || channel.age() % 5 == 0
                : now % 10 == 0 && !feedbackDisplayUntil.containsKey(id);
            if (refresh && !state.learned(id).isEmpty() && !plugin.utilities().hasHud(player)) showHud(player, channel);
        }
    }
    private String channelStatus(Player player, MagicChannelProgress channel) {
        return plugin.text(player, "magic.channel.status", channel.remainingTicks() / 20.0, channel.cost());
    }
    private void showHud(Player player) {
        showHud(player, runtime.channel(player.getUniqueId()));
    }
    private void showHud(Player player, MagicChannelProgress channel) {
        MagicState.Snapshot snapshot = state.snapshot(player.getUniqueId(), plugin.utilityTick());
        SpellDefinition spell = SpellCatalogue.byId(snapshot.selectedSpell());
        if (spell == null) return;
        String name = plugin.text(player, "magic.spell.name", spell.zhName(), spell.enName());
        var ritual = runtime.ritual(player.getUniqueId());
        String status;
        if (snapshot.castRemainingTicks() > 0) {
            status = plugin.text(player, "magic.cast.remaining", snapshot.castRemainingTicks() / 20.0);
        } else if (channel != null) {
            name = plugin.text(player, "magic.spell.name", channel.spell().zhName(), channel.spell().enName());
            if (channel.spell().superTier()) name = plugin.text(player, "magic.ritual.hit", name,
                channel.stage() + 1, channel.spell().mechanics().size());
            status = channelStatus(player, channel);
        } else if (ritual != null) {
            name = plugin.text(player, "magic.spell.name", ritual.spell().zhName(), ritual.spell().enName());
            var mechanic = ritual.mechanic();
            status = plugin.text(player, "magic.ritual.stage", ritual.stageNumber(), ritual.stageCount(),
                plugin.text(player, "magic.spell.name", mechanic.zhName(), mechanic.enName()), ritual.remainingTicks() / 20.0);
        } else if (snapshot.cooldownRemainingTicks() > 0) {
            status = plugin.text(player, "magic.cooldown.remaining", snapshot.cooldownRemainingTicks() / 20.0);
        } else if (snapshot.maxMana() < spell.manaCost()) {
            status = plugin.text(player, "magic.mana.capacity_short", spell.manaCost());
        } else if (snapshot.mana() < spell.manaCost()) {
            status = plugin.text(player, "magic.mana.missing", spell.manaCost() - snapshot.mana());
        } else {
            var strike = SpellBookText.strongestStrike(spell);
            status = plugin.text(player, spell.superTier() ? "magic.cast.ready_peak" : "magic.cast.ready_hit",
                spell.manaCost(), MagicHitFeedback.hearts(strike.healthPoints()));
        }
        message(player, "magic.hud.status", snapshot.mana(), snapshot.maxMana(), name, status);
    }

    void startRound() {
        survivalSession = false;
        for (Player player : Bukkit.getOnlinePlayers()) stopTest(player, false);
        for (Player player : Bukkit.getOnlinePlayers()) saveExploration(player);
        profiles.clearSession(); round = true; roundPlayers.clear(); pending.clear(); lastUse.clear(); lastCastKey.clear(); lastFocusRecovery.clear(); runtime.clear(); state.clearSession();
    }
    void resetRound() {
        survivalSession = false; profiles.clearReconnects();
        for (Player player : Bukkit.getOnlinePlayers()) stopTest(player, false);
        if (round) { pending.clear(); lastUse.clear(); lastCastKey.clear(); lastFocusRecovery.clear(); runtime.clear(); state.clearSession(); roundPlayers.clear(); round = false; for (Player player : Bukkit.getOnlinePlayers()) login(player); }
        else {
            pending.clear(); runtime.clear();
            for (Player player : Bukkit.getOnlinePlayers()) {
                MagicState.SavedPlayer saved = state.exportPlayer(player.getUniqueId(), plugin.utilityTick()).withoutManaGrowth();
                state.remove(player.getUniqueId());
                state.restorePlayer(player.getUniqueId(), saved, plugin.utilityTick());
                saveExploration(player);
            }
        }
    }
    void startSurvivalSession() {
        for (Player player : Bukkit.getOnlinePlayers()) stopTest(player, false);
        profiles.clearReconnects(); survivalSession = true;
    }
    void giveStarter(Player player) {
        if (plugin.campaigns().rules().matchMode() == MatchMode.RANDOM_GRIMOIRE) give(player, createBook(MagicLootRules.pickStarter(random), player));
    }
    List<ItemStack> airdropLoot() {
        List<ItemStack> result = new ArrayList<>(); result.add(createBook(MagicLootRules.pickAirdrop(random), null));
        result.add(createCompanion(random.nextBoolean() ? "mana_potion" : "greater_mana_potion", null));
        if (random.nextInt(4) == 0) { ItemStack apple = createCompanion("mana_apple", null); apple.setAmount(1 + random.nextInt(3)); result.add(apple); }
        if (random.nextInt(20) == 0) result.add(createCompanion("amnesia_tome", null));
        return result;
    }
    void naturalLoot(LootGenerateEvent event) {
        if (event.isPlugin() || !(event.getInventoryHolder() instanceof Container container)) return;
        World world = container.getWorld();
        if (plugin.isLobbyWorld(world) || plugin.isLobbyCompanionWorld(world)) return;
        NamespacedKey key = event.getLootTable().getKey();
        if (!"minecraft".equals(key.getNamespace()) || !key.getKey().startsWith("chests/") || container.getPersistentDataContainer().has(NATURAL, PersistentDataType.BYTE)) return;
        container.getPersistentDataContainer().set(NATURAL, PersistentDataType.BYTE, (byte) 1); container.update(false, false);
        List<ItemStack> loot = new ArrayList<>(event.getLoot());
        Player viewer = event.getEntity() instanceof Player player ? player : null;
        if (plugin.directSurvival() && SurvivalProfiles.isSurvivalWorld(world) && MagicLootRules.isSurvivalTreasure(key.getKey())) {
            int free = container.getSnapshotInventory().getSize() - loot.size();
            if (free > 0) loot.add(createBook(MagicLootRules.pickSurvivalTreasure(random), viewer));
            if (free > 1) {
                ItemStack apples = createCompanion("mana_apple", viewer);
                apples.setAmount(MagicLootRules.SURVIVAL_TREASURE_APPLES);
                loot.add(apples);
            }
            event.setLoot(loot);
            return;
        }
        SpellDefinition spell = MagicLootRules.pickNatural(random);
        if (spell != null) loot.add(createBook(spell, viewer));
        int roll = random.nextInt(10000);
        String companion = roll < 1600 ? "mana_potion" : roll < 2100 ? "greater_mana_potion" : roll < 2500 ? "mana_apple" : roll < 2530 ? "amnesia_tome" : null;
        if (companion != null) loot.add(createCompanion(companion, null)); event.setLoot(loot);
    }
    void placedContainer(org.bukkit.block.Block block) {
        if (!(block.getState() instanceof Container container)) return;
        container.getPersistentDataContainer().set(NATURAL, PersistentDataType.BYTE, (byte) 1); container.update(false, false);
    }

    ItemStack devEntry(Player viewer) { return actionItem(Material.ENCHANTED_BOOK, plugin.text(viewer, "magic.dev.entry"), "dev"); }
    boolean isDevEntry(ItemStack item) { return "dev".equals(action(item)); }
    private boolean developer(Player player) {
        if (player.hasPermission("teamlifebind.admin")) return true;
        message(player, "magic.dev.test.denied"); return false;
    }
    void openDevCategories(Player player) {
        if (!developer(player)) return;
        MagicMenu holder = new MagicMenu(player.getUniqueId(), true, 0);
        Inventory inventory = Bukkit.createInventory(holder, 54, plugin.text(player, "magic.dev.categories")); holder.inventory = inventory;
        for (int i = 0; i < MagicSchool.values().length; i++) {
            MagicSchool school = MagicSchool.values()[i];
            SpellDefinition representative = SpellCatalogue.all().stream().filter(spell -> !spell.superTier() && spell.school() == school).findFirst().orElseThrow();
            ItemStack icon = preview(createBook(representative, player), "category:" + school.name());
            ItemMeta meta = icon.getItemMeta(); meta.setDisplayName(ChatColor.GOLD + plugin.text(player, "magic.dev.category", schoolName(player, school))); icon.setItemMeta(meta);
            inventory.setItem(10 + i + (i > 6 ? 2 : 0), icon);
        }
        inventory.setItem(38, actionItem(Material.NETHER_STAR, plugin.text(player, "magic.dev.super"), "category:super"));
        inventory.setItem(42, actionItem(Material.POTION, plugin.text(player, "magic.dev.companions"), "category:companions"));
        inventory.setItem(49, actionItem(Material.BARRIER, plugin.text(player, "magic.menu.close"), "close"));
        inventory.setItem(51, actionItem(Material.REDSTONE, plugin.text(player, "magic.dev.test_stop"), "teststop")); player.openInventory(inventory);
    }
    private String schoolName(Player player, MagicSchool school) { return plugin.text(player, "magic.spell.name", school.zhName(), school.enName()); }
    private ItemStack preview(ItemStack item, String clickAction) {
        ItemMeta meta = item.getItemMeta(); meta.getPersistentDataContainer().set(PREVIEW, PersistentDataType.BYTE, (byte) 1);
        meta.getPersistentDataContainer().set(ACTION, PersistentDataType.STRING, clickAction); item.setItemMeta(meta); return item;
    }
    private void openDevCategory(Player player, String category) {
        if (!developer(player)) return;
        MagicSchool school = null;
        if (!category.equals("super") && !category.equals("companions")) {
            try { school = MagicSchool.valueOf(category); } catch (IllegalArgumentException invalid) { return; }
        }
        String title = school != null ? plugin.text(player, "magic.dev.category", schoolName(player, school)) : plugin.text(player, "magic.dev." + category);
        MagicMenu holder = new MagicMenu(player.getUniqueId(), true, 0, category);
        Inventory inventory = Bukkit.createInventory(holder, 54, title); holder.inventory = inventory;
        if (category.equals("companions")) for (int i = 0; i < COMPANIONS.size(); i++) inventory.setItem(i + 10, preview(createCompanion(COMPANIONS.get(i), player), "detail:" + COMPANIONS.get(i)));
        else {
            MagicSchool selectedSchool = school;
            List<SpellDefinition> spells = SpellCatalogue.all().stream().filter(spell -> category.equals("super") ? spell.superTier() : !spell.superTier() && spell.school() == selectedSchool).toList();
            for (int i = 0; i < spells.size(); i++) inventory.setItem(i, preview(createBook(spells.get(i), player), "detail:" + spells.get(i).id()));
        }
        inventory.setItem(45, actionItem(Material.ARROW, plugin.text(player, "magic.dev.back"), "categories"));
        inventory.setItem(49, actionItem(Material.BARRIER, plugin.text(player, "magic.menu.close"), "close")); player.openInventory(inventory);
    }
    private void openDevDetail(Player player, String id, String category) {
        if (!developer(player)) return;
        SpellDefinition spell = SpellCatalogue.byId(id); ItemStack item = spell == null ? createCompanion(id, player) : createBook(spell, player); if (item == null) return;
        MagicMenu holder = new MagicMenu(player.getUniqueId(), true, 0, category);
        Inventory inventory = Bukkit.createInventory(holder, 54, plugin.text(player, "magic.dev.detail", item.getItemMeta().getDisplayName())); holder.inventory = inventory;
        inventory.setItem(13, preview(item, "none"));
        inventory.setItem(22, actionItem(Material.CHEST, plugin.text(player, "magic.dev.give_one"), "give:" + id));
        if (spell != null) for (int i = 0; i < MagicState.MAX_LEARNED; i++) inventory.setItem(29 + i * 2, actionItem(Material.ENCHANTED_BOOK, plugin.text(player, "magic.dev.test_slot", i + 1), "test:" + i + ":" + id));
        inventory.setItem(45, actionItem(Material.ARROW, plugin.text(player, "magic.dev.back"), category == null ? "categories" : "category:" + category));
        inventory.setItem(49, actionItem(Material.BARRIER, plugin.text(player, "magic.menu.close"), "close"));
        inventory.setItem(51, actionItem(Material.REDSTONE, plugin.text(player, "magic.dev.test_stop"), "teststop")); player.openInventory(inventory);
    }
    private boolean giveOne(Player player, ItemStack item) {
        if (item == null) return false;
        int empty = storageEmpty(player);
        if (empty < 0) { message(player, "magic.dev.full"); return false; }
        item.setAmount(1); player.getInventory().setItem(empty, item); return true;
    }
    private static int storageEmpty(Player player) {
        ItemStack[] items = player.getInventory().getStorageContents();
        for (int i = 0; i < items.length; i++) if (items[i] == null || items[i].getType().isAir()) return i;
        return -1;
    }
    boolean startTest(Player player, String spellId, int slot) {
        if (!developer(player) || !allowed(player)) { message(player, "magic.dev.test.denied"); return false; }
        SpellDefinition spell = SpellCatalogue.byId(spellId); if (spell == null) { message(player, "magic.reason.UNKNOWN_SPELL"); return false; }
        UUID id = player.getUniqueId(); List<String> learned = new ArrayList<>(state.learned(id));
        if (slot < 0 || slot >= MagicState.MAX_LEARNED || slot > learned.size()) { message(player, "magic.dev.test.slot_unavailable", slot + 1); return false; }
        if (!testPlayers.containsKey(id) && testPlayers.size() >= MagicState.MAX_PLAYERS) { message(player, "magic.reason.LIMIT_REACHED"); return false; }
        if (!testPlayers.containsKey(id)) {
            if (!round && !saveExploration(player)) { message(player, "magic.profile.unavailable"); return false; }
            testPlayers.put(id, new SavedSession(state.exportPlayer(id, plugin.utilityTick()), plugin.utilityTick()));
        }
        int existing = learned.indexOf(spellId);
        if (slot == learned.size()) { if (existing < 0) learned.add(spellId); else slot = existing; }
        else if (existing >= 0 && existing != slot) { String previous = learned.get(slot); learned.set(slot, spellId); learned.set(existing, previous); }
        else learned.set(slot, spellId);
        cancel(id); state.remove(id);
        if (!state.restorePlayer(id, new MagicState.SavedPlayer(learned, slot, MagicState.MAX_MANA, MagicState.MAX_MANA, Map.of()), plugin.utilityTick())) throw new IllegalStateException("Valid developer magic state rejected");
        message(player, "magic.dev.test.started", plugin.text(player, "magic.spell.name", spell.zhName(), spell.enName()), slot + 1); return true;
    }
    boolean stopTest(Player player, boolean notify) {
        UUID id = player.getUniqueId(); SavedSession saved = testPlayers.remove(id);
        if (saved == null) { if (notify) message(player, "magic.dev.test.none"); return false; }
        cancel(id); state.remove(id); state.restorePlayer(id, elapsed(saved.data, Math.max(0, plugin.utilityTick() - saved.tick)), plugin.utilityTick());
        ItemStack[] items = player.getInventory().getContents();
        for (int i = 0; i < items.length; i++) if (items[i] != null && items[i].hasItemMeta() && id.toString().equals(items[i].getItemMeta().getPersistentDataContainer().get(TEST_FOCUS, PersistentDataType.STRING))) player.getInventory().setItem(i, null);
        ItemStack cursor = player.getItemOnCursor(); if (isTestFocus(cursor) && id.toString().equals(cursor.getItemMeta().getPersistentDataContainer().get(TEST_FOCUS, PersistentDataType.STRING))) player.setItemOnCursor(null);
        if (notify) message(player, "magic.dev.test.stopped"); return true;
    }
    void openDev(Player player, int page) {
        if (!player.hasPermission("teamlifebind.admin")) { player.sendMessage(plugin.text(player, "command.no_permission")); return; }
        int total = SpellCatalogue.all().size() + COMPANIONS.size(); int pages = (total + PAGE_SIZE - 1) / PAGE_SIZE; page = Math.clamp(page, 0, pages - 1);
        MagicMenu holder = new MagicMenu(player.getUniqueId(), true, page); Inventory inventory = Bukkit.createInventory(holder, 54, plugin.text(player, "magic.dev.title", page + 1, pages)); holder.inventory = inventory;
        for (int slot = 0; slot < PAGE_SIZE; slot++) {
            int index = page * PAGE_SIZE + slot; if (index >= total) break;
            ItemStack item = index < SpellCatalogue.all().size() ? createBook(SpellCatalogue.all().get(index), player) : createCompanion(COMPANIONS.get(index - SpellCatalogue.all().size()), player);
            item = preview(item, "detail:" + (index < SpellCatalogue.all().size() ? SpellCatalogue.all().get(index).id() : COMPANIONS.get(index - SpellCatalogue.all().size())));
            ItemMeta meta = item.getItemMeta();
            List<String> lore = new ArrayList<>(meta.getLore()); lore.add(ChatColor.YELLOW + plugin.text(player, "magic.dev.preview")); meta.setLore(lore); item.setItemMeta(meta); inventory.setItem(slot, item);
        }
        for (int slot = 45; slot < 54; slot++) inventory.setItem(slot, actionItem(Material.GRAY_STAINED_GLASS_PANE, " ", "none"));
        if (page > 0) inventory.setItem(45, actionItem(Material.ARROW, plugin.text(player, "magic.menu.prev"), "prev"));
        if (page + 1 < pages) inventory.setItem(53, actionItem(Material.ARROW, plugin.text(player, "magic.menu.next"), "next"));
        inventory.setItem(49, actionItem(Material.BARRIER, plugin.text(player, "magic.menu.close"), "close")); player.openInventory(inventory);
    }
    void openSelection(Player player) {
        if (!allowed(player)) { message(player, "magic.unavailable"); return; }
        MagicMenu holder = new MagicMenu(player.getUniqueId(), false, 0);
        Inventory inventory = Bukkit.createInventory(holder, 27, plugin.text(player, "magic.menu.title")); holder.inventory = inventory;
        MagicState.Snapshot snapshot = state.snapshot(player.getUniqueId(), plugin.utilityTick());
        for (int slot = 0; slot < MagicState.MAX_LEARNED; slot++) {
            ItemStack icon;
            if (slot < snapshot.learned().size()) {
                SpellDefinition spell = SpellCatalogue.byId(snapshot.learned().get(slot)); icon = createBook(spell, player);
                ItemMeta meta = icon.getItemMeta(); meta.getPersistentDataContainer().set(ACTION, PersistentDataType.STRING, "select:" + slot);
                meta.getPersistentDataContainer().set(PREVIEW, PersistentDataType.BYTE, (byte) 1); icon.setItemMeta(meta);
            } else icon = actionItem(Material.GRAY_DYE, plugin.text(player, "magic.menu.empty", slot + 1), "none");
            inventory.setItem(11 + slot * 2, icon);
        }
        inventory.setItem(22, actionItem(Material.BARRIER, plugin.text(player, "magic.menu.close"), "close")); player.openInventory(inventory);
    }
    boolean isMenu(Inventory inventory) { return inventory != null && inventory.getHolder() instanceof MagicMenu; }
    boolean menuClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof MagicMenu menu)) return false;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || !menu.owner.equals(player.getUniqueId())) return true;
        if (menu.developer && !player.hasPermission("teamlifebind.admin")) { player.closeInventory(); player.sendMessage(plugin.text(player, "command.no_permission")); return true; }
        if (event.getClickedInventory() != event.getView().getTopInventory() || event.getCurrentItem() == null
            || (event.getClick() != ClickType.LEFT && event.getClick() != ClickType.RIGHT)) return true;
        String action = action(event.getCurrentItem());
        if ("close".equals(action)) player.closeInventory();
        else if (menu.developer && "categories".equals(action)) openDevCategories(player);
        else if (menu.developer && "teststop".equals(action)) stopTest(player, true);
        else if (menu.developer && action != null && action.startsWith("category:")) openDevCategory(player, action.substring(9));
        else if (menu.developer && action != null && action.startsWith("detail:")) openDevDetail(player, action.substring(7), menu.category);
        else if (menu.developer && action != null && action.startsWith("give:")) { String id = action.substring(5); SpellDefinition spell = SpellCatalogue.byId(id); giveOne(player, spell == null ? createCompanion(id, player) : createBook(spell, player)); }
        else if (menu.developer && action != null && action.startsWith("test:")) { String[] parts = action.split(":", 3); if (parts.length == 3 && startTest(player, parts[2], Integer.parseInt(parts[1]))) player.closeInventory(); }
        else if (menu.developer && "prev".equals(action)) openDev(player, menu.page - 1);
        else if (menu.developer && "next".equals(action)) openDev(player, menu.page + 1);
        else if (!menu.developer && action != null && action.startsWith("select:")) {
            if (state.learned(player.getUniqueId()).isEmpty()) { player.closeInventory(); return true; }
            select(player, Integer.parseInt(action.substring(7))); player.closeInventory();
        }
        return true;
    }
    private ItemStack actionItem(Material material, String name, String action) {
        ItemStack item = new ItemStack(material); ItemMeta meta = item.getItemMeta(); meta.setDisplayName(ChatColor.GOLD + name);
        meta.getPersistentDataContainer().set(ACTION, PersistentDataType.STRING, action); item.setItemMeta(meta); return item;
    }
    private static String action(ItemStack item) { return item == null || !item.hasItemMeta() ? null : item.getItemMeta().getPersistentDataContainer().get(ACTION, PersistentDataType.STRING); }
    List<String> completions(CommandSender sender, String[] args) {
        List<String> candidates = List.of();
        if (args.length == 2) candidates = sender.hasPermission("teamlifebind.admin") ? List.of("list", "select", "cast", "focus", "inspect", "forget", "give", "test", "teststop") : List.of("list", "select", "cast", "focus", "inspect");
        if (args.length == 3 && args[1].equalsIgnoreCase("select")) candidates = List.of("1", "2", "3");
        if (args.length == 3 && args[1].equalsIgnoreCase("inspect")) candidates = SpellCatalogue.all().stream().map(SpellDefinition::id).toList();
        if (args.length == 3 && (args[1].equalsIgnoreCase("give") || args[1].equalsIgnoreCase("test")) && sender.hasPermission("teamlifebind.admin")) {
            candidates = new ArrayList<>(SpellCatalogue.all().stream().map(SpellDefinition::id).toList()); candidates.addAll(COMPANIONS);
        }
        if (args.length == 4 && args[1].equalsIgnoreCase("test") && sender.hasPermission("teamlifebind.admin")) candidates = List.of("1", "2", "3");
        String token = args[args.length - 1].toLowerCase(Locale.ROOT); return candidates.stream().filter(value -> value.startsWith(token)).toList();
    }
    void command(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) { sender.sendMessage(plugin.text(sender, "command.player_only")); return; }
        String action = args.length < 2 ? "list" : args[1].toLowerCase(Locale.ROOT);
        switch (action) {
            case "list" -> {
                var snapshot = state.snapshot(player.getUniqueId(), plugin.utilityTick()); player.sendMessage(plugin.text(player, "magic.list.header", snapshot.mana(), snapshot.maxMana()));
                for (int i = 0; i < snapshot.learned().size(); i++) { SpellDefinition spell = SpellCatalogue.byId(snapshot.learned().get(i)); player.sendMessage((i + 1) + ". " + plugin.text(player, "magic.spell.name", spell.zhName(), spell.enName())); }
                if (snapshot.learned().isEmpty() && plugin.directSurvival()) player.sendMessage(plugin.text(player, "magic.sur.explore"));
            }
            case "inspect" -> {
                if (args.length != 3) { player.sendMessage(plugin.text(player, "magic.command.usage")); return; }
                SpellDefinition spell = SpellCatalogue.byId(args[2]);
                if (spell == null) { player.sendMessage(plugin.text(player, "magic.reason.UNKNOWN_SPELL")); return; }
                SpellBookText.reference(spell, (key, values) -> plugin.text(player, key, values)).forEach(player::sendMessage);
            }
            case "select" -> { try { select(player, Integer.parseInt(args[2]) - 1); } catch (NumberFormatException | ArrayIndexOutOfBoundsException invalid) { player.sendMessage(plugin.text(player, "magic.command.usage")); } }
            case "cast" -> cast(player);
            case "focus" -> recoverFocus(player);
            case "test" -> {
                try { if (args.length < 3 || args.length > 4) throw new IllegalArgumentException(); startTest(player, args[2], args.length == 4 ? Integer.parseInt(args[3]) - 1 : state.snapshot(player.getUniqueId(), plugin.utilityTick()).selectedSlot()); }
                catch (IllegalArgumentException invalid) { message(player, "magic.dev.test.help"); }
            }
            case "teststop" -> stopTest(player, true);
            case "forget" -> {
                if (!player.hasPermission("teamlifebind.admin")) { player.sendMessage(plugin.text(player, "magic.command.forget_admin")); return; }
                stopTest(player, false);
                Runnable rollback = round ? null : state.rollbackPoint(player.getUniqueId());
                if (state.forget(player.getUniqueId(), state.snapshot(player.getUniqueId(), plugin.utilityTick()).selectedSlot())) {
                    if (!commit(player, rollback)) return;
                    interrupt(player); message(player, "magic.forgotten");
                }
                else message(player, "magic.no_spell");
            }
            case "give" -> {
                if (!player.hasPermission("teamlifebind.admin")) { player.sendMessage(plugin.text(player, "command.no_permission")); return; }
                if (args.length != 3) { player.sendMessage(plugin.text(player, "magic.command.usage")); return; }
                SpellDefinition spell = SpellCatalogue.byId(args[2]); ItemStack item = spell == null ? createCompanion(args[2], player) : createBook(spell, player);
                if (item == null) message(player, "magic.reason.UNKNOWN_SPELL"); else giveOne(player, item);
            }
            default -> player.sendMessage(plugin.text(player, "magic.command.usage"));
        }
    }

    boolean recoverFocus(Player player) {
        if (!allowed(player) || state.learned(player.getUniqueId()).isEmpty()) { message(player, "magic.no_spell"); return false; }
        if (java.util.Arrays.stream(player.getInventory().getContents()).anyMatch(item -> "arcane_grimoire".equals(kind(item)))) {
            message(player, "magic.focus.exists"); return false;
        }
        long now = plugin.utilityTick(); UUID id = player.getUniqueId();
        if (lastFocusRecovery.getOrDefault(id, -200L) + 200L > now || (lastFocusRecovery.size() >= MagicState.MAX_PLAYERS && !lastFocusRecovery.containsKey(id))) return false;
        lastFocusRecovery.put(id, now); give(player, createCompanion("arcane_grimoire", player)); message(player, "magic.focus.recovered"); return true;
    }

    void login(Player player) {
        refreshBooks(player);
        UUID id = player.getUniqueId(); long now = plugin.utilityTick();
        if (round) {
            SavedSession saved = roundPlayers.remove(id);
            if (saved != null) state.restorePlayer(id, elapsed(saved.data, Math.max(0, now - saved.tick)), now);
            return;
        }
        if (!profiles.open(id, now)) message(player, "magic.profile.unavailable");
    }
    private static MagicState.SavedPlayer elapsed(MagicState.SavedPlayer saved, long ticks) {
        Map<String, Long> cooldowns = new HashMap<>(); saved.cooldownRemaining().forEach((id, left) -> { long remaining = Math.max(0, left - ticks); if (remaining > 0) cooldowns.put(id, remaining); });
        return new MagicState.SavedPlayer(saved.learned(), saved.selectedSlot(), saved.mana(), saved.maxMana(), cooldowns);
    }
    private boolean saveExploration(Player player) {
        UUID id = player.getUniqueId();
        return !round && !testPlayers.containsKey(id) && profiles.save(id, plugin.utilityTick());
    }
    void disconnect(Player player) {
        stopTest(player, false);
        UUID id = player.getUniqueId();
        if (round) {
            if (roundPlayers.size() < MagicState.MAX_PLAYERS || roundPlayers.containsKey(id))
                roundPlayers.put(id, new SavedSession(state.exportPlayer(id, plugin.utilityTick()), plugin.utilityTick()));
        } else {
            profiles.saveAndRelease(id, plugin.utilityTick(), survivalSession);
        }
        cancel(id); lastUse.remove(id); lastCastKey.remove(id); lastFocusRecovery.remove(id); state.remove(id);
    }
    void close() {
        for (Player player : Bukkit.getOnlinePlayers()) disconnect(player);
        runtime.clear(); pending.clear(); profiles.clearSession();
    }
    private record Pending(MagicState.CastToken token, World world, org.bukkit.util.Vector position) { }
    private record SavedSession(MagicState.SavedPlayer data, long tick) { }
    private static final class MagicMenu implements InventoryHolder {
        final UUID owner; final boolean developer; final int page; final String category; Inventory inventory;
        MagicMenu(UUID owner, boolean developer, int page) { this(owner, developer, page, null); }
        MagicMenu(UUID owner, boolean developer, int page, String category) { this.owner = owner; this.developer = developer; this.page = page; this.category = category; }
        @Override public Inventory getInventory() { return inventory; }
    }
}

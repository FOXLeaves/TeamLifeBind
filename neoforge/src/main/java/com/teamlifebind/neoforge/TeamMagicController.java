package com.teamlifebind.neoforge;

import com.teamlifebind.arena.ArenaDimensions;
import com.teamlifebind.common.MagicHitFeedback;
import com.teamlifebind.common.MagicLootRules;
import com.teamlifebind.common.MagicSound;
import com.teamlifebind.common.PlayMode;
import com.teamlifebind.common.MagicState;
import com.teamlifebind.common.MagicChannelProgress;
import com.teamlifebind.common.MagicProfileStore;
import net.minecraft.world.level.storage.LevelResource;
import com.teamlifebind.common.SpellCatalogue;
import com.teamlifebind.common.SpellDefinition;
import com.teamlifebind.common.SpellBookText;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.RandomizableContainer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.CustomModelData;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.storage.loot.LootTable;

/** Knowledge and payment live on the server. Books only name immutable catalogue entries. */
public final class TeamMagicController {
    public static final String SPELL_ID = "tlb_spell";
    private final TeamLifeBindNeoForgeManager host;
    private final MagicState state = new MagicState();
    private final TeamMagicRuntime runtime = new TeamMagicRuntime(this);
    private final Map<UUID, Pending> pending = new HashMap<>();
    private static final class Inputs {
        long castTick = -1, selectTick = -1;
        boolean selectionDirty;
    }
    private final Map<UUID, Inputs> inputs = new HashMap<>();
    private final Map<UUID, Long> lastUse = new HashMap<>();
    private final Map<UUID, Long> lastFocusRecovery = new HashMap<>();
    private final Map<RandomizableContainer, NaturalCapture> natural = new java.util.WeakHashMap<>();
    private final java.util.random.RandomGenerator random = new java.util.Random();
    private MagicProfileStore profiles;
    private MinecraftServer loadedServer;
    private boolean matchSession;
    private boolean survivalSession;
    private final Map<UUID, DeveloperTest> developerTests = new HashMap<>();
    private static final String TEST_CARRIER = "tlb_magic_test_carrier";

    public TeamMagicController(TeamLifeBindNeoForgeManager host) { this.host = host; }
    public MagicState state() { return state; }
    public int activeEffectCount() { return runtime.effectCount(); }
    public boolean allowed(ServerPlayer player) { return host.magicUserAllowed(player); }
    public boolean pvpAllowed(ServerPlayer caster, ServerPlayer target) { return host.magicCombatAllowed(caster) && host.magicCombatAllowed(target) && allowed(target) && !host.shouldCancelFriendlyFire(caster, target); }
    public boolean holdsFocus(ServerPlayer player) {
        ItemStack held = player.getMainHandItem();
        if (!(held.getItem() instanceof TeamMagicItem magic) || magic.kind() != TeamMagicItem.Kind.GRIMOIRE) return false;
        CompoundTag tag = held.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        if (tag.getBoolean("tlb_magic_preview").orElse(false)) return false;
        String carrier = tag.getString(TEST_CARRIER).orElse("");
        DeveloperTest test = developerTests.get(player.getUUID());
        return carrier.isEmpty() || test != null && carrier.equals(test.carrier.toString());
    }
    void recordAttack(ServerPlayer caster, LivingEntity target) { host.recordCampaignAttack(caster, target); }
    void interrupt(ServerPlayer player) { interrupt(player, "magic.cast.interrupted"); }
    private boolean interrupt(ServerPlayer player, String feedback) {
        UUID id = player.getUUID();
        runtime.cancelPreparing(id);
        runtime.releaseCast(id);
        boolean interrupted = pending.remove(id) != null;
        state.cancel(id);
        interrupted |= runtime.cancelChannel(id);
        if (interrupted) {
            if (feedback != null) message(player, feedback);
            sync(player);
        }
        return interrupted;
    }
    public void interruptCasting(ServerPlayer player) { interrupt(player); }
    void channelMoved(ServerPlayer player, SpellDefinition spell) {
        message(player, "magic.channel.moved", local(player, "magic.spell.name", spell.zhName(), spell.enName()));
        sync(player);
    }

    boolean payChannel(ServerPlayer player, SpellDefinition spell) {
        long tick = host.magicTick();
        int cost = MagicChannelProgress.cost(spell);
        boolean paid = state.spendMana(player.getUUID(), cost, tick);
        if (!paid) {
            int missing = cost - state.mana(player.getUUID(), tick);
            if (missing > 0) message(player, "magic.channel.low",
                local(player, "magic.spell.name", spell.zhName(), spell.enName()), missing);
            else message(player, "magic.cast.interrupted");
        }
        sync(player);
        return paid;
    }
    void drainMana(ServerPlayer caster, ServerPlayer victim, int amount) { int removed = state.drainMana(victim.getUUID(), amount, host.magicTick()); state.restoreMana(caster.getUUID(), removed, host.magicTick()); sync(victim); sync(caster); }
    void accelerate(ServerPlayer caster, int ticks) { state.accelerateCooldowns(caster.getUUID(), ticks, host.magicTick()); }

    private boolean testAdministrator(ServerPlayer player) { return player != null && player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER); }
    public boolean developerTesting(UUID player) { return developerTests.containsKey(player); }

    /** A developer profile is temporary and never enters the exploration save file. */
    public boolean testSpell(ServerPlayer player, String id, int requestedSlot) {
        if (!testAdministrator(player) || !allowed(player)) { message(player, "magic.dev.test.denied"); return false; }
        SpellDefinition spell = SpellCatalogue.byId(id);
        if (spell == null || requestedSlot < 0 || requestedSlot >= MagicState.MAX_LEARNED) return false;
        restoreExploration(player);
        long now = host.magicTick();
        MagicState.SavedPlayer current = state.exportPlayer(player.getUUID(), now);
        if (requestedSlot > current.learned().size()) { message(player, "magic.dev.test.slot_unavailable", requestedSlot + 1); return false; }
        DeveloperTest test = developerTests.get(player.getUUID());
        if (test == null) {
            if (developerTests.size() >= MagicState.MAX_PLAYERS) { message(player, "magic.reason.LIMIT_REACHED"); return false; }
            // Persist the normal profile before temporary 300/300 state can replace it.
            if (!matchSession && !remember(player.getUUID())) {
                message(player, "magic.profile.unavailable");
                return false;
            }
            test = new DeveloperTest(current, now, System.currentTimeMillis(), UUID.randomUUID());
            developerTests.put(player.getUUID(), test);

        }
        List<String> learned = new ArrayList<>(current.learned());
        int existing = learned.indexOf(spell.id());
        if (requestedSlot == learned.size()) {
            if (existing >= 0) requestedSlot = existing;
            else learned.add(spell.id());
        } else if (existing >= 0 && existing != requestedSlot) {
            String displaced = learned.get(requestedSlot); learned.set(requestedSlot, spell.id()); learned.set(existing, displaced);
        } else learned.set(requestedSlot, spell.id());
        cancel(player.getUUID()); state.remove(player.getUUID());
        boolean restored = state.restorePlayer(player.getUUID(), new MagicState.SavedPlayer(learned, requestedSlot, MagicState.MAX_MANA, MagicState.MAX_MANA, Map.of()), now);
        if (!restored) { stopDeveloperTest(player, false); message(player, "magic.reason.LIMIT_REACHED"); return false; }
        inputs.remove(player.getUUID()); lastUse.remove(player.getUUID());
        sync(player); message(player, "magic.dev.test.started", local(player, "magic.spell.name", spell.zhName(), spell.enName()), requestedSlot + 1);
        return true;
    }
    public boolean stopDeveloperTest(ServerPlayer player) { return stopDeveloperTest(player, true); }
    private boolean stopDeveloperTest(ServerPlayer player, boolean feedback) {
        if (player == null) return false;
        return stopDeveloperTest(player.getUUID(), player, feedback);
    }
    private boolean stopDeveloperTest(UUID playerId, ServerPlayer player, boolean feedback) {
        DeveloperTest test = developerTests.remove(playerId);
        if (test == null) { if (feedback) message(player, "magic.dev.test.none"); return false; }
        long now = host.magicTick();
        long elapsed = Math.max(Math.max(0, now - test.started), Math.max(0, System.currentTimeMillis() - test.wallTime) / 50);
        Map<String, Long> remaining = new HashMap<>();
        test.original.cooldownRemaining().forEach((id, ticks) -> remaining.put(id, Math.max(0, ticks - elapsed)));
        cancel(playerId); state.remove(playerId);
        state.restorePlayer(playerId, new MagicState.SavedPlayer(test.original.learned(), test.original.selectedSlot(), test.original.mana(), test.original.maxMana(), remaining), now);
        if (player != null) for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
            ItemStack item = player.getInventory().getItem(slot);
            if (item.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getString(TEST_CARRIER).orElse("").equals(test.carrier.toString())) player.getInventory().setItem(slot, ItemStack.EMPTY);
        }
        inputs.remove(playerId); lastUse.remove(playerId);
        if (player != null) { sync(player); if (feedback) message(player, "magic.dev.test.stopped"); }
        return true;
    }
    private void stopAllDeveloperTests(MinecraftServer server) {
        for (UUID id : List.copyOf(developerTests.keySet())) {
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            stopDeveloperTest(id, player, false);
        }
    }

    public ItemStack createBook(SpellDefinition spell, ServerPlayer viewer) {
        if (spell == null) return ItemStack.EMPTY;
        ItemStack stack = new ItemStack(TeamLifeBindNeoForge.magicItem(TeamMagicItem.Kind.SPELL_BOOK));
        CompoundTag data = new CompoundTag(); data.putString(SPELL_ID, spell.id());
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
        refreshLore(stack, viewer); return stack;
    }
    public ItemStack createBook(String spellId, ServerPlayer viewer) { return createBook(SpellCatalogue.byId(spellId), viewer); }
    public ItemStack createCompanion(TeamMagicItem.Kind kind, ServerPlayer viewer) {
        if (kind == TeamMagicItem.Kind.SPELL_BOOK) return ItemStack.EMPTY;
        ItemStack stack = new ItemStack(TeamLifeBindNeoForge.magicItem(kind)); refreshLore(stack, viewer); return stack;
    }
    public static SpellDefinition spell(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !(stack.getItem() instanceof TeamMagicItem item) || item.kind() != TeamMagicItem.Kind.SPELL_BOOK) return null;
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return null;
        CompoundTag tag = data.copyTag();
        return tag.getBoolean("tlb_magic_preview").orElse(false) ? null : SpellCatalogue.byId(tag.getString(SPELL_ID).orElse(""));
    }
    public void refreshLore(ItemStack stack, ServerPlayer viewer) {
        if (stack == null || !(stack.getItem() instanceof TeamMagicItem item)) return;
        SpellDefinition spell = spell(stack);
        if (item.kind() == TeamMagicItem.Kind.SPELL_BOOK && spell != null) {
            stack.set(DataComponents.CUSTOM_MODEL_DATA, new CustomModelData(List.of((float) spell.tier()), List.of(), List.of(), List.of(TeamMagicRuntime.color(spell.school()))));
            stack.set(DataComponents.CUSTOM_NAME, Component.literal(local(viewer, "magic.book.name", spell.zhName(), spell.enName())));
            stack.set(DataComponents.LORE, bookLore(spell, viewer));
            return;
        }
        List<Component> lore = new ArrayList<>();
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(local(viewer, "item." + item.kind().id() + ".name")));
        for (String line : local(viewer, "item." + item.kind().id() + ".lore").split("\n")) lore.add(Component.literal(line));
        stack.set(DataComponents.LORE, new ItemLore(lore));
    }

    private ItemLore bookLore(SpellDefinition spell, ServerPlayer viewer) {
        return new ItemLore(SpellBookText.lore(spell, (key, args) -> local(viewer, key, args)).stream()
            .<Component>map(line -> Component.literal(line.text()).withColor(switch (line.tone()) {
                case STATS -> 0xE4D4A8;
                case DETAIL -> 0xC2CBD4;
                case RITUAL -> 0xEAC47B;
                case INSTRUCTION -> 0x99D9E7;
            }).withStyle(style -> style.withItalic(false))).toList());
    }

    void refreshBooks(ServerPlayer viewer) {
        var inventory = viewer.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            ItemStack stack = inventory.getItem(slot);
            SpellDefinition spell = spell(stack);
            if (spell != null) stack.set(DataComponents.LORE, bookLore(spell, viewer));
        }
    }

    public boolean inspect(ServerPlayer viewer, String id) {
        SpellDefinition spell = SpellCatalogue.byId(id);
        if (spell == null) {
            viewer.sendSystemMessage(Component.literal(local(viewer, "magic.reason.UNKNOWN_SPELL")));
            return false;
        }
        for (String line : SpellBookText.reference(spell, (key, args) -> local(viewer, key, args))) {
            viewer.sendSystemMessage(Component.literal(line));
        }
        return true;
    }

    private String local(ServerPlayer viewer, String key, Object... args) { return viewer == null ? host.text(key, args) : host.text(viewer, key, args); }
    private void message(ServerPlayer player, String key, Object... args) { player.sendSystemMessage(Component.literal(host.campaignOverlay(player, local(player, key, args))), true); }

    void showRitualTotal(ServerPlayer player, SpellDefinition spell, MagicHitFeedback.RitualTotal total) {
        player.sendSystemMessage(Component.literal(total.format(spell, (key, args) -> local(player, key, args))).withColor(0xFFE09B));
    }

    void showHit(ServerPlayer player, MagicHitFeedback.Report<ServerLevel> hit) {
        SpellDefinition spell = hit.spell();
        String name = spell == null ? local(player, "magic.hit.mixed") : local(player, "magic.spell.name", spell.zhName(), spell.enName());
        if (spell != null && hit.stageIndex() != MagicHitFeedback.NO_STAGE)
            name = local(player, "magic.ritual.hit", name, hit.stageNumber(), spell.mechanics().size());
        var line = Component.literal(name).withColor(spell == null ? 0xFFFFFF : TeamMagicRuntime.color(spell.school()));
        for (var reaction : hit.reactions()) line.append(Component.literal("  ·  " + local(player, reaction.labelKey)).withColor(0xDAB4FF));
        if (hit.health() > 0) line.append(Component.literal("  ·  " + local(player, "magic.hit.health_hearts", MagicHitFeedback.hearts(hit.health()))).withColor(0xFF9787));
        if (hit.absorption() > 0) line.append(Component.literal("  ·  " + local(player, "magic.hit.shield_hearts", MagicHitFeedback.hearts(hit.absorption()))).withColor(0xFFE09B));
        if (hit.singleTarget() != null && hit.level().getEntity(hit.singleTarget()) instanceof LivingEntity target) {
            Component label = target.getCustomName() == null ? target.getName()
                : Component.literal(MagicHitFeedback.shortName(target.getCustomName().getString()));
            line.append(Component.literal("  ·  ").append(label).withColor(0xE3E7EA));
        }
        if (hit.targets() > 1) line.append(Component.literal("  ·  " + local(player, "magic.hit.targets", hit.targetCount())).withColor(0xE3E7EA));
        player.connection.send(new ClientboundSetActionBarTextPacket(line));
    }

    public boolean useItem(ServerPlayer player, ItemStack stack, TeamMagicItem.Kind kind) {
        if (stack == null || stack.isEmpty() || !(stack.getItem() instanceof TeamMagicItem item) || item.kind() != kind) return false;
        CustomData itemData = stack.get(DataComponents.CUSTOM_DATA);
        if (itemData != null && itemData.copyTag().getBoolean("tlb_magic_preview").orElse(false)) return false;
        if (!allowed(player)) { message(player, "magic.unavailable"); return false; }
        if (developerTesting(player.getUUID()) && kind != TeamMagicItem.Kind.GRIMOIRE) { message(player, "magic.dev.test.stop_first"); return false; }
        if (!restoreExploration(player)) { message(player, "magic.profile.unavailable"); return false; }
        UUID id = player.getUUID();
        long now = host.magicTick();
        if (lastUse.getOrDefault(id, -1L) == now) return false;
        if (lastUse.size() >= MagicState.MAX_PLAYERS && !lastUse.containsKey(id)) return false;
        lastUse.put(id, now);
        Runnable rollback = matchSession ? null : state.rollbackPoint(id);
        Runnable feedback;
        switch (kind) {
            case SPELL_BOOK -> {
                if (!player.isShiftKeyDown()) { message(player, "magic.book.learn"); return true; }
                SpellDefinition spell = spell(stack);
                MagicState.LearnResult result = state.learn(id, spell == null ? "" : spell.id());
                if (!result.accepted()) { message(player, "magic.reason." + result.reason().name()); sync(player); return false; }
                feedback = () -> message(player, "magic.learned", local(player, "magic.spell.name", spell.zhName(), spell.enName()));
            }
            case GRIMOIRE -> { message(player, "magic.controls.native"); sync(player); return true; }
            case MANA_POTION, GREATER_MANA_POTION -> {
                int restored = state.restoreMana(id, kind == TeamMagicItem.Kind.MANA_POTION ? 40 : 100, now);
                if (restored == 0) { message(player, "magic.mana.full", 0); sync(player); return false; }
                feedback = () -> message(player, "magic.mana.restored", restored);
            }
            case MANA_APPLE -> {
                if (!state.increaseMaxMana(id, now)) { message(player, "magic.mana.cap", state.maxMana(id)); sync(player); return false; }
                feedback = () -> message(player, "magic.mana.increased", state.maxMana(id));
            }
            case AMNESIA -> {
                if (!player.isShiftKeyDown()) { message(player, "magic.amnesia.confirm"); return true; }
                if (!state.forget(id, state.snapshot(id, now).selectedSlot())) { message(player, "magic.no_spell"); sync(player); return false; }
                feedback = () -> { interrupt(player, null); message(player, "magic.forgotten"); };
            }
            default -> { return false; }
        }
        if (!commit(player, rollback)) return false;
        stack.shrink(1);
        feedback.run();
        if (kind == TeamMagicItem.Kind.MANA_POTION || kind == TeamMagicItem.Kind.GREATER_MANA_POTION)
            WorldVfx.player(player, WorldVfxPayload.Kind.MANA, 1.4F);
        else if (kind == TeamMagicItem.Kind.MANA_APPLE) WorldVfx.player(player, WorldVfxPayload.Kind.MANA_GROWTH, 1.5F);
        else if (kind == TeamMagicItem.Kind.SPELL_BOOK) WorldVfx.player(player, WorldVfxPayload.Kind.SPELL_LEARN, 1.5F);
        sync(player);
        return true;
    }
    private boolean commit(ServerPlayer player, Runnable rollback) {
        if (rollback == null || remember(player.getUUID())) return true;
        rollback.run();
        message(player, "magic.profile.unavailable");
        sync(player);
        return false;
    }
    private void give(ServerPlayer player, ItemStack stack) { if (!stack.isEmpty() && !player.getInventory().add(stack)) player.drop(stack, false, net.minecraft.util.Prediction.SERVER_ONLY); }
    public boolean recoverFocus(ServerPlayer player) {
        if (developerTesting(player.getUUID())) { message(player, "magic.dev.test.stop_first"); return false; }
        restoreExploration(player);
        if (!allowed(player) || state.learned(player.getUUID()).isEmpty()) { message(player, "magic.no_spell"); return false; }
        if (player.getInventory().contains(stack -> stack.getItem() instanceof TeamMagicItem item && item.kind() == TeamMagicItem.Kind.GRIMOIRE)) { message(player, "magic.focus.exists"); return false; }
        long now = host.magicTick();
        if (lastFocusRecovery.getOrDefault(player.getUUID(), -200L) + 200L > now || lastFocusRecovery.size() >= MagicState.MAX_PLAYERS && !lastFocusRecovery.containsKey(player.getUUID())) return false;
        lastFocusRecovery.put(player.getUUID(), now); give(player, createCompanion(TeamMagicItem.Kind.GRIMOIRE, player)); message(player, "magic.focus.recovered"); return true;
    }

    public boolean forgetSelected(ServerPlayer player) {
        if (!player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER)) return false;
        stopDeveloperTest(player, false);
        if (!restoreExploration(player)) { message(player, "magic.profile.unavailable"); return false; }
        Runnable rollback = matchSession ? null : state.rollbackPoint(player.getUUID());
        boolean forgotten = state.forget(player.getUUID(), state.snapshot(player.getUUID(), host.magicTick()).selectedSlot());
        if (forgotten) {
            if (!commit(player, rollback)) return false;
            interrupt(player, null);
            message(player, "magic.forgotten");
        }
        else message(player, "magic.no_spell");
        sync(player); return forgotten;
    }

    public void acceptInput(ServerPlayer player, MagicInputPayload input) {
        if (developerTesting(player.getUUID()) && !testAdministrator(player)) stopDeveloperTest(player, false);
        if (input.action() == MagicInputPayload.CANCEL) { interrupt(player); return; }
        if (input.slot() < 0 || input.slot() >= MagicState.MAX_LEARNED || input.action() < MagicInputPayload.SELECT || input.action() > MagicInputPayload.CAST) return;
        long now = host.magicTick();
        UUID id = player.getUUID();
        if (inputs.size() >= MagicState.MAX_PLAYERS && !inputs.containsKey(id)) return;
        Inputs frame = inputs.computeIfAbsent(id, ignored -> new Inputs());
        boolean casting = input.action() == MagicInputPayload.CAST;
        if (casting) {
            if (frame.castTick == now) return;
            frame.castTick = now;
        }
        if (!allowed(player)) { cancel(id); message(player, "magic.unavailable"); return; }
        if (!restoreExploration(player)) { message(player, "magic.profile.unavailable"); return; }
        // A rejected cast must not change the displayed spell under a running chant.
        if (casting && pending.containsKey(id)) { message(player, "magic.reason.ALREADY_CASTING"); sync(player); return; }
        int previous = state.snapshot(id, now).selectedSlot();
        if (!state.selectSlot(id, input.slot())) { message(player, "magic.no_spell"); sync(player); return; }
        if (!casting) {
            if (previous == input.slot()) return;
            // Apply every valid change in order. Bound replies when packets arrive together.
            boolean replied = interrupt(player, "magic.cast.switched");
            if (!replied && frame.selectTick == now) frame.selectionDirty = true;
            else if (!replied) sync(player);
            frame.selectTick = now;
            return;
        }
        SpellDefinition spell = SpellCatalogue.byId(state.selected(id));
        if (spell == null) { message(player, "magic.no_spell"); return; }
        if (!runtime.reserveCast(id, spell)) { message(player, "magic.reason.LIMIT_REACHED"); return; }
        MagicState.CastResult result = state.beginCast(id, spell.id(), now, allowed(player));
        if (!result.accepted()) {
            runtime.releaseCast(id);
            if (result.reason() == MagicState.Reason.NO_MANA) {
                if (state.maxMana(id) < spell.manaCost()) message(player, "magic.mana.capacity_needed", spell.manaCost());
                else message(player, "magic.mana.missing", spell.manaCost() - state.mana(id, now));
            } else if (result.reason() == MagicState.Reason.COOLDOWN) {
                message(player, "magic.cooldown.remaining", state.cooldownRemaining(id, spell.id(), now) / 20.0);
            } else message(player, "magic.reason." + result.reason().name());
            sync(player);
            return;
        }
        pending.put(id, new Pending(result.token(), player.level(), player.position()));
        sync(player);
    }
    public void tick(MinecraftServer server) {
        if (loadedServer != server) load(server);
        long now = host.magicTick();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (developerTesting(player.getUUID())) {
                if (!testAdministrator(player) || !allowed(player)) stopDeveloperTest(player, false);
                else { state.restoreMana(player.getUUID(), MagicState.MAX_MANA, now); state.accelerateCooldowns(player.getUUID(), 120000, now); }
            }
        }
        runtime.tick(server, now);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            Pending cast = pending.get(player.getUUID());
            if (cast != null) {
                if (!allowed(player) || player.level() != cast.level) cancel(player.getUUID());
                else if (player.position().distanceToSqr(cast.position) > 9) {
                    interrupt(player, "magic.cast.moved");
                }
                else if (now >= cast.token.readyAt()) {
                    MagicState.CastResult result = state.completeCast(player.getUUID(), cast.token, now);
                    pending.remove(player.getUUID());
                    if (!result.accepted()) runtime.releaseCast(player.getUUID());
                    else if (!runtime.launchReserved(player, result.spell())) {
                        runtime.releaseCast(player.getUUID());
                        message(player, "magic.reason.LIMIT_REACHED");
                    } else {
                        message(player, "magic.cast.released", local(player, "magic.spell.name", result.spell().zhName(), result.spell().enName()));
                    }
                    sync(player);
                } else {
                    var spell = SpellCatalogue.byId(cast.token.spellId());
                    if (spell != null && spell.superTier() && cast.token.readyAt() - now == MagicSound.RITUAL_CHARGE_LEAD_TICKS)
                        runtime.chargeRitual(player);
                    if (now % 2 == 0) runtime.previewCast(player, spell, (int) Math.max(0, now - cast.token.startedAt()));
                }
            }
            if (!allowed(player)) cancel(player.getUUID());
            state.tick(player.getUUID(), now);
            Inputs frame = inputs.get(player.getUUID());
            if ((frame != null && frame.selectionDirty)
                    || (now % 10 == 0 && (!state.learned(player.getUUID()).isEmpty() || holdsFocus(player)))) sync(player);
        }
    }
    public void sync(ServerPlayer player) {
        Inputs frame = inputs.get(player.getUUID());
        if (frame != null) frame.selectionDirty = false;
        restoreExploration(player);
        MagicState.Snapshot snapshot = state.snapshot(player.getUUID(), host.magicTick());
        List<Integer> cooldowns = snapshot.learned().stream().map(id -> (int) Math.min(12000, state.cooldownRemaining(player.getUUID(), id, host.magicTick()))).toList();
        TeamMagicNetwork.sendSync(player, new MagicSyncPayload(snapshot.mana(), snapshot.maxMana(), snapshot.selectedSlot(), (int) Math.min(12000, snapshot.castRemainingTicks()), snapshot.learned(), cooldowns));
    }
    public void cancel(UUID player) { pending.remove(player); state.cancel(player); runtime.cancel(player); }
    /** A new connection never resumes a temporary developer profile or its generated focus. */
    public void login(ServerPlayer player) {
        stopDeveloperTest(player, false);
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
            ItemStack item = player.getInventory().getItem(slot);
            if (item.getItem() instanceof TeamMagicItem magic && magic.kind() == TeamMagicItem.Kind.GRIMOIRE
                && !item.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getString(TEST_CARRIER).orElse("").isEmpty()) {
                player.getInventory().setItem(slot, ItemStack.EMPTY);
            }
        }
        refreshBooks(player);
        if (!restoreExploration(player)) message(player, "magic.profile.unavailable");
        sync(player);
    }
    public void disconnect(UUID player) {
        stopDeveloperTest(player, loadedServer == null ? null : loadedServer.getPlayerList().getPlayer(player), false);
        cancel(player); inputs.remove(player); lastUse.remove(player); lastFocusRecovery.remove(player);
        if (!matchSession) {
            if (profiles != null) profiles.saveAndRelease(player, host.magicTick(), survivalSession);
            state.remove(player);
        }
    }
    public void clearSession() {
        if (loadedServer != null) stopAllDeveloperTests(loadedServer);
        pending.clear(); inputs.clear(); lastUse.clear(); lastFocusRecovery.clear();
        natural.clear(); runtime.clear(); state.clearSession();
        if (profiles != null) profiles.clearSession();
    }
    public void giveStarter(ServerPlayer player) { give(player, createBook(MagicLootRules.pickStarter(random), player)); }
    public ItemStack airdropBook() { return createBook(MagicLootRules.pickAirdrop(random), null); }
    private boolean survivalLoot(ServerLevel level) {
        return host.playMode() == PlayMode.SUR && host.survivalDimension(level.dimension());
    }

    public void captureNatural(RandomizableContainer source, ResourceKey<LootTable> table) {
        if (!(source instanceof BlockEntity block) || !(block.getLevel() instanceof ServerLevel level)
                || !(ArenaDimensions.BATTLE.contains(level.dimension()) || survivalLoot(level))) return;
        NaturalCapture capture = natural.get(source);
        if (capture != null) { capture.depth++; return; }
        if (table != null && natural.size() < 128) natural.put(source, new NaturalCapture(table));
    }
    public void finishNatural(RandomizableContainer source, net.minecraft.world.entity.player.Player opener) {
        NaturalCapture capture = natural.get(source);
        if (capture == null || --capture.depth > 0) return;
        natural.remove(source);
        if (source.getLootTable() == null) injectNatural(source, opener, capture.table);
    }
    public void injectNatural(RandomizableContainer source, net.minecraft.world.entity.player.Player opener, ResourceKey<LootTable> original) {
        if (original == null || !original.identifier().getNamespace().equals("minecraft") || !original.identifier().getPath().startsWith("chests/")
                || !(source instanceof Container container) || !(source instanceof BlockEntity block) || !(block.getLevel() instanceof ServerLevel level)) return;
        boolean battle = ArenaDimensions.BATTLE.contains(level.dimension());
        boolean survival = survivalLoot(level);
        if (!battle && !survival) return;
        ServerPlayer viewer = opener instanceof ServerPlayer player ? player : null;
        if (survival && MagicLootRules.isSurvivalTreasure(original.identifier().getPath())) {
            insertNatural(container, block, createBook(MagicLootRules.pickSurvivalTreasure(random), viewer));
            ItemStack apples = createCompanion(TeamMagicItem.Kind.MANA_APPLE, viewer);
            apples.setCount(MagicLootRules.SURVIVAL_TREASURE_APPLES);
            insertNatural(container, block, apples);
            return;
        }
        SpellDefinition selected = MagicLootRules.pickNatural(random);
        if (selected != null) insertNatural(container, block, createBook(selected, viewer));
        int roll = random.nextInt(10000);
        TeamMagicItem.Kind companion = roll < 1600 ? TeamMagicItem.Kind.MANA_POTION : roll < 2100 ? TeamMagicItem.Kind.GREATER_MANA_POTION : roll < 2500 ? TeamMagicItem.Kind.MANA_APPLE : roll < 2530 ? TeamMagicItem.Kind.AMNESIA : null;
        if (companion != null) insertNatural(container, block, createCompanion(companion, viewer));
        if (battle && random.nextInt(5) == 0) insertNatural(container, block, com.teamlifebind.gear.GunModuleItem.randomPart(random));
    }
    private void insertNatural(Container container, BlockEntity block, ItemStack stack) { for (int slot = 0; slot < container.getContainerSize(); slot++) if (container.getItem(slot).isEmpty()) { container.setItem(slot, stack); block.setChanged(); return; } }
    public List<ItemStack> airdropLoot() {
        List<ItemStack> loot = new ArrayList<>(); loot.add(airdropBook());
        loot.add(createCompanion(random.nextBoolean() ? TeamMagicItem.Kind.MANA_POTION : TeamMagicItem.Kind.GREATER_MANA_POTION, null));
        if (random.nextInt(4) == 0) { ItemStack apple = createCompanion(TeamMagicItem.Kind.MANA_APPLE, null); apple.setCount(1 + random.nextInt(3)); loot.add(apple); }
        if (random.nextInt(20) == 0) loot.add(createCompanion(TeamMagicItem.Kind.AMNESIA, null));
        return List.copyOf(loot);
    }
    public void load(MinecraftServer server) {
        if (loadedServer == server) return;
        if (loadedServer != null) shutdown(loadedServer);
        loadedServer = server;
        profiles = new MagicProfileStore(server.getWorldPath(LevelResource.ROOT), state, TeamLifeBindNeoForge.LOGGER::warn);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) restoreExploration(player);
    }
    public void beginMatch(MinecraftServer server) {
        survivalSession = false;
        load(server);
        stopAllDeveloperTests(server);
        if (!matchSession) for (ServerPlayer player : server.getPlayerList().getPlayers()) remember(player.getUUID());
        clearSession(); matchSession = true;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) sync(player);
    }
    public void endMatch(MinecraftServer server) {
        if (survivalSession) {
            stopAllDeveloperTests(server);
            for (ServerPlayer player : server.getPlayerList().getPlayers()) remember(player.getUUID());
        }
        survivalSession = false;
        clearSession(); matchSession = false;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) { restoreExploration(player); sync(player); }
    }
    public void shutdown(MinecraftServer server) {
        stopAllDeveloperTests(server);
        if (!matchSession) for (ServerPlayer player : server.getPlayerList().getPlayers()) remember(player.getUUID());
        clearSession(); matchSession = false; survivalSession = false; loadedServer = null; profiles = null;
    }
    public void beginSurvival(MinecraftServer server) {
        load(server);
        stopAllDeveloperTests(server);
        matchSession = false;
        profiles.clearReconnects();
        survivalSession = true;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) sync(player);
    }
    private boolean remember(UUID id) {
        return !matchSession && !developerTesting(id) && profiles != null && profiles.save(id, host.magicTick());
    }
    private boolean restoreExploration(ServerPlayer player) {
        return matchSession || profiles != null && profiles.open(player.getUUID(), host.magicTick());
    }
    private record DeveloperTest(MagicState.SavedPlayer original, long started, long wallTime, UUID carrier) { }
    private record Pending(MagicState.CastToken token, ServerLevel level, net.minecraft.world.phys.Vec3 position) { }
    private static final class NaturalCapture { final ResourceKey<LootTable> table; int depth = 1; NaturalCapture(ResourceKey<LootTable> table) { this.table = table; } }
}

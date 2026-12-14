package com.teamlifebind.clientui;

import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;

/** Runs in ArchiveSelectorFixture, exercising the host and client of two consecutive local rounds. */
final class IntegratedArenaProbe {
    private static final ResourceKey<Level> ARENA = dimension("battle_overworld");
    private static final ResourceKey<Level> LOBBY = dimension("lobby_overworld");

    private int languagePhase;
    private CompletableFuture<Void> languageReload;
    private int phase;
    private int ticks;
    private CompletableFuture<BlockPos> action;
    private BlockPos marker;
    private ClientLevel firstScene;

    boolean tick(Minecraft client) {
        var server = client.getSingleplayerServer();
        if (++ticks > 1800) throw new IllegalStateException("Integrated arena timeout at stage " + phase + ", language stage " + languagePhase);
        if (!checkGameLanguage(client)) return false;
        if (action != null) {
            if (!action.isDone()) return false;
            marker = action.join();
            action = null;
        }
        switch (phase) {
            case 0 -> {
                if (client.gui.screen() != null || ticks < 15) return false;
                action = server.submit(() -> {
                    if (!server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                        .toAbsolutePath().normalize().getFileName().toString().equals("ArchiveSelectorFixture")) throw new IllegalStateException("Unexpected local save");
                    var commands = server.getCommands();
                    var source = server.createCommandSourceStack();
                    commands.performPrefixedCommand(source, "difficulty normal");
                    commands.performPrefixedCommand(source, "tlb stop");
                    commands.performPrefixedCommand(source, "tlb mode pve");
                    commands.performPrefixedCommand(source, "tlb start");
                    var player = server.getPlayerList().getPlayers().getFirst();
                    if (!player.level().dimension().equals(ARENA)) throw new IllegalStateException("First local round did not enter the arena");
                    BlockPos pos = player.blockPosition().above(2);
                    player.level().setBlockAndUpdate(pos, Blocks.DIAMOND_BLOCK.defaultBlockState());
                    return pos;
                });
            }
            case 1 -> {
                if (!client.level.dimension().equals(ARENA) || !client.level.getBlockState(marker).is(Blocks.DIAMOND_BLOCK)) return false;
                firstScene = client.level;
                action = server.submit(() -> {
                    server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "tlb stop");
                    return marker;
                });
            }
            case 2 -> {
                if (!client.level.dimension().equals(LOBBY)) return false;
                action = server.submit(() -> {
                    server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "tlb start");
                    var next = server.getLevel(ARENA);
                    var player = server.getPlayerList().getPlayers().getFirst();
                    if (next == null || player.level() != next || next.getBlockState(marker).is(Blocks.DIAMOND_BLOCK))
                        throw new IllegalStateException("Second local round did not clear the previous marker");
                    return marker;
                });
            }
            case 3 -> {
                if (!client.level.dimension().equals(ARENA) || client.gui.screen() != null) return false;
                if (client.level == firstScene) throw new IllegalStateException("Re-entry reused the previous client level");
                return true;
            }
            default -> throw new IllegalStateException("Unexpected arena stage " + phase);
        }
        phase++;
        return false;
    }

    private boolean checkGameLanguage(Minecraft client) {
        switch (languagePhase) {
            case 0 -> {
                if (client.gui.screen() != null) return false;
                requireBackLabel("返回 / ESC");
                setGameLanguage(client, "fr_fr");
            }
            case 1 -> {
                if (!languageReload.isDone()) return false;
                languageReload.join();
                requireBackLabel("BACK / ESC");
                setGameLanguage(client, "zh_cn");
            }
            case 2 -> {
                if (!languageReload.isDone()) return false;
                languageReload.join();
                requireBackLabel("返回 / ESC");
            }
            default -> { return true; }
        }
        languagePhase++;
        return false;
    }

    private void setGameLanguage(Minecraft client, String language) {
        client.options.languageCode = language;
        client.getLanguageManager().setSelected(language);
        client.options.broadcastOptions();
        languageReload = client.reloadResourcePacks();
    }

    private static void requireBackLabel(String expected) {
        String actual = ArchiveTheme.tr("control.back");
        if (!expected.equals(actual)) throw new IllegalStateException("Unexpected localized UI label: " + actual);
    }

    private static ResourceKey<Level> dimension(String name) {
        return ResourceKey.create(Registries.DIMENSION, Identifier.fromNamespaceAndPath("teamlifebind", name));
    }
}

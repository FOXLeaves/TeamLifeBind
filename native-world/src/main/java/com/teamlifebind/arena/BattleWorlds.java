package com.teamlifebind.arena;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.storage.DerivedLevelData;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.LevelStorageSource.LevelStorageAccess;
import org.slf4j.Logger;

/** A round gets three new levels while players and packets keep the registered dimension keys. */
public final class BattleWorlds {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String STORAGE_DIRECTORY = "teamlifebind-arenas";
    private final List<Retired> retired = new ArrayList<>();
    private Scratch activeStorage;

    public boolean replace(MinecraftServer server, Map<ResourceKey<Level>, ServerLevel> live, Executor executor,
                           Map<ResourceKey<Level>, LevelStem> definitions, long seed, Runnable invalidateLevels,
                           Consumer<ServerLevel> onUnload, Consumer<ServerLevel> onLoad) {
        List<ServerLevel> previous = new ArrayList<>();
        for (ResourceKey<Level> key : definitions.keySet()) {
            ServerLevel level = live.get(key);
            if (level == null || !level.players().isEmpty()) {
                LOGGER.warn("Cannot replace occupied or missing TLB arena {}", key.identifier());
                return false;
            }
            previous.add(level);
        }

        Scratch scratch = null;
        Map<ResourceKey<Level>, ServerLevel> next = new LinkedHashMap<>();
        try {
            scratch = openScratch(server);
            var worldData = server.getWorldData();
            for (var entry : definitions.entrySet()) {
                var key = entry.getKey();
                var levelData = new DerivedLevelData(worldData, worldData.overworldData());
                var level = new ServerLevel(server, executor, scratch.access(), levelData, key, entry.getValue(),
                    List.of(), false);
                next.put(key, level);
                level.getWorldBorder().setAbsoluteMaxSize(server.getAbsoluteMaxWorldSize());
                server.getPlayerList().addWorldborderListener(level);
            }
        } catch (IOException | RuntimeException error) {
            LOGGER.error("Could not create fresh TLB arena levels", error);
            closeLevels(new Retired(scratch, List.copyOf(next.values())));
            return false;
        }

        // Staging uses its own storage. Publish only after the whole dimension family exists.
        // Replace values for existing keys so iterators over the server level map stay valid.
        retired.add(new Retired(activeStorage, previous));
        activeStorage = scratch;
        live.putAll(next);
        invalidateLevels.run();
        for (ServerLevel old : previous) notify(onUnload, old);
        for (ServerLevel level : next.values()) notify(onLoad, level);
        return true;
    }

    /** World tick callbacks may have been using the old levels when a command started a round. */
    public void closeRetired() {
        if (retired.isEmpty()) return;
        List<Retired> pending = List.copyOf(retired);
        retired.clear();
        pending.forEach(BattleWorlds::closeLevels);
    }

    /** Called after Minecraft has closed the levels still in its world map. */
    public void serverStopped() {
        closeRetired();
        if (activeStorage != null) {
            dispose(activeStorage);
            activeStorage = null;
        }
    }

    private static Scratch openScratch(MinecraftServer server) throws IOException {
        Path world = server.getWorldPath(LevelResource.ROOT).toRealPath();
        Path storage = world.resolve(STORAGE_DIRECTORY);
        Files.createDirectories(storage);
        if (!storage.toRealPath().equals(storage)) throw new IOException("Arena storage resolves outside its expected path");
        Path folder = Files.createTempDirectory(storage, "round-");
        try {
            return new Scratch(folder, LevelStorageSource.createDefault(storage).createAccess(folder.getFileName().toString()));
        } catch (IOException | RuntimeException error) {
            // The only directory created here is a new, dedicated arena directory.
            try { Files.deleteIfExists(folder); } catch (IOException cleanup) { error.addSuppressed(cleanup); }
            throw error;
        }
    }

    private static void notify(Consumer<ServerLevel> callback, ServerLevel level) {
        try { callback.accept(level); }
        catch (RuntimeException error) { LOGGER.error("TLB arena lifecycle listener failed for {}", level.dimension().identifier(), error); }
    }

    private static void closeLevels(Retired round) {
        boolean closed = true;
        for (ServerLevel level : round.levels()) {
            try { level.close(); }
            catch (IOException | RuntimeException error) {
                closed = false;
                LOGGER.error("Could not close retired TLB arena {}", level.dimension().identifier(), error);
            }
        }
        if (round.storage() != null) {
            if (closed) dispose(round.storage());
            else round.storage().access().safeClose();
        }
    }

    private static void dispose(Scratch scratch) {
        try {
            Path folder = scratch.folder();
            if (!folder.getParent().getFileName().toString().equals(STORAGE_DIRECTORY)
                || !folder.getFileName().toString().startsWith("round-")
                || !folder.toRealPath().equals(folder)
                || !scratch.access().getLevelPath(LevelResource.ROOT).toRealPath().equals(folder)) {
                throw new IOException("Arena storage path no longer matches its allocated directory");
            }
            scratch.access().deleteLevel();
        } catch (IOException | RuntimeException error) {
            scratch.access().safeClose();
            LOGGER.warn("Could not remove retired TLB arena storage {}", scratch.folder(), error);
        }
    }

    private record Scratch(Path folder, LevelStorageAccess access) {}
    private record Retired(Scratch storage, List<ServerLevel> levels) {}
}

package com.teamlifebind.common;

import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;
import java.util.zip.CRC32;

/**
 * One store per permanent world, owned by the server thread. A failed read
 * is never treated as an empty character.
 */
public final class MagicProfileStore {
    public static final String DIRECTORY = "data/teamlifebind-magic";
    public static final String IMPORT_FILE = "data/teamlifebind-magic.properties";
    private static final int MAX_RECORD_BYTES = 64 * 1024;
    // Same order as the six fields in Record.encode().
    private static final List<String> PAPER_FIELDS = List.of("selected", "mana", "max", "savedAt", "learned", "cooldowns");
    private final Path directory;
    private final MagicState state;
    private final Consumer<String> warn;
    // Presence with a null value means the player had no file when they joined.
    private final Map<UUID, Record> opened = new HashMap<>();
    private final Set<UUID> blocked = new HashSet<>();
    private final LongSupplier sessionTicks;
    private final Map<UUID, Reconnect> reconnects = new HashMap<>();
    private record Reconnect(Record base, MagicState.SavedPlayer value, long tick) { }
    private final Path importFile;
    private Properties legacy;
    private IOException importError;

    public MagicProfileStore(Path world, MagicState state, Consumer<String> warn) {
        this(world, state, warn, () -> System.currentTimeMillis() / 50);
    }

    /** Paper measures same-session cooldowns by server ticks, the mod loaders use elapsed time. */
    public MagicProfileStore(Path world, MagicState state, Consumer<String> warn, LongSupplier sessionTicks) {
        this.sessionTicks = sessionTicks;
        directory = world.resolve(DIRECTORY);
        importFile = world.resolve(IMPORT_FILE);
        this.state = state;
        this.warn = warn;
    }

    public void release(UUID id) {
        opened.remove(id);
        blocked.remove(id);
    }

    /** Keep temporary apple growth only while its original disk checkpoint is current. */
    public void saveAndRelease(UUID id, long tick, boolean survival) {
        boolean saved = save(id, tick);
        if (survival && opened.containsKey(id) && !blocked.contains(id) && state.hasPlayer(id)
                && (!saved || state.maxMana(id) > MagicState.INITIAL_MANA)) {
            reconnects.put(id, new Reconnect(opened.get(id), state.exportPlayer(id, tick), sessionTicks.getAsLong()));
        }
        release(id);
    }

    public void clearReconnects() { reconnects.clear(); }

    public void clearSession() {
        opened.clear();
        blocked.clear();
        clearReconnects();
    }

    /** Idempotent on HUD sync. A restored backup supersedes old in-memory growth. */
    public boolean open(UUID id, long tick) {
        if (blocked.contains(id)) return false;
        if (opened.containsKey(id)) return true;
        Path file = file(id);
        Reconnect resume = reconnects.remove(id);
        try {
            Record record = read(file, id);
            if (record == null) {
                record = importRecord(id);
                if (record != null) {
                    write(file, id, null, record);
                    warn.accept("Imported legacy magic profile " + id + " from " + importFile);
                }
            }
            MagicState.SavedPlayer value = null;
            if (resume != null && Objects.equals(resume.base, record)) {
                value = afterTicks(resume.value, Math.max(0L, sessionTicks.getAsLong() - resume.tick));
            } else if (record != null) {
                long offline = record.savedAt == 0 ? 0 : Math.max(0L, System.currentTimeMillis() - record.savedAt) / 50;
                value = afterTicks(record.value, offline);
            }
            if (value != null && !state.hasPlayer(id) && !state.restorePlayer(id, value, tick)) {
                throw new IOException("Cannot allocate player state");
            }
            opened.put(id, record);
            return true;
        } catch (IOException | IllegalArgumentException error) {
            blocked.add(id);
            warn.accept("Magic profile unavailable, original left untouched: " + file + " (" + error + ")");
            return false;
        }
    }

    /** Never persist a synthetic default for a player who has not used magic. */
    public boolean save(UUID id, long tick) {
        if (!open(id, tick)) return false;
        if (!state.hasPlayer(id)) return true;
        Record previous = opened.get(id);
        MagicState.SavedPlayer saved = state.exportPlayer(id, tick).withoutManaGrowth();
        if (previous == null && saved.learned().isEmpty() && saved.cooldownRemaining().isEmpty()
                && saved.mana() == MagicState.INITIAL_MANA) return true;
        if (previous != null && previous.value.equals(saved) && saved.cooldownRemaining().isEmpty()) return true;
        Path file = file(id);
        try {
            // An unreadable or externally replaced record must never become our backup.
            Record current = read(file, id);
            if (!Objects.equals(current, previous)) {
                blocked.add(id);
                throw new IOException("File changed since login");
            }
            Record next = new Record(saved, System.currentTimeMillis());
            write(file, id, current, next);
            opened.put(id, next);
            return true;
        } catch (IOException | IllegalArgumentException error) {
            warn.accept("Could not save magic profile " + file + ": " + error);
            return false;
        }
    }

    private Path file(UUID id) { return directory.resolve(id + ".properties"); }
    private static Path backup(Path file) { return file.resolveSibling(file.getFileName() + ".bak"); }

    private static Record read(Path file, UUID id) throws IOException {
        byte[] bytes;
        try (var input = Files.newInputStream(file)) {
            bytes = input.readNBytes(MAX_RECORD_BYTES + 1);
        } catch (NoSuchFileException missing) {
            if (!Files.notExists(backup(file))) throw new IOException("Missing primary, check " + backup(file));
            return null;
        }
        if (bytes.length > MAX_RECORD_BYTES) throw new IOException("Oversized profile");
        String text = new String(bytes, StandardCharsets.UTF_8);
        var properties = new Properties();
        properties.load(new StringReader(text));
        String raw = properties.getProperty(id.toString());
        if (raw == null || !encodeFile(id, raw).equals(text))
            throw new IOException("Wrong owner, unsupported format or failed checksum");
        return decode(raw);
    }

    /** The old file is read only when explicitly copied into this world's data folder.
     * Parse it once, outside the normal save path. Existing per-player files always win. */
    private Record importRecord(UUID id) throws IOException {
        if (importError != null) throw importError;
        if (legacy == null) {
            var data = new Properties();
            try (var reader = Files.newBufferedReader(importFile)) {
                data.load(reader);
            } catch (NoSuchFileException absent) {
                // No import was requested.
            } catch (IOException | IllegalArgumentException invalid) {
                importError = new IOException("Cannot read import " + importFile, invalid);
                throw importError;
            }
            legacy = data;
        }
        String raw = legacy.getProperty(id.toString());
        if (raw != null) return decode(raw);
        // A truncated Paper record must not be interpreted as a first-time player.
        String prefix = id + ".";
        String[] fields = new String[PAPER_FIELDS.size()];
        int found = 0;
        for (int i = 0; i < fields.length; i++) {
            fields[i] = legacy.getProperty(prefix + PAPER_FIELDS.get(i));
            if (fields[i] != null) found++;
        }
        if (found == 0) return null;
        if (found != fields.length) throw new IOException("Incomplete Paper profile in " + importFile);
        return decode(String.join("|", fields));
    }

    private static MagicState.SavedPlayer afterTicks(MagicState.SavedPlayer value, long elapsed) {
        Map<String, Long> remaining = new HashMap<>();
        value.cooldownRemaining().forEach((key, left) -> {
            if (left > elapsed) remaining.put(key, left - elapsed);
        });
        return new MagicState.SavedPlayer(value.learned(), value.selectedSlot(), value.mana(), value.maxMana(), remaining);
    }

    private record Record(MagicState.SavedPlayer value, long savedAt) {
        String encode() {
            String cooldowns = value.cooldownRemaining().entrySet().stream()
                .map(entry -> entry.getKey() + ":" + entry.getValue()).sorted().collect(Collectors.joining(","));
            return value.selectedSlot() + "|" + value.mana() + "|" + value.maxMana() + "|" + savedAt
                + "|" + String.join(",", value.learned()) + "|" + cooldowns;
        }
    }

    private static Record decode(String raw) {
        String[] parts = raw.split("\\|", -1);
        if (parts.length != 6) throw new IllegalArgumentException("Incomplete profile");
        long stamp = Long.parseLong(parts[3]);
        List<String> spells = parts[4].isEmpty() ? List.of() : List.of(parts[4].split(",", -1));
        Map<String, Long> cooldowns = new HashMap<>();
        if (!parts[5].isEmpty()) for (String entry : parts[5].split(",", -1)) {
            String[] pair = entry.split(":", -1);
            if (pair.length != 2 || cooldowns.put(pair[0], Long.parseLong(pair[1])) != null)
                throw new IllegalArgumentException("Invalid cooldown list");
        }
        var saved = new MagicState.SavedPlayer(spells, Integer.parseInt(parts[0]), Integer.parseInt(parts[1]),
            Integer.parseInt(parts[2]), cooldowns);
        // Validate the entire original, including the old cap, before normalizing temporary apple growth.
        if (stamp < 0 || !MagicState.validSavedPlayer(saved))
            throw new IllegalArgumentException("Invalid magic state");
        return new Record(saved.withoutManaGrowth(), stamp);
    }

    private static String encodeFile(UUID id, String raw) {
        String body = "format=1\n" + id + "=" + raw + "\n";
        var crc = new CRC32();
        crc.update(body.getBytes(StandardCharsets.UTF_8));
        return body + "crc32=" + Long.toHexString(crc.getValue()) + "\n";
    }

    private void write(Path file, UUID id, Record previous, Record next) throws IOException {
        Files.createDirectories(directory);
        if (previous != null) replace(backup(file), encodeFile(id, previous.encode()));
        replace(file, encodeFile(id, next.encode()));
        if (previous == null) {
            try { replace(backup(file), encodeFile(id, next.encode())); }
            catch (IOException error) { warn.accept("Could not create first backup of " + file + ": " + error); }
        }
    }

    private static void replace(Path target, String text) throws IOException {
        Path staged = Files.createTempFile(target.getParent(), target.getFileName().toString(), ".tmp");
        try {
            try (var channel = FileChannel.open(staged, StandardOpenOption.WRITE)) {
                ByteBuffer bytes = StandardCharsets.UTF_8.encode(text);
                while (bytes.hasRemaining()) channel.write(bytes);
                channel.force(true);
            }
            // Retain the existing short retry for transient Windows file locks.
            for (int attempt = 0; ; attempt++) {
                try {
                    try { Files.move(staged, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
                    catch (AtomicMoveNotSupportedException unsupported) {
                        Files.move(staged, target, StandardCopyOption.REPLACE_EXISTING);
                    }
                    return;
                } catch (AccessDeniedException denied) {
                    if (attempt >= 3) throw denied;
                    try { Thread.sleep(10L << attempt); }
                    catch (InterruptedException stop) { Thread.currentThread().interrupt(); throw new IOException(stop); }
                }
            }
        } finally {
            Files.deleteIfExists(staged);
        }
    }
}

package com.teamlifebind.common;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;
import java.util.UUID;

/** No Minecraft process or real saves. Each run owns its temporary worlds. */
final class MagicProfileRegressionTest {
    private final ArrayList<String> warnings = new ArrayList<>();
    private int checks;
    private final UUID player = UUID.randomUUID();

    static int run() throws Exception {
        var tests = new MagicProfileRegressionTest();
        Path root = Files.createTempDirectory("tlb-magic-profiles-");
        try {
            tests.isolation(root);
            tests.imports(root);
            tests.failures(root);
            tests.conflict(root.resolve("concurrent-edit"));
            tests.reconnect(root.resolve("reconnect"));
            tests.rollback();
            if (Boolean.getBoolean("teamlifebind.test.largeProfiles")) tests.largeWorld(root.resolve("busy"));
            System.out.println("Magic world/profile regression passed (" + tests.checks + " assertions).");
            return tests.checks;
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path file : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
            }
        }
    }

    private static Path file(Path world, UUID id) {
        return world.resolve(MagicProfileStore.DIRECTORY).resolve(id + ".properties");
    }
    private static Path backup(Path file) { return file.resolveSibling(file.getFileName() + ".bak"); }

    private void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message + ": " + warnings);
        checks++;
    }

    private void isolation(Path root) throws Exception {
        Path a = root.resolve("world-a"), b = root.resolve("world-b");
        Path global = Files.createDirectories(root.resolve("config")).resolve("teamlifebind-magic.properties");
        String old = player + "=0|34|100|0|arcane_bolt|\n";
        Files.writeString(global, old);
        var state = new MagicState();
        var profiles = new MagicProfileStore(a, state, warnings::add);
        check(profiles.open(player, 0) && state.learned(player).isEmpty(), "global file must not auto-import");
        check(profiles.save(player, 1) && !Files.exists(file(a, player)), "unused account creates no profile");
        check(state.learn(player, "fire_bolt").accepted(), "first spell");
        check(state.spendMana(player, 34, 5) && profiles.save(player, 5), "first payment");
        Path main = file(a, player);
        String initial = Files.readString(main);
        check(Files.readString(backup(main)).equals(initial), "initial backup");
        check(state.learn(player, "ice_beam").accepted() && state.selectSlot(player, 1), "selected second spell");
        check(state.increaseMaxMana(player, 7) && profiles.save(player, 7), "survival save");
        String current = Files.readString(main);
        check(!current.equals(initial) && Files.readString(backup(main)).equals(initial), "backup keeps prior checkpoint");
        check(profiles.save(player, 8) && Files.readString(backup(main)).equals(initial), "unchanged save keeps previous backup");
        var other = new MagicState();
        var second = new MagicProfileStore(b, other, warnings::add);
        check(second.open(player, 0) && other.learned(player).isEmpty(), "new world starts empty");
        check(other.learn(player, "water_bolt").accepted() && second.save(player, 1), "independent progress");
        var restored = new MagicState();
        var reopen = new MagicProfileStore(a, restored, warnings::add);
        check(reopen.open(player, 0) && restored.learned(player).equals(List.of("fire_bolt", "ice_beam")), "reload original world");
        check(restored.selected(player).equals("ice_beam") && restored.maxMana(player) == 100 && restored.mana(player, 0) == 76,
            "selection and current mana restored without temporary growth");
        check(Files.readString(global).equals(old), "old global source unchanged");
    }

    private void imports(Path root) throws Exception {
        Path world = root.resolve("migration");
        Path source = world.resolve(MagicProfileStore.IMPORT_FILE);
        Files.createDirectories(source.getParent());
        UUID invalid = UUID.randomUUID(), paper = UUID.randomUUID();
        var raw = new Properties();
        for (int i = 0; i < 4100; i++) raw.setProperty(new UUID(22, i).toString(), "0|42|100|0|arcane_bolt|");
        raw.setProperty(player.toString(), "1|231|300|" + (System.currentTimeMillis() - 60000)
            + "|fire_bolt,ice_beam|ice_beam:20");
        raw.setProperty(invalid.toString(), "2|100|100|0|fire_bolt|");
        raw.setProperty(paper + ".learned", "ice_beam");
        raw.setProperty(paper + ".selected", "0");
        raw.setProperty(paper + ".mana", "58");
        raw.setProperty(paper + ".max", "100");
        raw.setProperty(paper + ".cooldowns", "ice_beam:14");
        raw.setProperty(paper + ".savedAt", "0");
        UUID partial = UUID.randomUUID(), lostBooks = UUID.randomUUID();
        raw.setProperty(partial + ".learned", "fire_bolt");
        raw.setProperty(lostBooks + ".mana", "33");
        try (var out = Files.newBufferedWriter(source)) { raw.store(out, "selected world only"); }
        String original = Files.readString(source);
        var state = new MagicState();
        var profiles = new MagicProfileStore(world, state, warnings::add);
        check(profiles.open(player, 0) && state.selected(player).equals("ice_beam"), "old mod selection");
        check(state.maxMana(player) == 100 && state.mana(player, 0) == 100 && state.cooldownRemaining(player, "ice_beam", 0) == 0,
            "normalize legacy apple growth and elapsed cooldown");
        check(!profiles.open(invalid, 0) && !profiles.save(invalid, 1) && !Files.exists(file(world, invalid)), "bad legacy profile stays isolated");
        for (UUID incomplete : List.of(partial, lostBooks)) {
            check(!profiles.open(incomplete, 0) && !profiles.save(incomplete, 1)
                && !Files.exists(file(world, incomplete)), "partial Paper record must not become a new profile");
        }
        check(profiles.open(paper, 0) && state.mana(paper, 0) == 58 && state.cooldownRemaining(paper, "ice_beam", 0) == 14,
            "old Paper profile");
        var tail = new UUID(22, 4099);
        check(profiles.open(tail, 1) && state.mana(tail, 1) == 42, "legacy player past 4096");
        check(state.playerCount() == 3, "import does not occupy offline player slots");
        check(state.forget(player, 1) && profiles.save(player, 2), "new checkpoint after import");
        state.clearSession();
        profiles.clearSession();
        check(profiles.open(player, 3) && state.learned(player).equals(List.of("fire_bolt")), "import cannot overwrite newer data");
        check(Files.readString(source).equals(original), "legacy source stays intact");
    }

    private void failures(Path root) throws Exception {
        Path world = root.resolve("failures");
        Path main = file(world, player);
        var state = new MagicState();
        var profiles = new MagicProfileStore(world, state, warnings::add);
        check(profiles.open(player, 0) && state.learn(player, "fire_bolt").accepted() && profiles.save(player, 0), "healthy profile");
        String good = Files.readString(main);
        String broken = good.replace("fire_bolt", "ice_beam");
        Files.writeString(main, broken);
        check(state.learn(player, "ice_beam").accepted() && !profiles.save(player, 1), "existing file tampering is detected before backup");
        profiles.release(player);
        state.remove(player);
        check(!profiles.open(player, 0) && !profiles.save(player, 3), "reload cannot overwrite bad file");
        check(Files.readString(main).equals(broken) && Files.readString(backup(main)).equals(good), "both files preserved");
        UUID other = UUID.randomUUID();
        check(profiles.open(other, 0) && state.learn(other, "water_bolt").accepted() && profiles.save(other, 0), "unrelated player still saves");
        profiles.release(player);
        Files.delete(main);
        check(!profiles.open(player, 0) && Files.readString(backup(main)).equals(good), "orphan backup not overwritten");
        profiles.release(player);
        Files.copy(backup(main), main);
        check(profiles.open(player, 1) && state.selected(player).equals("fire_bolt"), "manual backup restore");
        UUID wrong = UUID.randomUUID();
        Files.copy(main, file(world, wrong));
        check(!profiles.open(wrong, 2), "wrong owner rejected");
        Files.createDirectories(root.resolve("broken-import/data"));
        Files.writeString(root.resolve("broken-import").resolve(MagicProfileStore.IMPORT_FILE), "bad=\\u12ZZ\n");
        var invalid = new MagicProfileStore(root.resolve("broken-import"), new MagicState(), warnings::add);
        check(!invalid.open(other, 1) && !invalid.save(other, 2), "malformed legacy properties protected");
        var full = new MagicState();
        for (int i = 0; i < MagicState.MAX_PLAYERS; i++) full.learn(new UUID(3, i), "ice_beam");
        var busy = new MagicProfileStore(world, full, warnings::add);
        check(!busy.open(player, 2) && !busy.save(player, 2) && Files.readString(main).equals(good),
            "runtime capacity cannot erase an unloaded player's saved profile");
    }

    private void conflict(Path world) throws Exception {
        var first = new MagicState();
        var a = new MagicProfileStore(world, first, warnings::add);
        check(a.open(player, 0) && first.learn(player, "ice_beam").accepted() && a.save(player, 0), "first writer");
        var other = new MagicState();
        var b = new MagicProfileStore(world, other, warnings::add);
        check(b.open(player, 0) && other.learn(player, "fire_bolt").accepted() && b.save(player, 0), "second writer");
        Path main = file(world, player);
        String newer = Files.readString(main), older = Files.readString(backup(main));
        check(first.learn(player, "water_bolt").accepted() && !a.save(player, 1), "stale writer rejected");
        check(Files.readString(main).equals(newer) && Files.readString(backup(main)).equals(older),
            "a newer valid profile and its backup survive a stale save");
    }

    private void reconnect(Path world) throws Exception {
        var state = new MagicState();
        var clock = new java.util.concurrent.atomic.AtomicLong(5);
        var profiles = new MagicProfileStore(world, state, warnings::add, clock::get);
        check(profiles.open(player, 0) && state.learn(player, "ice_beam").accepted() && profiles.save(player, 0),
            "create original profile");
        Path main = file(world, player);
        String original = Files.readString(main);
        check(state.learn(player, "fire_bolt").accepted() && state.increaseMaxMana(player, 5), "temporary growth");
        check(state.beginCast(player, "ice_beam", 5).accepted(), "reconnect cooldown");
        long wait = state.cooldownRemaining(player, "ice_beam", 5);
        profiles.saveAndRelease(player, 5, true);
        state.remove(player);
        clock.addAndGet(3);
        check(profiles.open(player, 8) && state.maxMana(player) == 110
            && state.cooldownRemaining(player, "ice_beam", 8) == wait - 3, "same checkpoint resumes with elapsed cooldown");
        profiles.saveAndRelease(player, 8, true);
        state.remove(player);
        Files.writeString(main, original);
        check(profiles.open(player, 9) && state.maxMana(player) == 100 && state.learned(player).equals(List.of("ice_beam")),
            "offline backup restore supersedes cached session");
        profiles.saveAndRelease(player, 9, true);
        state.remove(player);
        check(Files.readString(main).equals(original), "reconnect cannot undo administrator restore");
        var fresh = UUID.randomUUID();
        check(profiles.open(fresh, 10) && state.increaseMaxMana(fresh, 10), "growth before first spell");
        profiles.saveAndRelease(fresh, 10, true);
        state.remove(fresh);
        check(!Files.exists(file(world, fresh)) && profiles.open(fresh, 11) && state.maxMana(fresh) == 110,
            "temporary growth without a file survives a same-session reconnect");
        profiles.saveAndRelease(fresh, 11, true);
        state.remove(fresh);
        profiles.clearSession();
        check(profiles.open(fresh, 12) && state.maxMana(fresh) == 100, "session boundary clears temporary growth");
    }

    private void rollback() {
        var state = new MagicState();
        var empty = state.rollbackPoint(player);
        state.learn(player, "fire_bolt");
        empty.run();
        check(!state.hasPlayer(player), "roll back a first book without occupying a slot");
        state.learn(player, "ice_beam");
        var cast = state.beginCast(player, "ice_beam", 4);
        check(cast.accepted(), "pending cast");
        var paid = state.snapshot(player, 4);
        var rollback = state.rollbackPoint(player);
        state.forget(player, 0);
        state.increaseMaxMana(player, 4);
        rollback.run();
        check(state.snapshot(player, 4).equals(paid), "rollback keeps payment, cooldown and pending spell");
        check(state.completeCast(player, cast.token(), cast.token().readyAt()).accepted(), "original cast token survives rollback");
        check(state.mana(player, 83) == paid.mana() && state.mana(player, 84) == paid.mana() + 1, "regeneration clock retained");
    }

    /** Full filesystem stress run is opt-in to keep common:check independent of disk throughput. */
    private void largeWorld(Path world) {
        var state = new MagicState();
        var profiles = new MagicProfileStore(world, state, warnings::add);
        for (int i = 0; i < 4100; i++) {
            UUID id = new UUID(5, i);
            check(profiles.open(id, 0) && state.learn(id, i % 2 == 0 ? "fire_bolt" : "ice_beam").accepted()
                && profiles.save(id, 0), "write profile " + i);
            state.remove(id);
            profiles.release(id);
        }
        var restart = new MagicProfileStore(world, state, warnings::add);
        for (int i = 4099; i >= 0; i--) {
            UUID id = new UUID(5, i);
            check(restart.open(id, 0) && (i % 2 == 0 ? "fire_bolt" : "ice_beam").equals(state.selected(id)),
                "reload profile " + i);
            state.remove(id);
            restart.release(id);
        }
        System.out.println("MAGIC_PROFILES_STRESS_PASS 4100 players saved and restored in reverse order");
    }
}

package com.teamlifebind.paper;

import com.teamlifebind.common.HealthPreset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

public final class TeamLifeBindCommand implements CommandExecutor, TabCompleter {

    private static final List<String> PLAYER_ROOT = List.of(
        "help",
        "menu",
        "rules",
        "language",
        "lang",
        "zd",
        "ready",
        "unready",
        "status",
        "magic", "rg"
    );

    private static final List<String> ADMIN_ROOT = List.of(
        "dev",
        "start",
        "stop",
        "setspawn",
        "clearspawns",
        "teams",
        "health",
        "healthsync",
        "norespawn",
        "mode", "pve", "dragon", "objectives", "border", "campaign",
        "reload"
    );

    private final TeamLifeBindPaperPlugin plugin;

    public TeamLifeBindCommand(TeamLifeBindPaperPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            if (sender instanceof Player player) {
                plugin.openLobbyMenu(player);
                return true;
            }
            sendUsage(sender);
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "rg" -> {
                if (!(sender instanceof Player player)) { sender.sendMessage(plugin.text(sender, "command.player_only")); return true; }
                if (args.length == 1) plugin.pve().rogue().open(player);
                else if (args[1].equalsIgnoreCase("replay") && args.length <= 3)
                    plugin.pve().rogue().replay(player, args.length == 3 ? args[2] : null);
                else if (args.length == 2 && args[1].matches("[1-3]")) plugin.pve().rogue().chooseCurrent(player, Integer.parseInt(args[1]));
                else sender.sendMessage(isAdmin(sender) ? "/tlb rg [1|2|3|replay <code|random>]" : "/tlb rg [1|2|3]");
                return true;
            }
            case "magic" -> { plugin.magic().command(sender, args); return true; }
            case "rules" -> {
                plugin.sendMatchRules(sender);
                return true;
            }
            case "ready" -> {
                handleReady(sender);
                return true;
            }
            case "menu" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(ChatColor.RED + plugin.text(sender, "command.player_only"));
                    return true;
                }
                plugin.openLobbyMenu(player);
                return true;
            }
            case "unready" -> {
                handleUnready(sender);
                return true;
            }
            case "help" -> {
                sendUsage(sender);
                return true;
            }
            case "status" -> {
                sender.sendMessage(sender instanceof Player player ? plugin.statusText(player) : plugin.statusText());
                return true;
            }
            case "language", "lang" -> {
                handleLanguage(sender, args);
                return true;
            }
            case "zd" -> {
                handleZd(sender, args);
                return true;
            }
            default -> {
            }
        }

        if (!ADMIN_ROOT.contains(sub)) {
            sendUsage(sender);
            return true;
        }

        if (!isAdmin(sender)) {
            sender.sendMessage(ChatColor.RED + plugin.text(sender, "command.no_permission"));
            return true;
        }

        switch (sub) {
            case "dev" -> handleDev(sender, args);
            case "start" -> plugin.startMatch(sender);
            case "stop" -> plugin.stopMatch(sender);
            case "reload" -> plugin.reloadPluginConfig(sender);
            case "clearspawns" -> {
                plugin.clearSpawns();
                sender.sendMessage(ChatColor.GREEN + plugin.text(sender, "command.spawns.cleared"));
            }
            case "setspawn" -> handleSetSpawn(sender, args);
            case "teams" -> handleTeams(sender, args);
            case "health" -> handleHealth(sender, args);
            case "healthsync" -> handleHealthSync(sender, args);
            case "norespawn" -> handleNoRespawn(sender, args);
            case "mode", "pve", "dragon", "objectives", "border" -> plugin.campaigns().command(sender, sub, args);
            case "campaign" -> {
                if (sender instanceof Player player) plugin.campaigns().openMenu(player);
                else sender.sendMessage(plugin.campaigns().ruleLine(null));
            }
            default -> sendUsage(sender);
        }

        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 2 && args[0].equalsIgnoreCase("rg")) return (isAdmin(sender) ? List.of("1", "2", "3", "replay") : List.of("1", "2", "3"))
            .stream().filter(option -> option.startsWith(args[1].toLowerCase(Locale.ROOT))).toList();
        if (args.length > 1 && args[0].equalsIgnoreCase("magic")) return plugin.magic().completions(sender, args);
        if (args.length == 2 && args[0].equalsIgnoreCase("dev") && isAdmin(sender)) return List.of("magic");
        if (args.length == 3 && args[0].equalsIgnoreCase("dev") && args[1].equalsIgnoreCase("magic") && isAdmin(sender)) return List.of("1", "2", "3", "4", "5", "6", "7");
        if (args.length == 1) {
            String token = args[0].toLowerCase(Locale.ROOT);
            Stream<String> root = PLAYER_ROOT.stream();
            if (isAdmin(sender)) {
                root = Stream.concat(root, ADMIN_ROOT.stream());
            }
            return root.filter(s -> s.startsWith(token)).toList();
        }

        if (args.length == 2 && args[0].equalsIgnoreCase("health")) {
            if (!isAdmin(sender)) {
                return List.of();
            }
            return Stream.of(HealthPreset.values()).map(Enum::name).toList();
        }
        if (args.length == 2 && isAdmin(sender)) {
            switch (args[0].toLowerCase(Locale.ROOT)) {
                case "mode": return java.util.stream.Stream.concat(java.util.stream.Stream.of("sur", "pve", "rg", "pvp"),
                    java.util.Arrays.stream(com.teamlifebind.common.MatchMode.values()).map(Enum::name)).filter(value -> value.toLowerCase(Locale.ROOT).startsWith(args[1].toLowerCase(Locale.ROOT))).toList();
                case "pve": return List.of("easy", "normal", "hard");
                case "dragon": return List.of("LAST_HIT", "CONTRIBUTION");
                case "objectives", "border": return List.of("on", "off");
                default: break;
            }
        }

        if (args.length == 2 && args[0].equalsIgnoreCase("healthsync")) {
            if (!isAdmin(sender)) {
                return List.of();
            }
            return List.of("on", "off");
        }

        if (args.length == 2 && (args[0].equalsIgnoreCase("language") || args[0].equalsIgnoreCase("lang"))) {
            return plugin.availableLanguageCodes();
        }

        if (args.length == 2 && args[0].equalsIgnoreCase("zd")) {
            return List.of("clear");
        }

        if (args.length == 2 && args[0].equalsIgnoreCase("setspawn")) {
            if (!isAdmin(sender)) {
                return List.of();
            }
            List<String> out = new ArrayList<>();
            int maxPreview = Math.min(plugin.getTeamCount() + 2, 12);
            for (int i = 1; i <= maxPreview; i++) {
                out.add(String.valueOf(i));
            }
            return out;
        }

        if (args.length == 2 && args[0].equalsIgnoreCase("norespawn")) {
            if (!isAdmin(sender)) {
                return List.of();
            }
            return List.of("on", "off", "add", "remove", "clear");
        }

        if (!isAdmin(sender)) {
            return List.of();
        }

        return List.of();
    }

    private void handleSetSpawn(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.RED + plugin.text(sender, "command.player_only"));
            return;
        }
        if (args.length < 2) {
            sender.sendMessage(ChatColor.RED + plugin.text(sender, "command.usage.setspawn"));
            return;
        }

        int teamId;
        try {
            teamId = Integer.parseInt(args[1]);
        } catch (NumberFormatException ex) {
            sender.sendMessage(ChatColor.RED + plugin.text(sender, "command.setspawn.invalid_number"));
            return;
        }

        boolean ok = plugin.setTeamSpawn(teamId, player.getLocation());
        if (!ok) {
            sender.sendMessage(ChatColor.RED + plugin.text(sender, "command.setspawn.invalid_target"));
            return;
        }
        sender.sendMessage(ChatColor.GREEN + plugin.text(sender, "command.setspawn.success", sender instanceof Player typedPlayer ? plugin.teamLabel(typedPlayer, teamId) : plugin.teamLabel(teamId)));
    }

    private void handleTeams(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(ChatColor.YELLOW + plugin.text(sender, "command.team_count.current", plugin.getTeamCount()));
            sender.sendMessage(ChatColor.GRAY + plugin.text(sender, "command.usage.teams"));
            return;
        }
        if (plugin.hasActiveMatchSession()) {
            sender.sendMessage(ChatColor.RED + plugin.text(sender, "command.team_count.running"));
            return;
        }

        int count;
        try {
            count = Integer.parseInt(args[1]);
        } catch (NumberFormatException ex) {
            sender.sendMessage(ChatColor.RED + plugin.text(sender, "command.team_count.invalid_number"));
            return;
        }
        if (count < 2 || count > 32) {
            sender.sendMessage(ChatColor.RED + plugin.text(sender, "command.team_count.invalid_range"));
            return;
        }
        plugin.setTeamCount(count);
        sender.sendMessage(ChatColor.GREEN + plugin.text(sender, "command.team_count.updated", count));
    }

    private void handleHealth(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(
                ChatColor.YELLOW
                    + plugin.text(
                        sender,
                        "command.health.current",
                        sender instanceof Player player ? plugin.healthPresetLabel(player, plugin.getHealthPreset()) : plugin.healthPresetLabel(plugin.getHealthPreset())
                    )
            );
            sender.sendMessage(ChatColor.GRAY + plugin.text(sender, "command.usage.health"));
            return;
        }
        if (plugin.hasActiveMatchSession()) {
            sender.sendMessage(ChatColor.RED + plugin.text(sender, "command.health.running"));
            return;
        }

        HealthPreset preset = parseHealthPreset(args[1]);
        if (preset == null) {
            sender.sendMessage(ChatColor.RED + plugin.text(sender, "command.health.invalid"));
            return;
        }

        plugin.setHealthPreset(preset);
        sender.sendMessage(
            ChatColor.GREEN
                + plugin.text(
                    sender,
                    "command.health.updated",
                    sender instanceof Player player ? plugin.healthPresetLabel(player, preset) : plugin.healthPresetLabel(preset)
                )
        );
    }

    private void handleHealthSync(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(sender instanceof Player player ? plugin.healthSyncStatusText(player) : plugin.healthSyncStatusText());
            sender.sendMessage(ChatColor.GRAY + plugin.text(sender, "command.usage.healthsync"));
            return;
        }

        switch (args[1].toLowerCase(Locale.ROOT)) {
            case "on" -> {
                plugin.setHealthSyncEnabled(true);
                sender.sendMessage(ChatColor.GREEN + plugin.text(sender, "command.healthsync.enabled"));
            }
            case "off" -> {
                plugin.setHealthSyncEnabled(false);
                sender.sendMessage(ChatColor.GREEN + plugin.text(sender, "command.healthsync.disabled"));
            }
            default -> sender.sendMessage(ChatColor.RED + plugin.text(sender, "command.usage.healthsync"));
        }
    }

    private void handleLanguage(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.RED + plugin.text(sender, "command.player_only"));
            return;
        }
        if (args.length < 2) {
            sender.sendMessage(plugin.languageStatusText(player));
            sender.sendMessage(ChatColor.GRAY + plugin.text(player, "command.usage.language"));
            return;
        }
        if (!plugin.setPlayerLanguageCode(player, args[1])) {
            sender.sendMessage(ChatColor.RED + plugin.text(player, "command.language.invalid", plugin.availableLanguageSummary()));
            return;
        }
        sender.sendMessage(ChatColor.GREEN + plugin.text(player, "command.language.updated", plugin.effectiveLanguageCode(player)));
    }

    private void handleZd(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.RED + plugin.text(sender, "command.player_only"));
            return;
        }
        if (args.length < 2) {
            sender.sendMessage(plugin.teamModeJoinStatusText(player));
            sender.sendMessage(ChatColor.GRAY + plugin.text(player, "command.usage.zd"));
            return;
        }
        if ("clear".equalsIgnoreCase(args[1])) {
            plugin.clearPendingPartyJoinId(player);
            return;
        }
        plugin.setPendingPartyJoinId(player, args[1]);
    }

    private void handleReady(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.RED + plugin.text(sender, "command.player_only"));
            return;
        }
        plugin.markReady(player);
    }

    private void handleUnready(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.RED + plugin.text(sender, "command.player_only"));
            return;
        }
        plugin.unready(player);
    }

    private void handleNoRespawn(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(sender instanceof Player player ? plugin.noRespawnStatusText(player) : plugin.noRespawnStatusText());
            sender.sendMessage(ChatColor.GRAY + plugin.text(sender, "command.usage.norespawn"));
            return;
        }

        switch (args[1].toLowerCase(Locale.ROOT)) {
            case "on" -> {
                plugin.setNoRespawnEnabled(true);
                sender.sendMessage(ChatColor.GREEN + plugin.text(sender, "command.norespawn.enabled"));
            }
            case "off" -> {
                plugin.setNoRespawnEnabled(false);
                sender.sendMessage(ChatColor.GREEN + plugin.text(sender, "command.norespawn.disabled"));
            }
            case "clear" -> {
                plugin.clearNoRespawnDimensions();
                sender.sendMessage(ChatColor.GREEN + plugin.text(sender, "command.norespawn.cleared"));
            }
            case "add" -> {
                if (args.length < 3) {
                    sender.sendMessage(ChatColor.RED + plugin.text(sender, "command.usage.norespawn.add"));
                    return;
                }
                if (!plugin.addNoRespawnDimension(args[2])) {
                    sender.sendMessage(ChatColor.RED + plugin.text(sender, "command.norespawn.invalid_dimension"));
                    return;
                }
                sender.sendMessage(ChatColor.GREEN + plugin.text(sender, "command.norespawn.added", args[2]));
            }
            case "remove" -> {
                if (args.length < 3) {
                    sender.sendMessage(ChatColor.RED + plugin.text(sender, "command.usage.norespawn.remove"));
                    return;
                }
                if (!plugin.removeNoRespawnDimension(args[2])) {
                    sender.sendMessage(ChatColor.RED + plugin.text(sender, "command.norespawn.not_found"));
                    return;
                }
                sender.sendMessage(ChatColor.GREEN + plugin.text(sender, "command.norespawn.removed", args[2]));
            }
            default -> sender.sendMessage(ChatColor.RED + plugin.text(sender, "command.usage.norespawn"));
        }
    }

    private void handleDev(CommandSender sender, String[] args) {
        if (!isAdmin(sender)) {
            sender.sendMessage(ChatColor.RED + plugin.text(sender, "command.no_permission"));
            return;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.RED + plugin.text(sender, "command.player_only"));
            return;
        }
        if (args.length >= 2 && args[1].equalsIgnoreCase("magic")) {
            if (args.length == 2) { plugin.magic().openDevCategories(player); return; }
            int page = 0; try { if (args.length >= 3) page = Integer.parseInt(args[2]) - 1; }
            catch (NumberFormatException invalid) { sender.sendMessage(plugin.text(sender, "magic.command.usage")); return; }
            plugin.magic().openDev(player, page);
        } else plugin.openDevMenu(player);
    }

    private void sendUsage(CommandSender sender) {
        for (String key : List.of(
            "command.help.title",
            "command.help.help",
            "command.help.menu",
            "command.help.rules",
            "command.help.magic",
            "command.help.rg",
            "command.help.language",
            "command.help.language_set",
            "command.help.zd",
            "command.help.zd_set",
            "command.help.ready",
            "command.help.unready",
            "command.help.status"
        )) {
            sender.sendMessage((key.equals("command.help.title") ? ChatColor.GOLD : ChatColor.GRAY) + plugin.text(sender, key));
        }
        if (!isAdmin(sender)) {
            return;
        }
        for (String key : List.of(
            "command.help.dev",
            "command.help.dev_magic",
            "command.help.start",
            "command.help.stop",
            "command.help.setspawn",
            "command.help.clearspawns",
            "command.help.teams",
            "command.help.health",
            "command.help.healthsync",
            "command.help.healthsync_toggle",
            "command.help.norespawn",
            "command.help.norespawn_toggle",
            "command.help.norespawn_add",
            "command.help.norespawn_remove",
            "command.help.norespawn_clear",
            "command.help.reload",
            "command.help.campaign",
            "command.help.campaign_options"
        )) {
            sender.sendMessage(ChatColor.GRAY + plugin.text(sender, key));
        }
    }

    private boolean isAdmin(CommandSender sender) {
        return sender.hasPermission("teamlifebind.admin");
    }

    private HealthPreset parseHealthPreset(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        for (HealthPreset preset : HealthPreset.values()) {
            if (preset.name().equals(normalized)) {
                return preset;
            }
        }
        return null;
    }
}

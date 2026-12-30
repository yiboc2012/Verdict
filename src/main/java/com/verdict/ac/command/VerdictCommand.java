package com.verdict.ac.command;

import com.verdict.ac.VerdictPlugin;
import com.verdict.ac.alert.ViolationStore;
import com.verdict.ac.check.CheckCategory;
import com.verdict.ac.check.CheckRegistry;
import com.verdict.ac.data.PlayerData;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Full administrative command suite & tab completer for /verdict (aliases: /ac, /anticheat, /vac).
 */
public final class VerdictCommand implements CommandExecutor, TabCompleter {

    private static final DateTimeFormatter SHORT_TIME =
            DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());

    private static final List<String> SUBCOMMANDS = List.of(
            "help", "gui", "alerts", "status", "inspect", "logs", "checks", "toggle", "reset", "testbot", "reload"
    );

    private final VerdictPlugin plugin;

    public VerdictCommand(VerdictPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, @NotNull String[] args) {
        if (!sender.hasPermission("verdict.admin") && !sender.isOp()) {
            sender.sendMessage(Component.text("[Verdict] You do not have permission.", NamedTextColor.RED));
            return true;
        }

        if (args.length == 0 || args[0].equalsIgnoreCase("help")) {
            sendHelp(sender, label);
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "gui" -> {
                if (!(sender instanceof Player admin)) {
                    sender.sendMessage(Component.text("[Verdict] Only in-game players can open the GUI.", NamedTextColor.RED));
                    return true;
                }
                plugin.getGuiManager().openMainDashboard(admin);
            }
            case "alerts" -> {
                if (!(sender instanceof Player admin)) {
                    sender.sendMessage(Component.text("[Verdict] Console alerts are controlled via log-to-console in config.yml.", NamedTextColor.YELLOW));
                    return true;
                }
                boolean nowOn = plugin.getAlertManager().toggleAlerts(admin.getUniqueId());
                admin.sendMessage(Component.text("[Verdict] Live violation alerts are now "
                        + (nowOn ? "ENABLED." : "MUTED."), nowOn ? NamedTextColor.GREEN : NamedTextColor.YELLOW));
            }
            case "reload" -> {
                plugin.reloadVerdictConfig();
                sender.sendMessage(Component.text("[Verdict] Reloaded config.yml ("
                        + plugin.getCheckRegistry().getAll().size() + " checks configured, perm-ban > "
                        + plugin.getVerdictConfig().maxFlags + " flags).", NamedTextColor.GREEN));
            }
            case "status", "inspect" -> {
                if (args.length < 2) {
                    sender.sendMessage(Component.text("Usage: /" + label + " " + sub + " <player>", NamedTextColor.RED));
                    return true;
                }
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target != null && sub.equals("inspect") && sender instanceof Player admin) {
                    plugin.getGuiManager().openPlayerInspector(admin, target);
                    return true;
                }
                sendPlayerStatus(sender, args[1], target);
            }
            case "logs" -> {
                if (args.length < 2) {
                    sender.sendMessage(Component.text("Usage: /" + label + " logs <player>", NamedTextColor.RED));
                    return true;
                }
                sendPlayerLogs(sender, args[1]);
            }
            case "checks" -> {
                CheckCategory filter = null;
                if (args.length >= 2) {
                    try {
                        filter = CheckCategory.valueOf(args[1].toUpperCase(Locale.ROOT));
                    } catch (IllegalArgumentException ignored) {}
                }
                sendChecksList(sender, filter);
            }
            case "toggle" -> {
                if (args.length < 2) {
                    sender.sendMessage(Component.text("Usage: /" + label + " toggle <checkId>", NamedTextColor.RED));
                    return true;
                }
                CheckRegistry.CheckInfo info = plugin.getCheckRegistry().get(args[1]);
                if (info == null) {
                    sender.sendMessage(Component.text("[Verdict] Unknown check ID: " + args[1], NamedTextColor.RED));
                    return true;
                }
                info.setEnabled(!info.isEnabled());
                sender.sendMessage(Component.text("[Verdict] Check " + info.getDisplayName() + " (" + info.getId()
                                + ") is now " + (info.isEnabled() ? "ENABLED." : "DISABLED."),
                        info.isEnabled() ? NamedTextColor.GREEN : NamedTextColor.RED));
            }
            case "reset" -> {
                if (args.length < 2) {
                    sender.sendMessage(Component.text("Usage: /" + label + " reset <player>", NamedTextColor.RED));
                    return true;
                }
                UUID uuid = resolvePlayerUuid(args[1]);
                if (uuid == null) {
                    sender.sendMessage(Component.text("[Verdict] Player not found: " + args[1], NamedTextColor.RED));
                    return true;
                }
                Player online = Bukkit.getPlayer(uuid);
                if (online != null) {
                    PlayerData data = plugin.getDataManager().get(uuid);
                    if (data != null) data.resetAllVls();
                    plugin.getAlertManager().hideWarningBossBar(online);
                }
                plugin.getViolationStore().resetPlayer(uuid);
                sender.sendMessage(Component.text("[Verdict] Cleared all VLs and persistent flags for " + args[1] + ".",
                        NamedTextColor.GREEN));
            }
            case "testbot" -> {
                if (args.length < 2) {
                    sender.sendMessage(Component.text("Usage: /" + label + " testbot <player>", NamedTextColor.RED));
                    return true;
                }
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) {
                    sender.sendMessage(Component.text("[Verdict] Player must be online: " + args[1], NamedTextColor.RED));
                    return true;
                }
                PlayerData data = plugin.getDataManager().getOrCreate(target);
                boolean deployed = plugin.getAntiBotManager().deployProbe(target, data, true);
                sender.sendMessage(Component.text(deployed
                                ? "[Verdict] Deployed invisible behind-camera AntiBot decoy on " + target.getName() + "."
                                : "[Verdict] Could not deploy probe (already active or PacketBridge unavailable).",
                        deployed ? NamedTextColor.GREEN : NamedTextColor.YELLOW));
            }
            default -> sendHelp(sender, label);
        }
        return true;
    }

    private void sendHelp(CommandSender sender, String label) {
        int maxFlags = plugin.getVerdictConfig().maxFlags;
        sender.sendMessage(Component.empty()
                .append(Component.text("=== Verdict Anti-Cheat v2.0.0 (Paper 26.4.1) ===\n", NamedTextColor.RED, TextDecoration.BOLD))
                .append(Component.text("Policy: ", NamedTextColor.GRAY))
                .append(Component.text("Flagged > " + maxFlags + " times = Permanent Ban\n", NamedTextColor.GOLD))
                .append(Component.text("/" + label + " gui ", NamedTextColor.YELLOW))
                .append(Component.text("- Open interactive Control Center GUI\n", NamedTextColor.GRAY))
                .append(Component.text("/" + label + " inspect <player> ", NamedTextColor.YELLOW))
                .append(Component.text("- Open live forensic player inspector GUI\n", NamedTextColor.GRAY))
                .append(Component.text("/" + label + " status <player> ", NamedTextColor.YELLOW))
                .append(Component.text("- View player flags, VLs, ping, & client mods\n", NamedTextColor.GRAY))
                .append(Component.text("/" + label + " logs <player> ", NamedTextColor.YELLOW))
                .append(Component.text("- View recent violation history\n", NamedTextColor.GRAY))
                .append(Component.text("/" + label + " checks [category] ", NamedTextColor.YELLOW))
                .append(Component.text("- List all 66 security checks\n", NamedTextColor.GRAY))
                .append(Component.text("/" + label + " toggle <checkId> ", NamedTextColor.YELLOW))
                .append(Component.text("- Enable/disable a specific check live\n", NamedTextColor.GRAY))
                .append(Component.text("/" + label + " testbot <player> ", NamedTextColor.YELLOW))
                .append(Component.text("- Deploy behind-camera KillAura trap decoy\n", NamedTextColor.GRAY))
                .append(Component.text("/" + label + " reset <player> ", NamedTextColor.YELLOW))
                .append(Component.text("- Reset a player's flags & VLs\n", NamedTextColor.GRAY))
                .append(Component.text("/" + label + " alerts | reload ", NamedTextColor.YELLOW))
                .append(Component.text("- Toggle staff chat alerts or reload config.yml", NamedTextColor.GRAY)));
    }

    private void sendPlayerStatus(CommandSender sender, String rawName, Player onlineTarget) {
        UUID uuid = onlineTarget != null ? onlineTarget.getUniqueId() : resolvePlayerUuid(rawName);
        if (uuid == null) {
            sender.sendMessage(Component.text("[Verdict] No player record found for " + rawName, NamedTextColor.RED));
            return;
        }
        int totalFlags = plugin.getViolationStore().getTotalFlags(uuid);
        int maxFlags = plugin.getVerdictConfig().maxFlags;
        PlayerData data = onlineTarget != null ? plugin.getDataManager().getOrCreate(onlineTarget) : null;

        Component msg = Component.empty()
                .append(Component.text("=== Verdict Status: " + rawName + " ===\n", NamedTextColor.GOLD, TextDecoration.BOLD))
                .append(Component.text("Total Flags: ", NamedTextColor.GRAY))
                .append(Component.text(totalFlags + " / " + maxFlags + " (> " + maxFlags + " = PERM BAN)\n",
                        totalFlags > maxFlags * 0.7 ? NamedTextColor.RED : NamedTextColor.GOLD));

        for (CheckCategory cat : CheckCategory.values()) {
            int catFlags = plugin.getViolationStore().getCategoryFlags(uuid, cat);
            double vl = data != null ? data.getCategoryVlSum(plugin.getCheckRegistry(), cat) : 0.0;
            msg = msg.append(Component.text("  " + cat.getDisplayName() + ": ", cat.getColor()))
                    .append(Component.text(catFlags + " flags", NamedTextColor.WHITE))
                    .append(Component.text(String.format(" (Active VL: %.1f)\n", vl), NamedTextColor.GRAY));
        }

        if (onlineTarget != null && data != null) {
            msg = msg.append(Component.text("Ping / AirTicks: ", NamedTextColor.GRAY))
                    .append(Component.text(onlineTarget.getPing() + "ms / " + data.airTicks + "t\n", NamedTextColor.AQUA))
                    .append(Component.text("Client Brand: ", NamedTextColor.GRAY))
                    .append(Component.text(data.clientBrand + "\n", NamedTextColor.WHITE))
                    .append(Component.text("Reported Mods: ", NamedTextColor.GRAY))
                    .append(Component.text(data.detectedMods.isEmpty()
                            ? "None" : String.join(", ", data.detectedMods), NamedTextColor.YELLOW));
        }
        sender.sendMessage(msg);
    }

    private void sendPlayerLogs(CommandSender sender, String rawName) {
        UUID uuid = resolvePlayerUuid(rawName);
        if (uuid == null) {
            sender.sendMessage(Component.text("[Verdict] Unknown player: " + rawName, NamedTextColor.RED));
            return;
        }
        List<ViolationStore.ViolationRecord> recs = plugin.getViolationStore().getRecentRecords(uuid);
        if (recs.isEmpty()) {
            sender.sendMessage(Component.text("[Verdict] No violation records for " + rawName + ".", NamedTextColor.GREEN));
            return;
        }
        Component out = Component.text("=== Recent Flags for " + rawName + " ===\n", NamedTextColor.GOLD, TextDecoration.BOLD);
        for (int i = 0; i < Math.min(12, recs.size()); i++) {
            ViolationStore.ViolationRecord r = recs.get(i);
            out = out.append(Component.text("[" + SHORT_TIME.format(Instant.ofEpochMilli(r.timestampEpochMs())) + "] ",
                            NamedTextColor.DARK_GRAY))
                    .append(Component.text("#" + r.flagNumber() + " ", NamedTextColor.GOLD))
                    .append(Component.text(r.checkName() + " ", NamedTextColor.RED))
                    .append(Component.text("(" + r.details() + ") ", NamedTextColor.GRAY))
                    .append(Component.text("[" + r.pingMs() + "ms]\n", NamedTextColor.AQUA));
        }
        sender.sendMessage(out);
    }

    private void sendChecksList(CommandSender sender, CheckCategory filter) {
        List<CheckRegistry.CheckInfo> list = filter != null
                ? plugin.getCheckRegistry().getByCategory(filter)
                : new ArrayList<>(plugin.getCheckRegistry().getAll());

        Component out = Component.text("=== Verdict Security Checks (" + list.size() + ") ===\n",
                NamedTextColor.GOLD, TextDecoration.BOLD);
        for (CheckRegistry.CheckInfo info : list) {
            out = out.append(Component.text(info.isEnabled() ? "[ON] " : "[OFF] ",
                            info.isEnabled() ? NamedTextColor.GREEN : NamedTextColor.RED))
                    .append(Component.text(info.getDisplayName(), info.getCategory().getColor()))
                    .append(Component.text(" (" + info.getId() + ")\n", NamedTextColor.DARK_GRAY));
        }
        sender.sendMessage(out);
    }

    private UUID resolvePlayerUuid(String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) return online.getUniqueId();
        OfflinePlayer off = Bukkit.getOfflinePlayerIfCached(name);
        return off != null ? off.getUniqueId() : null;
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                                @NotNull String label, @NotNull String[] args) {
        if (!sender.hasPermission("verdict.admin") && !sender.isOp()) return List.of();
        if (args.length == 1) {
            String p = args[0].toLowerCase(Locale.ROOT);
            return SUBCOMMANDS.stream().filter(s -> s.startsWith(p)).toList();
        }
        if (args.length == 2) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            String prefix = args[1].toLowerCase(Locale.ROOT);
            return switch (sub) {
                case "status", "inspect", "logs", "reset", "testbot" -> Bukkit.getOnlinePlayers().stream()
                        .map(Player::getName)
                        .filter(n -> n.toLowerCase(Locale.ROOT).startsWith(prefix))
                        .toList();
                case "toggle" -> plugin.getCheckRegistry().getAll().stream()
                        .map(CheckRegistry.CheckInfo::getId)
                        .filter(id -> id.startsWith(prefix))
                        .toList();
                case "checks" -> Arrays.stream(CheckCategory.values())
                        .map(Enum::name)
                        .filter(n -> n.toLowerCase(Locale.ROOT).startsWith(prefix))
                        .toList();
                default -> List.of();
            };
        }
        return List.of();
    }
}

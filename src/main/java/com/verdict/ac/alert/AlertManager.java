package com.verdict.ac.alert;

import com.verdict.ac.VerdictPlugin;
import com.verdict.ac.check.CheckCategory;
import com.verdict.ac.check.CheckRegistry;
import com.verdict.ac.config.VerdictConfig;
import com.verdict.ac.data.PlayerData;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.BanList;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerKickEvent;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Date;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Handles violation flagging, clickable staff alerts, forensic audit logging,
 * and automatic PERMANENT BAN execution when a player is flagged MORE than 150 times (> maxFlags).
 */
public final class AlertManager {

    private static final DateTimeFormatter TIME_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());

    private final VerdictPlugin plugin;
    private final ViolationStore store;
    private final File logFile;
    private final File punishmentLogFile;
    private final Set<UUID> mutedStaff = ConcurrentHashMap.newKeySet();
    private final Set<UUID> pendingPermBans = ConcurrentHashMap.newKeySet();
    private final Map<UUID, BossBar> warningBossBars = new ConcurrentHashMap<>();
    private final ExecutorService logWriterExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Verdict-LogWriter");
        t.setDaemon(true);
        return t;
    });

    public AlertManager(VerdictPlugin plugin, ViolationStore store) {
        this.plugin = plugin;
        this.store = store;
        File logDir = new File(plugin.getDataFolder(), "logs");
        if (!logDir.exists()) {
            logDir.mkdirs();
        }
        this.logFile = new File(logDir, "violations.log");
        this.punishmentLogFile = new File(logDir, "punishments.log");
    }

    /**
     * Adds VL to the specified check; if the check's VL threshold is met, records an official Flag,
     * dispatches staff alerts, and checks the >150 Flag Permanent Ban threshold.
     *
     * @return true if the check reached its threshold and flagged (indicating mitigation should run).
     */
    public boolean flag(Player player, PlayerData data, String checkId, String subType,
                        String details, double vlAdded) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        if (!cfg.enabled) return false;

        CheckRegistry.CheckInfo check = plugin.getCheckRegistry().get(checkId);
        if (check == null || !check.isEnabled()) return false;

        double newVl = data.addCheckVl(checkId, vlAdded);
        if (newVl < check.getThreshold()) {
            return false;
        }

        int ping = safePing(player);
        double tps = plugin.getTpsMonitor().getCurrentTps();
        String fullCheckLabel = subType != null && !subType.isEmpty()
                ? check.getDisplayName() + " (" + subType + ")"
                : check.getDisplayName();

        int flagCount = store.recordFlag(
                player.getUniqueId(),
                player.getName(),
                checkId,
                fullCheckLabel,
                check.getCategory(),
                details,
                newVl,
                ping,
                tps
        );

        String countDisplay = flagCount + "/" + cfg.maxFlags;

        // 1. Console logging
        if (cfg.logToConsole) {
            plugin.getLogger().warning(String.format(
                    "[VIOLATION] %s failed %s [%s] | VL=%.1f | Flags=%s | Ping=%dms | TPS=%.1f",
                    player.getName(), fullCheckLabel, details, newVl, countDisplay, ping, tps
            ));
        }

        // 2. Forensic file logging
        if (cfg.logToFile) {
            appendLogLine(logFile, String.format(
                    "[%s] %s (%s) | %s | %s | VL=%.1f | Flag=#%d | Ping=%dms | TPS=%.2f",
                    TIME_FMT.format(Instant.now()), player.getName(), player.getUniqueId(),
                    fullCheckLabel, details, newVl, flagCount, ping, tps
            ));
        }

        // 3. Interactive Kyori Adventure staff alert
        if (cfg.broadcastAlertsToOps && data.canBroadcastAlert(checkId, cfg.alertCooldownMs)) {
            Component alertMsg = buildAlertComponent(
                    player.getName(), check.getCategory(), fullCheckLabel, details, newVl, flagCount, cfg.maxFlags, ping, tps
            );
            broadcastToStaff(alertMsg);
        }

        // 4. Warning BossBar (starts at 50 flags: health drains 100/100 -> 0/100 left until perm-ban)
        if (cfg.warningBossBarEnabled && flagCount >= cfg.warningBossBarStartFlags && flagCount <= cfg.maxFlags) {
            Runnable barTask = () -> updateWarningBossBar(player, flagCount);
            if (Bukkit.isPrimaryThread()) {
                barTask.run();
            } else {
                Bukkit.getScheduler().runTask(plugin, barTask);
            }
        }

        // 5. Permanent Ban when flagged MORE than 150 times (flagCount > cfg.maxFlags, e.g. 151st flag!)
        if (cfg.permBanEnabled && flagCount > cfg.maxFlags && pendingPermBans.add(player.getUniqueId())) {
            Runnable banTask = () -> executePermanentBan(player, flagCount, fullCheckLabel, details);
            if (Bukkit.isPrimaryThread()) {
                banTask.run();
            } else {
                Bukkit.getScheduler().runTask(plugin, banTask);
            }
        }

        return check.isMitigate();
    }

    /**
     * Shows or updates the player's warning BossBar once they reach >= 50 flags.
     * Health bar displays remaining flags (100/100 down to 0/100) left until permanent ban.
     */
    public void updateWarningBossBar(Player player, int flagCount) {
        if (player == null || !player.isOnline()) return;
        VerdictConfig cfg = plugin.getVerdictConfig();
        if (!cfg.warningBossBarEnabled || flagCount < cfg.warningBossBarStartFlags) {
            hideWarningBossBar(player);
            return;
        }

        int span = Math.max(1, cfg.maxFlags - cfg.warningBossBarStartFlags);
        int leftTillBan = Math.max(0, cfg.maxFlags - flagCount);
        float progress = Math.max(0.0f, Math.min(1.0f, (float) leftTillBan / (float) span));
        BossBar.Color color = progress > 0.60f ? BossBar.Color.YELLOW : BossBar.Color.RED;

        Component title = Component.empty()
                .append(Component.text("⚠ VERDICT ", NamedTextColor.DARK_RED, TextDecoration.BOLD))
                .append(Component.text(leftTillBan + "/" + span + " Left Until Ban ",
                        leftTillBan <= 25 ? NamedTextColor.RED : NamedTextColor.GOLD, TextDecoration.BOLD))
                .append(Component.text("(" + flagCount + "/" + cfg.maxFlags + " flags)", NamedTextColor.GRAY));

        BossBar bar = warningBossBars.get(player.getUniqueId());
        if (bar == null) {
            bar = BossBar.bossBar(title, progress, color, BossBar.Overlay.NOTCHED_10);
            warningBossBars.put(player.getUniqueId(), bar);
            player.showBossBar(bar);
        } else {
            bar.name(title);
            bar.progress(progress);
            bar.color(color);
            player.showBossBar(bar);
        }
    }

    public void hideWarningBossBar(Player player) {
        if (player == null) return;
        BossBar bar = warningBossBars.remove(player.getUniqueId());
        if (bar != null) {
            player.hideBossBar(bar);
        }
    }

    /**
     * Executes an authoritative permanent ban when a player exceeds maxFlags (> 150 flags).
     */
    public void executePermanentBan(Player player, int flagCount, String finalCheck, String finalDetails) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        UUID uuid = player.getUniqueId();
        String name = player.getName();
        String reason = cfg.banReason + " [Flags: " + flagCount + ", Last: " + finalCheck + "]";

        try {
            store.markPermanentlyBanned(uuid, name);

            // Paper 26.4.1 permanent profile ban (expires = (Date) null -> PERMANENT)
            player.ban(reason, (Date) null, "Verdict", false);

            // Secondary name ban fallback for offline-mode servers
            try {
                Bukkit.getBanList(BanList.Type.NAME).addBan(name, reason, (Date) null, "Verdict");
            } catch (Throwable ignored) {}

            Component kickScreen = Component.empty()
                    .append(Component.text("VERDICT ANTI-CHEAT\n", NamedTextColor.DARK_RED, TextDecoration.BOLD))
                    .append(Component.text("PERMANENTLY BANNED\n\n", NamedTextColor.RED, TextDecoration.BOLD))
                    .append(Component.text("You have been flagged ", NamedTextColor.GRAY))
                    .append(Component.text(flagCount + " times", NamedTextColor.GOLD, TextDecoration.BOLD))
                    .append(Component.text(" (limit: " + cfg.maxFlags + ").\n", NamedTextColor.GRAY))
                    .append(Component.text("Final Detection: ", NamedTextColor.DARK_GRAY))
                    .append(Component.text(finalCheck + "\n\n", NamedTextColor.YELLOW))
                    .append(Component.text(cfg.banReason, NamedTextColor.WHITE));

            if (player.isOnline()) {
                hideWarningBossBar(player);
                player.kick(kickScreen, PlayerKickEvent.Cause.BANNED);
            }

            plugin.getLogger().severe(String.format(
                    "[PERM-BAN] Permanently banned %s (%s) after %d flags (exceeded %d). Final check: %s (%s)",
                    name, uuid, flagCount, cfg.maxFlags, finalCheck, finalDetails
            ));

            appendLogLine(punishmentLogFile, String.format(
                    "[%s] PERM-BAN | %s (%s) | Flags=%d (>%d) | Final=%s (%s)",
                    TIME_FMT.format(Instant.now()), name, uuid, flagCount, cfg.maxFlags, finalCheck, finalDetails
            ));

            Component announcement = Component.empty()
                    .append(Component.text("[", NamedTextColor.DARK_GRAY))
                    .append(Component.text("Verdict", NamedTextColor.DARK_RED, TextDecoration.BOLD))
                    .append(Component.text("] ", NamedTextColor.DARK_GRAY))
                    .append(Component.text(name, NamedTextColor.YELLOW, TextDecoration.BOLD))
                    .append(Component.text(" was ", NamedTextColor.GRAY))
                    .append(Component.text("PERMANENTLY BANNED", NamedTextColor.RED, TextDecoration.BOLD))
                    .append(Component.text(" after exceeding " + cfg.maxFlags + " cheat flags ", NamedTextColor.GRAY))
                    .append(Component.text("[" + flagCount + " flags]", NamedTextColor.GOLD));

            if (cfg.broadcastBanToServer) {
                Bukkit.broadcast(announcement);
            } else {
                broadcastToStaff(announcement);
            }
        } finally {
            pendingPermBans.remove(uuid);
        }
    }

    private Component buildAlertComponent(String playerName, CheckCategory category, String checkLabel,
                                          String details, double vl, int flagCount, int maxFlags,
                                          int ping, double tps) {
        NamedTextColor countColor = flagCount > (maxFlags * 0.8)
                ? NamedTextColor.DARK_RED
                : (flagCount > (maxFlags * 0.5) ? NamedTextColor.RED : NamedTextColor.GOLD);

        Component hover = Component.empty()
                .append(Component.text("Verdict Forensic Telemetry\n", NamedTextColor.RED, TextDecoration.BOLD))
                .append(Component.text("Player: ", NamedTextColor.GRAY))
                .append(Component.text(playerName + "\n", NamedTextColor.YELLOW))
                .append(Component.text("Category: ", NamedTextColor.GRAY))
                .append(Component.text(category.getDisplayName() + "\n", category.getColor()))
                .append(Component.text("Check: ", NamedTextColor.GRAY))
                .append(Component.text(checkLabel + "\n", NamedTextColor.RED))
                .append(Component.text("Evidence: ", NamedTextColor.GRAY))
                .append(Component.text(details + "\n", NamedTextColor.WHITE))
                .append(Component.text("Ping / TPS: ", NamedTextColor.GRAY))
                .append(Component.text(ping + "ms / " + String.format("%.1f TPS\n", tps), NamedTextColor.AQUA))
                .append(Component.text("Perm-Ban Progress: ", NamedTextColor.GRAY))
                .append(Component.text(flagCount + " / " + maxFlags + " (> " + maxFlags + " = PERM BAN)\n\n", countColor))
                .append(Component.text("Click to open live player inspector", NamedTextColor.GREEN));

        return Component.empty()
                .append(Component.text("[", NamedTextColor.DARK_GRAY))
                .append(Component.text("Verdict", NamedTextColor.RED, TextDecoration.BOLD))
                .append(Component.text("] ", NamedTextColor.DARK_GRAY))
                .append(Component.text(playerName, NamedTextColor.YELLOW))
                .append(Component.text(" flagged ", NamedTextColor.GRAY))
                .append(Component.text(checkLabel, category.getColor(), TextDecoration.BOLD))
                .append(Component.text(" (" + details + ") ", NamedTextColor.GRAY))
                .append(Component.text("[VL:" + Math.round(vl) + "] ", NamedTextColor.RED))
                .append(Component.text("[" + flagCount + "/" + maxFlags + "]", countColor))
                .hoverEvent(HoverEvent.showText(hover))
                .clickEvent(ClickEvent.runCommand("/verdict inspect " + playerName));
    }

    public void broadcastToStaff(Component message) {
        Runnable sendTask = () -> {
            for (Player online : Bukkit.getOnlinePlayers()) {
                if ((online.isOp() || online.hasPermission("verdict.alerts"))
                        && !mutedStaff.contains(online.getUniqueId())) {
                    online.sendMessage(message);
                }
            }
        };
        if (Bukkit.isPrimaryThread()) {
            sendTask.run();
        } else {
            Bukkit.getScheduler().runTask(plugin, sendTask);
        }
    }

    public boolean toggleAlerts(UUID staffUuid) {
        if (mutedStaff.contains(staffUuid)) {
            mutedStaff.remove(staffUuid);
            return true; // Alerts now ON
        } else {
            mutedStaff.add(staffUuid);
            return false; // Alerts now OFF
        }
    }

    public boolean hasAlertsEnabled(UUID staffUuid) {
        return !mutedStaff.contains(staffUuid);
    }

    private int safePing(Player player) {
        try {
            return Math.max(0, player.getPing());
        } catch (Throwable ignored) {
            return 0;
        }
    }

    public void shutdown() {
        logWriterExecutor.shutdown();
        try {
            logWriterExecutor.awaitTermination(2, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    private void appendLogLine(File file, String line) {
        if (logWriterExecutor.isShutdown()) return;
        logWriterExecutor.execute(() -> {
            try (PrintWriter out = new PrintWriter(new FileWriter(file, StandardCharsets.UTF_8, true))) {
                out.println(line);
            } catch (Exception ignored) {}
        });
    }
}

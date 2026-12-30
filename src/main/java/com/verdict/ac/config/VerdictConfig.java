package com.verdict.ac.config;

import com.verdict.ac.check.CheckRegistry;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Strongly-typed configuration loader & hot-reloader backed by Paper's config.yml.
 */
public final class VerdictConfig {

    // General
    public boolean enabled = true;
    public boolean exemptCreativeAndSpectator = true;
    public boolean enableBypassPermission = false;
    public boolean logToConsole = true;
    public boolean logToFile = true;
    public boolean broadcastAlertsToOps = true;
    public long alertCooldownMs = 350L;

    // Punishment (> 150 flags = permanent ban; >= 50 flags = warning boss bar)
    public boolean permBanEnabled = true;
    public int maxFlags = 150;
    public boolean warningBossBarEnabled = true;
    public int warningBossBarStartFlags = 50;
    public String banReason = "Verdict Anti-Cheat: Permanently banned for cheating (flagged more than 150 times)";
    public boolean broadcastBanToServer = true;

    // Mitigation
    public boolean rubberbandOnMovementViolation = true;
    public boolean cancelCombatOnViolation = true;
    public boolean cancelBlockOnViolation = true;
    public boolean cancelInventoryOnViolation = true;
    public boolean antiGhostBlockEnabled = true;

    // Combat
    public double maxSurvivalReach = 3.15;
    public double maxCreativeReach = 5.20;
    public double hitboxExpansionTolerance = 0.13;
    public int maxCps = 19;
    public long minAttackIntervalMs = 22L;
    public double maxAttackAngleDegrees = 98.0;
    public double minVelocityVerticalRatio = 0.62;
    public double minVelocityHorizontalRatio = 0.48;
    public long minTotemRefillMs = 60L;
    public long minArmorEquipIntervalMs = 75L;
    public int maxCrystalsPerSecond = 14;
    public long minAnchorSequenceMs = 65L;
    public boolean antiBotEnabled = true;
    public boolean antiBotSpawnOnSuspicion = true;
    public int antiBotProbeDurationTicks = 16;

    // Movement
    public double speedTolerance = 0.065;
    public int flyMaxAirTicks = 7;
    public double flyMinFallSpeed = 0.028;
    public double maxUpwardStep = 0.62;
    public double maxJumpDeltaY = 0.445;
    public double maxHorizontalTeleport = 3.60;
    public double maxElytraSpeedNoBoost = 1.98;
    public double maxElytraSpeedBoosted = 3.65;
    public double maxBoatAirDy = 0.14;
    public double maxBoatSpeed = 2.25;

    // World & Player
    public double timerMaxBalanceMs = 260.0;
    public double timerMinRateRatio = 0.70;
    public double fastBreakMinTimeRatio = 0.82;
    public int maxPlacesPerSecond = 13;
    public int maxNukerBlocksPerTick = 2;
    public long blinkSilenceThresholdMs = 450L;
    public int blinkBurstPackets = 8;
    public long minChestStealIntervalMs = 52L;
    public long minRespawnDelayMs = 45L;
    public boolean antiXrayEnabled = true;
    public boolean obfuscateBuriedOres = true;
    public boolean antiXrayDecoyOres = true;
    public double antiXrayDecoyDensity = 0.36;
    public int antiXrayNearRevealRadius = 5;
    public int antiXrayMaxY = 64;
    public int chunkScanRadius = 4;
    public int antiXrayMaxChunksPerTick = 4;
    public double suspiciousOreRatioThreshold = 0.32;
    public int revealRadius = 2;

    // Render / Visual
    public boolean entityOcclusionEnabled = true;
    public double entityOcclusionMinDistance = 10.0;
    public double entitySneakOcclusionDistance = 5.5;
    public boolean maskEntityHealthNametags = true;
    public boolean storageEspOcclusionEnabled = true;
    public double storageEspMinDistance = 9.0;
    public boolean weatherAndFogVisibilityClamp = true;
    public double stormMaxEntityDistance = 36.0;
    public double thunderMaxEntityDistance = 28.0;
    public double blindnessMaxEntityDistance = 6.5;
    public double darknessMaxEntityDistance = 15.0;
    public boolean sendMinimapFairPlayCodes = true;
    public boolean detectFullbrightDarkMining = true;
    public int fullbrightDarkActionsThreshold = 28;

    // Exploit
    public int maxPacketsPerSecond = 450;
    public int maxBookPages = 100;
    public int maxBookPageUtf8Bytes = 1024;
    public int maxBookTitleLength = 32;
    public boolean blockHackedClientBrandsAndMods = true;
    public boolean kickOnBannedMod = true;
    public boolean kickOnEasyPlacePrinter = true;
    public boolean translationKeyProbeEnabled = true;
    public String bannedModKickMessage = "You are using a disallowed modification (%mod%). Please remove it to join.";
    public final Set<String> bannedClientKeywords = new HashSet<>(List.of(
            "meteor", "wurst", "liquidbounce", "aristois", "thunderhack",
            "bleachhack", "rusherhack", "doomsday", "boze", "future",
            "baritone", "xray", "freecam", "seedcracker", "chestesp",
            "autototem", "killaura", "autoclicker", "crystaloptimizer",
            "fullbright", "impact", "inertia", "kami", "phobos",
            "litematica-printer", "litematica_printer", "easyplace", "tweakeroo"
    ));

    // Chat Anti-Spam (1 message per 3 seconds)
    public boolean antiChatSpamEnabled = true;
    public long chatCooldownMs = 3000L;
    public boolean flagOnChatSpam = false;

    public void loadFrom(JavaPlugin plugin, CheckRegistry registry) {
        plugin.saveDefaultConfig();
        plugin.reloadConfig();
        loadFromFileConfig(plugin.getConfig(), registry);
    }

    public void loadFromFileConfig(FileConfiguration cfg, CheckRegistry registry) {
        enabled = cfg.getBoolean("general.enabled", true);
        exemptCreativeAndSpectator = cfg.getBoolean("general.exempt-creative-and-spectator", true);
        enableBypassPermission = cfg.getBoolean("general.enable-bypass-permission", false);
        logToConsole = cfg.getBoolean("general.log-to-console", true);
        logToFile = cfg.getBoolean("general.log-to-file", true);
        broadcastAlertsToOps = cfg.getBoolean("general.broadcast-alerts-to-ops", true);
        alertCooldownMs = cfg.getLong("general.alert-cooldown-ms", 350L);

        permBanEnabled = cfg.getBoolean("punishment.perm-ban-enabled", true);
        maxFlags = cfg.getInt("punishment.max-flags", 150);
        warningBossBarEnabled = cfg.getBoolean("punishment.warning-bossbar-enabled", true);
        warningBossBarStartFlags = cfg.getInt("punishment.warning-bossbar-start-flags", 50);
        banReason = cfg.getString("punishment.ban-reason",
                "Verdict Anti-Cheat: Permanently banned for cheating (flagged more than 150 times)");
        broadcastBanToServer = cfg.getBoolean("punishment.broadcast-ban-to-server", true);

        rubberbandOnMovementViolation = cfg.getBoolean("mitigation.rubberband-on-movement-violation", true);
        cancelCombatOnViolation = cfg.getBoolean("mitigation.cancel-combat-on-violation", true);
        cancelBlockOnViolation = cfg.getBoolean("mitigation.cancel-block-on-violation", true);
        cancelInventoryOnViolation = cfg.getBoolean("mitigation.cancel-inventory-on-violation", true);
        antiGhostBlockEnabled = cfg.getBoolean("mitigation.anti-ghost-block-enabled", true);

        maxSurvivalReach = cfg.getDouble("combat.max-survival-reach", 3.15);
        maxCreativeReach = cfg.getDouble("combat.max-creative-reach", 5.20);
        hitboxExpansionTolerance = cfg.getDouble("combat.hitbox-expansion-tolerance", 0.13);
        maxCps = cfg.getInt("combat.max-cps", 19);
        minAttackIntervalMs = cfg.getLong("combat.min-attack-interval-ms", 22L);
        maxAttackAngleDegrees = cfg.getDouble("combat.max-attack-angle-degrees", 98.0);
        minVelocityVerticalRatio = cfg.getDouble("combat.min-velocity-vertical-ratio", 0.62);
        minVelocityHorizontalRatio = cfg.getDouble("combat.min-velocity-horizontal-ratio", 0.48);
        minTotemRefillMs = cfg.getLong("combat.min-totem-refill-ms", 60L);
        minArmorEquipIntervalMs = cfg.getLong("combat.min-armor-equip-interval-ms", 75L);
        maxCrystalsPerSecond = cfg.getInt("combat.max-crystals-per-second", 14);
        minAnchorSequenceMs = cfg.getLong("combat.min-anchor-sequence-ms", 65L);
        antiBotEnabled = cfg.getBoolean("combat.antibot.enabled", true);
        antiBotSpawnOnSuspicion = cfg.getBoolean("combat.antibot.spawn-on-combat-suspicion", true);
        antiBotProbeDurationTicks = cfg.getInt("combat.antibot.probe-duration-ticks", 16);

        speedTolerance = cfg.getDouble("movement.speed-tolerance", 0.065);
        flyMaxAirTicks = cfg.getInt("movement.fly-max-air-ticks", 7);
        flyMinFallSpeed = cfg.getDouble("movement.fly-min-fall-speed", 0.028);
        maxUpwardStep = cfg.getDouble("movement.max-upward-step", 0.62);
        maxJumpDeltaY = cfg.getDouble("movement.max-jump-delta-y", 0.445);
        maxHorizontalTeleport = cfg.getDouble("movement.max-horizontal-teleport", 3.60);
        maxElytraSpeedNoBoost = cfg.getDouble("movement.max-elytra-speed-no-boost", 1.98);
        maxElytraSpeedBoosted = cfg.getDouble("movement.max-elytra-speed-boosted", 3.65);
        maxBoatAirDy = cfg.getDouble("movement.max-boat-air-dy", 0.14);
        maxBoatSpeed = cfg.getDouble("movement.max-boat-speed", 2.25);

        timerMaxBalanceMs = cfg.getDouble("world.timer-max-balance-ms", 260.0);
        timerMinRateRatio = cfg.getDouble("world.timer-min-rate-ratio", 0.70);
        fastBreakMinTimeRatio = cfg.getDouble("world.fastbreak-min-time-ratio", 0.82);
        maxPlacesPerSecond = cfg.getInt("world.max-places-per-second", 13);
        maxNukerBlocksPerTick = cfg.getInt("world.max-nuker-blocks-per-tick", 2);
        blinkSilenceThresholdMs = cfg.getLong("world.blink-silence-threshold-ms", 450L);
        blinkBurstPackets = cfg.getInt("world.blink-burst-packets", 8);
        minChestStealIntervalMs = cfg.getLong("world.min-chest-steal-interval-ms", 52L);
        minRespawnDelayMs = cfg.getLong("world.min-respawn-delay-ms", 45L);
        antiXrayEnabled = cfg.getBoolean("world.antixray.enabled", true);
        obfuscateBuriedOres = cfg.getBoolean("world.antixray.obfuscate-buried-ores", true);
        antiXrayDecoyOres = cfg.getBoolean("world.antixray.decoy-ores-enabled", true);
        antiXrayDecoyDensity = Math.max(0.0, Math.min(0.85, cfg.getDouble("world.antixray.decoy-ore-density", 0.36)));
        antiXrayNearRevealRadius = Math.max(2, Math.min(12, cfg.getInt("world.antixray.near-reveal-radius", 5)));
        antiXrayMaxY = cfg.getInt("world.antixray.max-obfuscate-y", 64);
        chunkScanRadius = Math.max(1, Math.min(8, cfg.getInt("world.antixray.chunk-scan-radius", 4)));
        antiXrayMaxChunksPerTick = Math.max(1, Math.min(12, cfg.getInt("world.antixray.max-chunks-per-tick", 4)));
        suspiciousOreRatioThreshold = cfg.getDouble("world.antixray.suspicious-ore-ratio-threshold", 0.32);
        revealRadius = cfg.getInt("world.antixray.reveal-radius", 2);

        entityOcclusionEnabled = cfg.getBoolean("render.entity-occlusion-enabled", true);
        entityOcclusionMinDistance = cfg.getDouble("render.entity-occlusion-min-distance", 10.0);
        entitySneakOcclusionDistance = cfg.getDouble("render.entity-sneak-occlusion-distance", 5.5);
        maskEntityHealthNametags = cfg.getBoolean("render.mask-entity-health-nametags", true);
        storageEspOcclusionEnabled = cfg.getBoolean("render.storage-esp-occlusion-enabled", true);
        storageEspMinDistance = cfg.getDouble("render.storage-esp-min-distance", 9.0);
        weatherAndFogVisibilityClamp = cfg.getBoolean("render.weather-and-fog-visibility-clamp", true);
        stormMaxEntityDistance = cfg.getDouble("render.storm-max-entity-distance", 36.0);
        thunderMaxEntityDistance = cfg.getDouble("render.thunder-max-entity-distance", 28.0);
        blindnessMaxEntityDistance = cfg.getDouble("render.blindness-max-entity-distance", 6.5);
        darknessMaxEntityDistance = cfg.getDouble("render.darkness-max-entity-distance", 15.0);
        sendMinimapFairPlayCodes = cfg.getBoolean("render.send-minimap-fairplay-codes", true);
        detectFullbrightDarkMining = cfg.getBoolean("render.detect-fullbright-dark-mining", true);
        fullbrightDarkActionsThreshold = cfg.getInt("render.fullbright-dark-actions-threshold", 28);

        maxPacketsPerSecond = cfg.getInt("exploit.max-packets-per-second", 450);
        maxBookPages = cfg.getInt("exploit.max-book-pages", 100);
        maxBookPageUtf8Bytes = cfg.getInt("exploit.max-book-page-utf8-bytes", 1024);
        maxBookTitleLength = cfg.getInt("exploit.max-book-title-length", 32);
        blockHackedClientBrandsAndMods = cfg.getBoolean("exploit.block-hacked-client-brands-and-mods", true);
        kickOnBannedMod = cfg.getBoolean("exploit.kick-on-banned-mod", true);
        kickOnEasyPlacePrinter = cfg.getBoolean("exploit.kick-on-easyplace-printer", true);
        translationKeyProbeEnabled = cfg.getBoolean("exploit.translation-key-probe-enabled", true);
        bannedModKickMessage = cfg.getString("exploit.banned-mod-kick-message",
                "You are using a disallowed modification (%mod%). Please remove it to join.");

        antiChatSpamEnabled = cfg.getBoolean("chat.anti-spam-enabled", true);
        chatCooldownMs = Math.max(0L, cfg.getLong("chat.cooldown-ms", 3000L));
        flagOnChatSpam = cfg.getBoolean("chat.flag-on-spam", false);

        List<String> kw = cfg.getStringList("exploit.banned-client-keywords");
        if (!kw.isEmpty()) {
            bannedClientKeywords.clear();
            for (String s : kw) {
                bannedClientKeywords.add(s.toLowerCase(Locale.ROOT));
            }
        }

        // Apply per-check overrides
        for (CheckRegistry.CheckInfo info : registry.getAll()) {
            info.setEnabled(true);
            info.setThreshold(info.getDefaultThreshold());
            info.setMitigate(info.isDefaultMitigate());
        }
        ConfigurationSection checksSec = cfg.getConfigurationSection("checks");
        if (checksSec != null) {
            for (CheckRegistry.CheckInfo info : registry.getAll()) {
                ConfigurationSection sub = checksSec.getConfigurationSection(info.getId());
                if (sub != null) {
                    info.setEnabled(sub.getBoolean("enabled", true));
                    info.setThreshold(sub.getDouble("threshold", info.getDefaultThreshold()));
                    info.setMitigate(sub.getBoolean("mitigate", info.isDefaultMitigate()));
                }
            }
        }
    }
}

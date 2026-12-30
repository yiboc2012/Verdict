package com.verdict.ac;

import com.verdict.ac.alert.AlertManager;
import com.verdict.ac.alert.ViolationStore;
import com.verdict.ac.check.CheckRegistry;
import com.verdict.ac.check.combat.AntiBotTrapManager;
import com.verdict.ac.check.combat.CombatCheckEngine;
import com.verdict.ac.check.exploit.ExploitCheckEngine;
import com.verdict.ac.check.movement.MovementCheckEngine;
import com.verdict.ac.check.render.RenderProtectionEngine;
import com.verdict.ac.check.world.AntiXrayEngine;
import com.verdict.ac.check.world.WorldPlayerCheckEngine;
import com.verdict.ac.command.VerdictCommand;
import com.verdict.ac.config.VerdictConfig;
import com.verdict.ac.data.PlayerData;
import com.verdict.ac.data.PlayerDataManager;
import com.verdict.ac.gui.VerdictGuiManager;
import com.verdict.ac.listener.BukkitEventListener;
import com.verdict.ac.packet.PacketBridge;
import com.verdict.ac.packet.VerdictPacketHandler;
import com.verdict.ac.util.ServerTpsMonitor;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;

/**
 * Verdict Anti-Cheat v2.0.0 — Enterprise Security Engine for PaperMC 26.4.1.
 *
 * Covers all 57 cheat modules (66 distinct security checks & server-side countermeasures)
 * across Combat, Movement, Player & World, Render/Visual, and Packet Exploits,
 * with persistent >150 Flag Permanent-Ban enforcement.
 */
public final class VerdictPlugin extends JavaPlugin {

    private CheckRegistry checkRegistry;
    private VerdictConfig verdictConfig;
    private ServerTpsMonitor tpsMonitor;
    private ViolationStore violationStore;
    private AlertManager alertManager;
    private PlayerDataManager dataManager;

    private CombatCheckEngine combatEngine;
    private AntiBotTrapManager antiBotManager;
    private MovementCheckEngine movementEngine;
    private WorldPlayerCheckEngine worldPlayerEngine;
    private AntiXrayEngine antiXrayEngine;
    private RenderProtectionEngine renderEngine;
    private ExploitCheckEngine exploitEngine;
    private VerdictGuiManager guiManager;

    private long tickCounter = 0L;

    @Override
    public void onEnable() {
        long startMs = System.currentTimeMillis();

        // 1. Bind PaperMC 26.4.1 NMS & Netty PacketBridge
        PacketBridge.init(getLogger());

        // 2. Initialize Registry, Config, Persistent Violation Store & Alert/Perm-Ban Manager
        this.checkRegistry = new CheckRegistry();
        this.verdictConfig = new VerdictConfig();
        this.verdictConfig.loadFrom(this, checkRegistry);

        this.tpsMonitor = new ServerTpsMonitor();
        this.violationStore = new ViolationStore(getDataFolder(), getLogger());
        this.alertManager = new AlertManager(this, violationStore);
        this.dataManager = new PlayerDataManager();

        // 3. Initialize All 5 Domain Security Engines + GUI Manager
        this.antiBotManager = new AntiBotTrapManager(this);
        this.combatEngine = new CombatCheckEngine(this);
        this.movementEngine = new MovementCheckEngine(this);
        this.antiXrayEngine = new AntiXrayEngine(this);
        this.worldPlayerEngine = new WorldPlayerCheckEngine(this);
        this.renderEngine = new RenderProtectionEngine(this);
        this.exploitEngine = new ExploitCheckEngine(this);
        this.guiManager = new VerdictGuiManager(this);

        // 4. Register Commands (/verdict, /ac, /anticheat, /vac)
        PluginCommand cmd = getCommand("verdict");
        if (cmd != null) {
            VerdictCommand executor = new VerdictCommand(this);
            cmd.setExecutor(executor);
            cmd.setTabCompleter(executor);
        }

        // 5. Register Event Listeners
        Bukkit.getPluginManager().registerEvents(new BukkitEventListener(this), this);

        // 6. Attach to any already-online players (supports plugman / hot-load safely)
        for (Player online : Bukkit.getOnlinePlayers()) {
            PlayerData data = dataManager.getOrCreate(online);
            VerdictPacketHandler.inject(this, online, data);
        }

        // 7. Start 1-tick Master Security Heartbeat & Staggered Occlusion/Xray Scheduler
        Bukkit.getScheduler().runTaskTimer(this, this::onMasterTick, 1L, 1L);

        // 8. Periodic asynchronous-safe persistent flag store flush (every 30 seconds)
        Bukkit.getScheduler().runTaskTimerAsynchronously(this,
                () -> violationStore.saveIfDirty(), 600L, 600L);

        long bootMs = System.currentTimeMillis() - startMs;
        getLogger().info("==================================================================");
        getLogger().info("  Verdict Anti-Cheat v" + getPluginMeta().getVersion() + " enabled in " + bootMs + "ms");
        getLogger().info("  Checks Active : " + checkRegistry.getAll().size() + " across 5 security domains");
        getLogger().info("  Punishment    : > " + verdictConfig.maxFlags + " flags -> PERMANENT BAN");
        getLogger().info("  Netty Bridge  : " + (PacketBridge.isAvailable() ? "ACTIVE (Inbound + Outbound)" : "Bukkit Fallback"));
        getLogger().info("==================================================================");
    }

    @Override
    public void onDisable() {
        Bukkit.getScheduler().cancelTasks(this);

        for (Player online : Bukkit.getOnlinePlayers()) {
            PlayerData data = dataManager.get(online.getUniqueId());
            if (data != null) {
                antiBotManager.destroyProbe(online, data);
                renderEngine.restoreAllHiddenEntities(online, data);
                renderEngine.restoreAllDisguisedStorage(online, data);
                antiXrayEngine.restoreAllObfuscatedBlocks(online, data);
            }
            alertManager.hideWarningBossBar(online);
            VerdictPacketHandler.uninject(online);
        }

        if (violationStore != null) {
            violationStore.saveNow();
        }
        if (antiXrayEngine != null) {
            antiXrayEngine.shutdown();
        }
        if (alertManager != null) {
            alertManager.shutdown();
        }
        getLogger().info("[Verdict] Disabled cleanly and saved persistent violation database.");
    }

    private void onMasterTick() {
        tickCounter++;
        tpsMonitor.onServerTick();
        if (!verdictConfig.enabled) return;

        // Snapshot 24-tick historical bounding boxes for lag-compensated Reach & Hitboxes checks
        dataManager.snapshotEntityPositions();

        List<Player> players = new ArrayList<>(Bukkit.getOnlinePlayers());
        for (int i = 0; i < players.size(); i++) {
            Player player = players.get(i);
            PlayerData data = dataManager.getOrCreate(player);

            data.tickDecayAndTimers(player, verdictConfig.exemptCreativeAndSpectator, verdictConfig.enableBypassPermission);
            movementEngine.tickStationaryHover(player, data);
            combatEngine.tickCrosshairTracking(player, data);
            antiBotManager.tickPlayerDecoy(player, data);
            worldPlayerEngine.tickAntiHunger(player, data);

            // Stagger Entity Occlusion (Anti-ESP/BoxESP/Tracers/Chams/WeatherFog) every 4 ticks per player
            if ((tickCounter + i) % 4 == 0) {
                renderEngine.updateEntityOcclusionForObserver(player, data);
            }

            // Stagger StorageESP Tile Occlusion every 15 ticks per player
            if ((tickCounter + i) % 15 == 0) {
                renderEngine.updateStorageOcclusionForObserver(player, data);
            }

            // Engine Mode 2 Anti-Xray: instant proximity real-block reveal + budgeted chunk decoy-ore packets
            antiXrayEngine.tickPlayerAntiXray(player, data);
        }
    }

    public void reloadVerdictConfig() {
        verdictConfig.loadFrom(this, checkRegistry);
    }

    public CheckRegistry getCheckRegistry() { return checkRegistry; }
    public VerdictConfig getVerdictConfig() { return verdictConfig; }
    public ServerTpsMonitor getTpsMonitor() { return tpsMonitor; }
    public ViolationStore getViolationStore() { return violationStore; }
    public AlertManager getAlertManager() { return alertManager; }
    public PlayerDataManager getDataManager() { return dataManager; }
    public CombatCheckEngine getCombatEngine() { return combatEngine; }
    public AntiBotTrapManager getAntiBotManager() { return antiBotManager; }
    public MovementCheckEngine getMovementEngine() { return movementEngine; }
    public WorldPlayerCheckEngine getWorldPlayerEngine() { return worldPlayerEngine; }
    public AntiXrayEngine getAntiXrayEngine() { return antiXrayEngine; }
    public RenderProtectionEngine getRenderEngine() { return renderEngine; }
    public ExploitCheckEngine getExploitEngine() { return exploitEngine; }
    public VerdictGuiManager getGuiManager() { return guiManager; }
}

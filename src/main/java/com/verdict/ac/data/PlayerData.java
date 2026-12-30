package com.verdict.ac.data;

import com.verdict.ac.check.CheckRegistry;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Per-player kinematic, packet, combat, inventory, mining, and violation state across all 66 checks.
 */
public final class PlayerData {

    private final UUID uuid;
    private final String playerName;

    // Violation levels per checkId
    private final Map<String, Double> checkVls = new ConcurrentHashMap<>();
    private final Map<String, Long> lastAlertMs = new ConcurrentHashMap<>();

    // Verified positions for authoritative setbacks
    private volatile Location lastValidLocation;
    private volatile Location lastValidGroundLocation;

    // Kinematics & surface history
    public volatile int airTicks = 0;
    public volatile int groundTicks = 20;
    public volatile int serverAirTicks = 0;
    public volatile int stationaryHoverTicks = 0;
    public volatile double lastServerY = 0.0;
    public volatile double lastDeltaY = 0.0;
    public volatile double lastDeltaXZ = 0.0;
    public volatile double lastHorizX = 0.0;
    public volatile double lastHorizZ = 0.0;
    public volatile int gravityDeviationStreak = 0;
    public volatile long lastMicroHopMs = 0L;
    public volatile Vector lastHorizontalVec = new Vector(0, 0, 0);
    public volatile boolean lastClientOnGround = true;
    public volatile boolean lastActuallyOnGround = true;
    public volatile double trackedFallDistance = 0.0;
    public volatile double jumpTakeoffY = 0.0;
    public volatile Location jumpTakeoffLoc = null;

    // Grace & surface buffers (in ticks)
    public volatile int teleportGraceTicks = 20;
    public volatile int damageGraceTicks = 0;
    public volatile int velocityGraceTicks = 0;
    public volatile int iceSlimeTicks = 0;
    public volatile int liquidClimbTicks = 0;
    public volatile int fireworkBoostTicks = 0;
    public volatile int riptideWindTicks = 0;
    public volatile int vehicleExitTicks = 0;
    public volatile int portalTicks = 0;
    public volatile boolean isSetbackTeleporting = false;

    // Expected knockback velocity verification (AntiKnockback / Velocity check)
    public volatile boolean pendingVelocityCheck = false;
    public volatile double expectedVelY = 0.0;
    public volatile double expectedVelXZ = 0.0;
    public volatile int velocityWaitTicksLeft = 0;
    public volatile double maxObservedVelY = 0.0;
    public volatile double maxObservedVelXZ = 0.0;

    // NoRotate tracking
    public volatile boolean awaitingTeleportRotVerify = false;
    public volatile float preTeleportYaw = 0f;
    public volatile float preTeleportPitch = 0f;
    public volatile float serverSentTeleportYaw = 0f;
    public volatile float serverSentTeleportPitch = 0f;
    public volatile long serverTeleportNano = 0L;

    // Rotation & AimAssist GCD / Snap / Entropy tracking
    public volatile float lastYaw = 0f;
    public volatile float lastPitch = 0f;
    public volatile float lastDeltaYaw = 0f;
    public volatile float lastDeltaPitch = 0f;
    public final Deque<Double> recentYawSpeeds = new ArrayDeque<>(24);
    public volatile int nonQuantizedGcdStreak = 0;
    public volatile int zeroPitchSweepStreak = 0;

    // Combat, Swing, CPS, AutoClicker, KillAura, TriggerBot
    public volatile long lastSwingNano = 0L;
    public volatile boolean swungSinceLastAttack = false;
    public volatile boolean swungSinceLastBreak = false;
    public volatile long lastAttackMs = 0L;
    public volatile long lastAttackTick = -1L;
    public volatile int lastTargetIdThisTick = -1;
    public volatile int targetSwitchStreak = 0;
    public volatile int lastTargetEntityId = -1;
    public volatile long lastTargetSwitchMs = 0L;
    public volatile boolean postTickEndAttackFlag = false;
    public volatile boolean receivedTickEndSinceMove = false;
    public volatile boolean attackedWhileSprinting = false;
    public volatile double preAttackSpeedXZ = 0.0;

    public final Deque<Long> clickTimestampsMs = new ConcurrentLinkedDeque<>();
    public final Deque<Long> clickIntervalsMs = new ConcurrentLinkedDeque<>();
    public volatile long lastAirOrAttackSwingMs = 0L;

    // TriggerBot crosshair acquisition
    public volatile long targetEnteredCrosshairMs = 0L;
    public volatile int crosshairTargetId = -1;
    public final Deque<Long> triggerReactionDelaysMs = new ArrayDeque<>(12);

    // WTap / STap / BlockHit sprint-reset timing
    public volatile long lastSprintStopMs = 0L;
    public volatile long lastSprintStartMs = 0L;
    public volatile int sprintTogglesThisTick = 0;
    public final Deque<Long> attackToSprintResetDelays = new ArrayDeque<>(12);

    // FastBow / BowAimbot
    public volatile long itemUseStartMs = 0L;
    public volatile int itemUseTicks = 0;

    // AutoTotem & AutoArmor
    public volatile long lastTotemPopMs = 0L;
    public volatile long lastArmorEquipMs = 0L;
    public volatile int rapidArmorEquipStreak = 0;

    // CrystalAura & AnchorMacro
    public volatile long lastCrystalPlaceMs = 0L;
    public final Deque<Long> crystalBreakTimestamps = new ArrayDeque<>(25);
    public volatile long lastAnchorPlaceMs = 0L;
    public volatile long lastAnchorChargeMs = 0L;

    // AntiBot packet decoy entity ID & state
    public volatile int activeDecoyEntityId = -1;
    public volatile UUID activeDecoyUuid = null;
    public volatile int decoyTicksRemaining = 0;
    public volatile int antiBotCooldownTicks = 0;

    // Packet rate, Timer, Blink / FakeLag
    public final AtomicInteger packetsThisSecond = new AtomicInteger(0);
    public volatile long packetCounterWindowMs = System.currentTimeMillis();
    public volatile long lastMovePacketNano = 0L;
    public volatile double timerBalanceMs = 0.0;
    public final Deque<Long> tickEndTimestampsMs = new ConcurrentLinkedDeque<>();
    public volatile long lastMoveArrivalMs = 0L;
    public volatile int burstMovePacketsCount = 0;
    public volatile long burstWindowStartMs = 0L;
    public volatile Location preBlinkLocation = null;

    // Movement sub-checks: Elytra, Eagle, SafeWalk, Scaffold, Parkour
    public volatile int elytraToggleThisSecond = 0;
    public volatile long elytraWindowMs = 0L;
    public volatile long lastSneakStartMs = 0L;
    public final Deque<Long> eagleSneakDurationsMs = new ArrayDeque<>(12);
    public volatile int safeWalkEdgeStops = 0;
    public final Deque<Double> parkourEdgeOffsets = new ArrayDeque<>(10);
    public volatile float prePlacePitch = 0f;
    public volatile long lastScaffoldPlaceMs = 0L;
    public volatile int sprintBridgeStreak = 0;

    // Block mining / FastBreak / PacketMine / Nuker / FastPlace / AutoTool
    public volatile long digStartNano = 0L;
    public volatile Block lastDigStartBlock = null;
    public volatile boolean activeDigStarted = false;
    public volatile long lastHotbarSwitchMs = 0L;
    public final Deque<Long> autoToolSwitchDelaysMs = new ArrayDeque<>(10);
    public volatile int blocksBrokenThisTick = 0;
    public volatile int blocksPlacedThisTick = 0;
    public volatile int offFovPlaceStreak = 0;
    public volatile long lastOffFovPlaceMs = 0L;
    public final Deque<Long> blockPlaceTimestampsMs = new ArrayDeque<>(25);

    // AutoEat / InventoryManager / ChestStealer / AutoRespawn / Regen
    public volatile long lastHungerDropMs = 0L;
    public volatile boolean clientInventoryOpen = false;
    public volatile long lastContainerClickMs = 0L;
    public final Deque<Long> chestStealIntervalsMs = new ArrayDeque<>(15);
    public volatile long lastContainerLootMs = 0L;
    public volatile int invSortStreak = 0;
    public volatile long lastInvSortClickMs = 0L;
    public volatile long lastDeathMs = 0L;
    public volatile long lastSatiatedRegenMs = 0L;
    public volatile long lastBookEditMs = 0L;
    public volatile long lastTabCompleteMs = 0L;
    public volatile long lastChatMessageMs = 0L;
    public volatile long lastGhostBlockResyncMs = 0L;

    // Xray / CaveFinder / Fullbright / AntiHunger per-player streaks
    public volatile int undergroundStoneMined = 0;
    public volatile int undergroundRareOresMined = 0;
    public volatile int zeroLightActiveActions = 0;
    public volatile int antiHungerGroundSpoofStreak = 0;
    public volatile int antiHungerSprintDesyncStreak = 0;
    public volatile int lastXrayScanX = Integer.MIN_VALUE;
    public volatile int lastXrayScanY = Integer.MIN_VALUE;
    public volatile int lastXrayScanZ = Integer.MIN_VALUE;
    public volatile int lastXrayRevealX = Integer.MIN_VALUE;
    public volatile int lastXrayRevealY = Integer.MIN_VALUE;
    public volatile int lastXrayRevealZ = Integer.MIN_VALUE;
    public final Map<Long, LongOpenHashSet> obfuscatedXrayByChunk = new HashMap<>();
    public final ArrayDeque<Long> pendingXrayChunks = new ArrayDeque<>();
    public final LongOpenHashSet pendingXrayChunkSet = new LongOpenHashSet();

    // Main-thread snapshots cached for lock-free, thread-safe Netty IO thread reads
    public volatile int cachedPingMs = 0;
    public volatile boolean cachedExempt = false;
    public volatile int currentVehicleEntityId = -1;
    public volatile boolean cachedIsVehicleDriver = false;
    public volatile Location cachedVehicleLocation = null;
    public volatile boolean cachedHoldingWritableBook = false;
    public volatile int cachedWritableBookSlot = -1;

    // Client brand, MC 26.4.1 ModList & DonutSMP-style MC-265322 Translation Probe
    public volatile String clientBrand = "vanilla";
    public volatile boolean awaitingModProbe = false;
    public volatile int activeModProbeWave = 0;
    public final Set<String> detectedMods = ConcurrentHashMap.newKeySet();

    // Disguised storage blocks & buried ores tracked per-player so they restore cleanly
    public final Map<Long, BlockData> disguisedStorageBlocks = new ConcurrentHashMap<>();
    public final Set<UUID> occludedHiddenEntities = ConcurrentHashMap.newKeySet();

    public PlayerData(Player player) {
        this.uuid = player.getUniqueId();
        this.playerName = player.getName();
        Location loc = player.getLocation().clone();
        this.lastValidLocation = loc.clone();
        this.lastValidGroundLocation = loc.clone();
        this.lastServerY = loc.getY();
        this.lastYaw = loc.getYaw();
        this.lastPitch = loc.getPitch();
    }

    public UUID getUuid() { return uuid; }
    public String getPlayerName() { return playerName; }

    public Location getLastValidLocation() { return lastValidLocation; }
    public void setLastValidLocation(Location loc) { this.lastValidLocation = loc.clone(); }

    public Location getLastValidGroundLocation() { return lastValidGroundLocation; }
    public void setLastValidGroundLocation(Location loc) { this.lastValidGroundLocation = loc.clone(); }

    public double getCheckVl(String checkId) {
        return checkVls.getOrDefault(checkId, 0.0);
    }

    public double addCheckVl(String checkId, double delta) {
        return checkVls.merge(checkId, delta, (oldV, addV) -> Math.max(0.0, oldV + addV));
    }

    public void decayCheckVl(String checkId, double decay) {
        checkVls.computeIfPresent(checkId, (k, v) -> {
            double next = v - decay;
            return next <= 0.001 ? null : next;
        });
    }

    public double getTotalActiveVl() {
        double sum = 0.0;
        for (double v : checkVls.values()) sum += v;
        return sum;
    }

    public Map<String, Double> getActiveVlsSnapshot() {
        return Map.copyOf(checkVls);
    }

    public void resetAllVls() {
        checkVls.clear();
        undergroundRareOresMined = 0;
        undergroundStoneMined = 0;
        zeroLightActiveActions = 0;
    }

    public boolean canBroadcastAlert(String checkId, long cooldownMs) {
        long now = System.currentTimeMillis();
        Long prev = lastAlertMs.get(checkId);
        if (prev == null || (now - prev) >= cooldownMs) {
            lastAlertMs.put(checkId, now);
            return true;
        }
        return false;
    }

    public void tickDecayAndTimers(Player player, boolean exemptCreativeSpectator, boolean enableBypassPerm) {
        if (teleportGraceTicks > 0) teleportGraceTicks--;
        if (damageGraceTicks > 0) damageGraceTicks--;
        if (velocityGraceTicks > 0) velocityGraceTicks--;
        if (iceSlimeTicks > 0) iceSlimeTicks--;
        if (liquidClimbTicks > 0) liquidClimbTicks--;
        if (fireworkBoostTicks > 0) fireworkBoostTicks--;
        if (riptideWindTicks > 0) riptideWindTicks--;
        if (vehicleExitTicks > 0) vehicleExitTicks--;
        if (portalTicks > 0) portalTicks--;
        if (antiBotCooldownTicks > 0) antiBotCooldownTicks--;

        blocksBrokenThisTick = 0;
        blocksPlacedThisTick = 0;
        sprintTogglesThisTick = 0;

        if (player.isHandRaised()) {
            itemUseTicks++;
        } else {
            itemUseTicks = 0;
        }

        // Refresh Netty-safe main-thread snapshots
        try {
            cachedPingMs = Math.max(0, player.getPing());
        } catch (Throwable ignored) {}
        cachedExempt = isExempt(player, exemptCreativeSpectator, enableBypassPerm);

        org.bukkit.entity.Entity veh = player.getVehicle();
        if (veh != null) {
            currentVehicleEntityId = veh.getEntityId();
            java.util.List<org.bukkit.entity.Entity> passengers = veh.getPassengers();
            cachedIsVehicleDriver = !passengers.isEmpty() && passengers.getFirst().equals(player);
            cachedVehicleLocation = veh.getLocation();
        } else {
            currentVehicleEntityId = -1;
            cachedIsVehicleDriver = false;
            cachedVehicleLocation = null;
        }

        org.bukkit.inventory.ItemStack mainHand = player.getInventory().getItemInMainHand();
        org.bukkit.inventory.ItemStack offHand = player.getInventory().getItemInOffHand();
        if (mainHand.getType() == org.bukkit.Material.WRITABLE_BOOK) {
            cachedHoldingWritableBook = true;
            cachedWritableBookSlot = player.getInventory().getHeldItemSlot();
        } else if (offHand.getType() == org.bukkit.Material.WRITABLE_BOOK) {
            cachedHoldingWritableBook = true;
            cachedWritableBookSlot = 40;
        } else {
            cachedHoldingWritableBook = false;
            cachedWritableBookSlot = -1;
        }

        // Gradual decay of active VLs during clean play
        for (String key : checkVls.keySet()) {
            decayCheckVl(key, 0.04);
        }
    }

    /**
     * Updates movement packet balance for Timer check (+50ms per move packet, minus real elapsed ms).
     */
    public double recordPositionPacketAndGetTimerBalance() {
        long now = System.nanoTime();
        if (lastMovePacketNano != 0L) {
            double elapsedMs = (now - lastMovePacketNano) / 1_000_000.0;
            // If player stood still (MC sends 1 pos packet per 1000ms when completely idle), clamp debt
            timerBalanceMs += 50.0 - elapsedMs;
            if (timerBalanceMs < -450.0) {
                timerBalanceMs = -450.0;
            }
        }
        lastMovePacketNano = now;
        return timerBalanceMs;
    }

    public void resetTimerBalance() {
        timerBalanceMs = 0.0;
        lastMovePacketNano = System.nanoTime();
    }

    public void onServerTeleport(Location target, boolean isSetback) {
        this.preTeleportYaw = this.lastYaw;
        this.preTeleportPitch = this.lastPitch;
        this.serverSentTeleportYaw = target.getYaw();
        this.serverSentTeleportPitch = target.getPitch();
        this.serverTeleportNano = System.nanoTime();
        this.awaitingTeleportRotVerify = !isSetback;

        this.lastValidLocation = target.clone();
        if (!isSetback) {
            this.lastValidGroundLocation = target.clone();
            this.teleportGraceTicks = 18;
        } else {
            this.teleportGraceTicks = 5;
        }
        this.airTicks = 0;
        this.serverAirTicks = 0;
        this.stationaryHoverTicks = 0;
        this.gravityDeviationStreak = 0;
        this.jumpTakeoffLoc = null;
        this.jumpTakeoffY = target.getY();
        this.lastDeltaY = 0.0;
        this.lastDeltaXZ = 0.0;
        this.lastHorizX = 0.0;
        this.lastHorizZ = 0.0;
        this.trackedFallDistance = 0.0;
        // Compensate timer balance for server-forced position response packet
        this.timerBalanceMs = Math.min(0.0, this.timerBalanceMs - 55.0);
    }

    public static long packBlockKey(int x, int y, int z) {
        return (((long) x & 0x3FFFFFFL) << 38) | (((long) z & 0x3FFFFFFL) << 12) | ((long) y & 0xFFFL);
    }

    public static int unpackBlockX(long packed) {
        return (int) (packed >> 38);
    }

    public static int unpackBlockY(long packed) {
        return (int) ((packed << 52) >> 52);
    }

    public static int unpackBlockZ(long packed) {
        return (int) ((packed << 26) >> 38);
    }

    public boolean isExempt(Player player, boolean exemptCreativeSpectator, boolean enableBypassPerm) {
        if (exemptCreativeSpectator) {
            switch (player.getGameMode()) {
                case CREATIVE, SPECTATOR -> { return true; }
                default -> {}
            }
        }
        return enableBypassPerm && player.hasPermission("verdict.bypass");
    }

    public double getCategoryVlSum(CheckRegistry registry, com.verdict.ac.check.CheckCategory cat) {
        double sum = 0.0;
        for (CheckRegistry.CheckInfo info : registry.getByCategory(cat)) {
            sum += getCheckVl(info.getId());
        }
        return sum;
    }
}

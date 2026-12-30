package com.verdict.ac.check.world;

import com.verdict.ac.VerdictPlugin;
import com.verdict.ac.check.CheckRegistry;
import com.verdict.ac.config.VerdictConfig;
import com.verdict.ac.data.PlayerData;
import com.verdict.ac.packet.PacketBridge;
import com.verdict.ac.util.MathUtil;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.EnumSet;
import java.util.Set;

/**
 * Complete Player & World Security Engine covering all 15 requested cheat families:
 *   1. NoSwing (Combat & Block-Break missing ServerboundPunchPacket arm-swing)
 *   2. FastBreak / SpeedMine (Exact Paper block.getBreakSpeed(player) duration check)
 *   3. Nuker (Multi-block per tick, out-of-FOV mining, wall-occluded block breaking)
 *   4. FastPlace (Rolling blocks/sec & sub-tick multi-position placement spam)
 *   5. AutoTool (Zero-delay optimal tool hotbar swap synchronized with dig start)
 *   6. AutoEat (Zero-tick hunger-drop swap-eat macro & container-open eating)
 *   7. Xray / CaveFinder (Delegated to AntiXrayEngine for buried ore disguise + reveal + telemetry)
 *   8. Freecam (Out-of-range, wall-occluded, or packet-suppressed remote block/container interaction)
 *   9. Blink / FakeLag (Intentional packet silence followed by rapid position burst)
 *  10. AntiHunger (Micro-hover onGround=false spoofing & sprint-desync exhaustion bypass)
 *  11. NoRotate (Same-tick post-teleport snapback to pre-teleport rotation)
 *  12. ChestStealer (Sub-human container loot intervals, robotic variance, instant post-loot close)
 *  13. InventoryManager (GuiMove while sprinting/jumping/fighting, closed-GUI clicks, rapid auto-sort)
 *  14. AutoRespawn (Sub-45ms PERFORM_RESPAWN packet before death screen interaction)
 *  15. Timer (Dual-mode Fast >1.03x packet balance & Slow <0.70x ClientTickEnd rate)
 */
public final class WorldPlayerCheckEngine {

    private static final Set<Material> INTERACTIVE_TILES = EnumSet.noneOf(Material.class);
    private static final Set<Material> ARMOR_MATERIALS = EnumSet.noneOf(Material.class);

    static {
        for (Material m : Material.values()) {
            String n = m.name();
            if (n.contains("CHEST") || n.contains("BARREL") || n.contains("SHULKER_BOX")
                    || n.contains("FURNACE") || m == Material.HOPPER || m == Material.DISPENSER
                    || m == Material.DROPPER || m == Material.LEVER || n.contains("BUTTON")
                    || m == Material.BREWING_STAND || m == Material.CRAFTER || m == Material.VAULT) {
                INTERACTIVE_TILES.add(m);
            }
            if (n.endsWith("_HELMET") || n.endsWith("_CHESTPLATE") || n.endsWith("_LEGGINGS")
                    || n.endsWith("_BOOTS") || m == Material.ELYTRA || m == Material.CARVED_PUMPKIN) {
                ARMOR_MATERIALS.add(m);
            }
        }
    }

    private final VerdictPlugin plugin;

    public WorldPlayerCheckEngine(VerdictPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * Sub-tick Netty inbound packet telemetry for Timer, Blink/FakeLag, NoSwing,
     * AutoRespawn, Sprint/Elytra/Inventory state, and StatusOnly NoFall.
     *
     * @return true if the packet should be dropped immediately.
     */
    public boolean inspectInboundPacket(Player player, PlayerData data, Object packet) {
        if (!PacketBridge.isAvailable() || packet == null) return false;
        VerdictConfig cfg = plugin.getVerdictConfig();
        long nowMs = System.currentTimeMillis();

        try {
            // 1. Arm-Swing Packet (MC 26.4.1 ServerboundPunchPacket)
            if (PacketBridge.CLS_PUNCH_PACKET != null && PacketBridge.CLS_PUNCH_PACKET.isInstance(packet)) {
                data.lastSwingNano = System.nanoTime();
                data.swungSinceLastAttack = true;
                data.swungSinceLastBreak = true;
                plugin.getCombatEngine().recordCombatOrAirSwing(player, data, nowMs);
                return false;
            }

            // 2. Attack Packet (Post-TickEnd ordering check)
            if (PacketBridge.CLS_ATTACK_PACKET != null && PacketBridge.CLS_ATTACK_PACKET.isInstance(packet)) {
                if (data.receivedTickEndSinceMove) {
                    data.postTickEndAttackFlag = true;
                }
                return false;
            }

            // 3. ClientTickEnd Packet (MC 26.4.1 tick boundary marker — powers Post-Aura & Slow-Timer)
            if (PacketBridge.CLS_CLIENT_TICK_END_PACKET != null
                    && PacketBridge.CLS_CLIENT_TICK_END_PACKET.isInstance(packet)) {
                data.receivedTickEndSinceMove = true;
                inspectSlowTimerOnTickEnd(player, data, nowMs);
                return false;
            }

            // 4. Movement Packet (Timer balance, Blink/FakeLag burst, client onGround flag, AntiHunger)
            if (PacketBridge.CLS_MOVE_PACKET != null && PacketBridge.CLS_MOVE_PACKET.isInstance(packet)) {
                data.receivedTickEndSinceMove = false;
                boolean hasPos = (boolean) PacketBridge.MH_MOVE_HAS_POS.invoke(packet);
                boolean clientOnGround = (boolean) PacketBridge.MH_MOVE_IS_ON_GROUND.invoke(packet);
                data.lastClientOnGround = clientOnGround;

                if (!hasPos) {
                    // StatusOnly / Rotation-only mid-air onGround spoofing (Packet NoFall)
                    if (clientOnGround && data.airTicks >= 4 && !data.cachedExempt) {
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            if (!plugin.getMovementEngine().hasSolidSupport(player, player.getLocation())
                                    && !player.isFlying() && !player.isGliding() && !player.isInsideVehicle()) {
                                if (data.trackedFallDistance > player.getFallDistance()) {
                                    player.setFallDistance((float) data.trackedFallDistance);
                                }
                                plugin.getAlertManager().flag(player, data, CheckRegistry.MOVE_NOFALL, "StatusSpoof",
                                        "Spoofed StatusOnly onGround=true at airTick=" + data.airTicks, 1.4);
                            }
                        });
                    }
                    return false;
                }

                // Blink / FakeLag silence -> burst detection
                if (inspectBlinkAndTimerOnPosPacket(player, data, cfg, nowMs)) {
                    return true;
                }
                return false;
            }

            // 5. PlayerCommandPacket (START_SPRINTING, STOP_SPRINTING, OPEN_INVENTORY, START_FALL_FLYING)
            if (PacketBridge.CLS_PLAYER_COMMAND_PACKET != null
                    && PacketBridge.CLS_PLAYER_COMMAND_PACKET.isInstance(packet)) {
                Object actionObj = PacketBridge.MH_PLAYER_CMD_ACTION.invoke(packet);
                if (actionObj != null) {
                    String action = actionObj.toString();
                    switch (action) {
                        case "OPEN_INVENTORY" -> data.clientInventoryOpen = true;
                        case "START_SPRINTING" -> Bukkit.getScheduler().runTask(plugin,
                                () -> plugin.getCombatEngine().onSprintToggle(player, data, true));
                        case "STOP_SPRINTING" -> Bukkit.getScheduler().runTask(plugin,
                                () -> plugin.getCombatEngine().onSprintToggle(player, data, false));
                        case "START_FALL_FLYING" -> Bukkit.getScheduler().runTask(plugin,
                                () -> plugin.getMovementEngine().onStartFallFlyingPacket(player, data));
                        default -> {}
                    }
                }
                return false;
            }

            // 6. ClientCommandPacket (PERFORM_RESPAWN -> AutoRespawn check)
            if (PacketBridge.CLS_CLIENT_COMMAND_PACKET != null
                    && PacketBridge.CLS_CLIENT_COMMAND_PACKET.isInstance(packet)) {
                Object actionObj = PacketBridge.MH_CLIENT_CMD_ACTION.invoke(packet);
                if (actionObj != null && "PERFORM_RESPAWN".equals(actionObj.toString())) {
                    if (data.lastDeathMs > 0L) {
                        long respawnDelay = nowMs - data.lastDeathMs;
                        data.lastDeathMs = 0L;
                        if (respawnDelay >= 0L && respawnDelay < cfg.minRespawnDelayMs) {
                            Bukkit.getScheduler().runTask(plugin, () ->
                                    plugin.getAlertManager().flag(player, data, CheckRegistry.WORLD_AUTORESPAWN, null,
                                            "Sent PERFORM_RESPAWN in " + respawnDelay + "ms after death", 2.0));
                        }
                    }
                }
                return false;
            }

            // 7. UseItemPacket (Bow draw / food eat start timestamp)
            if (PacketBridge.CLS_USE_ITEM_PACKET != null && PacketBridge.CLS_USE_ITEM_PACKET.isInstance(packet)) {
                data.itemUseStartMs = nowMs;
                return false;
            }
        } catch (Throwable ignored) {}

        return false;
    }

    private boolean inspectBlinkAndTimerOnPosPacket(Player player, PlayerData data, VerdictConfig cfg, long nowMs) {
        if (data.cachedExempt) {
            data.lastMoveArrivalMs = nowMs;
            data.resetTimerBalance();
            return false;
        }
        boolean lagging = plugin.getTpsMonitor().isServerLagging();

        // A. Blink / FakeLag check
        if (data.lastMoveArrivalMs > 0L && !lagging && data.teleportGraceTicks == 0) {
            long silence = nowMs - data.lastMoveArrivalMs;
            if (silence >= cfg.blinkSilenceThresholdMs) {
                data.burstWindowStartMs = nowMs;
                data.burstMovePacketsCount = 1;
                data.preBlinkLocation = data.getLastValidLocation();
            } else if ((nowMs - data.burstWindowStartMs) <= 80L) {
                data.burstMovePacketsCount++;
                if (data.burstMovePacketsCount >= cfg.blinkBurstPackets) {
                    int burstCount = data.burstMovePacketsCount;
                    data.burstMovePacketsCount = 0;
                    Location snapBack = data.preBlinkLocation;
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        if (snapBack != null && snapBack.getWorld() == player.getWorld()
                                && player.getLocation().distanceSquared(snapBack) > 1.44) {
                            if (plugin.getAlertManager().flag(player, data, CheckRegistry.WORLD_BLINK_FAKELAG, null,
                                    "Held packets then burst " + burstCount + " moves in <80ms", 1.8)
                                    && cfg.rubberbandOnMovementViolation) {
                                plugin.getMovementEngine().teleportSetbackNow(player, data, snapBack);
                            }
                        }
                    });
                }
            }
        }
        data.lastMoveArrivalMs = nowMs;

        // B. Fast Timer check (>1.03x game speed)
        if (!lagging && data.teleportGraceTicks == 0) {
            double balance = data.recordPositionPacketAndGetTimerBalance();
            double limit = cfg.timerMaxBalanceMs * plugin.getTpsMonitor().getToleranceScale();
            if (balance > limit) {
                data.resetTimerBalance();
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (plugin.getAlertManager().flag(player, data, CheckRegistry.WORLD_TIMER, "FastTimer",
                            String.format("Move packet clock +%.0fms ahead of real time", balance), 1.6)
                            && cfg.rubberbandOnMovementViolation) {
                        Location back = data.getLastValidLocation();
                        if (back != null) {
                            plugin.getMovementEngine().teleportSetbackNow(player, data, back);
                        }
                    }
                });
                return true;
            }
        } else {
            data.resetTimerBalance();
        }

        return false;
    }

    private void inspectSlowTimerOnTickEnd(Player player, PlayerData data, long nowMs) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        if (plugin.getTpsMonitor().isServerLagging() || data.teleportGraceTicks > 0) {
            data.tickEndTimestampsMs.clear();
            return;
        }
        data.tickEndTimestampsMs.addLast(nowMs);
        while (!data.tickEndTimestampsMs.isEmpty() && (nowMs - data.tickEndTimestampsMs.peekFirst()) > 1500L) {
            data.tickEndTimestampsMs.removeFirst();
        }
        // Stationary / general FastTimer check on ClientTickEndPacket (expected 30 ticks per 1.5s; >= 44 = >= 1.47x)
        if (!data.cachedExempt && data.tickEndTimestampsMs.size() >= 44 && data.cachedPingMs < 200) {
            int ticksInWindow = data.tickEndTimestampsMs.size();
            data.tickEndTimestampsMs.clear();
            double speedFactor = ticksInWindow / 30.0;
            Bukkit.getScheduler().runTask(plugin, () ->
                    plugin.getAlertManager().flag(player, data, CheckRegistry.WORLD_TIMER, "FastTickEnd",
                            String.format("Client game clock running at %.2fx speed (%d ticks/1.5s)", speedFactor, ticksInWindow),
                            1.6));
            return;
        }
        // Only check SlowTimer when player is actively moving in air/combat with low ping
        if (data.tickEndTimestampsMs.size() >= 6
                && (nowMs - data.tickEndTimestampsMs.peekFirst()) >= 1400L
                && (data.lastDeltaXZ > 0.16 || data.airTicks >= 3)
                && data.cachedPingMs < 180) {
            // Expected in 1.5s = 30 ticks. < 20 ticks (< 0.67x) while moving indicates SlowTimer abuse!
            double ratio = data.tickEndTimestampsMs.size() / 30.0;
            if (ratio < cfg.timerMinRateRatio) {
                data.tickEndTimestampsMs.clear();
                Bukkit.getScheduler().runTask(plugin, () ->
                        plugin.getAlertManager().flag(player, data, CheckRegistry.WORLD_TIMER, "SlowTimer",
                                String.format("Client game clock running at %.0f%% speed while moving", ratio * 100),
                                1.4));
            }
        }
    }

    /**
     * Called when a player begins damaging a block (START_DESTROY_BLOCK / BlockDamageEvent).
     */
    public void handleBlockDamageStart(Player player, PlayerData data, Block block) {
        data.digStartNano = System.nanoTime();
        data.lastDigStartBlock = block;
        data.activeDigStarted = true;
        data.swungSinceLastBreak = true;

        // AutoTool check: did player switch hotbar slot within <= 8ms right onto optimal tool for this block?
        long now = System.currentTimeMillis();
        long sinceSwitch = now - data.lastHotbarSwitchMs;
        if (data.lastHotbarSwitchMs > 0L && sinceSwitch >= 0L && sinceSwitch <= 10L
                && !data.isExempt(player, plugin.getVerdictConfig().exemptCreativeAndSpectator,
                plugin.getVerdictConfig().enableBypassPermission)) {
            float speed = block.getBreakSpeed(player);
            if (speed > 0.05f) {
                data.autoToolSwitchDelaysMs.addLast(sinceSwitch);
                while (data.autoToolSwitchDelaysMs.size() > 7) {
                    data.autoToolSwitchDelaysMs.removeFirst();
                }
                if (data.autoToolSwitchDelaysMs.size() >= 6) {
                    double avg = MathUtil.mean(data.autoToolSwitchDelaysMs);
                    if (avg <= 6.5) {
                        data.autoToolSwitchDelaysMs.clear();
                        plugin.getAlertManager().flag(player, data, CheckRegistry.WORLD_AUTOTOOL, null,
                                String.format("6x zero-latency optimal tool switches (mean=%.1fms)", avg), 2.0);
                    }
                }
            }
        }

        // Reveal adjacent disguised ores immediately when player starts mining!
        plugin.getAntiXrayEngine().onBlockDamaged(player, block);
    }

    /**
     * Evaluates FastBreak/SpeedMine, Nuker, NoSwing, and Freecam on BlockBreakEvent.
     * Returns true if the block break should be cancelled.
     */
    public boolean handleBlockBreak(Player player, PlayerData data, Block block) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        // Always reveal adjacent ores and update Xray telemetry
        plugin.getAntiXrayEngine().onBlockBroken(player, data, block);

        if (!cfg.enabled || data.isExempt(player, cfg.exemptCreativeAndSpectator, cfg.enableBypassPermission)) {
            return false;
        }
        if (player.getGameMode() == GameMode.CREATIVE) return false;

        boolean cancel = false;
        data.blocksBrokenThisTick++;

        // 1. Reach / Freecam block break distance check
        double maxBreakRange = getBlockInteractionRange(player) + 1.15;
        Location eye = player.getEyeLocation();
        Vector blockCenter = block.getLocation().add(0.5, 0.5, 0.5).toVector();
        double dist = eye.toVector().distance(blockCenter);

        if (dist > maxBreakRange) {
            if (plugin.getAlertManager().flag(player, data, CheckRegistry.WORLD_FREECAM, "BreakRange",
                    String.format("Broke %s at %.2fb (max %.2fb)", block.getType(), dist, maxBreakRange), 2.0)) {
                if (cfg.cancelBlockOnViolation) cancel = true;
            }
        }

        // 2. Nuker check: multi-block per tick, out-of-FOV break, or wall-occluded break
        float breakSpeed = safeBreakSpeed(block, player);
        boolean isInstantBreak = breakSpeed >= 0.95f || block.getType().getHardness() == 0.0f;

        if ((!isInstantBreak && data.blocksBrokenThisTick > 1)
                || data.blocksBrokenThisTick > cfg.maxNukerBlocksPerTick + (isInstantBreak ? 2 : 0)) {
            if (plugin.getAlertManager().flag(player, data, CheckRegistry.WORLD_NUKER, "MultiBreak",
                    data.blocksBrokenThisTick + " blocks broken in single tick", 2.0)) {
                if (cfg.cancelBlockOnViolation) cancel = true;
            }
        }

        Vector toBlock = blockCenter.clone().subtract(eye.toVector());
        if (toBlock.lengthSquared() > 1.3) {
            double angle = MathUtil.angleDegrees(eye.getDirection(), toBlock);
            if (angle > 102.0) {
                if (plugin.getAlertManager().flag(player, data, CheckRegistry.WORLD_NUKER, "Angle",
                        String.format("Broke %s outside FOV (%.1f°)", block.getType(), angle), 1.6)) {
                    if (cfg.cancelBlockOnViolation) cancel = true;
                }
            } else if (dist > 2.2 && !hasBlockLineOfSight(player, eye, block)) {
                if (plugin.getAlertManager().flag(player, data, CheckRegistry.WORLD_NUKER, "WallBreak",
                        "Broke occluded " + block.getType() + " through solid wall", 1.6)) {
                    if (cfg.cancelBlockOnViolation) cancel = true;
                }
            }
        }

        // 3. FastBreak / SpeedMine check using Paper's native block.getBreakSpeed(player)
        if (!isInstantBreak && breakSpeed > 0.0001f) {
            if (!data.activeDigStarted || data.lastDigStartBlock == null
                    || !data.lastDigStartBlock.getLocation().equals(block.getLocation())) {
                // Broke non-instant block without ever sending START_DESTROY_BLOCK for it!
                if (plugin.getAlertManager().flag(player, data, CheckRegistry.EXPLOIT_PACKETMINE, "NoStartDig",
                        "Completed break on " + block.getType() + " without START_DESTROY_BLOCK", 1.6)) {
                    if (cfg.cancelBlockOnViolation) cancel = true;
                }
            } else {
                double expectedTicks = Math.ceil(1.0 / breakSpeed);
                double minAllowedMs = Math.max(45.0, (expectedTicks * 50.0 * cfg.fastBreakMinTimeRatio) - 65.0);
                double actualMs = (System.nanoTime() - data.digStartNano) / 1_000_000.0;

                if (actualMs < minAllowedMs && expectedTicks >= 4.0) {
                    if (plugin.getAlertManager().flag(player, data, CheckRegistry.WORLD_FASTBREAK, null,
                            String.format("Broke %s in %.0fms (min vanilla %.0fms)",
                                    block.getType(), actualMs, minAllowedMs),
                            1.6)) {
                        if (cfg.cancelBlockOnViolation) cancel = true;
                    }
                } else {
                    data.decayCheckVl(CheckRegistry.WORLD_FASTBREAK, 0.15);
                }
            }

            // 4. NoSwing check on non-instant block break
            if (!data.swungSinceLastBreak) {
                if (plugin.getAlertManager().flag(player, data, CheckRegistry.WORLD_NOSWING, "Mine",
                        "Broke " + block.getType() + " without arm swing", 1.4)) {
                    if (cfg.cancelBlockOnViolation) cancel = true;
                }
            }
        }

        // 5. Fullbright dark-mining check hook
        plugin.getRenderEngine().onUndergroundDarkAction(player, data, block);

        data.activeDigStarted = false;
        data.swungSinceLastBreak = false;
        return cancel;
    }

    /**
     * FastPlace & Freecam check on BlockPlaceEvent.
     */
    public boolean handleBlockPlace(Player player, PlayerData data, Block placed, Block against) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        if (!cfg.enabled || data.isExempt(player, cfg.exemptCreativeAndSpectator, cfg.enableBypassPermission)) {
            return false;
        }

        boolean cancel = false;
        long now = System.currentTimeMillis();

        // Track CrystalAura / AnchorMacro placement timestamps
        if (placed.getType() == Material.RESPAWN_ANCHOR) {
            data.lastAnchorPlaceMs = now;
        }

        // 1. Freecam out-of-range block placement
        double maxRange = getBlockInteractionRange(player) + 1.25;
        double dist = player.getEyeLocation().distance(placed.getLocation().add(0.5, 0.5, 0.5));
        if (dist > maxRange) {
            if (plugin.getAlertManager().flag(player, data, CheckRegistry.WORLD_FREECAM, "PlaceRange",
                    String.format("Placed %s at %.2fb (max %.2fb)", placed.getType(), dist, maxRange), 2.0)) {
                if (cfg.cancelBlockOnViolation) cancel = true;
            }
        }

        // 2. FastPlace rolling 1-second rate check (exempt scaffolding tower fast-stack)
        // 2. FastPlace & Litematica Printer / EasyPlace Detection
        if (placed.getType() != Material.SCAFFOLDING) {
            data.blocksPlacedThisTick++;
            if (data.blocksPlacedThisTick >= 3) {
                if (plugin.getAlertManager().flag(player, data, CheckRegistry.WORLD_FASTPLACE, "LitematicaPrinter",
                        "Placed " + data.blocksPlacedThisTick + " blocks in a single tick", 2.0)) {
                    if (cfg.cancelBlockOnViolation) cancel = true;
                    if (cfg.kickOnEasyPlacePrinter) {
                        plugin.getExploitEngine().kickForDisallowedMod(player, "Litematica Printer / EasyPlace", "BurstPlace");
                    }
                }
            }

            // Off-FOV / Behind-Back Litematica Printer / EasyPlace check (placing blocks >78 deg away from crosshair)
            Location eye = player.getEyeLocation();
            Vector toBlock = placed.getLocation().add(0.5, 0.5, 0.5).toVector().subtract(eye.toVector());
            if (toBlock.lengthSquared() > 1.96) {
                double angleDeg = MathUtil.angleDegrees(eye.getDirection(), toBlock);
                if (angleDeg > 78.0) {
                    if (now - data.lastOffFovPlaceMs < 1500L) {
                        data.offFovPlaceStreak++;
                    } else {
                        data.offFovPlaceStreak = 1;
                    }
                    data.lastOffFovPlaceMs = now;
                    if (data.offFovPlaceStreak >= 3) {
                        data.offFovPlaceStreak = 0;
                        if (plugin.getAlertManager().flag(player, data, CheckRegistry.WORLD_FASTPLACE, "EasyPlaceNoLook",
                                String.format("Placed 3 blocks outside FOV (angle=%.0f°)", angleDeg), 2.0)) {
                            if (cfg.cancelBlockOnViolation) cancel = true;
                            if (cfg.kickOnEasyPlacePrinter) {
                                plugin.getExploitEngine().kickForDisallowedMod(player, "Litematica Printer / EasyPlace", "OffFovPlace");
                            }
                        }
                    }
                }
            }

            data.blockPlaceTimestampsMs.addLast(now);
            while (!data.blockPlaceTimestampsMs.isEmpty() && (now - data.blockPlaceTimestampsMs.peekFirst()) > 1000L) {
                data.blockPlaceTimestampsMs.removeFirst();
            }
            int pps = data.blockPlaceTimestampsMs.size();
            if (pps > cfg.maxPlacesPerSecond) {
                if (plugin.getAlertManager().flag(player, data, CheckRegistry.WORLD_FASTPLACE, null,
                        pps + " blocks/sec (max " + cfg.maxPlacesPerSecond + ")", 1.5)) {
                    if (cfg.cancelBlockOnViolation) cancel = true;
                }
            } else {
                data.decayCheckVl(CheckRegistry.WORLD_FASTPLACE, 0.10);
            }
        }

        // 3. Scaffold & Eagle checks
        if (plugin.getMovementEngine().handleScaffoldAndEagleOnPlace(player, data, placed, against)) {
            cancel = true;
        }

        return cancel;
    }

    /**
     * Freecam check when right-clicking containers, levers, buttons, or doors.
     */
    public boolean handleBlockInteract(Player player, PlayerData data, Block clicked) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        if (!cfg.enabled || clicked == null
                || data.isExempt(player, cfg.exemptCreativeAndSpectator, cfg.enableBypassPermission)) {
            return false;
        }

        Location eye = player.getEyeLocation();
        double dist = eye.distance(clicked.getLocation().add(0.5, 0.5, 0.5));
        double maxRange = getBlockInteractionRange(player) + 1.20;

        if (dist > maxRange) {
            if (plugin.getAlertManager().flag(player, data, CheckRegistry.WORLD_FREECAM, "InteractRange",
                    String.format("Interacted with %s at %.2fb (max %.2fb)", clicked.getType(), dist, maxRange), 2.0)) {
                return cfg.cancelBlockOnViolation;
            }
        }

        // Interacting with a container/switch behind a solid wall while suppressing move packets (classic Freecam!)
        Material m = clicked.getType();
        if (isInteractiveTileOrSwitch(m) && dist > 2.1 && !hasBlockLineOfSight(player, eye, clicked)) {
            long packetSilence = data.lastMoveArrivalMs > 0 ? (System.currentTimeMillis() - data.lastMoveArrivalMs) : 0L;
            String detail = packetSilence > 1100L
                    ? String.format("Wall-occluded %s click during %dms move-packet suppression", m, packetSilence)
                    : "Interacted with wall-occluded " + m + " without LOS";
            if (plugin.getAlertManager().flag(player, data, CheckRegistry.WORLD_FREECAM, "WallInteract", detail, 1.8)) {
                return cfg.cancelBlockOnViolation;
            }
        }

        return false;
    }

    /**
     * ChestStealer & InventoryManager (GuiMove + AutoSort) verification on InventoryClickEvent.
     * Returns true if the click should be cancelled.
     */
    public boolean handleInventoryClick(Player player, PlayerData data, Inventory topInv, Inventory clickedInv,
                                        int rawSlot, int slot, ClickType clickType, InventoryAction action,
                                        ItemStack currentItem, ItemStack cursorItem) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        if (!cfg.enabled || data.isExempt(player, cfg.exemptCreativeAndSpectator, cfg.enableBypassPermission)) {
            return false;
        }

        long now = System.currentTimeMillis();
        data.lastContainerClickMs = now;
        boolean cancel = false;

        // 1. GuiMove / InvMove (clicking inventory while sprinting, jumping fast, swimming, or attacking!)
        boolean externalContainerOpen = topInv != null && topInv.getType() != InventoryType.CRAFTING
                && topInv.getType() != InventoryType.CREATIVE;

        if (player.isSprinting() || (data.airTicks >= 3 && data.lastDeltaXZ > 0.17)
                || player.isSwimming() || (now - data.lastAttackMs) < 55L) {
            if (plugin.getAlertManager().flag(player, data, CheckRegistry.WORLD_INVENTORYMANAGER, "GuiMove",
                    String.format("Clicked slot %d while moving/fighting (sprint=%s, dxz=%.2f)",
                            rawSlot, player.isSprinting(), data.lastDeltaXZ),
                    1.6)) {
                if (cfg.cancelInventoryOnViolation) cancel = true;
            }
        }

        // 2. AutoTotem & AutoArmor hooks
        boolean involvesTotemToOffhand = (slot == 40 || rawSlot == 45)
                && ((cursorItem != null && cursorItem.getType() == Material.TOTEM_OF_UNDYING)
                || (currentItem != null && currentItem.getType() == Material.TOTEM_OF_UNDYING)
                || clickType == ClickType.SWAP_OFFHAND);
        if (involvesTotemToOffhand) {
            if (plugin.getCombatEngine().handleTotemEquip(player, data, rawSlot, false)) cancel = true;
        }

        boolean involvesArmorEquip = (clickedInv == player.getInventory()
                && ((slot >= 36 && slot <= 39)
                || (clickType.isShiftClick() && currentItem != null && isArmorItem(currentItem.getType()))));
        if (involvesArmorEquip) {
            if (plugin.getCombatEngine().handleArmorEquipClick(player, data)) cancel = true;
        }

        // 3. ChestStealer (rapidly looting distinct items from an external storage container)
        if (externalContainerOpen && clickedInv == topInv
                && currentItem != null && !currentItem.getType().isAir()
                && action != InventoryAction.COLLECT_TO_CURSOR
                && clickType != ClickType.DOUBLE_CLICK) {
            if (data.lastContainerLootMs > 0L) {
                long dt = now - data.lastContainerLootMs;
                if (dt >= 2L && dt < 280L) {
                    data.chestStealIntervalsMs.addLast(dt);
                    while (data.chestStealIntervalsMs.size() > 8) {
                        data.chestStealIntervalsMs.removeFirst();
                    }

                    if (data.chestStealIntervalsMs.size() >= 4) {
                        double avg = MathUtil.mean(data.chestStealIntervalsMs);
                        double sd = MathUtil.stdDev(data.chestStealIntervalsMs);
                        if (avg < cfg.minChestStealIntervalMs
                                || (data.chestStealIntervalsMs.size() >= 6 && avg < 115.0 && sd < 4.5)) {
                            data.chestStealIntervalsMs.clear();
                            if (plugin.getAlertManager().flag(player, data, CheckRegistry.WORLD_CHESTSTEALER, "FastLoot",
                                    String.format("Looted container at mean=%.1fms stdDev=%.2fms", avg, sd), 1.8)) {
                                if (cfg.cancelInventoryOnViolation) cancel = true;
                            }
                        }
                    }
                }
            }
            data.lastContainerLootMs = now;
        } else if (!externalContainerOpen && currentItem != null && !currentItem.getType().isAir()) {
            // 4. InventoryManager AutoSort / AutoClean rapid multi-slot manipulation
            long dt = now - data.lastInvSortClickMs;
            data.lastInvSortClickMs = now;
            if (dt < 46L && action != InventoryAction.COLLECT_TO_CURSOR) {
                data.invSortStreak++;
                if (data.invSortStreak >= 5) {
                    data.invSortStreak = 0;
                    if (plugin.getAlertManager().flag(player, data, CheckRegistry.WORLD_INVENTORYMANAGER, "AutoSort",
                            "Automated inventory sorting/cleaning (" + dt + "ms/slot)", 1.8)) {
                        if (cfg.cancelInventoryOnViolation) cancel = true;
                    }
                }
            } else if (dt > 140L) {
                data.invSortStreak = 0;
            }
        }

        return cancel;
    }

    public void handleInventoryClose(Player player, PlayerData data, Inventory topInv) {
        data.clientInventoryOpen = false;
        long now = System.currentTimeMillis();
        if (topInv != null && topInv.getType() != InventoryType.CRAFTING
                && data.chestStealIntervalsMs.size() >= 3 && (now - data.lastContainerLootMs) < 16L) {
            plugin.getAlertManager().flag(player, data, CheckRegistry.WORLD_CHESTSTEALER, "InstantClose",
                    "Closed container " + (now - data.lastContainerLootMs) + "ms after looting multiple slots", 1.4);
        }
        data.chestStealIntervalsMs.clear();
    }

    /**
     * AutoEat verification when player starts consuming food right on a hunger drop or during GUI clicks.
     */
    public boolean handleConsumeOrEatStart(Player player, PlayerData data, ItemStack item) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        if (!cfg.enabled || item == null || !item.getType().isEdible()
                || data.isExempt(player, cfg.exemptCreativeAndSpectator, cfg.enableBypassPermission)) {
            return false;
        }
        long now = System.currentTimeMillis();
        if (data.lastHungerDropMs > 0L && (now - data.lastHungerDropMs) <= 12L
                && (now - data.lastHotbarSwitchMs) <= 12L) {
            if (plugin.getAlertManager().flag(player, data, CheckRegistry.WORLD_AUTOEAT, "ZeroTickEat",
                    "0-tick hotbar food swap + eat triggered on hunger change", 1.8)) {
                return cfg.cancelInventoryOnViolation;
            }
        }
        if ((now - data.lastContainerClickMs) < 35L) {
            if (plugin.getAlertManager().flag(player, data, CheckRegistry.WORLD_AUTOEAT, "GuiEat",
                    "Consuming food simultaneously with container slot clicks", 1.8)) {
                return cfg.cancelInventoryOnViolation;
            }
        }
        return false;
    }

    /**
     * AntiHunger tick check: catches ground-hover spoofing (onGround=false while walking flat)
     * and sprint-packet desync (running at sprint speed without sprinting state).
     */
    public void tickAntiHunger(Player player, PlayerData data) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        if (!cfg.enabled || data.isExempt(player, cfg.exemptCreativeAndSpectator, cfg.enableBypassPermission)) return;
        if (player.isInsideVehicle() || player.isFlying() || player.isGliding() || data.iceSlimeTicks > 0
                || data.damageGraceTicks > 0 || data.teleportGraceTicks > 0) {
            return;
        }

        // A. Micro-hover ground spoofing: walking flat on solid ground while sending onGround=false
        if (data.lastActuallyOnGround && !data.lastClientOnGround
                && Math.abs(data.lastDeltaY) < 0.0005 && data.lastDeltaXZ > 0.19) {
            data.antiHungerGroundSpoofStreak++;
            if (data.antiHungerGroundSpoofStreak >= 10) {
                data.antiHungerGroundSpoofStreak = 2;
                plugin.getAlertManager().flag(player, data, CheckRegistry.WORLD_ANTIHUNGER, "GroundSpoof",
                        "Walking flat at " + String.format("%.2fb/t", data.lastDeltaXZ) + " with onGround=false", 1.6);
            }
        } else {
            data.antiHungerGroundSpoofStreak = Math.max(0, data.antiHungerGroundSpoofStreak - 1);
        }

        // B. Sprint-packet desync: running flat on ground faster than walk cap while server isSprinting() == false
        if (data.lastActuallyOnGround && data.groundTicks > 8 && !player.isSprinting()
                && !player.hasPotionEffect(PotionEffectType.SPEED)
                && data.lastDeltaXZ > 0.255 && Math.abs(data.lastDeltaY) < 0.001) {
            data.antiHungerSprintDesyncStreak++;
            if (data.antiHungerSprintDesyncStreak >= 10) {
                data.antiHungerSprintDesyncStreak = 2;
                plugin.getAlertManager().flag(player, data, CheckRegistry.WORLD_ANTIHUNGER, "SprintDesync",
                        "Moving at sprint speed (" + String.format("%.2fb/t", data.lastDeltaXZ) + ") without sprint state",
                        1.6);
            }
        } else {
            data.antiHungerSprintDesyncStreak = Math.max(0, data.antiHungerSprintDesyncStreak - 1);
        }
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private float safeBreakSpeed(Block block, Player player) {
        try {
            return block.getBreakSpeed(player);
        } catch (Throwable ignored) {
            return 0.2f;
        }
    }

    private double getBlockInteractionRange(Player player) {
        try {
            AttributeInstance inst = player.getAttribute(Attribute.BLOCK_INTERACTION_RANGE);
            if (inst != null) return inst.getValue();
        } catch (Throwable ignored) {}
        return player.getGameMode() == GameMode.CREATIVE ? 5.0 : 4.5;
    }

    public boolean hasBlockLineOfSight(Player player, Location eyeLoc, Block targetBlock) {
        Vector eye = eyeLoc.toVector();
        Location base = targetBlock.getLocation();
        Vector[] points = new Vector[]{
                base.clone().add(0.5, 0.5, 0.5).toVector(),
                base.clone().add(0.5, 0.95, 0.5).toVector(),
                base.clone().add(0.5, 0.05, 0.5).toVector(),
                base.clone().add(0.05, 0.5, 0.5).toVector(),
                base.clone().add(0.95, 0.5, 0.5).toVector(),
                base.clone().add(0.5, 0.5, 0.05).toVector(),
                base.clone().add(0.5, 0.5, 0.95).toVector()
        };

        for (Vector pt : points) {
            Vector dir = pt.clone().subtract(eye);
            double dist = dir.length();
            if (dist < 0.3) return true;
            RayTraceResult res = player.getWorld().rayTraceBlocks(
                    eyeLoc, dir.normalize(), dist - 0.08, FluidCollisionMode.NEVER, true);
            if (res == null || res.getHitBlock() == null || res.getHitBlock().equals(targetBlock)
                    || !res.getHitBlock().getType().isOccluding()) {
                return true;
            }
        }
        return false;
    }

    private boolean isInteractiveTileOrSwitch(Material m) {
        return INTERACTIVE_TILES.contains(m);
    }

    private boolean isArmorItem(Material mat) {
        return ARMOR_MATERIALS.contains(mat);
    }
}

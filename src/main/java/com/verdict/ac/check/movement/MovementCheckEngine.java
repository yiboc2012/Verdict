package com.verdict.ac.check.movement;

import com.verdict.ac.VerdictPlugin;
import com.verdict.ac.check.CheckRegistry;
import com.verdict.ac.check.world.AntiXrayEngine;
import com.verdict.ac.config.VerdictConfig;
import com.verdict.ac.data.PlayerData;
import com.verdict.ac.util.MathUtil;
import io.papermc.paper.math.Position;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Boat;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Complete Movement Physics Engine covering all 18 requested movement cheat families:
 *   1. Fly / Flight (Ascent, Hover, Glide/SlowFall, Packetless Server-Tick Hover)
 *   2. Jetpack (Mid-air upward acceleration thrust pulses)
 *   3. ElytraFly (Unboosted climb/hover, aerodynamic speed cap, recast packet spam)
 *   4. Speed (Friction, momentum, ceiling-jump, ice/slime, fluid, attribute & KeepSprint predictor)
 *   5. BunnyHop / Bhop (LowHop takeoff <0.385 dy & excessive airborne horizontal acceleration)
 *   6. Step (Single-tick ground step > Attribute.STEP_HEIGHT)
 *   7. Spider (Sustained wall-climb ascent on non-climbable solid surfaces)
 *   8. NoFall (Packet onGround spoofing, NoGround spoofing, authoritative fall-damage restoration)
 *   9. Jesus (Water/lava surface walking, flat hover, micro-bobbing)
 *  10. BoatFly (Airborne vehicle ascent/hover & excessive non-ice vehicle speed)
 *  11. SafeWalk (Repeated non-sneaking exact AABB overhang clamp stops at high speed)
 *  12. Scaffold (Sprint-bridging, 1-tick downward pitch snap tower/telly, impossible block face)
 *  13. Eagle / FastBridge (Robotic 1-tick sneak-unsneak bridging macro variance)
 *  14. LongJump (Excessive takeoff impulse & total jump-arc horizontal span)
 *  15. HighJump (Single-tick dy & total jump-apex vertical height exceeding JUMP_STRENGTH + Jump Boost)
 *  16. Phase / Clip / VClip (Swept-segment solid wall traversal & floor/ceiling vertical clipping)
 *  17. NoSlow / NoWeb (Full speed while using items & full speed through cobwebs/berry bushes)
 *  18. Strafe (Mid-air horizontal vector reversal exceeding 0.026 vanilla air-strafe physics)
 *  19. AirJump (Fresh upward jump impulse initiated in mid-air)
 *  20. Parkour (Zero-variance pixel-perfect block-edge jump takeoff macro)
 */
public final class MovementCheckEngine {

    private static final Set<Material> ICE_SLIME_BEDS = EnumSet.noneOf(Material.class);
    private static final Set<Material> STAIRS_SLABS_HONEY = EnumSet.noneOf(Material.class);
    private static final Set<Material> IMPASSABLE_EXCEPTIONS = EnumSet.noneOf(Material.class);
    private static final Set<Material> SPECIAL_MOVEMENT_BLOCKS = EnumSet.of(
            Material.WATER, Material.LAVA, Material.BUBBLE_COLUMN,
            Material.LADDER, Material.VINE, Material.SCAFFOLDING,
            Material.TWISTING_VINES, Material.TWISTING_VINES_PLANT,
            Material.WEEPING_VINES, Material.WEEPING_VINES_PLANT,
            Material.CAVE_VINES, Material.CAVE_VINES_PLANT,
            Material.COBWEB, Material.POWDER_SNOW,
            Material.HONEY_BLOCK, Material.SWEET_BERRY_BUSH
    );

    static {
        ICE_SLIME_BEDS.add(Material.ICE);
        ICE_SLIME_BEDS.add(Material.PACKED_ICE);
        ICE_SLIME_BEDS.add(Material.BLUE_ICE);
        ICE_SLIME_BEDS.add(Material.FROSTED_ICE);
        ICE_SLIME_BEDS.add(Material.SLIME_BLOCK);

        for (Material m : Material.values()) {
            String n = m.name();
            if (n.endsWith("_BED")) ICE_SLIME_BEDS.add(m);
            if (n.contains("STAIRS") || n.contains("SLAB") || n.contains("HONEY") || n.contains("SOUL_SAND")) {
                STAIRS_SLABS_HONEY.add(m);
            }
            if (n.contains("DOOR") || n.contains("GATE") || n.contains("TRAPDOOR")
                    || n.contains("SLAB") || n.contains("STAIRS") || n.contains("SAND")
                    || n.contains("GRAVEL") || n.contains("CONCRETE_POWDER") || n.contains("PISTON")
                    || n.contains("SHULKER") || n.contains("SCAFFOLDING")) {
                IMPASSABLE_EXCEPTIONS.add(m);
            }
        }
    }

    private final VerdictPlugin plugin;

    public MovementCheckEngine(VerdictPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * Evaluates a player movement step from -> to.
     * Returns a setback Location if the movement violates checks and mitigation is enabled, or null if valid.
     */
    public Location handlePlayerMove(Player player, PlayerData data, Location from, Location to) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        if (!cfg.enabled) return null;

        // Always update rotation telemetry for AimAssist GCD / Snap analysis
        if (from.getYaw() != to.getYaw() || from.getPitch() != to.getPitch()) {
            plugin.getCombatEngine().onRotationUpdate(
                    player, data, from.getYaw(), from.getPitch(), to.getYaw(), to.getPitch());
        }

        if (from.getWorld() != to.getWorld()) {
            data.onServerTeleport(to, false);
            return null;
        }

        // Verify NoRotate right after server-initiated teleport
        if (data.awaitingTeleportRotVerify) {
            checkNoRotateAfterTeleport(player, data, to);
        }

        if (data.isExempt(player, cfg.exemptCreativeAndSpectator, cfg.enableBypassPermission)
                || player.isSleeping() || player.isDead()) {
            syncCleanMove(player, data, to, true);
            return null;
        }

        if (player.isInsideVehicle()) {
            data.vehicleExitTicks = 12;
            syncCleanMove(player, data, to, true);
            return null;
        }

        if (data.teleportGraceTicks > 0 || data.portalTicks > 0) {
            syncCleanMove(player, data, to, hasSolidSupport(player, to));
            return null;
        }

        double dx = to.getX() - from.getX();
        double dy = to.getY() - from.getY();
        double dz = to.getZ() - from.getZ();
        double dxz = Math.hypot(dx, dz);

        if (dxz < 1.0e-7 && Math.abs(dy) < 1.0e-7) {
            return null; // Pure rotation packet
        }

        // Feed velocity response observer for AntiKnockback check
        plugin.getCombatEngine().recordMovementForVelocityCheck(player, data, dy, dxz);

        // Update surface buffers
        if (isNearIceOrSlime(to)) data.iceSlimeTicks = 22;
        boolean inSpecialOrLiquid = isInLiquidOrClimbableOrSpecial(player, to) || isInLiquidOrClimbableOrSpecial(player, from);
        if (inSpecialOrLiquid) data.liquidClimbTicks = 12;
        if (player.isRiptiding()) data.riptideWindTicks = 25;

        boolean actuallyOnGround = hasSolidSupport(player, to);
        boolean wasOnGround = data.lastActuallyOnGround;
        int prevAirTicks = data.airTicks;

        if (actuallyOnGround) {
            data.airTicks = 0;
            data.serverAirTicks = 0;
            data.stationaryHoverTicks = 0;
            data.groundTicks++;
        } else {
            data.airTicks++;
            data.groundTicks = 0;
        }

        double tpsScale = plugin.getTpsMonitor().getToleranceScale();
        boolean lagging = plugin.getTpsMonitor().isServerLagging();

        // Anti-Ghost Block: if player claims onGround=true while standing on server-side air, resync floor blocks!
        if (cfg.antiGhostBlockEnabled && !actuallyOnGround && data.lastClientOnGround
                && data.airTicks >= 2 && !player.getAllowFlight() && !player.isFlying() && !inSpecialOrLiquid) {
            resyncSurroundingBlocks(player, data, to, 1);
        }

        // =====================================================================
        // 1. Phase / Clip / VClip (Checked FIRST so wall/floor clips never update ground pos!)
        // =====================================================================
        if (checkPhaseAndVClip(player, data, from, to, dy, dxz, inSpecialOrLiquid)) {
            if (cfg.antiGhostBlockEnabled) {
                resyncSurroundingBlocks(player, data, to, 1);
            }
            if (cfg.rubberbandOnMovementViolation) return safeSetback(data, from);
        }

        // =====================================================================
        // 2. ElytraFly (Checked when gliding)
        // =====================================================================
        if (player.isGliding()) {
            if (checkElytraFly(player, data, dy, dxz, tpsScale)) {
                if (cfg.rubberbandOnMovementViolation) return groundSetback(data, from);
            }
            recordKinematics(data, to, dx, dy, dz, dxz, actuallyOnGround);
            return null;
        }

        boolean flightAllowed = player.getAllowFlight() || player.isFlying()
                || data.riptideWindTicks > 0 || data.vehicleExitTicks > 0;

        // =====================================================================
        // 3. Fly / Flight & Jetpack
        // =====================================================================
        if (!flightAllowed && !lagging) {
            if (checkFlyAndJetpack(player, data, dy, actuallyOnGround, inSpecialOrLiquid)) {
                if (cfg.rubberbandOnMovementViolation) return groundSetback(data, from);
            }
        }

        // =====================================================================
        // 4. Step, HighJump, AirJump, and BunnyHop LowHop
        // =====================================================================
        if (!flightAllowed && data.damageGraceTicks == 0 && !inSpecialOrLiquid && data.iceSlimeTicks == 0) {
            if (checkVerticalJumpsAndStep(player, data, from, to, dy, wasOnGround, actuallyOnGround, prevAirTicks)) {
                if (cfg.rubberbandOnMovementViolation) return groundSetback(data, from);
            }
        }

        // =====================================================================
        // 5. Spider (Wall climbing on non-climbable blocks)
        // =====================================================================
        if (!flightAllowed && data.damageGraceTicks == 0 && !inSpecialOrLiquid) {
            if (checkSpider(player, data, to, dy, actuallyOnGround)) {
                if (cfg.rubberbandOnMovementViolation) return groundSetback(data, from);
            }
        }

        // =====================================================================
        // 6. Jesus (Water / Lava walking)
        // =====================================================================
        if (!flightAllowed && data.damageGraceTicks == 0) {
            if (checkJesus(player, data, to, dy, dxz, actuallyOnGround)) {
                if (cfg.rubberbandOnMovementViolation) return safeSetback(data, from);
            }
        }

        // =====================================================================
        // 7. NoFall (Mid-air onGround spoofing & NoGround landing evasion)
        // =====================================================================
        if (!flightAllowed && !inSpecialOrLiquid) {
            if (checkNoFallOnMove(player, data, dy, actuallyOnGround)) {
                if (cfg.rubberbandOnMovementViolation) return groundSetback(data, from);
            }
        }

        // =====================================================================
        // 8. NoSlow & NoWeb
        // =====================================================================
        if (!flightAllowed && data.damageGraceTicks == 0) {
            if (checkNoSlowAndNoWeb(player, data, to, dy, dxz, actuallyOnGround, tpsScale)) {
                if (cfg.rubberbandOnMovementViolation) return safeSetback(data, from);
            }
        }

        // =====================================================================
        // 9. Speed, KeepSprint, BunnyHop Air-Accel, Strafe, and LongJump
        // =====================================================================
        if (!flightAllowed && !lagging && data.damageGraceTicks == 0) {
            if (checkHorizontalSpeedStrafeAndLongJump(
                    player, data, from, to, dx, dy, dz, dxz, wasOnGround, actuallyOnGround, prevAirTicks, tpsScale)) {
                if (cfg.rubberbandOnMovementViolation) return groundSetback(data, from);
            }
        }

        // =====================================================================
        // 10. SafeWalk & Auto-Parkour heuristics
        // =====================================================================
        if (!flightAllowed) {
            checkSafeWalkAndParkour(player, data, from, to, dy, dxz, wasOnGround, actuallyOnGround);
        }

        // Track authoritative fall distance for NoFall damage enforcement
        if (!actuallyOnGround && !inSpecialOrLiquid && dy < 0.0) {
            data.trackedFallDistance += -dy;
        } else if (actuallyOnGround || inSpecialOrLiquid) {
            if (wasOnGround) {
                data.trackedFallDistance = 0.0;
            }
        }

        // Track micro-hops on flat ground (e.g. +0.0625 Packet Criticals) for CombatCheckEngine
        if (!actuallyOnGround && !inSpecialOrLiquid && Math.abs(dy) > 0.0001 && Math.abs(dy) < 0.125
                && !isNearStairsOrSlabOrHoney(from) && !isNearStairsOrSlabOrHoney(to)) {
            data.lastMicroHopMs = System.currentTimeMillis();
        }

        // Track jump takeoff origin for HighJump / LongJump / Criticals
        if (wasOnGround && !actuallyOnGround) {
            data.jumpTakeoffY = from.getY();
            data.jumpTakeoffLoc = from.clone();
        } else if (actuallyOnGround) {
            data.setLastValidGroundLocation(to);
        }

        recordKinematics(data, to, dx, dy, dz, dxz, actuallyOnGround);
        return null;
    }

    /**
     * Phase / HClip / VClip swept collision & instant displacement verification.
     */
    private boolean checkPhaseAndVClip(Player player, PlayerData data, Location from, Location to,
                                       double dy, double dxz, boolean inSpecial) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        boolean flight = player.getAllowFlight() || player.isFlying() || player.isGliding();

        // A. Instant horizontal teleport / clip
        if (!flight && data.damageGraceTicks == 0 && data.riptideWindTicks == 0 && dxz > cfg.maxHorizontalTeleport) {
            return plugin.getAlertManager().flag(player, data, CheckRegistry.MOVE_PHASE_VCLIP, "HClip",
                    String.format("Moved %.2fb horizontally in 1 tick (max %.2fb)", dxz, cfg.maxHorizontalTeleport),
                    2.0);
        }

        // B. VClip (impossible single-tick vertical leap or floor-drop faster than terminal velocity -3.92)
        if (!flight && data.damageGraceTicks == 0 && data.iceSlimeTicks == 0 && !inSpecial) {
            int jumpAmp = getPotionAmplifier(player, PotionEffectType.JUMP_BOOST);
            double maxVUp = 1.35 + jumpAmp * 0.35;
            if (dy > maxVUp || dy < -3.98) {
                return plugin.getAlertManager().flag(player, data, CheckRegistry.MOVE_PHASE_VCLIP, "VClip",
                        String.format("Vertical clip dy=%+.2fb in 1 tick", dy), 2.0);
            }

            // Vertical floor/ceiling phase when |dy| > 0.70 across a solid occluding block layer
            if (Math.abs(dy) > 0.70) {
                int midY = (int) Math.floor((from.getY() + to.getY()) * 0.5 + 0.5);
                Block midBlock = from.getWorld().getBlockAt(to.getBlockX(), midY, to.getBlockZ());
                if (isImpassableFullBlock(midBlock)) {
                    return plugin.getAlertManager().flag(player, data, CheckRegistry.MOVE_PHASE_VCLIP, "VPhase",
                            "Clipped vertically through solid " + midBlock.getType(), 2.0);
                }
            }
        }

        // C. Horizontal Phase through impassable full-cube blocks
        if (dxz > 0.25 && !isInsideFullBlock(from)) {
            int steps = Math.max(2, (int) Math.ceil(dxz / 0.25));
            for (int i = 1; i <= steps; i++) {
                double t = (double) i / steps;
                double sx = from.getX() + (to.getX() - from.getX()) * t;
                double sy = from.getY() + (to.getY() - from.getY()) * t;
                double sz = from.getZ() + (to.getZ() - from.getZ()) * t;
                Block lower = from.getWorld().getBlockAt((int) Math.floor(sx), (int) Math.floor(sy + 0.35), (int) Math.floor(sz));
                Block upper = from.getWorld().getBlockAt((int) Math.floor(sx), (int) Math.floor(sy + 1.35), (int) Math.floor(sz));
                if (isImpassableFullBlock(lower) && isImpassableFullBlock(upper)) {
                    return plugin.getAlertManager().flag(player, data, CheckRegistry.MOVE_PHASE_VCLIP, "Phase",
                            "Phased horizontally through solid " + lower.getType(), 2.0);
                }
            }
        }
        return false;
    }

    /**
     * Fly (Ascent, Hover, SlowFall/Glide) & Jetpack (Mid-air upward acceleration pulses).
     */
    private boolean checkFlyAndJetpack(Player player, PlayerData data, double dy,
                                       boolean actuallyOnGround, boolean inSpecial) {
        if (actuallyOnGround || inSpecial || data.liquidClimbTicks > 0 || data.damageGraceTicks > 0
                || data.velocityGraceTicks > 0 || data.iceSlimeTicks > 0
                || player.hasPotionEffect(PotionEffectType.LEVITATION)
                || player.hasPotionEffect(PotionEffectType.SLOW_FALLING)) {
            data.gravityDeviationStreak = 0;
            data.decayCheckVl(CheckRegistry.MOVE_FLY, 0.20);
            data.decayCheckVl(CheckRegistry.MOVE_JETPACK, 0.20);
            return false;
        }

        VerdictConfig cfg = plugin.getVerdictConfig();
        int air = data.airTicks;
        double lastDy = data.lastDeltaY;
        int jumpAmp = getPotionAmplifier(player, PotionEffectType.JUMP_BOOST);
        int maxApexTicks = cfg.flyMaxAirTicks + jumpAmp * 3;

        // A. Jetpack: Mid-air upward velocity acceleration pulse (dy increases positively while already airborne!)
        if (air >= 3 && dy > 0.05 && dy > (lastDy + 0.032)) {
            if (plugin.getAlertManager().flag(player, data, CheckRegistry.MOVE_JETPACK, null,
                    String.format("Mid-air upward thrust (air=%d, prevDy=%+.3f -> dy=%+.3f)", air, lastDy, dy),
                    1.25)) {
                return true;
            }
        } else {
            data.decayCheckVl(CheckRegistry.MOVE_JETPACK, 0.15);
        }

        // B. Fly: Ascending after jump apex, hovering, gliding, or violating vanilla gravity equation
        double gravity = getAttributeOrDefault(player, Attribute.GRAVITY, 0.08);
        if (gravity < 0.02) return false; // Custom low-gravity attribute safety

        // Exact vanilla vertical physics: nextDy = (lastDy - gravity) * 0.9800000190734863
        double predictedDy = (lastDy - gravity) * 0.9800000190734863;
        if (air >= 3 && dy > predictedDy + 0.068 && !hasCeilingAbove(player, player.getLocation())) {
            data.gravityDeviationStreak++;
            if (data.gravityDeviationStreak >= 2) {
                data.gravityDeviationStreak = 0;
                return plugin.getAlertManager().flag(player, data, CheckRegistry.MOVE_FLY, "Gravity",
                        String.format("air=%d dy=%+.3f vs predicted %+.3f", air, dy, predictedDy), 1.25);
            }
        } else {
            data.gravityDeviationStreak = 0;
        }

        boolean ascendingAfterApex = air > maxApexTicks && dy > 0.02;
        boolean hovering = air > 5 && Math.abs(dy) < 0.009 && Math.abs(lastDy) < 0.009;
        boolean gliding = air > 10 && dy > -cfg.flyMinFallSpeed && dy >= (lastDy - 0.008);

        if (ascendingAfterApex || hovering || gliding) {
            String mode = ascendingAfterApex ? "Ascend" : (hovering ? "Hover" : "Glide");
            return plugin.getAlertManager().flag(player, data, CheckRegistry.MOVE_FLY, mode,
                    String.format("air=%d dy=%+.3f lastDy=%+.3f", air, dy, lastDy), 1.0);
        }

        data.decayCheckVl(CheckRegistry.MOVE_FLY, 0.20);
        return false;
    }

    /**
     * Server-tick check catching stationary packetless mid-air hovering (when clients suppress move packets).
     */
    public void tickStationaryHover(Player player, PlayerData data) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        if (!cfg.enabled || !plugin.getCheckRegistry().isEnabled(CheckRegistry.MOVE_FLY)) return;
        if (data.isExempt(player, cfg.exemptCreativeAndSpectator, cfg.enableBypassPermission)) return;
        if (player.isDead() || player.isSleeping() || player.isInsideVehicle() || player.isGliding()
                || player.getAllowFlight() || player.isFlying() || player.isRiptiding()) {
            data.serverAirTicks = 0;
            data.stationaryHoverTicks = 0;
            return;
        }
        if (data.teleportGraceTicks > 0 || data.damageGraceTicks > 0 || data.liquidClimbTicks > 0
                || plugin.getTpsMonitor().isServerLagging()
                || player.hasPotionEffect(PotionEffectType.LEVITATION)
                || player.hasPotionEffect(PotionEffectType.SLOW_FALLING)) {
            data.serverAirTicks = 0;
            data.stationaryHoverTicks = 0;
            return;
        }

        Location loc = player.getLocation();
        if (hasSolidSupport(player, loc) || isInLiquidOrClimbableOrSpecial(player, loc)) {
            data.serverAirTicks = 0;
            data.stationaryHoverTicks = 0;
            data.setLastValidGroundLocation(loc);
            data.lastServerY = loc.getY();
            return;
        }

        data.serverAirTicks++;
        double serverDy = loc.getY() - data.lastServerY;
        data.lastServerY = loc.getY();

        if (data.serverAirTicks > 8 && serverDy >= -0.004) {
            data.stationaryHoverTicks++;
            if (data.stationaryHoverTicks >= 5) {
                data.stationaryHoverTicks = 0;
                if (plugin.getAlertManager().flag(player, data, CheckRegistry.MOVE_FLY, "PacketlessHover",
                        "Stationary mid-air hover (" + data.serverAirTicks + " server ticks)", 1.2)
                        && cfg.rubberbandOnMovementViolation) {
                    teleportSetbackNow(player, data, groundSetback(data, loc));
                }
            }
        } else {
            data.stationaryHoverTicks = 0;
        }
    }

    /**
     * ElytraFly: Unboosted climb/hover, aerodynamic speed cap, and recast spam.
     */
    private boolean checkElytraFly(Player player, PlayerData data, double dy, double dxz, double tpsScale) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        if (data.damageGraceTicks > 0 || data.riptideWindTicks > 0) return false;

        boolean boosted = data.fireworkBoostTicks > 0;
        double maxSpeed = (boosted ? cfg.maxElytraSpeedBoosted : cfg.maxElytraSpeedNoBoost) * tpsScale;

        if (dxz > maxSpeed) {
            return plugin.getAlertManager().flag(player, data, CheckRegistry.MOVE_ELYTRAFLY, "Speed",
                    String.format("Elytra speed %.2fb/t > %.2fb/t (boost=%s)", dxz, maxSpeed, boosted), 1.5);
        }

        // Unboosted constant-altitude hover or sustained climb without prior dive energy
        if (!boosted && !player.hasPotionEffect(PotionEffectType.LEVITATION)) {
            boolean flatMagicHover = data.airTicks > 12 && Math.abs(dy) < 0.003 && Math.abs(data.lastDeltaY) < 0.003 && dxz > 0.35;
            boolean magicClimb = data.airTicks > 15 && dy > 0.14 && data.lastDeltaY > 0.12 && dxz < 0.45;
            if (flatMagicHover || magicClimb) {
                return plugin.getAlertManager().flag(player, data, CheckRegistry.MOVE_ELYTRAFLY,
                        flatMagicHover ? "Hover" : "Climb",
                        String.format("Unboosted Elytra dy=%+.4f dxz=%.2f", dy, dxz), 1.5);
            }
        }

        data.decayCheckVl(CheckRegistry.MOVE_ELYTRAFLY, 0.15);
        return false;
    }

    public void onStartFallFlyingPacket(Player player, PlayerData data) {
        long now = System.currentTimeMillis();
        if (now - data.elytraWindowMs > 1000L) {
            data.elytraWindowMs = now;
            data.elytraToggleThisSecond = 1;
        } else {
            data.elytraToggleThisSecond++;
            if (data.elytraToggleThisSecond > 6) {
                plugin.getAlertManager().flag(player, data, CheckRegistry.MOVE_ELYTRAFLY, "RecastSpam",
                        data.elytraToggleThisSecond + " START_FALL_FLYING packets/sec", 1.8);
            }
        }
    }

    /**
     * Step, HighJump, AirJump, and BunnyHop LowHop verification.
     */
    private boolean checkVerticalJumpsAndStep(Player player, PlayerData data, Location from, Location to,
                                              double dy, boolean wasOnGround, boolean actuallyOnGround, int prevAirTicks) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        double stepAttr = getAttributeOrDefault(player, Attribute.STEP_HEIGHT, 0.60);
        double maxStep = Math.max(cfg.maxUpwardStep, stepAttr + 0.03);

        // A. Step: Ground -> Ground single-tick upward step > STEP_HEIGHT (e.g. +1.0 full block step)
        if (wasOnGround && actuallyOnGround && dy > maxStep) {
            return plugin.getAlertManager().flag(player, data, CheckRegistry.MOVE_STEP, null,
                    String.format("Stepped up +%.2fb in 1 tick (max %.2fb)", dy, maxStep), 1.6);
        }

        // B. HighJump: Single-tick upward velocity or total jump apex height exceeding JUMP_STRENGTH + Jump Boost
        double jumpStrength = getAttributeOrDefault(player, Attribute.JUMP_STRENGTH, 0.42);
        int jumpAmp = getPotionAmplifier(player, PotionEffectType.JUMP_BOOST);
        double maxJumpDy = Math.max(cfg.maxJumpDeltaY, jumpStrength + 0.03) + jumpAmp * 0.115;

        if (dy > maxJumpDy && !(wasOnGround && actuallyOnGround)) {
            return plugin.getAlertManager().flag(player, data, CheckRegistry.MOVE_HIGHJUMP, "Impulse",
                    String.format("Jump dy=+%.3f > max +%.3f", dy, maxJumpDy), 1.6);
        }

        if (!actuallyOnGround && data.jumpTakeoffLoc != null && data.jumpTakeoffLoc.getWorld() == to.getWorld()) {
            double apex = to.getY() - data.jumpTakeoffY;
            double maxApex = 1.28 + (jumpStrength - 0.42) * 3.5 + jumpAmp * 0.72;
            if (apex > maxApex && dy >= -0.02) {
                return plugin.getAlertManager().flag(player, data, CheckRegistry.MOVE_HIGHJUMP, "Apex",
                        String.format("Jump apex +%.2fb above takeoff (max +%.2fb)", apex, maxApex), 1.6);
            }
        }

        // C. AirJump: Fresh upward jump impulse (>0.32) while already airborne for 2+ ticks!
        if (!wasOnGround && !actuallyOnGround && prevAirTicks >= 2 && dy > 0.32 && data.lastDeltaY <= 0.10) {
            return plugin.getAlertManager().flag(player, data, CheckRegistry.MOVE_AIRJUMP, null,
                    String.format("Mid-air jump impulse dy=+%.3f at airTick=%d", dy, prevAirTicks), 1.8);
        }

        // D. BunnyHop (LowHop): Jumping off flat ground with artificially reduced dy (0.10 .. 0.38) without ceiling/stairs
        if (wasOnGround && !actuallyOnGround && dy > 0.10 && dy < (jumpStrength - 0.038)
                && !hasCeilingAbove(player, from) && !isNearStairsOrSlabOrHoney(from)) {
            double dxz = Math.hypot(to.getX() - from.getX(), to.getZ() - from.getZ());
            if (dxz > 0.27) {
                if (plugin.getAlertManager().flag(player, data, CheckRegistry.MOVE_BHOP, "LowHop",
                        String.format("LowHop jump dy=+%.3f (vanilla=%.3f) at speed %.2fb/t", dy, jumpStrength, dxz),
                        1.4)) {
                    return true;
                }
            }
        }

        return false;
    }

    /**
     * Spider: Sustained upward climbing along a non-climbable vertical wall.
     */
    private boolean checkSpider(Player player, PlayerData data, Location to, double dy, boolean actuallyOnGround) {
        if (actuallyOnGround || data.airTicks < 5) {
            data.decayCheckVl(CheckRegistry.MOVE_SPIDER, 0.15);
            return false;
        }
        int jumpAmp = getPotionAmplifier(player, PotionEffectType.JUMP_BOOST);
        int apexLimit = 6 + jumpAmp * 3;

        if (dy >= 0.10 && (data.airTicks > apexLimit || Math.abs(dy - data.lastDeltaY) < 0.004)
                && isTouchingSolidWall(to)) {
            return plugin.getAlertManager().flag(player, data, CheckRegistry.MOVE_SPIDER, null,
                    String.format("Wall-climbing ascent dy=+%.3f at airTick=%d", dy, data.airTicks), 1.5);
        }
        return false;
    }

    /**
     * Jesus: Walking, flat-hovering, or micro-bobbing across water or lava surfaces.
     */
    private boolean checkJesus(Player player, PlayerData data, Location to, double dy, double dxz, boolean actuallyOnGround) {
        if (actuallyOnGround || player.isSwimming()) {
            data.decayCheckVl(CheckRegistry.MOVE_JESUS, 0.20);
            return false;
        }
        if (!isOnLiquidSurfaceOnly(to)) {
            data.decayCheckVl(CheckRegistry.MOVE_JESUS, 0.15);
            return false;
        }

        boolean flatWalk = Math.abs(dy) < 0.0045 && Math.abs(data.lastDeltaY) < 0.0045 && dxz > 0.11;
        boolean microBob = Math.abs(dy) > 0.0001 && Math.abs(dy) < 0.024
                && Math.abs(data.lastDeltaY) < 0.024 && (dy * data.lastDeltaY < 0.0) && dxz > 0.12;
        boolean spoofedGroundOnWater = data.lastClientOnGround && dxz > 0.09;

        if (flatWalk || microBob || spoofedGroundOnWater) {
            String sub = spoofedGroundOnWater ? "WaterGround" : (flatWalk ? "LiquidWalk" : "LiquidBob");
            return plugin.getAlertManager().flag(player, data, CheckRegistry.MOVE_JESUS, sub,
                    String.format("dy=%+.4f dxz=%.2fb/t on liquid surface", dy, dxz), 1.25);
        }
        return false;
    }

    /**
     * BoatFly: Airborne vehicle ascent/hover and excessive vehicle horizontal speed.
     */
    public void handleVehicleMove(Entity vehicle, Player driver, PlayerData data, Location from, Location to) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        if (!cfg.enabled || data.isExempt(driver, cfg.exemptCreativeAndSpectator, cfg.enableBypassPermission)) return;
        if (from.getWorld() != to.getWorld() || data.teleportGraceTicks > 0) return;

        double dy = to.getY() - from.getY();
        double dxz = Math.hypot(to.getX() - from.getX(), to.getZ() - from.getZ());

        boolean nearWaterOrIce = isVehicleInOrOnWaterOrIce(to) || isVehicleInOrOnWaterOrIce(from);
        boolean solidBelow = hasVehicleSupport(to);

        // A. Airborne vehicle upward fly or stationary hover
        if (!nearWaterOrIce && !solidBelow && (vehicle instanceof Boat || dy > 0.35)) {
            if (dy > cfg.maxBoatAirDy) {
                if (plugin.getAlertManager().flag(driver, data, CheckRegistry.MOVE_BOATFLY, "Ascend",
                        String.format("Vehicle %s ascending in mid-air dy=+%.3f", vehicle.getType(), dy), 1.5)
                        && cfg.rubberbandOnMovementViolation) {
                    vehicle.teleport(from);
                    return;
                }
            }
        }

        // B. Excessive horizontal boat speed off ice
        if (vehicle instanceof Boat) {
            boolean onIce = isNearIceOrSlime(to) || isNearIceOrSlime(from);
            double maxBoatH = onIce ? cfg.maxBoatSpeed : 0.92;
            if (dxz > maxBoatH) {
                if (plugin.getAlertManager().flag(driver, data, CheckRegistry.MOVE_BOATFLY, "BoatSpeed",
                        String.format("Boat speed %.2fb/t > %.2fb/t (ice=%s)", dxz, maxBoatH, onIce), 1.5)
                        && cfg.rubberbandOnMovementViolation) {
                    vehicle.teleport(from);
                }
            }
        }
    }

    /**
     * NoFall verification on movement + authoritative fall-damage enforcement.
     */
    private boolean checkNoFallOnMove(Player player, PlayerData data, double dy, boolean actuallyOnGround) {
        // Case A: Client packet claims onGround=true while falling in mid-air
        if (data.lastClientOnGround && !actuallyOnGround && data.airTicks >= 4 && dy < -0.04) {
            // Restore real fall distance so client spoofing cannot zero out fall damage!
            if (data.trackedFallDistance > player.getFallDistance()) {
                player.setFallDistance((float) data.trackedFallDistance);
            }
            return plugin.getAlertManager().flag(player, data, CheckRegistry.MOVE_NOFALL, "PacketSpoof",
                    String.format("Spoofed onGround=true at airTick=%d (fall=%.1fb)",
                            data.airTicks, data.trackedFallDistance),
                    1.25);
        }

        // Case B: NoGround NoFall — player lands flat on solid ground after >3.6b fall while claiming onGround=false!
        if (actuallyOnGround && !data.lastClientOnGround && Math.abs(dy) < 0.002 && data.trackedFallDistance > 3.8) {
            float realFall = (float) data.trackedFallDistance;
            data.trackedFallDistance = 0.0;
            player.setFallDistance(realFall);
            return plugin.getAlertManager().flag(player, data, CheckRegistry.MOVE_NOFALL, "NoGround",
                    String.format("Landed after %.1fb fall while spoofing onGround=false", realFall),
                    1.6);
        }

        data.decayCheckVl(CheckRegistry.MOVE_NOFALL, 0.12);
        return false;
    }

    /**
     * NoSlow (moving fast/sprinting while eating, drinking, blocking, drawing bow) & NoWeb.
     */
    private boolean checkNoSlowAndNoWeb(Player player, PlayerData data, Location to,
                                        double dy, double dxz, boolean actuallyOnGround, double tpsScale) {
        boolean flagged = false;

        // A. NoSlow
        if (player.isHandRaised() && data.itemUseTicks >= 6 && data.velocityGraceTicks == 0 && data.iceSlimeTicks == 0) {
            double moveAttr = getAttributeOrDefault(player, Attribute.MOVEMENT_SPEED, 0.10);
            double maxUseSpeed = (0.095 + Math.max(0.0, (moveAttr - 0.10) * 1.1)) * tpsScale;

            if (actuallyOnGround && (dxz > maxUseSpeed || (player.isSprinting() && dxz > 0.15))) {
                if (plugin.getAlertManager().flag(player, data, CheckRegistry.MOVE_NOSLOW, null,
                        String.format("Using item at %.3fb/t (max %.3fb/t, ticks=%d)",
                                dxz, maxUseSpeed, data.itemUseTicks),
                        1.2)) {
                    flagged = true;
                }
            } else {
                data.decayCheckVl(CheckRegistry.MOVE_NOSLOW, 0.15);
            }
        }

        // B. NoWeb (Cobweb & Sweet Berry Bush)
        Material feetMat = to.getBlock().getType();
        Material headMat = to.clone().add(0, 1.0, 0).getBlock().getType();
        if ((feetMat == Material.COBWEB || headMat == Material.COBWEB || feetMat == Material.SWEET_BERRY_BUSH)
                && data.velocityGraceTicks == 0) {
            boolean hasWeaving = player.hasPotionEffect(PotionEffectType.WEAVING);
            double maxWebXZ = (hasWeaving ? 0.22 : 0.12) * tpsScale;
            double maxWebUp = hasWeaving ? 0.14 : 0.08;

            if (dxz > maxWebXZ || dy > maxWebUp) {
                if (plugin.getAlertManager().flag(player, data, CheckRegistry.MOVE_NOWEB, null,
                        String.format("Moved through %s at dxz=%.3f dy=%+.3f", feetMat, dxz, dy),
                        1.4)) {
                    flagged = true;
                }
            } else {
                data.decayCheckVl(CheckRegistry.MOVE_NOWEB, 0.15);
            }
        }

        return flagged;
    }

    /**
     * Speed, KeepSprint, BunnyHop Air-Accel, Strafe (Air vector reversal), and LongJump.
     */
    private boolean checkHorizontalSpeedStrafeAndLongJump(Player player, PlayerData data, Location from, Location to,
                                                          double dx, double dy, double dz, double dxz,
                                                          boolean wasOnGround, boolean actuallyOnGround,
                                                          int prevAirTicks, double tpsScale) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        boolean flagged = false;

        // A. KeepSprint check (armed when attacking a living entity while sprinting on previous tick)
        if (data.attackedWhileSprinting) {
            data.attackedWhileSprinting = false;
            if (wasOnGround && actuallyOnGround && player.isSprinting()
                    && data.preAttackSpeedXZ > 0.25 && dxz > data.preAttackSpeedXZ * 0.96) {
                // Accumulate softly over multiple non-slowdown sprint hits
                if (plugin.getAlertManager().flag(player, data, CheckRegistry.COMBAT_KILLAURA, "KeepSprint",
                        String.format("Zero sprint slowdown on hit (%.3f -> %.3fb/t)", data.preAttackSpeedXZ, dxz),
                        0.75)) {
                    flagged = true;
                }
            }
        }

        double attrSpeed = getAttributeOrDefault(player, Attribute.MOVEMENT_SPEED, 0.10);
        // Note: Paper's MOVEMENT_SPEED attribute includes sprinting (+30% -> 0.13) & Speed potions!
        double effSpeed = Math.max(0.10, attrSpeed * (player.isSprinting() && attrSpeed <= 0.105 ? 1.30 : 1.0));
        double lastH = data.lastDeltaXZ;
        double maxSprintJump = 0.625 + Math.max(0.0, (effSpeed - 0.13) * 2.6);

        double airPrediction = lastH * 0.91 + Math.max(0.0265, effSpeed * 0.25);
        double maxAllowed;

        if (actuallyOnGround || wasOnGround) {
            float friction = getBlockFrictionBelow(from);
            // Floor to steady-state ground speed (effSpeed * 2.45) so starting to walk/sprint from standstill never false-flags
            double steadyGroundCap = Math.max(0.245, effSpeed * 2.45);
            maxAllowed = Math.max(Math.max(groundFrictionPredict(lastH, effSpeed, friction), steadyGroundCap), airPrediction);

            if (data.iceSlimeTicks > 0) {
                maxAllowed = Math.max(maxAllowed, groundFrictionPredict(lastH, effSpeed, 0.989f));
            }
            if (dy > 0.08 || hasCeilingAbove(player, from)) {
                maxAllowed = Math.max(maxAllowed, groundFrictionPredict(lastH, effSpeed, friction) + 0.205 + effSpeed * 0.5);
                maxAllowed = Math.max(maxAllowed, maxSprintJump);
            }
            if (dy < -0.08 && prevAirTicks <= 2) {
                maxAllowed += 0.10; // Stair / slope descent buffer
            }
            if (actuallyOnGround && (prevAirTicks > 0 || data.groundTicks <= 3)) {
                maxAllowed = Math.max(maxAllowed, 0.465 + Math.max(0.0, (effSpeed - 0.13) * 2.1));
            }
        } else {
            maxAllowed = airPrediction;
            if (data.airTicks <= 3) {
                maxAllowed = Math.max(maxAllowed, Math.min(lastH + 0.22, maxSprintJump));
            }

            // B. BunnyHop Air-Acceleration check (sustained horizontal acceleration in mid-air >= tick 4)
            if (data.airTicks >= 4 && data.iceSlimeTicks == 0 && data.liquidClimbTicks == 0) {
                double strictAirCap = (lastH * 0.91 + 0.030 + Math.max(0.0, (effSpeed - 0.13) * 0.25)) * tpsScale + 0.02;
                if (dxz > strictAirCap && dxz > 0.34) {
                    if (plugin.getAlertManager().flag(player, data, CheckRegistry.MOVE_BHOP, "AirAccel",
                            String.format("Airborne speed gain %.3f -> %.3fb/t (cap %.3f)", lastH, dxz, strictAirCap),
                            1.2)) {
                        flagged = true;
                    }
                } else {
                    data.decayCheckVl(CheckRegistry.MOVE_BHOP, 0.10);
                }
            }

            // C. Strafe check (zero-allocation primitive vector math for mid-air velocity reversal!)
            if (data.airTicks >= 3 && lastH > 0.20 && dxz > 0.20 && !isTouchingSolidWall(from) && !isTouchingSolidWall(to)) {
                double predX = data.lastHorizX * 0.91;
                double predZ = data.lastHorizZ * 0.91;
                double devX = dx - predX;
                double devZ = dz - predZ;
                double vectorDeviation = Math.hypot(devX, devZ);
                double dot = (data.lastHorizX * dx + data.lastHorizZ * dz) / (lastH * dxz);
                double angleTurn = Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, dot))));
                double maxAirTurnImpulse = (0.042 + Math.max(0.0, (effSpeed - 0.13) * 0.32)) * tpsScale;

                if (angleTurn > 48.0 && vectorDeviation > maxAirTurnImpulse) {
                    if (plugin.getAlertManager().flag(player, data, CheckRegistry.MOVE_STRAFE, null,
                            String.format("Mid-air %.0f° turn at %.2fb/t (impulse=%.3f > %.3f)",
                                    angleTurn, dxz, vectorDeviation, maxAirTurnImpulse),
                            1.3)) {
                        flagged = true;
                    }
                } else {
                    data.decayCheckVl(CheckRegistry.MOVE_STRAFE, 0.12);
                }
            }
        }

        // Fluid swimming allowance
        if (data.liquidClimbTicks > 0 && (player.isInWater() || player.isInLava())) {
            double waterEff = getAttributeOrDefault(player, Attribute.WATER_MOVEMENT_EFFICIENCY, 0.0);
            double fluidCap = 0.38 + waterEff * 0.50;
            if (player.hasPotionEffect(PotionEffectType.DOLPHINS_GRACE)) {
                fluidCap *= 2.55;
            }
            maxAllowed = Math.max(maxAllowed, fluidCap);
        }

        double speedCap = (maxAllowed + cfg.speedTolerance) * tpsScale;
        if (dxz > speedCap) {
            double excess = dxz - speedCap;
            if (plugin.getAlertManager().flag(player, data, CheckRegistry.MOVE_SPEED, null,
                    String.format("speed=%.3fb/t > max=%.3fb/t", dxz, speedCap),
                    1.0 + excess * 8.0)) {
                flagged = true;
            }
        } else {
            data.decayCheckVl(CheckRegistry.MOVE_SPEED, 0.15);
        }

        // D. LongJump check (excessive takeoff burst OR total jump horizontal distance from takeoff to landing)
        if (wasOnGround && !actuallyOnGround && data.iceSlimeTicks == 0 && data.liquidClimbTicks == 0) {
            double maxTakeoff = (maxSprintJump + 0.09) * tpsScale;
            if (dxz > maxTakeoff) {
                if (plugin.getAlertManager().flag(player, data, CheckRegistry.MOVE_LONGJUMP, "Takeoff",
                        String.format("LongJump takeoff %.3fb/t > %.3fb/t", dxz, maxTakeoff), 1.6)) {
                    flagged = true;
                }
            }
        } else if (!wasOnGround && actuallyOnGround && data.jumpTakeoffLoc != null
                && data.jumpTakeoffLoc.getWorld() == to.getWorld()
                && data.iceSlimeTicks == 0 && data.liquidClimbTicks == 0) {
            double jumpDrop = Math.max(0.0, data.jumpTakeoffLoc.getY() - to.getY());
            double spanXZ = Math.hypot(to.getX() - data.jumpTakeoffLoc.getX(), to.getZ() - data.jumpTakeoffLoc.getZ());
            int jumpAmp = getPotionAmplifier(player, PotionEffectType.JUMP_BOOST);
            double maxSpan = (4.85 + Math.max(0.0, (effSpeed - 0.13) * 24.0) + jumpDrop * 1.15 + jumpAmp * 1.1) * tpsScale;
            if (spanXZ > maxSpan && spanXZ < 25.0) {
                if (plugin.getAlertManager().flag(player, data, CheckRegistry.MOVE_LONGJUMP, "ArcSpan",
                        String.format("Jump horizontal span %.2fb > max %.2fb", spanXZ, maxSpan), 1.6)) {
                    flagged = true;
                }
            } else {
                data.decayCheckVl(CheckRegistry.MOVE_LONGJUMP, 0.15);
            }
        }

        return flagged;
    }

    /**
     * SafeWalk (repeated non-sneaking exact overhang stops) & Auto-Parkour (zero-variance edge jumps).
     */
    private void checkSafeWalkAndParkour(Player player, PlayerData data, Location from, Location to,
                                         double dy, double dxz, boolean wasOnGround, boolean actuallyOnGround) {
        // A. SafeWalk: Fast walk -> sudden 0-velocity stop at exact 0.27..0.305 overhang without sneaking!
        if (actuallyOnGround && !player.isSneaking() && data.lastDeltaXZ > 0.17 && dxz < 0.015) {
            double overhang = computeEdgeOverhang(to);
            if (overhang >= 0.26 && overhang <= 0.31) {
                data.safeWalkEdgeStops++;
                if (data.safeWalkEdgeStops >= 5) {
                    data.safeWalkEdgeStops = 1;
                    plugin.getAlertManager().flag(player, data, CheckRegistry.MOVE_SAFEWALK, null,
                            String.format("5x non-sneak exact edge clamp stops (overhang=%.3fb)", overhang), 2.0);
                }
            }
        } else if (dxz > 0.15 && computeEdgeOverhang(to) < 0.10) {
            // Decay very slowly
            if (player.isSneaking()) data.safeWalkEdgeStops = Math.max(0, data.safeWalkEdgeStops - 1);
        }

        // B. Auto-Parkour: Jump takeoff at pixel-perfect maximum block edge overhang with near-zero variance
        if (wasOnGround && !actuallyOnGround && dy > 0.38) {
            double overhang = computeEdgeOverhang(from);
            if (overhang > 0.18 && overhang <= 0.315) {
                data.parkourEdgeOffsets.addLast(overhang);
                while (data.parkourEdgeOffsets.size() > 7) {
                    data.parkourEdgeOffsets.removeFirst();
                }
                if (data.parkourEdgeOffsets.size() >= 7) {
                    double avg = MathUtil.mean(data.parkourEdgeOffsets);
                    double sd = MathUtil.stdDev(data.parkourEdgeOffsets);
                    if (avg > 0.282 && sd < 0.008) {
                        data.parkourEdgeOffsets.clear();
                        plugin.getAlertManager().flag(player, data, CheckRegistry.MOVE_PARKOUR, null,
                                String.format("Pixel-perfect edge jump macro (mean=%.3fb, stdDev=%.4fb)", avg, sd),
                                2.5);
                    }
                }
            }
        }
    }

    /**
     * Scaffold & Eagle/FastBridge verification on block placement.
     * Returns true if placement should be cancelled.
     */
    public boolean handleScaffoldAndEagleOnPlace(Player player, PlayerData data, Block placedBlock, Block placedAgainst) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        if (!cfg.enabled || data.isExempt(player, cfg.exemptCreativeAndSpectator, cfg.enableBypassPermission)) {
            return false;
        }

        Location playerLoc = player.getLocation();
        int underFeetY = (int) Math.floor(playerLoc.getY()) - 1;
        boolean isBridgeBlockUnderFeet = placedBlock.getY() == underFeetY
                && Math.abs(placedBlock.getX() + 0.5 - playerLoc.getX()) < 1.35
                && Math.abs(placedBlock.getZ() + 0.5 - playerLoc.getZ()) < 1.35
                && placedBlock.getRelative(BlockFace.DOWN).getType().isAir();

        boolean cancel = false;

        // A. Impossible block-face vector check (placing onto back-side face through solid block)
        if (placedAgainst != null && placedBlock.getType().isSolid()) {
            BlockFace face = placedAgainst.getFace(placedBlock);
            if (face != null && face != BlockFace.SELF) {
                Vector faceCenter = placedAgainst.getLocation().add(
                        0.5 + face.getModX() * 0.5,
                        0.5 + face.getModY() * 0.5,
                        0.5 + face.getModZ() * 0.5
                ).toVector();
                Vector eyeToFace = faceCenter.subtract(player.getEyeLocation().toVector());
                Vector faceNormal = new Vector(face.getModX(), face.getModY(), face.getModZ());
                // If eyeToFace points strongly in the SAME direction as outward faceNormal, face is on far side of block!
                if (eyeToFace.length() > 1.35 && eyeToFace.clone().normalize().dot(faceNormal) > 0.58
                        && placedAgainst.getType().isOccluding()) {
                    if (plugin.getAlertManager().flag(player, data, CheckRegistry.MOVE_SCAFFOLD, "InvalidFace",
                            "Placed block on occluded far face (" + face + ")", 1.5)) {
                        if (cfg.cancelBlockOnViolation) cancel = true;
                    }
                }
            }
        }

        if (isBridgeBlockUnderFeet) {
            data.lastScaffoldPlaceMs = System.currentTimeMillis();

            // B. NoLook / Headless Scaffold (placing bridge blocks directly under feet while looking straight ahead/up!)
            if (playerLoc.getPitch() < 45.0f) {
                if (plugin.getAlertManager().flag(player, data, CheckRegistry.MOVE_SCAFFOLD, "NoLook",
                        String.format("Placed bridge block under feet while looking at pitch=%.1f°", playerLoc.getPitch()),
                        1.8)) {
                    if (cfg.cancelBlockOnViolation) cancel = true;
                }
            }

            // C. Sprint / Fast-Walk Scaffold (bridging fast without sneaking!)
            if (!player.isSneaking() && (player.isSprinting() || data.lastDeltaXZ > 0.185)) {
                data.sprintBridgeStreak++;
                if (data.sprintBridgeStreak >= 3) {
                    if (plugin.getAlertManager().flag(player, data, CheckRegistry.MOVE_SCAFFOLD, "FastBridge",
                            String.format("Non-sneak bridging (%d blocks at %.2fb/t)",
                                    data.sprintBridgeStreak, data.lastDeltaXZ),
                            1.5)) {
                        if (cfg.cancelBlockOnViolation) cancel = true;
                    }
                }
            } else {
                data.sprintBridgeStreak = Math.max(0, data.sprintBridgeStreak - 1);
            }

            // D. Snap / Telly Scaffold (massive 1-tick downward pitch snap > 42 degrees onto bridge face)
            if (Math.abs(data.lastDeltaPitch) > 42.0f && playerLoc.getPitch() > 72.0f && data.prePlacePitch < 35.0f) {
                if (plugin.getAlertManager().flag(player, data, CheckRegistry.MOVE_SCAFFOLD, "PitchSnap",
                        String.format("1-tick downward scaffold snap (%.1f° -> %.1f°)",
                                data.prePlacePitch, playerLoc.getPitch()),
                        1.4)) {
                    if (cfg.cancelBlockOnViolation) cancel = true;
                }
            }
        }

        data.prePlacePitch = playerLoc.getPitch();
        return cancel;
    }

    /**
     * Eagle / FastBridge sneak toggle variance check.
     */
    public void onSneakToggle(Player player, PlayerData data, boolean nowSneaking) {
        long now = System.currentTimeMillis();
        if (nowSneaking) {
            data.lastSneakStartMs = now;
        } else if (data.lastSneakStartMs > 0L) {
            long holdDuration = now - data.lastSneakStartMs;
            // Only analyze if unsneaking right after placing a bridge block beneath feet
            if ((now - data.lastScaffoldPlaceMs) < 180L && holdDuration >= 15L && holdDuration <= 150L) {
                data.eagleSneakDurationsMs.addLast(holdDuration);
                while (data.eagleSneakDurationsMs.size() > 9) {
                    data.eagleSneakDurationsMs.removeFirst();
                }
                if (data.eagleSneakDurationsMs.size() >= 8) {
                    double avg = MathUtil.mean(data.eagleSneakDurationsMs);
                    double sd = MathUtil.stdDev(data.eagleSneakDurationsMs);
                    if (avg < 85.0 && sd < 4.2) {
                        data.eagleSneakDurationsMs.clear();
                        plugin.getAlertManager().flag(player, data, CheckRegistry.MOVE_EAGLE, null,
                                String.format("Robotic Eagle sneak macro (mean=%.1fms, stdDev=%.2fms)", avg, sd),
                                2.0);
                    }
                }
            }
        }
    }

    /**
     * NoRotate check: detects instant snapback to exact pre-teleport rotation right after server teleport.
     */
    private void checkNoRotateAfterTeleport(Player player, PlayerData data, Location to) {
        data.awaitingTeleportRotVerify = false;
        long elapsedMs = (System.nanoTime() - data.serverTeleportNano) / 1_000_000L;
        if (elapsedMs > 250L) return;

        float serverDiff = Math.abs(MathUtil.wrapDegrees(data.serverSentTeleportYaw - data.preTeleportYaw));
        float snapBackDiff = Math.abs(MathUtil.wrapDegrees(to.getYaw() - data.preTeleportYaw));
        float pitchBackDiff = Math.abs(to.getPitch() - data.preTeleportPitch);

        if (serverDiff > 35.0f && snapBackDiff < 0.08f && pitchBackDiff < 0.08f) {
            plugin.getAlertManager().flag(player, data, CheckRegistry.WORLD_NOROTATE, null,
                    String.format("Snapped %.1f° back to exact pre-TP rotation in %dms", serverDiff, elapsedMs),
                    1.5);
        }
    }

    // =========================================================================
    // Physics & Collision Helpers
    // =========================================================================

    private double groundFrictionPredict(double lastH, double speedAttr, float friction) {
        double f = Math.max(0.1, friction);
        return lastH * (f * 0.91) + speedAttr * (0.21600002 / (f * f * f));
    }

    private float getBlockFrictionBelow(Location loc) {
        Block below = loc.getWorld().getBlockAt(
                (int) Math.floor(loc.getX()),
                (int) Math.floor(loc.getY() - 0.5001),
                (int) Math.floor(loc.getZ())
        );
        Material m = below.getType();
        return switch (m) {
            case BLUE_ICE -> 0.989f;
            case ICE, PACKED_ICE, FROSTED_ICE -> 0.98f;
            case SLIME_BLOCK -> 0.80f;
            default -> 0.60f;
        };
    }

    public boolean hasSolidSupport(Player player, Location loc) {
        World w = loc.getWorld();
        double hw = 0.295; // Strictly inside 0.30 player hitbox half-width so vertical walls never count as ground!
        int minX = (int) Math.floor(loc.getX() - hw);
        int maxX = (int) Math.floor(loc.getX() + hw);
        int minZ = (int) Math.floor(loc.getZ() - hw);
        int maxZ = (int) Math.floor(loc.getZ() + hw);
        int minY = (int) Math.floor(loc.getY() - 0.51);
        int maxY = (int) Math.floor(loc.getY() - 0.01);

        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    Block b = w.getBlockAt(x, y, z);
                    Material m = b.getType();
                    if (m.isSolid() || m == Material.LILY_PAD || m == Material.SCAFFOLDING
                            || m == Material.POWDER_SNOW || m == Material.AZALEA
                            || m == Material.FLOWERING_AZALEA) {
                        return true;
                    }
                }
            }
        }
        // Only query Boat/Shulker entity support if not rapidly falling (saves ~80% of airborne entity queries)
        if (player.getVelocity().getY() > -0.25) {
            for (Entity e : w.getNearbyEntities(loc, 0.8, 0.8, 0.8)) {
                if (e != player && (e instanceof Boat || e.getType() == org.bukkit.entity.EntityType.SHULKER)) {
                    return true;
                }
            }
        }
        return false;
    }

    private double computeEdgeOverhang(Location loc) {
        World w = loc.getWorld();
        int by = (int) Math.floor(loc.getY() - 0.25);
        Block centerBelow = w.getBlockAt((int) Math.floor(loc.getX()), by, (int) Math.floor(loc.getZ()));
        if (centerBelow.getType().isSolid()) return 0.0;

        // Player center is overhanging air; find distance to nearest supporting block edge
        double minEdgeDist = 1.0;
        int bx = (int) Math.floor(loc.getX());
        int bz = (int) Math.floor(loc.getZ());
        for (int ox = -1; ox <= 1; ox++) {
            for (int oz = -1; oz <= 1; oz++) {
                if (ox == 0 && oz == 0) continue;
                Block nb = w.getBlockAt(bx + ox, by, bz + oz);
                if (nb.getType().isSolid()) {
                    double clampedX = Math.max(bx + ox, Math.min(loc.getX(), bx + ox + 1.0));
                    double clampedZ = Math.max(bz + oz, Math.min(loc.getZ(), bz + oz + 1.0));
                    double d = Math.max(Math.abs(loc.getX() - clampedX), Math.abs(loc.getZ() - clampedZ));
                    if (d < minEdgeDist) minEdgeDist = d;
                }
            }
        }
        return minEdgeDist;
    }

    private boolean hasCeilingAbove(Player player, Location loc) {
        World w = loc.getWorld();
        double topY = loc.getY() + player.getHeight() + 0.55;
        int minX = (int) Math.floor(loc.getX() - 0.32);
        int maxX = (int) Math.floor(loc.getX() + 0.32);
        int minZ = (int) Math.floor(loc.getZ() - 0.32);
        int maxZ = (int) Math.floor(loc.getZ() + 0.32);
        int y = (int) Math.floor(topY);
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                if (w.getBlockAt(x, y, z).getType().isSolid()) return true;
            }
        }
        return false;
    }

    private boolean isInLiquidOrClimbableOrSpecial(Player player, Location loc) {
        if (player.isInWater() || player.isInLava() || player.isClimbing()) return true;
        World w = loc.getWorld();
        int minX = (int) Math.floor(loc.getX() - 0.35);
        int maxX = (int) Math.floor(loc.getX() + 0.35);
        int minY = (int) Math.floor(loc.getY() - 0.10);
        int maxY = (int) Math.floor(loc.getY() + 1.80);
        int minZ = (int) Math.floor(loc.getZ() - 0.35);
        int maxZ = (int) Math.floor(loc.getZ() + 0.35);
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    if (SPECIAL_MOVEMENT_BLOCKS.contains(w.getBlockAt(x, y, z).getType())) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private boolean isNearIceOrSlime(Location loc) {
        World w = loc.getWorld();
        int minX = (int) Math.floor(loc.getX() - 0.45);
        int maxX = (int) Math.floor(loc.getX() + 0.45);
        int minZ = (int) Math.floor(loc.getZ() - 0.45);
        int maxZ = (int) Math.floor(loc.getZ() + 0.45);
        int y1 = (int) Math.floor(loc.getY() - 0.55);
        int y2 = (int) Math.floor(loc.getY() - 1.15);
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                if (ICE_SLIME_BEDS.contains(w.getBlockAt(x, y1, z).getType())
                        || ICE_SLIME_BEDS.contains(w.getBlockAt(x, y2, z).getType())) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean isNearStairsOrSlabOrHoney(Location loc) {
        World w = loc.getWorld();
        int y = (int) Math.floor(loc.getY() - 0.2);
        int bx = loc.getBlockX();
        int bz = loc.getBlockZ();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (STAIRS_SLABS_HONEY.contains(w.getBlockAt(bx + dx, y, bz + dz).getType())) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean isTouchingSolidWall(Location loc) {
        World w = loc.getWorld();
        int minX = (int) Math.floor(loc.getX() - 0.36);
        int maxX = (int) Math.floor(loc.getX() + 0.36);
        int minZ = (int) Math.floor(loc.getZ() - 0.36);
        int maxZ = (int) Math.floor(loc.getZ() + 0.36);
        int y1 = (int) Math.floor(loc.getY() + 0.2);
        int y2 = (int) Math.floor(loc.getY() + 1.2);
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                if (w.getBlockAt(x, y1, z).getType().isSolid() || w.getBlockAt(x, y2, z).getType().isSolid()) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean isOnLiquidSurfaceOnly(Location loc) {
        World w = loc.getWorld();
        Block below = w.getBlockAt((int) Math.floor(loc.getX()), (int) Math.floor(loc.getY() - 0.15), (int) Math.floor(loc.getZ()));
        Block above = w.getBlockAt((int) Math.floor(loc.getX()), (int) Math.floor(loc.getY() + 0.45), (int) Math.floor(loc.getZ()));
        Material bm = below.getType();
        if (bm != Material.WATER && bm != Material.LAVA) return false;
        if (!above.getType().isAir()) return false;

        // Ensure no solid block, lily pad, or frost-walker ice within 0.42 horizontal margin
        int minX = (int) Math.floor(loc.getX() - 0.42);
        int maxX = (int) Math.floor(loc.getX() + 0.42);
        int minZ = (int) Math.floor(loc.getZ() - 0.42);
        int maxZ = (int) Math.floor(loc.getZ() + 0.42);
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int y = (int) Math.floor(loc.getY() - 0.35); y <= (int) Math.floor(loc.getY() + 0.2); y++) {
                    Material m = w.getBlockAt(x, y, z).getType();
                    if (m.isSolid() || m == Material.LILY_PAD) return false;
                }
            }
        }
        return true;
    }

    private boolean isVehicleInOrOnWaterOrIce(Location loc) {
        World w = loc.getWorld();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    Material m = w.getBlockAt(loc.getBlockX() + dx, loc.getBlockY() + dy, loc.getBlockZ() + dz).getType();
                    if (m == Material.WATER || m == Material.BUBBLE_COLUMN || m == Material.LAVA
                            || m == Material.ICE || m == Material.PACKED_ICE || m == Material.BLUE_ICE
                            || m == Material.SLIME_BLOCK) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private boolean hasVehicleSupport(Location loc) {
        World w = loc.getWorld();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (w.getBlockAt(loc.getBlockX() + dx, (int) Math.floor(loc.getY() - 0.4), loc.getBlockZ() + dz)
                        .getType().isSolid()) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean isInsideFullBlock(Location loc) {
        Block lower = loc.getWorld().getBlockAt(loc.getBlockX(), (int) Math.floor(loc.getY() + 0.35), loc.getBlockZ());
        Block upper = loc.getWorld().getBlockAt(loc.getBlockX(), (int) Math.floor(loc.getY() + 1.35), loc.getBlockZ());
        return isImpassableFullBlock(lower) || isImpassableFullBlock(upper);
    }

    private boolean isImpassableFullBlock(Block b) {
        Material m = b.getType();
        if (!m.isSolid() || !m.isOccluding() || IMPASSABLE_EXCEPTIONS.contains(m)) return false;
        BoundingBox bb = b.getBoundingBox();
        return (bb.getWidthX() >= 0.98 && bb.getHeight() >= 0.98 && bb.getWidthZ() >= 0.98);
    }

    private int getPotionAmplifier(Player player, PotionEffectType type) {
        PotionEffect eff = player.getPotionEffect(type);
        return eff != null ? (eff.getAmplifier() + 1) : 0;
    }

    private double getAttributeOrDefault(Player player, Attribute attr, double fallback) {
        try {
            AttributeInstance inst = player.getAttribute(attr);
            return inst != null ? inst.getValue() : fallback;
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private void syncCleanMove(Player player, PlayerData data, Location to, boolean onGround) {
        data.setLastValidLocation(to);
        if (onGround) {
            data.setLastValidGroundLocation(to);
            data.airTicks = 0;
            data.serverAirTicks = 0;
            data.stationaryHoverTicks = 0;
        }
        data.lastServerY = to.getY();
        data.lastActuallyOnGround = onGround;
    }

    private void recordKinematics(PlayerData data, Location to, double dx, double dy, double dz,
                                  double dxz, boolean actuallyOnGround) {
        data.setLastValidLocation(to);
        data.lastDeltaY = dy;
        data.lastDeltaXZ = dxz;
        data.lastHorizX = dx;
        data.lastHorizZ = dz;
        data.lastActuallyOnGround = actuallyOnGround;
        data.lastServerY = to.getY();
    }

    /**
     * Anti-Ghost Block: sends a throttled batched multi-block resync of authentic server blocks
     * around `center` (skipping any Anti-Xray obfuscated coordinates) so client-side ghost floors
     * or ghost air pockets vanish immediately.
     */
    public void resyncSurroundingBlocks(Player player, PlayerData data, Location center, int radius) {
        if (player == null || !player.isOnline() || center == null) return;
        long now = System.currentTimeMillis();
        if (now - data.lastGhostBlockResyncMs < 250L) return;
        data.lastGhostBlockResyncMs = now;

        World w = center.getWorld();
        if (w == null) return;
        int cx = center.getBlockX();
        int cy = center.getBlockY();
        int cz = center.getBlockZ();
        int minY = Math.max(w.getMinHeight(), cy - 1);
        int maxY = Math.min(w.getMaxHeight() - 1, cy + 2);

        Map<Position, BlockData> batch = new HashMap<>(36);
        for (int dx = -radius; dx <= radius; dx++) {
            int x = cx + dx;
            for (int dz = -radius; dz <= radius; dz++) {
                int z = cz + dz;
                if (!w.isChunkLoaded(x >> 4, z >> 4)) continue;
                LongOpenHashSet xraySet = data.obfuscatedXrayByChunk.get(AntiXrayEngine.packChunkKey(x >> 4, z >> 4));
                for (int y = minY; y <= maxY; y++) {
                    if (xraySet != null && xraySet.contains(PlayerData.packBlockKey(x, y, z))) continue;
                    batch.put(Position.block(x, y, z), w.getBlockAt(x, y, z).getBlockData());
                }
            }
        }
        if (!batch.isEmpty()) {
            player.sendMultiBlockChange(batch);
        }
    }

    private Location groundSetback(PlayerData data, Location fallback) {
        data.teleportGraceTicks = Math.max(data.teleportGraceTicks, 5);
        Location g = data.getLastValidGroundLocation();
        if (g != null && g.getWorld() == fallback.getWorld()) {
            Location copy = g.clone();
            copy.setYaw(fallback.getYaw());
            copy.setPitch(fallback.getPitch());
            return copy;
        }
        return safeSetback(data, fallback);
    }

    private Location safeSetback(PlayerData data, Location fallback) {
        data.teleportGraceTicks = Math.max(data.teleportGraceTicks, 5);
        Location v = data.getLastValidLocation();
        if (v != null && v.getWorld() == fallback.getWorld()) {
            return v.clone();
        }
        return fallback.clone();
    }

    public void teleportSetbackNow(Player player, PlayerData data, Location target) {
        data.isSetbackTeleporting = true;
        try {
            data.onServerTeleport(target, true);
            player.teleport(target);
        } finally {
            data.isSetbackTeleporting = false;
        }
    }
}

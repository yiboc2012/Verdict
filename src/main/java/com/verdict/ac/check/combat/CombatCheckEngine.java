package com.verdict.ac.check.combat;

import com.verdict.ac.VerdictPlugin;
import com.verdict.ac.check.CheckRegistry;
import com.verdict.ac.config.VerdictConfig;
import com.verdict.ac.data.PlayerData;
import com.verdict.ac.data.PositionHistory;
import com.verdict.ac.util.MathUtil;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Complete Combat Security Engine covering all 15 requested combat cheat families:
 *   1. KillAura / Aura (MultiTarget, WallHit, Angle/FOV, Post-Tick, Switch-Aura, KeepSprint)
 *   2. AimAssist / Aimbot (GCD Mouse Sensitivity Quantization, Zero-Pitch Sweep Lock, Silent Snap, Jerk Entropy)
 *   3. TriggerBot (Crosshair ray acquisition reaction delay & variance)
 *   4. Reach & Hitboxes (24-tick historical lag-compensated AABB distance + 3D Slab Ray-AABB intersection)
 *   5. AutoClicker (Rolling CPS, Sub-tick interval, StdDev, Excess Kurtosis, Bucket Duplicate Ratio)
 *   6. Velocity / AntiKnockback (Ping-compensated vertical & horizontal knockback response verification)
 *   7. Criticals (Packet micro-hop critical spoofing & fake fallDistance criticals)
 *   8. WTap / STap / BlockHit (0-tick sprint reset macros, zero-variance WTap timing, simultaneous block-attack)
 *   9. BowAimbot / FastBow (Wall-clock bow charge validation & ballistic release snap)
 *  10. AutoTotem (Sub-human pop-to-refill timing, sprinting GuiMove swap, closed-inventory inner-slot swap)
 *  11. AutoArmor (Rapid multi-piece equip macros & sprinting inventory armor swaps)
 *  12. CrystalAura / AutoCrystal (0-tick crystal place-break macro, crystal CPS, wall-break, out-of-FOV break)
 *  13. AnchorMacro (Sub-65ms Respawn Anchor place -> glowstone charge -> detonate macro)
 *  14. TPAura (Burst position dash + distant strike + snapback)
 *  15. AntiBot (Automatic trigger integration with AntiBotTrapManager)
 */
public final class CombatCheckEngine {

    private static final Set<Material> PARTIAL_COMBAT_BLOCKS = EnumSet.noneOf(Material.class);

    static {
        for (Material m : Material.values()) {
            String name = m.name();
            if (name.contains("SLAB") || name.contains("STAIRS") || name.contains("FENCE")
                    || name.contains("WALL") || name.contains("DOOR") || name.contains("TRAPDOOR")
                    || name.contains("PANE") || name.contains("BARS") || name.contains("CHAIN")
                    || name.contains("CHEST") || name.contains("ANVIL") || name.contains("BED")) {
                PARTIAL_COMBAT_BLOCKS.add(m);
            }
        }
    }

    private final VerdictPlugin plugin;

    public CombatCheckEngine(VerdictPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * Evaluates an entity attack event. Returns true if the attack should be cancelled.
     */
    public boolean handleEntityAttack(Player attacker, PlayerData data, Entity target, long currentServerTick) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        if (!cfg.enabled || data.isExempt(attacker, cfg.exemptCreativeAndSpectator, cfg.enableBypassPermission)) {
            return false;
        }

        long now = System.currentTimeMillis();
        boolean cancel = false;

        // Special handling if target is an End Crystal (CrystalAura / AutoCrystal)
        if (target instanceof EnderCrystal crystal) {
            if (checkCrystalAura(attacker, data, crystal, now)) {
                cancel = true;
            }
        }

        // 1. NoSwing verification (Player & World check cross-hook on combat strike)
        if (!data.swungSinceLastAttack && data.lastAttackMs > 0 && (now - data.lastAttackMs) > 60L) {
            // Allow 1 grace miss for packet ordering, accumulate VL on repeated no-swing attacks
            if (plugin.getAlertManager().flag(attacker, data, CheckRegistry.WORLD_NOSWING,
                    "Combat", "Attacked entity without arm-swing packet", 1.25)) {
                if (cfg.cancelCombatOnViolation) cancel = true;
            }
        } else {
            data.decayCheckVl(CheckRegistry.WORLD_NOSWING, 0.20);
        }
        data.swungSinceLastAttack = false;

        // 2. Reach & Hitboxes (Lag-compensated 24-tick historical AABB rewind + 3D Ray-AABB intersection)
        if (checkReachAndHitboxes(attacker, data, target, now)) {
            if (cfg.cancelCombatOnViolation) cancel = true;
        }

        // 3. KillAura (Multi-Target, Wall Raycast, Angle/FOV, Post-Tick, Switch-Aura)
        if (checkKillAura(attacker, data, target, currentServerTick, now)) {
            if (cfg.cancelCombatOnViolation) cancel = true;
        }

        // 4. TPAura (Packet burst displacement immediately preceding combat hit)
        if (checkTpAura(attacker, data, target)) {
            if (cfg.cancelCombatOnViolation) cancel = true;
        }

        // 5. AimAssist / Aimbot (Mouse GCD quantization, Zero-Pitch sweep, Snap, Angular velocity StdDev)
        if (target instanceof LivingEntity && checkAimAssist(attacker, data)) {
            if (cfg.cancelCombatOnViolation) cancel = true;
        }

        // 6. TriggerBot (Crosshair entry -> attack reaction latency & robotic variance)
        if (target instanceof LivingEntity && checkTriggerBot(attacker, data, target, now)) {
            if (cfg.cancelCombatOnViolation) cancel = true;
        }

        // 7. AutoClicker (CPS, sub-tick click interval, click distribution kurtosis & StdDev)
        if (checkAutoClickerOnAttack(attacker, data, now)) {
            if (cfg.cancelCombatOnViolation) cancel = true;
        }

        // 8. Criticals (Packet micro-hop criticals & spoofed airborne critical state)
        if (target instanceof LivingEntity && checkCriticals(attacker, data)) {
            if (cfg.cancelCombatOnViolation) cancel = true;
        }

        // 9. WTap / STap / BlockHit (Attacking while actively blocking/using item)
        if (checkInvalidBlockHit(attacker, data)) {
            if (cfg.cancelCombatOnViolation) cancel = true;
        }

        // Arm KeepSprint verification for next movement packet when hitting a player/living entity while sprinting
        if (target instanceof LivingEntity && attacker.isSprinting() && data.lastDeltaXZ > 0.21) {
            data.attackedWhileSprinting = true;
            data.preAttackSpeedXZ = data.lastDeltaXZ;
        }

        // Automatically deploy behind-camera packet-only AntiBot decoy when combat suspicion rises
        if (cfg.antiBotSpawnOnSuspicion && (cancel || data.getCheckVl(CheckRegistry.COMBAT_KILLAURA) >= 1.0
                || data.getCheckVl(CheckRegistry.COMBAT_AIMASSIST) >= 1.5)) {
            plugin.getAntiBotManager().deployProbe(attacker, data, false);
        }

        data.lastAttackMs = now;
        return cancel;
    }

    /**
     * Ping-compensated Reach and Hitboxes verification using historical 24-tick entity bounding boxes.
     */
    private boolean checkReachAndHitboxes(Player attacker, PlayerData data, Entity target, long nowMs) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        Location eyeLoc = attacker.getEyeLocation();
        Vector eye = eyeLoc.toVector();
        Vector currentLook = eyeLoc.getDirection();
        Vector prevLook = MathUtil.getDirectionFromRotation(data.lastYaw, data.lastPitch);

        int pingMs = Math.min(450, Math.max(0, attacker.getPing()));
        List<BoundingBox> candidateBoxes = new ArrayList<>(8);
        candidateBoxes.add(target.getBoundingBox());

        PositionHistory history = plugin.getDataManager().getEntityHistory(target.getEntityId());
        if (history != null) {
            candidateBoxes.addAll(history.getBoxesInWindow(nowMs - pingMs, 110L));
            if (pingMs > 50) {
                candidateBoxes.addAll(history.getBoxesInWindow(nowMs - (pingMs / 2), 80L));
            }
        }

        // Compute minimum distance across all lag-compensated historical bounding boxes
        double minDistance = Double.MAX_VALUE;
        boolean rayHitAnyBox = false;

        double baseReach = attacker.getGameMode() == GameMode.CREATIVE ? cfg.maxCreativeReach : cfg.maxSurvivalReach;
        AttributeInstance rangeAttr = attacker.getAttribute(Attribute.ENTITY_INTERACTION_RANGE);
        if (rangeAttr != null) {
            baseReach = Math.max(baseReach, rangeAttr.getValue() + 0.15);
        }
        // Small movement/tick-interpolation allowance (historical rewind already compensates ping!)
        double maxAllowedReach = baseReach + (attacker.isSprinting() ? 0.22 : 0.14) + Math.min(0.25, pingMs * 0.0012);
        double hitboxExpand = 0.10 + cfg.hitboxExpansionTolerance;

        for (BoundingBox rawBox : candidateBoxes) {
            BoundingBox reachBox = rawBox.clone().expand(0.10);
            double d = MathUtil.distanceToBox(eye.getX(), eye.getY(), eye.getZ(), reachBox);
            if (d < minDistance) {
                minDistance = d;
            }

            BoundingBox rayBox = rawBox.clone().expand(hitboxExpand);
            if (MathUtil.rayIntersectAABB(eye, currentLook, rayBox, maxAllowedReach + 0.75) >= 0.0
                    || MathUtil.rayIntersectAABB(eye, prevLook, rayBox, maxAllowedReach + 0.75) >= 0.0) {
                rayHitAnyBox = true;
            }
        }

        boolean flagged = false;

        // A. Reach check
        if (minDistance > maxAllowedReach) {
            double excess = minDistance - maxAllowedReach;
            if (plugin.getAlertManager().flag(attacker, data, CheckRegistry.COMBAT_REACH, null,
                    String.format("dist=%.2fb max=%.2fb ping=%dms", minDistance, maxAllowedReach, pingMs),
                    1.0 + excess * 2.5)) {
                flagged = true;
            }
        } else {
            data.decayCheckVl(CheckRegistry.COMBAT_REACH, 0.15);
        }

        // B. Hitboxes expansion check (within reach distance, but look ray misses expanded historical AABB)
        if (!rayHitAnyBox && minDistance > 0.75 && minDistance <= maxAllowedReach + 0.2 && !(target instanceof EnderCrystal)) {
            if (plugin.getAlertManager().flag(attacker, data, CheckRegistry.COMBAT_HITBOXES, null,
                    String.format("ray missed target AABB at %.2fb (tol=+%.2fb)", minDistance, hitboxExpand),
                    1.0)) {
                flagged = true;
            }
        } else {
            data.decayCheckVl(CheckRegistry.COMBAT_HITBOXES, 0.20);
        }

        return flagged;
    }

    /**
     * Multi-faceted KillAura verification: MultiTarget, Angle/FOV, Wall Raycast, Post-Tick, Switch-Aura.
     */
    private boolean checkKillAura(Player attacker, PlayerData data, Entity target, long currentTick, long nowMs) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        boolean flagged = false;
        int targetId = target.getEntityId();

        // A. Multi-Target in the exact same server tick
        if (data.lastAttackTick == currentTick && data.lastTargetIdThisTick != -1 && data.lastTargetIdThisTick != targetId) {
            if (plugin.getAlertManager().flag(attacker, data, CheckRegistry.COMBAT_KILLAURA, "MultiTarget",
                    "Attacked 2 distinct entities in tick #" + currentTick, 2.5)) {
                flagged = true;
            }
        }
        data.lastAttackTick = currentTick;
        data.lastTargetIdThisTick = targetId;

        // B. Rapid Switch-Aura across 3+ targets
        if (data.lastTargetEntityId != -1 && data.lastTargetEntityId != targetId) {
            long switchDt = nowMs - data.lastTargetSwitchMs;
            data.lastTargetSwitchMs = nowMs;
            if (switchDt < 210L) {
                data.targetSwitchStreak++;
                if (data.targetSwitchStreak >= 4) {
                    data.targetSwitchStreak = 0;
                    if (plugin.getAlertManager().flag(attacker, data, CheckRegistry.COMBAT_KILLAURA, "Switch",
                            "Rapid multi-target switch aura (" + switchDt + "ms switch cadence)", 1.5)) {
                        flagged = true;
                    }
                }
            } else {
                data.targetSwitchStreak = Math.max(0, data.targetSwitchStreak - 1);
            }
        }
        data.lastTargetEntityId = targetId;

        // C. Post-Tick-End Attack Packet Ordering
        if (data.postTickEndAttackFlag) {
            data.postTickEndAttackFlag = false;
            if (plugin.getAlertManager().flag(attacker, data, CheckRegistry.COMBAT_KILLAURA, "Post",
                    "Sent attack packet after ClientTickEnd packet", 1.2)) {
                flagged = true;
            }
        }

        // D. FOV / Attack Angle check
        Location eyeLoc = attacker.getEyeLocation();
        BoundingBox box = target.getBoundingBox();
        Vector toCenter = box.getCenter().subtract(eyeLoc.toVector());
        if (toCenter.lengthSquared() > 0.65) {
            double angle = MathUtil.angleDegrees(eyeLoc.getDirection(), toCenter);
            if (angle > cfg.maxAttackAngleDegrees) {
                if (plugin.getAlertManager().flag(attacker, data, CheckRegistry.COMBAT_KILLAURA, "Angle",
                        String.format("angle=%.1f° > %.1f° FOV", angle, cfg.maxAttackAngleDegrees), 1.5)) {
                    flagged = true;
                }
            }
        }

        // E. Through-Wall Solid Occlusion Check (raycast to top, center, and bottom of target)
        if (!hasCombatLineOfSight(attacker, eyeLoc, box)) {
            if (plugin.getAlertManager().flag(attacker, data, CheckRegistry.COMBAT_KILLAURA, "Wall",
                    "Attacked target completely occluded by solid wall", 1.6)) {
                flagged = true;
            }
        }

        if (!flagged) {
            data.decayCheckVl(CheckRegistry.COMBAT_KILLAURA, 0.12);
        }
        return flagged;
    }

    private boolean hasCombatLineOfSight(Player attacker, Location eyeLoc, BoundingBox targetBox) {
        Vector eye = eyeLoc.toVector();
        Vector[] samplePoints = new Vector[]{
                targetBox.getCenter(),
                new Vector(targetBox.getCenterX(), targetBox.getMaxY() - 0.1, targetBox.getCenterZ()),
                new Vector(targetBox.getCenterX(), targetBox.getMinY() + 0.15, targetBox.getCenterZ()),
                new Vector(targetBox.getMinX(), targetBox.getCenterY(), targetBox.getMinZ()),
                new Vector(targetBox.getMaxX(), targetBox.getCenterY(), targetBox.getMaxZ())
        };

        for (Vector pt : samplePoints) {
            Vector diff = pt.clone().subtract(eye);
            double dist = diff.length();
            if (dist < 0.35) return true;
            RayTraceResult hit = attacker.getWorld().rayTraceBlocks(
                    eyeLoc, diff.normalize(), dist - 0.15, FluidCollisionMode.NEVER, true
            );
            if (hit == null || hit.getHitBlock() == null) {
                return true; // Clear line of sight along this ray
            }
            Block b = hit.getHitBlock();
            if (!b.getType().isOccluding() || isPartialBlock(b.getType())) {
                return true; // Slabs, stairs, glass panes, fences, doors allow legitimate partial hits
            }
        }
        return false;
    }

    private boolean isPartialBlock(Material mat) {
        return PARTIAL_COMBAT_BLOCKS.contains(mat);
    }

    /**
     * TPAura: Detects large single-tick/burst movement displacements immediately preceding a hit.
     */
    private boolean checkTpAura(Player attacker, PlayerData data, Entity target) {
        if (data.teleportGraceTicks > 0 || attacker.isGliding() || attacker.isInsideVehicle()) return false;
        Location valid = data.getLastValidLocation();
        if (valid == null || valid.getWorld() != attacker.getWorld()) return false;

        double burstDisplacement = attacker.getLocation().distance(valid);
        double targetDistFromValid = valid.toVector().distance(target.getBoundingBox().getCenter());
        if (burstDisplacement > 3.85 && targetDistFromValid > 4.6) {
            return plugin.getAlertManager().flag(attacker, data, CheckRegistry.COMBAT_TPAURA, null,
                    String.format("burstShift=%.2fb targetDist=%.2fb", burstDisplacement, targetDistFromValid),
                    2.0);
        }
        return false;
    }

    /**
     * AimAssist / Aimbot: Mouse sensitivity GCD quantization, zero-pitch horizontal lock, snap, and jerk StdDev.
     */
    private boolean checkAimAssist(Player attacker, PlayerData data) {
        boolean flagged = false;
        float absYaw = Math.abs(data.lastDeltaYaw);
        float absPitch = Math.abs(data.lastDeltaPitch);

        // A. Zero-Pitch Horizontal Sweep Lock (moving yaw fast while pitch delta is exact 0.0000f)
        if (absYaw > 8.5f && absPitch == 0.0f && Math.abs(attacker.getLocation().getPitch()) < 88.5f) {
            data.zeroPitchSweepStreak++;
            if (data.zeroPitchSweepStreak >= 5) {
                data.zeroPitchSweepStreak = 0;
                if (plugin.getAlertManager().flag(attacker, data, CheckRegistry.COMBAT_AIMASSIST, "PitchLock",
                        String.format("5x combat yaw sweeps (dYaw=%.1f°) with exact 0.000° pitch delta", absYaw),
                        1.5)) {
                    flagged = true;
                }
            }
        } else if (absPitch > 0.02f) {
            data.zeroPitchSweepStreak = Math.max(0, data.zeroPitchSweepStreak - 1);
        }

        // B. Instant Silent-Aim Snap (>72 degrees in a single tick directly onto target)
        if (absYaw > 72.0f && data.recentYawSpeeds.size() >= 4) {
            double avgRecent = MathUtil.mean(data.recentYawSpeeds);
            if (avgRecent < 18.0) {
                if (plugin.getAlertManager().flag(attacker, data, CheckRegistry.COMBAT_AIMASSIST, "Snap",
                        String.format("Instant %.1f° yaw snap onto target (prev avg %.1f°)", absYaw, avgRecent),
                        1.5)) {
                    flagged = true;
                }
            }
        }

        // C. Constant Smooth Aimbot Angular Velocity StdDev
        if (data.recentYawSpeeds.size() >= 16) {
            double avg = MathUtil.mean(data.recentYawSpeeds);
            double sd = MathUtil.stdDev(data.recentYawSpeeds);
            if (avg > 3.8 && sd < 0.075) {
                if (plugin.getAlertManager().flag(attacker, data, CheckRegistry.COMBAT_AIMASSIST, "SmoothLock",
                        String.format("Robotic constant aim speed (mean=%.2f°/t, stdDev=%.4f)", avg, sd),
                        1.5)) {
                    flagged = true;
                }
            }
        }

        // D. GCD Mouse Sensitivity Quantization failure streak (accumulated during rotation packets)
        if (data.nonQuantizedGcdStreak >= 10) {
            data.nonQuantizedGcdStreak = 3;
            if (plugin.getAlertManager().flag(attacker, data, CheckRegistry.COMBAT_AIMASSIST, "GCD",
                    "Non-quantized float pitch rotations violating vanilla mouse GCD grid", 1.5)) {
                flagged = true;
            }
        }

        if (!flagged) {
            data.decayCheckVl(CheckRegistry.COMBAT_AIMASSIST, 0.08);
        }
        return flagged;
    }

    /**
     * Called on every rotation update to update GCD quantization and yaw velocity history.
     */
    public void onRotationUpdate(Player player, PlayerData data, float fromYaw, float fromPitch, float toYaw, float toPitch) {
        float dYaw = MathUtil.wrapDegrees(toYaw - fromYaw);
        float dPitch = toPitch - fromPitch;

        double absPitch = Math.abs(dPitch);
        double prevAbsPitch = Math.abs(data.lastDeltaPitch);

        // Only evaluate GCD during active recent combat & moderate non-clamped pitch motion
        if ((System.currentTimeMillis() - data.lastAttackMs) < 2500L
                && absPitch > 0.15 && absPitch < 20.0
                && prevAbsPitch > 0.15 && prevAbsPitch < 20.0
                && Math.abs(toPitch) < 89.0f) {
            double gcd = MathUtil.computeRotationGcd(absPitch, prevAbsPitch);
            if (gcd < 0.0065) {
                data.nonQuantizedGcdStreak++;
            } else {
                data.nonQuantizedGcdStreak = Math.max(0, data.nonQuantizedGcdStreak - 1);
            }
        }

        if (Math.abs(dYaw) > 0.01f) {
            data.recentYawSpeeds.addLast((double) Math.abs(dYaw));
            while (data.recentYawSpeeds.size() > 18) {
                data.recentYawSpeeds.removeFirst();
            }
        }

        data.lastDeltaYaw = dYaw;
        data.lastDeltaPitch = dPitch;
        data.lastYaw = toYaw;
        data.lastPitch = toPitch;
    }

    /**
     * Updates crosshair target acquisition timestamps every tick for TriggerBot reaction detection.
     */
    public void tickCrosshairTracking(Player player, PlayerData data) {
        Location eyeLoc = player.getEyeLocation();
        Vector eye = eyeLoc.toVector();
        Vector look = eyeLoc.getDirection();

        int hitId = -1;
        for (Entity e : player.getWorld().getNearbyEntities(eyeLoc, 4.0, 4.0, 4.0)) {
            if (e == player || !(e instanceof LivingEntity)) continue;
            if (MathUtil.rayIntersectAABB(eye, look, e.getBoundingBox().clone().expand(0.1), 3.6) >= 0.0) {
                hitId = e.getEntityId();
                break;
            }
        }

        if (hitId != data.crosshairTargetId) {
            data.crosshairTargetId = hitId;
            if (hitId != -1) {
                data.targetEnteredCrosshairMs = System.currentTimeMillis();
            }
        }
    }

    private boolean checkTriggerBot(Player attacker, PlayerData data, Entity target, long nowMs) {
        if (data.crosshairTargetId == target.getEntityId() && data.targetEnteredCrosshairMs > 0L) {
            long reactionMs = nowMs - data.targetEnteredCrosshairMs;
            // Reset so multiple swings on a stationary held target aren't counted as fresh acquisitions
            data.targetEnteredCrosshairMs = 0L;

            if (reactionMs >= 0L && reactionMs <= 160L) {
                data.triggerReactionDelaysMs.addLast(reactionMs);
                while (data.triggerReactionDelaysMs.size() > 8) {
                    data.triggerReactionDelaysMs.removeFirst();
                }

                if (data.triggerReactionDelaysMs.size() >= 7) {
                    double avg = MathUtil.mean(data.triggerReactionDelaysMs);
                    double sd = MathUtil.stdDev(data.triggerReactionDelaysMs);
                    if (avg < 48.0 || (avg < 85.0 && sd < 5.0)) {
                        data.triggerReactionDelaysMs.clear();
                        return plugin.getAlertManager().flag(attacker, data, CheckRegistry.COMBAT_TRIGGERBOT, null,
                                String.format("Crosshair reaction mean=%.1fms stdDev=%.1fms", avg, sd), 2.0);
                    }
                }
            }
        }
        return false;
    }

    /**
     * Records an arm swing (not digging blocks) for statistical AutoClicker entropy analysis.
     */
    public void recordCombatOrAirSwing(Player player, PlayerData data, long nowMs) {
        if (data.activeDigStarted) return; // Ignore block-mining swings!

        if (data.lastAirOrAttackSwingMs > 0L) {
            long dt = nowMs - data.lastAirOrAttackSwingMs;
            if (dt > 5L && dt < 220L) {
                data.clickIntervalsMs.addLast(dt);
                while (data.clickIntervalsMs.size() > 24) {
                    data.clickIntervalsMs.removeFirst();
                }
            }
        }
        data.lastAirOrAttackSwingMs = nowMs;

        data.clickTimestampsMs.addLast(nowMs);
        while (!data.clickTimestampsMs.isEmpty() && (nowMs - data.clickTimestampsMs.peekFirst()) > 1000L) {
            data.clickTimestampsMs.removeFirst();
        }
    }

    private boolean checkAutoClickerOnAttack(Player attacker, PlayerData data, long nowMs) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        boolean flagged = false;

        // A. Sub-tick attack spam
        if (data.lastAttackMs > 0L) {
            long dt = nowMs - data.lastAttackMs;
            if (dt < cfg.minAttackIntervalMs) {
                if (plugin.getAlertManager().flag(attacker, data, CheckRegistry.COMBAT_AUTOCLICKER, "FastClick",
                        "Sub-tick attack interval " + dt + "ms", 1.2)) {
                    flagged = true;
                }
            }
        }

        // B. Rolling 1-second CPS cap
        while (!data.clickTimestampsMs.isEmpty() && (nowMs - data.clickTimestampsMs.peekFirst()) > 1000L) {
            data.clickTimestampsMs.removeFirst();
        }
        int cps = data.clickTimestampsMs.size();
        if (cps > cfg.maxCps) {
            if (plugin.getAlertManager().flag(attacker, data, CheckRegistry.COMBAT_AUTOCLICKER, "CPS",
                    cps + " CPS (max " + cfg.maxCps + ")", 1.5)) {
                flagged = true;
            }
        }

        // C. Statistical Variance, Kurtosis & Bucket Duplicate Analysis
        if (data.clickIntervalsMs.size() >= 22) {
            double avg = MathUtil.mean(data.clickIntervalsMs);
            double sd = MathUtil.stdDev(data.clickIntervalsMs);
            double kurt = MathUtil.excessKurtosis(data.clickIntervalsMs);
            double dup = MathUtil.duplicateBucketRatio(data.clickIntervalsMs, 5L);

            if (avg < 95.0 && (sd < 5.2 || dup > 0.80 || (kurt < -1.22 && sd < 13.5))) {
                data.clickIntervalsMs.clear();
                if (plugin.getAlertManager().flag(attacker, data, CheckRegistry.COMBAT_AUTOCLICKER, "Entropy",
                        String.format("mean=%.1fms stdDev=%.2fms kurt=%.2f dup=%.0f%%", avg, sd, kurt, dup * 100),
                        1.8)) {
                    flagged = true;
                }
            }
        }

        if (!flagged) {
            data.decayCheckVl(CheckRegistry.COMBAT_AUTOCLICKER, 0.10);
        }
        return flagged;
    }

    /**
     * Packet & Mini-Jump Criticals check.
     */
    private boolean checkCriticals(Player attacker, PlayerData data) {
        if (attacker.isInsideVehicle() || attacker.isGliding() || attacker.isInWater()
                || attacker.isClimbing() || data.liquidClimbTicks > 0
                || attacker.hasPotionEffect(PotionEffectType.BLINDNESS)
                || attacker.hasPotionEffect(PotionEffectType.SLOW_FALLING)) {
            return false;
        }

        // A. Same-tick / 120ms flat-ground micro-hop Packet Criticals (e.g. Meteor +0.0625 packet crit)
        if (data.lastMicroHopMs > 0L && (System.currentTimeMillis() - data.lastMicroHopMs) < 120L
                && data.airTicks <= 2 && data.trackedFallDistance < 0.25) {
            data.lastMicroHopMs = 0L;
            return plugin.getAlertManager().flag(attacker, data, CheckRegistry.COMBAT_CRITICALS, "MicroHop",
                    String.format("Packet micro-hop critical (airTicks=%d, dy=%+.4f, fall=%.2f)",
                            data.airTicks, data.lastDeltaY, attacker.getFallDistance()),
                    1.5);
        }

        boolean vanillaCritCondition = attacker.getFallDistance() > 0.0f && !attacker.isOnGround();
        if (!vanillaCritCondition) return false;

        // Real jumps take multiple airTicks and have negative downward velocity after apex.
        // Packet Criticals send tiny fake upward/zero steps (+0.0625, +0.11, 0.0) with fallDistance > 0.
        double jumpHeight = data.jumpTakeoffY > -999 ? (attacker.getLocation().getY() - data.jumpTakeoffY) : 1.0;
        if ((data.airTicks <= 1 && Math.abs(data.lastDeltaY) < 0.16)
                || (data.lastDeltaY >= 0.0 && data.airTicks < 4)
                || (Math.abs(jumpHeight) < 0.18 && Math.abs(data.lastDeltaY) < 0.09 && data.trackedFallDistance < 0.20)) {
            return plugin.getAlertManager().flag(attacker, data, CheckRegistry.COMBAT_CRITICALS, "PacketCrit",
                    String.format("Spoofed critical state (airTicks=%d, dy=%+.4f, fall=%.2f)",
                            data.airTicks, data.lastDeltaY, attacker.getFallDistance()),
                    1.5);
        }

        data.decayCheckVl(CheckRegistry.COMBAT_CRITICALS, 0.15);
        return false;
    }

    /**
     * WTap / STap / BlockHit: Checks invalid simultaneous blocking + attacking,
     * and records sprint-reset intervals when STOP_SPRINTING arrives.
     */
    private boolean checkInvalidBlockHit(Player attacker, PlayerData data) {
        if ((attacker.isBlocking() || attacker.isHandRaised()) && data.itemUseTicks >= 3) {
            return plugin.getAlertManager().flag(attacker, data, CheckRegistry.COMBAT_WTAP_BLOCKHIT, "AutoBlock",
                    "Attacked entity while actively blocking/using item (" + data.itemUseTicks + " ticks raised)",
                    1.6);
        }
        return false;
    }

    public void onSprintToggle(Player player, PlayerData data, boolean startingSprint) {
        long now = System.currentTimeMillis();
        data.sprintTogglesThisTick++;

        // 0-tick STOP_SPRINTING + START_SPRINTING packet macro during active combat
        if (data.sprintTogglesThisTick >= 2 && (now - data.lastAttackMs) <= 100L) {
            plugin.getAlertManager().flag(player, data, CheckRegistry.COMBAT_WTAP_BLOCKHIT, "ZeroTickWTap",
                    "Sent STOP_SPRINTING + START_SPRINTING in the same tick after attack", 1.5);
        }

        if (!startingSprint) {
            data.lastSprintStopMs = now;
            long sinceAttack = now - data.lastAttackMs;
            if (sinceAttack >= 0L && sinceAttack <= 140L) {
                data.attackToSprintResetDelays.addLast(sinceAttack);
                while (data.attackToSprintResetDelays.size() > 9) {
                    data.attackToSprintResetDelays.removeFirst();
                }
                if (data.attackToSprintResetDelays.size() >= 8) {
                    double sd = MathUtil.stdDev(data.attackToSprintResetDelays);
                    double avg = MathUtil.mean(data.attackToSprintResetDelays);
                    if (sd < 3.2) {
                        data.attackToSprintResetDelays.clear();
                        plugin.getAlertManager().flag(player, data, CheckRegistry.COMBAT_WTAP_BLOCKHIT, "WTapMacro",
                                String.format("Robotic sprint-reset delay (mean=%.1fms, stdDev=%.2fms)", avg, sd),
                                1.8);
                    }
                }
            }
        } else {
            data.lastSprintStartMs = now;
        }
    }

    /**
     * Velocity / AntiKnockback: Arms knockback verification when server sends velocity to player.
     */
    public void onPlayerVelocityApplied(Player player, PlayerData data, Vector velocity) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        if (!cfg.enabled || data.isExempt(player, cfg.exemptCreativeAndSpectator, cfg.enableBypassPermission)) return;
        if (player.isInsideVehicle() || player.isInWater() || player.isInLava() || data.liquidClimbTicks > 0) return;

        // Exempt if player is pinned under a ceiling or against solid blocks horizontally
        if (isBoxedByBlocks(player)) return;

        double vy = velocity.getY();
        double vxz = Math.hypot(velocity.getX(), velocity.getZ());
        if (vy < 0.25 && vxz < 0.22) return;

        int pingTicks = Math.min(14, Math.max(4, (player.getPing() / 50) + 4));
        data.pendingVelocityCheck = true;
        data.expectedVelY = vy;
        data.expectedVelXZ = vxz;
        data.velocityWaitTicksLeft = pingTicks;
        data.maxObservedVelY = 0.0;
        data.maxObservedVelXZ = 0.0;
    }

    public void recordMovementForVelocityCheck(Player player, PlayerData data, double dy, double dxz) {
        if (!data.pendingVelocityCheck) return;
        if (isBoxedByBlocks(player) || player.isInWater() || data.teleportGraceTicks > 0) {
            data.pendingVelocityCheck = false;
            return;
        }

        if (dy > data.maxObservedVelY) data.maxObservedVelY = dy;
        if (dxz > data.maxObservedVelXZ) data.maxObservedVelXZ = dxz;

        data.velocityWaitTicksLeft--;
        if (data.velocityWaitTicksLeft <= 0) {
            data.pendingVelocityCheck = false;
            VerdictConfig cfg = plugin.getVerdictConfig();

            boolean failedY = data.expectedVelY > 0.28
                    && data.maxObservedVelY < (data.expectedVelY * cfg.minVelocityVerticalRatio);
            boolean failedXZ = data.expectedVelXZ > 0.26
                    && data.maxObservedVelXZ < (data.expectedVelXZ * cfg.minVelocityHorizontalRatio);

            if (failedY || failedXZ) {
                double ratioY = data.expectedVelY > 0.01 ? (data.maxObservedVelY / data.expectedVelY) * 100.0 : 100.0;
                double ratioXZ = data.expectedVelXZ > 0.01 ? (data.maxObservedVelXZ / data.expectedVelXZ) * 100.0 : 100.0;
                plugin.getAlertManager().flag(player, data, CheckRegistry.COMBAT_VELOCITY, null,
                        String.format("KB response V=%.0f%% H=%.0f%% (ping=%dms)", ratioY, ratioXZ, player.getPing()),
                        1.25);
            } else {
                data.decayCheckVl(CheckRegistry.COMBAT_VELOCITY, 0.25);
            }
        }
    }

    private boolean isBoxedByBlocks(Player player) {
        BoundingBox box = player.getBoundingBox().clone().expand(0.25, 0.55, 0.25);
        int minX = (int) Math.floor(box.getMinX());
        int maxX = (int) Math.floor(box.getMaxX());
        int minY = (int) Math.floor(player.getLocation().getY() + 0.3);
        int maxY = (int) Math.floor(box.getMaxY());
        int minZ = (int) Math.floor(box.getMinZ());
        int maxZ = (int) Math.floor(box.getMaxZ());
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    Material m = player.getWorld().getBlockAt(x, y, z).getType();
                    if (m.isSolid() || m == Material.COBWEB) return true;
                }
            }
        }
        return false;
    }

    /**
     * FastBow & BowAimbot verification on bow shoot. Returns true if shot should be cancelled.
     */
    public boolean handleBowShoot(Player shooter, PlayerData data, float force) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        if (!cfg.enabled || data.isExempt(shooter, cfg.exemptCreativeAndSpectator, cfg.enableBypassPermission)) {
            return false;
        }
        boolean cancel = false;
        long now = System.currentTimeMillis();

        // A. FastBow: In vanilla, t = ticks / 20; force = (t^2 + 2t) / 3. Full charge (1.0f) requires 20 ticks (1000ms).
        if (data.itemUseStartMs > 0L && force > 0.35f) {
            // Solve t^2 + 2t - 3*force = 0 -> t = -1 + sqrt(1 + 3*force)
            double tSeconds = -1.0 + Math.sqrt(1.0 + 3.0 * Math.min(1.0, force));
            long expectedMinMs = Math.max(100L, (long) (tSeconds * 1000.0) - 160L);
            long actualMs = now - data.itemUseStartMs;

            if (actualMs < expectedMinMs) {
                if (plugin.getAlertManager().flag(shooter, data, CheckRegistry.COMBAT_FASTBOW_AIMBOT, "FastBow",
                        String.format("Shot bow force=%.2f in %dms (min vanilla=%dms)", force, actualMs, expectedMinMs),
                        1.8)) {
                    if (cfg.cancelCombatOnViolation) cancel = true;
                }
            } else {
                data.decayCheckVl(CheckRegistry.COMBAT_FASTBOW_AIMBOT, 0.15);
            }
        }

        // B. BowAimbot: Large instant angular snap (>42 deg yaw or >28 deg pitch) on release tick toward a nearby target
        if (Math.abs(data.lastDeltaYaw) > 42.0f || Math.abs(data.lastDeltaPitch) > 28.0f) {
            Location eye = shooter.getEyeLocation();
            for (Entity e : shooter.getWorld().getNearbyEntities(eye, 35.0, 25.0, 35.0)) {
                if (e == shooter || !(e instanceof LivingEntity)) continue;
                Vector toTarget = e.getBoundingBox().getCenter().subtract(eye.toVector());
                // Allow ballistic upward arc (+12 degrees pitch lead)
                double yawAngle = MathUtil.angleDegrees(
                        eye.getDirection().setY(0), toTarget.clone().setY(0));
                if (yawAngle < 4.0) {
                    if (plugin.getAlertManager().flag(shooter, data, CheckRegistry.COMBAT_FASTBOW_AIMBOT, "BowAimbot",
                            String.format("Release-tick ballistic snap (dYaw=%.1f°, dPitch=%.1f°)",
                                    data.lastDeltaYaw, data.lastDeltaPitch),
                            1.4)) {
                        if (cfg.cancelCombatOnViolation) cancel = true;
                    }
                    break;
                }
            }
        }

        data.itemUseStartMs = 0L;
        return cancel;
    }

    /**
     * AutoTotem verification when placing a Totem of Undying into the offhand slot.
     */
    public boolean handleTotemEquip(Player player, PlayerData data, int sourceSlot, boolean viaSwapKey) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        if (!cfg.enabled || data.isExempt(player, cfg.exemptCreativeAndSpectator, cfg.enableBypassPermission)) {
            return false;
        }
        long now = System.currentTimeMillis();
        boolean cancel = false;

        // A. Sub-human reaction delay right after previous totem popped
        if (data.lastTotemPopMs > 0L) {
            long refillMs = now - data.lastTotemPopMs;
            if (refillMs < cfg.minTotemRefillMs) {
                if (plugin.getAlertManager().flag(player, data, CheckRegistry.COMBAT_AUTOTOTEM, "FastRefill",
                        "Refilled offhand totem in " + refillMs + "ms after pop (min " + cfg.minTotemRefillMs + "ms)",
                        2.0)) {
                    if (cfg.cancelInventoryOnViolation) cancel = true;
                }
            }
        }

        // B. Moving totem from inner inventory (non-hotbar) while actively sprinting/moving fast
        if (!viaSwapKey && (player.isSprinting() || data.lastDeltaXZ > 0.21)) {
            if (plugin.getAlertManager().flag(player, data, CheckRegistry.COMBAT_AUTOTOTEM, "PacketTotem",
                    String.format("Equipped totem from slot %d while sprinting/moving (speed=%.2fb/t)",
                            sourceSlot, data.lastDeltaXZ),
                    2.0)) {
                if (cfg.cancelInventoryOnViolation) cancel = true;
            }
        }
        return cancel;
    }

    /**
     * AutoArmor verification when clicking armor into armor slots.
     */
    public boolean handleArmorEquipClick(Player player, PlayerData data) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        if (!cfg.enabled || data.isExempt(player, cfg.exemptCreativeAndSpectator, cfg.enableBypassPermission)) {
            return false;
        }
        long now = System.currentTimeMillis();
        long dt = now - data.lastArmorEquipMs;
        data.lastArmorEquipMs = now;

        boolean cancel = false;
        long fastThreshold = Math.max(cfg.minArmorEquipIntervalMs, 140L);
        if (dt < fastThreshold) {
            data.rapidArmorEquipStreak++;
            if (data.rapidArmorEquipStreak >= 3) {
                if (plugin.getAlertManager().flag(player, data, CheckRegistry.COMBAT_AUTOARMOR, "FastEquip",
                        "Equipped full armor sequence in " + dt + "ms/piece", 1.8)) {
                    if (cfg.cancelInventoryOnViolation) cancel = true;
                }
            }
        } else {
            data.rapidArmorEquipStreak = 0;
        }

        if (player.isSprinting() || (data.lastDeltaXZ > 0.22 && data.airTicks >= 2)) {
            if (plugin.getAlertManager().flag(player, data, CheckRegistry.COMBAT_AUTOARMOR, "MoveEquip",
                    String.format("Inventory armor equip while sprinting/moving (%.2fb/t)", data.lastDeltaXZ),
                    1.6)) {
                if (cfg.cancelInventoryOnViolation) cancel = true;
            }
        }
        return cancel;
    }

    /**
     * CrystalAura / AutoCrystal check on attacking an EnderCrystal.
     */
    private boolean checkCrystalAura(Player attacker, PlayerData data, EnderCrystal crystal, long nowMs) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        boolean flagged = false;

        // A. 0-tick / sub-20ms crystal place -> break loop
        if (data.lastCrystalPlaceMs > 0L) {
            long placeToBreak = nowMs - data.lastCrystalPlaceMs;
            if (placeToBreak < 18L) {
                if (plugin.getAlertManager().flag(attacker, data, CheckRegistry.COMBAT_CRYSTALAURA, "ZeroTickBreak",
                        "Placed and detonated End Crystal in " + placeToBreak + "ms", 1.4)) {
                    flagged = true;
                }
            }
        }

        // B. Rolling Crystals-per-second cap
        data.crystalBreakTimestamps.addLast(nowMs);
        while (!data.crystalBreakTimestamps.isEmpty() && (nowMs - data.crystalBreakTimestamps.peekFirst()) > 1000L) {
            data.crystalBreakTimestamps.removeFirst();
        }
        if (data.crystalBreakTimestamps.size() > cfg.maxCrystalsPerSecond) {
            if (plugin.getAlertManager().flag(attacker, data, CheckRegistry.COMBAT_CRYSTALAURA, "CrystalCPS",
                    data.crystalBreakTimestamps.size() + " crystals/sec", 1.6)) {
                flagged = true;
            }
        }

        // C. Out-of-FOV or Wall-Occluded Crystal Break
        Location eye = attacker.getEyeLocation();
        Vector toCrystal = crystal.getBoundingBox().getCenter().subtract(eye.toVector());
        if (toCrystal.lengthSquared() > 0.6) {
            double angle = MathUtil.angleDegrees(eye.getDirection(), toCrystal);
            if (angle > 96.0 || !hasCombatLineOfSight(attacker, eye, crystal.getBoundingBox())) {
                if (plugin.getAlertManager().flag(attacker, data, CheckRegistry.COMBAT_CRYSTALAURA, "SilentCrystal",
                        String.format("Crystal break angle=%.1f° or behind solid wall", angle), 1.8)) {
                    flagged = true;
                }
            }
        }

        return flagged;
    }

    /**
     * AnchorMacro check when charging or detonating a Respawn Anchor.
     */
    public boolean handleRespawnAnchorInteract(Player player, PlayerData data, boolean holdingGlowstone, int currentCharges) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        if (!cfg.enabled || data.isExempt(player, cfg.exemptCreativeAndSpectator, cfg.enableBypassPermission)) {
            return false;
        }
        long now = System.currentTimeMillis();

        if (holdingGlowstone && currentCharges < 4) {
            data.lastAnchorChargeMs = now;
            if (data.lastAnchorPlaceMs > 0L && (now - data.lastAnchorPlaceMs) < 18L) {
                return plugin.getAlertManager().flag(player, data, CheckRegistry.COMBAT_ANCHORMACRO, "PlaceCharge",
                        "0-tick Respawn Anchor place + glowstone charge (" + (now - data.lastAnchorPlaceMs) + "ms)",
                        1.5);
            }
        } else if (currentCharges > 0) {
            // Attempting to detonate anchor
            long sinceCharge = now - data.lastAnchorChargeMs;
            long sincePlace = data.lastAnchorPlaceMs > 0L ? (now - data.lastAnchorPlaceMs) : 9999L;
            if ((data.lastAnchorChargeMs > 0L && sinceCharge < cfg.minAnchorSequenceMs / 2)
                    || sincePlace < cfg.minAnchorSequenceMs) {
                return plugin.getAlertManager().flag(player, data, CheckRegistry.COMBAT_ANCHORMACRO, "AutoDetonate",
                        String.format("Respawn Anchor macro sequence (%dms place->detonate, %dms charge->detonate)",
                                sincePlace, sinceCharge),
                        2.0);
            }
        }
        return false;
    }
}

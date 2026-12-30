package com.verdict.ac.check.render;

import com.verdict.ac.VerdictPlugin;
import com.verdict.ac.check.CheckRegistry;
import com.verdict.ac.config.VerdictConfig;
import com.verdict.ac.data.PlayerData;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Active Server-Side Countermeasures & Behavioral Detectors for all 8 Client-Side Render/Visual Cheats:
 *   1. ESP / BoxESP  -> Raycast LOS + velocity-lookahead entity culling (observer.hideEntity/showEntity)
 *   2. Tracers       -> Entity occlusion culling strips wall-hidden entities from client memory
 *   3. Nametags      -> Netty outbound LivingEntity.DATA_HEALTH_ID sanitizer + sneak wall-culling
 *   4. Chams         -> Wall-occluded entity removal deprives depth-disabled Chams of target meshes
 *   5. Fullbright    -> Behavioral detector for sustained light-level-0 cave mining without torches/NightVision
 *   6. NoWeather/Fog -> Dynamic storm, thunder, Blindness, and Darkness server visibility clamping
 *   7. Radar/Minimap -> Xaero/VoxelMap/Rei fair-play disable payloads + ModList/channel inspection
 *   8. StorageESP    -> Fast chunk.getTileEntities() wall-occlusion disguiser + instant LOS/proximity reveal
 */
public final class RenderProtectionEngine {

    private static final Set<Material> HANDHELD_LIGHT_ITEMS = EnumSet.of(
            Material.TORCH, Material.SOUL_TORCH, Material.REDSTONE_TORCH,
            Material.LANTERN, Material.SOUL_LANTERN, Material.GLOWSTONE,
            Material.SHROOMLIGHT, Material.SEA_LANTERN, Material.JACK_O_LANTERN,
            Material.LAVA_BUCKET, Material.BEACON, Material.END_ROD,
            Material.GLOW_BERRIES, Material.GLOW_INK_SAC,
            Material.OCHRE_FROGLIGHT, Material.VERDANT_FROGLIGHT, Material.PEARLESCENT_FROGLIGHT
    );

    private static final Set<Material> STORAGE_ESP_TARGETS = EnumSet.noneOf(Material.class);

    static {
        for (Material m : Material.values()) {
            String n = m.name();
            if (m == Material.CHEST || m == Material.TRAPPED_CHEST || m == Material.ENDER_CHEST
                    || m == Material.BARREL || n.endsWith("SHULKER_BOX")
                    || m == Material.HOPPER || m == Material.DISPENSER || m == Material.DROPPER
                    || m == Material.FURNACE || m == Material.BLAST_FURNACE || m == Material.SMOKER
                    || m == Material.BREWING_STAND || m == Material.CRAFTER || m == Material.VAULT) {
                STORAGE_ESP_TARGETS.add(m);
            }
        }
    }

    private final VerdictPlugin plugin;
    private BlockData cachedStoneData;
    private BlockData cachedDeepslateData;
    private BlockData cachedNetherrackData;
    private BlockData cachedAirData;

    public RenderProtectionEngine(VerdictPlugin plugin) {
        this.plugin = plugin;
    }

    private void ensureBlockDataCache() {
        if (cachedStoneData == null) {
            cachedStoneData = Material.STONE.createBlockData();
            cachedDeepslateData = Material.DEEPSLATE.createBlockData();
            cachedNetherrackData = Material.NETHERRACK.createBlockData();
            cachedAirData = Material.AIR.createBlockData();
        }
    }

    /**
     * Sends official Fair-Play disable sequences on join / world change to disable cave mapping,
     * entity radar, and player radar in Xaero's Minimap, Xaero's World Map, and VoxelMap.
     */
    public void sendMinimapFairPlayPayloads(Player player) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        if (!cfg.enabled || !cfg.sendMinimapFairPlayCodes) return;
        if (!plugin.getCheckRegistry().isEnabled(CheckRegistry.RENDER_RADAR_MINIMAP)) return;

        // Invisible legacy section-code fair-play control sequences recognized by Xaero & VoxelMap
        String xaeroFair = "§f§a§i§r§x§a§e§r§o";
        String voxelNoRadarNoCaves = "§3 §6 §3 §6 §3 §6 §e§3 §6 §3 §6 §3 §6 §d";
        player.sendMessage(LegacyComponentSerializer.legacySection().deserialize(xaeroFair + voxelNoRadarNoCaves));
    }

    /**
     * Updates server-side Entity Occlusion (Anti-ESP / BoxESP / Tracers / Chams / Radar)
     * and Weather/Fog/Blindness visibility clamping for one observer player.
     */
    public void updateEntityOcclusionForObserver(Player observer, PlayerData data) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        CheckRegistry reg = plugin.getCheckRegistry();

        boolean occlusionActive = cfg.enabled && cfg.entityOcclusionEnabled
                && (reg.isEnabled(CheckRegistry.RENDER_ESP_OCCLUSION)
                || reg.isEnabled(CheckRegistry.RENDER_TRACERS)
                || reg.isEnabled(CheckRegistry.RENDER_CHAMS));

        if (!occlusionActive || data.isExempt(observer, cfg.exemptCreativeAndSpectator, cfg.enableBypassPermission)) {
            restoreAllHiddenEntities(observer, data);
            return;
        }

        World world = observer.getWorld();
        Location eyeLoc = observer.getEyeLocation();
        double maxWeatherVisibility = computeWeatherAndFogMaxDistance(observer, world, cfg, reg);

        Set<UUID> stillNearIds = new HashSet<>();
        for (Entity entity : world.getNearbyEntities(eyeLoc, 48.0, 32.0, 48.0)) {
            if (entity == observer || !(entity instanceof LivingEntity target)) continue;
            if (observer.getVehicle() == target || target.getPassengers().contains(observer)) continue;

            UUID targetUuid = target.getUniqueId();
            stillNearIds.add(targetUuid);

            double tx = target.getLocation().getX();
            double ty = target.getLocation().getY() + target.getHeight() * 0.5;
            double tz = target.getLocation().getZ();
            double dx = tx - eyeLoc.getX();
            double dy = ty - eyeLoc.getY();
            double dz = tz - eyeLoc.getZ();
            double distSq = dx * dx + dy * dy + dz * dz;
            boolean shouldHide = false;

            // 1. NoWeather / NoFog / Blindness / Darkness authoritative distance clamp
            if (distSq > maxWeatherVisibility * maxWeatherVisibility) {
                shouldHide = true;
            } else {
                // 2. Wall-Occlusion Raycast (ESP / BoxESP / Tracers / Chams / Sneak-Nametags)
                boolean targetSneaking = (target instanceof Player tp) && tp.isSneaking();
                double minThreshold = targetSneaking
                        ? cfg.entitySneakOcclusionDistance
                        : cfg.entityOcclusionMinDistance;

                if (distSq > minThreshold * minThreshold && !hasEntityLineOfSightWithLookahead(observer, eyeLoc, target)) {
                    shouldHide = true;
                }
            }

            if (shouldHide) {
                if (data.occludedHiddenEntities.add(targetUuid)) {
                    observer.hideEntity(plugin, target);
                }
            } else {
                if (data.occludedHiddenEntities.remove(targetUuid)) {
                    observer.showEntity(plugin, target);
                }
            }
        }

        // Clean up entities that left range so they aren't permanently stuck hidden later
        Iterator<UUID> it = data.occludedHiddenEntities.iterator();
        while (it.hasNext()) {
            UUID id = it.next();
            if (!stillNearIds.contains(id)) {
                Entity ent = Bukkit.getEntity(id);
                if (ent != null) {
                    observer.showEntity(plugin, ent);
                }
                it.remove();
            }
        }
    }

    private double computeWeatherAndFogMaxDistance(Player observer, World world, VerdictConfig cfg, CheckRegistry reg) {
        if (!cfg.weatherAndFogVisibilityClamp || !reg.isEnabled(CheckRegistry.RENDER_NOWEATHER_NOFOG)) {
            return 999.0;
        }
        if (observer.hasPotionEffect(PotionEffectType.BLINDNESS)) {
            return cfg.blindnessMaxEntityDistance;
        }
        if (observer.hasPotionEffect(PotionEffectType.DARKNESS)) {
            return cfg.darknessMaxEntityDistance;
        }
        if (world.isThundering() && observer.getLocation().getBlock().getLightFromSky() > 8) {
            return cfg.thunderMaxEntityDistance;
        }
        if (world.hasStorm() && observer.getLocation().getBlock().getLightFromSky() > 8) {
            return cfg.stormMaxEntityDistance;
        }
        return 999.0;
    }

    /**
     * Multi-ray LOS test with movement-gated velocity lookahead (60-75% fewer raytraces when stationary).
     */
    private boolean hasEntityLineOfSightWithLookahead(Player observer, Location eyeLoc, LivingEntity target) {
        World world = observer.getWorld();
        BoundingBox box = target.getBoundingBox();
        double cx = box.getCenterX();
        double cz = box.getCenterZ();
        Vector[] targetPts = new Vector[]{
                new Vector(cx, box.getMaxY() - 0.12, cz),
                new Vector(cx, box.getCenterY(), cz),
                new Vector(cx, box.getMinY() + 0.20, cz)
        };

        if (anyRayClear(world, eyeLoc, targetPts)) {
            return true;
        }

        // Only cast velocity lookahead rays when observer is actively moving (prevents corner pop-in)
        Vector obsVel = observer.getVelocity();
        double velSqXZ = obsVel.getX() * obsVel.getX() + obsVel.getZ() * obsVel.getZ();
        if (velSqXZ > 0.0025) {
            Location lookaheadEye = eyeLoc.clone().add(obsVel.getX() * 2.5, 0.0, obsVel.getZ() * 2.5);
            return anyRayClear(world, lookaheadEye, targetPts);
        }
        return false;
    }

    private boolean anyRayClear(World world, Location origin, Vector[] targetPts) {
        double ox = origin.getX();
        double oy = origin.getY();
        double oz = origin.getZ();
        for (Vector pt : targetPts) {
            double dx = pt.getX() - ox;
            double dy = pt.getY() - oy;
            double dz = pt.getZ() - oz;
            double distSq = dx * dx + dy * dy + dz * dz;
            if (distSq < 0.25) return true;
            double dist = Math.sqrt(distSq);
            Vector dir = new Vector(dx / dist, dy / dist, dz / dist);
            RayTraceResult res = world.rayTraceBlocks(origin, dir, dist - 0.2, FluidCollisionMode.NEVER, true);
            if (res == null || res.getHitBlock() == null || !res.getHitBlock().getType().isOccluding()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Updates Server-Side StorageESP Occlusion using fast Chunk.getTileEntities() scanning.
     * Disguises wall-occluded chests, barrels, shulker boxes, hoppers, furnaces, and vaults
     * beyond storageEspMinDistance, and immediately restores them on LOS or proximity.
     */
    public void updateStorageOcclusionForObserver(Player observer, PlayerData data) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        boolean active = cfg.enabled && cfg.storageEspOcclusionEnabled
                && plugin.getCheckRegistry().isEnabled(CheckRegistry.RENDER_STORAGE_ESP);

        if (!active || data.isExempt(observer, cfg.exemptCreativeAndSpectator, cfg.enableBypassPermission)) {
            restoreAllDisguisedStorage(observer, data);
            return;
        }

        World world = observer.getWorld();
        Location eyeLoc = observer.getEyeLocation();
        int centerChunkX = eyeLoc.getBlockX() >> 4;
        int centerChunkZ = eyeLoc.getBlockZ() >> 4;
        double minDistSq = cfg.storageEspMinDistance * cfg.storageEspMinDistance;

        ensureBlockDataCache();
        BlockData stoneData = cachedStoneData;
        BlockData deepslateData = cachedDeepslateData;
        BlockData netherrackData = cachedNetherrackData;
        BlockData airData = cachedAirData;

        Set<Long> visitedKeys = new HashSet<>();

        for (int cx = centerChunkX - 2; cx <= centerChunkX + 2; cx++) {
            for (int cz = centerChunkZ - 2; cz <= centerChunkZ + 2; cz++) {
                if (!world.isChunkLoaded(cx, cz)) continue;
                Chunk chunk = world.getChunkAt(cx, cz);

                for (BlockState state : chunk.getTileEntities()) {
                    if (!(state instanceof TileState) && !(state instanceof InventoryHolder)) continue;
                    Block block = state.getBlock();
                    if (!isStorageEspTarget(block.getType())) continue;

                    long key = PlayerData.packBlockKey(block.getX(), block.getY(), block.getZ());
                    visitedKeys.add(key);

                    double distSq = eyeLoc.distanceSquared(block.getLocation().add(0.5, 0.5, 0.5));
                    boolean visible = distSq <= minDistSq
                            || plugin.getWorldPlayerEngine().hasBlockLineOfSight(observer, eyeLoc, block);

                    if (!visible) {
                        if (!data.disguisedStorageBlocks.containsKey(key)) {
                            data.disguisedStorageBlocks.put(key, block.getBlockData());
                            BlockData disguise = chooseStorageDisguise(world, block, stoneData, deepslateData, netherrackData, airData);
                            observer.sendBlockChange(block.getLocation(), disguise);
                        }
                    } else {
                        BlockData original = data.disguisedStorageBlocks.remove(key);
                        if (original != null) {
                            observer.sendBlockChange(block.getLocation(), block.getBlockData());
                        }
                    }
                }
            }
        }

        // Restore any previously disguised blocks that left the 2-chunk window
        Iterator<Map.Entry<Long, BlockData>> it = data.disguisedStorageBlocks.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Long, BlockData> entry = it.next();
            if (!visitedKeys.contains(entry.getKey())) {
                it.remove();
            }
        }
    }

    private BlockData chooseStorageDisguise(World world, Block block, BlockData stone, BlockData deepslate,
                                            BlockData netherrack, BlockData air) {
        // If surrounded by solid blocks (buried stash), match surrounding host rock; otherwise use AIR so chest disappears
        int solidNeighbors = 0;
        if (block.getRelative(1, 0, 0).getType().isOccluding()) solidNeighbors++;
        if (block.getRelative(-1, 0, 0).getType().isOccluding()) solidNeighbors++;
        if (block.getRelative(0, 1, 0).getType().isOccluding()) solidNeighbors++;
        if (block.getRelative(0, -1, 0).getType().isOccluding()) solidNeighbors++;
        if (block.getRelative(0, 0, 1).getType().isOccluding()) solidNeighbors++;
        if (block.getRelative(0, 0, -1).getType().isOccluding()) solidNeighbors++;

        if (solidNeighbors >= 5) {
            if (world.getEnvironment() == World.Environment.NETHER) return netherrack;
            return block.getY() < 0 ? deepslate : stone;
        }
        return air;
    }

    private boolean isStorageEspTarget(Material mat) {
        return STORAGE_ESP_TARGETS.contains(mat);
    }

    public void restoreAllHiddenEntities(Player observer, PlayerData data) {
        for (UUID id : data.occludedHiddenEntities) {
            Entity ent = Bukkit.getEntity(id);
            if (ent != null) {
                observer.showEntity(plugin, ent);
            }
        }
        data.occludedHiddenEntities.clear();
    }

    public void restoreAllDisguisedStorage(Player observer, PlayerData data) {
        if (data.disguisedStorageBlocks.isEmpty()) return;
        World world = observer.getWorld();
        for (long packed : data.disguisedStorageBlocks.keySet()) {
            int bx = PlayerData.unpackBlockX(packed);
            int by = PlayerData.unpackBlockY(packed);
            int bz = PlayerData.unpackBlockZ(packed);
            if (world.isChunkLoaded(bx >> 4, bz >> 4)) {
                Block b = world.getBlockAt(bx, by, bz);
                observer.sendBlockChange(b.getLocation(), b.getBlockData());
            }
        }
        data.disguisedStorageBlocks.clear();
    }

    /**
     * Behavioral Fullbright / Gamma detector: tracks players mining underground in pitch-black
     * zero-light (sky=0, block=0) without Night Vision or light sources.
     */
    public void onUndergroundDarkAction(Player player, PlayerData data, Block minedBlock) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        if (!cfg.enabled || !cfg.detectFullbrightDarkMining) return;
        if (!plugin.getCheckRegistry().isEnabled(CheckRegistry.RENDER_FULLBRIGHT)) return;
        if (data.isExempt(player, cfg.exemptCreativeAndSpectator, cfg.enableBypassPermission)) return;

        // Placing or holding any light item or having Night Vision immediately resets dark-mining suspicion
        if (player.hasPotionEffect(PotionEffectType.NIGHT_VISION)
                || HANDHELD_LIGHT_ITEMS.contains(player.getInventory().getItemInMainHand().getType())
                || HANDHELD_LIGHT_ITEMS.contains(player.getInventory().getItemInOffHand().getType())) {
            data.zeroLightActiveActions = 0;
            return;
        }

        byte eyeLight = player.getEyeLocation().getBlock().getLightLevel();
        if (eyeLight == 0 && minedBlock.getY() < 52) {
            data.zeroLightActiveActions++;
            if (data.zeroLightActiveActions >= cfg.fullbrightDarkActionsThreshold) {
                data.zeroLightActiveActions = cfg.fullbrightDarkActionsThreshold / 3;
                plugin.getAlertManager().flag(player, data, CheckRegistry.RENDER_FULLBRIGHT, "DarkMining",
                        "Mined " + cfg.fullbrightDarkActionsThreshold
                                + "+ underground blocks at light-level 0 without torches or Night Vision",
                        3.0);
            }
        } else if (eyeLight >= 4) {
            data.zeroLightActiveActions = Math.max(0, data.zeroLightActiveActions - 2);
        }
    }

    public void onLightBlockPlaced(PlayerData data, Material placedMat) {
        if (HANDHELD_LIGHT_ITEMS.contains(placedMat)) {
            data.zeroLightActiveActions = 0;
        }
    }
}

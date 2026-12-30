package com.verdict.ac.check.world;

import com.verdict.ac.VerdictPlugin;
import com.verdict.ac.check.CheckRegistry;
import com.verdict.ac.config.VerdictConfig;
import com.verdict.ac.data.PlayerData;
import io.papermc.paper.math.Position;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.ChunkSnapshot;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * High-Performance Async Engine Mode 2 Packet-Level Anti-Xray & CaveFinder Protection Engine:
 *
 *  1. Zero-TPS-Lag Async ChunkSnapshot Obfuscation:
 *     - On PlayerChunkLoadEvent / join / world-change, captures lightweight ChunkSnapshots on the
 *       main thread and executes the entire 3D 6-face occlusion scan off-thread on a dedicated
 *       daemon pool ("Verdict-AntiXray"). Zero main-thread Block allocations!
 *     - Processes chunks closest to the player first (Chebyshev distance order).
 *     - Uses Y-level-realistic decoy ore palettes (deepslate ores below Y=0, diamond/redstone/gold
 *       at Y=0..16, iron/gold/coal/copper at Y=17..64, ancient debris/nether ores in the Nether)
 *       and hides authentic buried ores as host rock.
 *     - Dispatches one batched ClientboundSectionBlocksUpdatePacket (player.sendMultiBlockChange)
 *       per chunk back on the main thread.
 *
 *  2. Zero-Interference Proximity Reveal ("play normally when close"):
 *     - Blocks within `nearRevealRadius` (default 5 blocks) of the player NEVER receive decoys.
 *     - As the player walks or mines closer, any obfuscated block entering `nearRevealRadius` is
 *       immediately restored to its real BlockData in one batched packet so gameplay is 100% normal.
 *
 *  3. Real-Time Event Reveal: Block damage, break, explosion, and piston moves reveal adjacent blocks.
 *
 *  4. Behavioral Xray Telemetry: Flags impossible underground rare-ore-to-stone mining ratios.
 */
public final class AntiXrayEngine {

    private static final Set<Material> ALL_ORES = EnumSet.of(
            Material.COAL_ORE, Material.DEEPSLATE_COAL_ORE,
            Material.IRON_ORE, Material.DEEPSLATE_IRON_ORE, Material.RAW_IRON_BLOCK,
            Material.COPPER_ORE, Material.DEEPSLATE_COPPER_ORE, Material.RAW_COPPER_BLOCK,
            Material.GOLD_ORE, Material.DEEPSLATE_GOLD_ORE, Material.RAW_GOLD_BLOCK, Material.NETHER_GOLD_ORE,
            Material.REDSTONE_ORE, Material.DEEPSLATE_REDSTONE_ORE,
            Material.LAPIS_ORE, Material.DEEPSLATE_LAPIS_ORE,
            Material.DIAMOND_ORE, Material.DEEPSLATE_DIAMOND_ORE,
            Material.EMERALD_ORE, Material.DEEPSLATE_EMERALD_ORE,
            Material.NETHER_QUARTZ_ORE, Material.ANCIENT_DEBRIS
    );

    private static final Set<Material> RARE_TELEMETRY_ORES = EnumSet.of(
            Material.DIAMOND_ORE, Material.DEEPSLATE_DIAMOND_ORE,
            Material.EMERALD_ORE, Material.DEEPSLATE_EMERALD_ORE,
            Material.ANCIENT_DEBRIS,
            Material.GOLD_ORE, Material.DEEPSLATE_GOLD_ORE
    );

    private static final Set<Material> HOST_ROCKS = EnumSet.of(
            Material.STONE, Material.DEEPSLATE, Material.TUFF, Material.GRANITE,
            Material.DIORITE, Material.ANDESITE, Material.DIRT, Material.GRAVEL,
            Material.NETHERRACK, Material.BLACKSTONE, Material.BASALT
    );

    private final VerdictPlugin plugin;
    private final ExecutorService asyncWorker = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "Verdict-AntiXray");
        t.setDaemon(true);
        return t;
    });

    private volatile BlockData cachedStoneData;
    private volatile BlockData cachedDeepslateData;
    private volatile BlockData cachedNetherrackData;
    private volatile BlockData[] deepslateDecoyPalette;
    private volatile BlockData[] deepStoneDecoyPalette;
    private volatile BlockData[] upperStoneDecoyPalette;
    private volatile BlockData[] netherDecoyPalette;

    public AntiXrayEngine(VerdictPlugin plugin) {
        this.plugin = plugin;
    }

    public void shutdown() {
        asyncWorker.shutdownNow();
    }

    private void ensureBlockDataCache() {
        if (cachedStoneData != null) return;
        cachedStoneData = Material.STONE.createBlockData();
        cachedDeepslateData = Material.DEEPSLATE.createBlockData();
        cachedNetherrackData = Material.NETHERRACK.createBlockData();

        // Y < 0 (Deepslate layer): rich in deepslate diamond, gold, redstone, lapis, iron, emerald
        deepslateDecoyPalette = new BlockData[]{
                Material.DEEPSLATE_DIAMOND_ORE.createBlockData(),
                Material.DEEPSLATE_DIAMOND_ORE.createBlockData(),
                Material.DEEPSLATE_GOLD_ORE.createBlockData(),
                Material.DEEPSLATE_REDSTONE_ORE.createBlockData(),
                Material.DEEPSLATE_LAPIS_ORE.createBlockData(),
                Material.DEEPSLATE_IRON_ORE.createBlockData(),
                Material.DEEPSLATE_EMERALD_ORE.createBlockData(),
                Material.DEEPSLATE_COAL_ORE.createBlockData()
        };

        // 0 <= Y <= 16 (Lower stone layer): diamond, gold, redstone, lapis, iron, emerald, coal
        deepStoneDecoyPalette = new BlockData[]{
                Material.DIAMOND_ORE.createBlockData(),
                Material.DIAMOND_ORE.createBlockData(),
                Material.GOLD_ORE.createBlockData(),
                Material.REDSTONE_ORE.createBlockData(),
                Material.LAPIS_ORE.createBlockData(),
                Material.IRON_ORE.createBlockData(),
                Material.EMERALD_ORE.createBlockData(),
                Material.COAL_ORE.createBlockData()
        };

        // 17 <= Y <= 64 (Upper stone layer): realistic iron, gold, coal, copper, lapis, emerald
        upperStoneDecoyPalette = new BlockData[]{
                Material.IRON_ORE.createBlockData(),
                Material.GOLD_ORE.createBlockData(),
                Material.COAL_ORE.createBlockData(),
                Material.COPPER_ORE.createBlockData(),
                Material.LAPIS_ORE.createBlockData(),
                Material.EMERALD_ORE.createBlockData()
        };

        // Nether: ancient debris, nether gold, nether quartz
        netherDecoyPalette = new BlockData[]{
                Material.ANCIENT_DEBRIS.createBlockData(),
                Material.ANCIENT_DEBRIS.createBlockData(),
                Material.NETHER_GOLD_ORE.createBlockData(),
                Material.NETHER_QUARTZ_ORE.createBlockData()
        };
    }

    public static boolean isOre(Material mat) {
        return ALL_ORES.contains(mat);
    }

    public static long packChunkKey(int cx, int cz) {
        return (((long) cx) << 32) | (cz & 0xFFFFFFFFL);
    }

    public static int unpackChunkX(long key) {
        return (int) (key >> 32);
    }

    public static int unpackChunkZ(long key) {
        return (int) key;
    }

    /**
     * Called when Paper sends a chunk packet to a player (PlayerChunkLoadEvent).
     */
    public void onPlayerChunkLoad(Player player, PlayerData data, Chunk chunk) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        if (!cfg.enabled || !cfg.antiXrayEnabled || !cfg.obfuscateBuriedOres) return;
        if (!plugin.getCheckRegistry().isEnabled(CheckRegistry.WORLD_XRAY_CAVEFINDER)) return;
        if (chunk.getWorld().getEnvironment() == World.Environment.THE_END) return;

        int pcx = player.getLocation().getBlockX() >> 4;
        int pcz = player.getLocation().getBlockZ() >> 4;
        int maxChunkDist = Math.max(2, cfg.chunkScanRadius + 1);
        int dist = Math.max(Math.abs(chunk.getX() - pcx), Math.abs(chunk.getZ() - pcz));
        if (dist > maxChunkDist) return;

        // Prioritize chunks right next to the player at the front of the deque!
        enqueueChunk(data, chunk.getX(), chunk.getZ(), dist <= 1);
    }

    /**
     * Called when a chunk is unloaded from a player (PlayerChunkUnloadEvent). O(1) cleanup.
     */
    public void onPlayerChunkUnload(PlayerData data, Chunk chunk) {
        long key = packChunkKey(chunk.getX(), chunk.getZ());
        data.obfuscatedXrayByChunk.remove(key);
        data.pendingXrayChunkSet.remove(key);
    }

    /**
     * Queues all loaded chunks around the player in concentric ring order (closest chunks FIRST!).
     */
    public void queueSurroundingChunks(Player player, PlayerData data) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        if (!cfg.enabled || !cfg.antiXrayEnabled || !cfg.obfuscateBuriedOres) return;
        if (!plugin.getCheckRegistry().isEnabled(CheckRegistry.WORLD_XRAY_CAVEFINDER)) return;

        World world = player.getWorld();
        if (world.getEnvironment() == World.Environment.THE_END) return;

        int pcx = player.getLocation().getBlockX() >> 4;
        int pcz = player.getLocation().getBlockZ() >> 4;
        int r = Math.max(2, cfg.chunkScanRadius);

        // Ring 0 -> Ring r so chunks closest to the player obfuscate on tick 1!
        for (int ring = 0; ring <= r; ring++) {
            for (int dx = -ring; dx <= ring; dx++) {
                for (int dz = -ring; dz <= ring; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) continue;
                    int cx = pcx + dx;
                    int cz = pcz + dz;
                    if (world.isChunkLoaded(cx, cz)) {
                        enqueueChunk(data, cx, cz, false);
                    }
                }
            }
        }
    }

    private void enqueueChunk(PlayerData data, int cx, int cz, boolean highPriority) {
        long key = packChunkKey(cx, cz);
        if (data.pendingXrayChunkSet.add(key)) {
            if (highPriority) {
                data.pendingXrayChunks.addFirst(key);
            } else {
                data.pendingXrayChunks.addLast(key);
            }
        }
    }

    /**
     * Per-tick player Anti-Xray maintenance:
     *   1. Instant proximity reveal: any obfuscated block entering `nearRevealRadius` is immediately
     *      restored to its authentic BlockData so mining and walking feel 100% normal.
     *   2. Snapshots up to `maxChunksPerTick` queued chunks and dispatches 3D occlusion + decoy-ore
     *      generation to the async worker pool (zero main-thread Block allocations!).
     */
    public void tickPlayerAntiXray(Player player, PlayerData data) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        if (!cfg.enabled || !cfg.antiXrayEnabled || !cfg.obfuscateBuriedOres) return;
        if (!plugin.getCheckRegistry().isEnabled(CheckRegistry.WORLD_XRAY_CAVEFINDER)) return;

        World world = player.getWorld();
        if (world.getEnvironment() == World.Environment.THE_END) return;

        Location loc = player.getLocation();
        int px = loc.getBlockX();
        int py = loc.getBlockY();
        int pz = loc.getBlockZ();

        // 1. Proximity Real-Block Reveal whenever player moves >= 1 block
        if (px != data.lastXrayRevealX || py != data.lastXrayRevealY || pz != data.lastXrayRevealZ) {
            data.lastXrayRevealX = px;
            data.lastXrayRevealY = py;
            data.lastXrayRevealZ = pz;
            revealWithinNearRadius(player, data, world, px, py + 1, pz, cfg.antiXrayNearRevealRadius);
        }

        // 2. Snapshot & dispatch queued chunks asynchronously
        if (!data.pendingXrayChunks.isEmpty()) {
            ensureBlockDataCache();
            int pcx = px >> 4;
            int pcz = pz >> 4;
            int maxChunkDist = Math.max(2, cfg.chunkScanRadius + 1);
            int budget = Math.max(1, cfg.antiXrayMaxChunksPerTick);
            int dispatched = 0;

            boolean isNether = world.getEnvironment() == World.Environment.NETHER;
            int minY = world.getMinHeight() + 1;
            int maxScanY = isNether
                    ? Math.min(124, world.getMaxHeight() - 2)
                    : Math.min(cfg.antiXrayMaxY, world.getMaxHeight() - 2);
            if (maxScanY <= minY) return;

            int nearR = Math.max(2, cfg.antiXrayNearRevealRadius);
            int densityThreshold = (int) Math.round(cfg.antiXrayDecoyDensity * 256.0);
            boolean injectDecoys = cfg.antiXrayDecoyOres && densityThreshold > 0;

            while (dispatched < budget && !data.pendingXrayChunks.isEmpty()) {
                long chunkKey = data.pendingXrayChunks.pollFirst();
                data.pendingXrayChunkSet.remove(chunkKey);
                int cx = unpackChunkX(chunkKey);
                int cz = unpackChunkZ(chunkKey);
                if (Math.abs(cx - pcx) > maxChunkDist || Math.abs(cz - pcz) > maxChunkDist) continue;
                if (!world.isChunkLoaded(cx, cz)) continue;

                // Lightweight main-thread ChunkSnapshot capture (center + loaded cardinal neighbors)
                ChunkSnapshot centerSnap = world.getChunkAt(cx, cz).getChunkSnapshot(true, false, false);
                ChunkSnapshot northSnap = world.isChunkLoaded(cx, cz - 1)
                        ? world.getChunkAt(cx, cz - 1).getChunkSnapshot(false, false, false) : null;
                ChunkSnapshot southSnap = world.isChunkLoaded(cx, cz + 1)
                        ? world.getChunkAt(cx, cz + 1).getChunkSnapshot(false, false, false) : null;
                ChunkSnapshot westSnap = world.isChunkLoaded(cx - 1, cz)
                        ? world.getChunkAt(cx - 1, cz).getChunkSnapshot(false, false, false) : null;
                ChunkSnapshot eastSnap = world.isChunkLoaded(cx + 1, cz)
                        ? world.getChunkAt(cx + 1, cz).getChunkSnapshot(false, false, false) : null;

                final int fPx = px, fPy = py + 1, fPz = pz;
                final World fWorld = world;
                dispatched++;

                asyncWorker.execute(() -> computeAndDispatchChunkAsync(
                        player, data, fWorld, cx, cz, chunkKey,
                        centerSnap, northSnap, southSnap, westSnap, eastSnap,
                        minY, maxScanY, fPx, fPy, fPz, nearR, isNether, injectDecoys, densityThreshold
                ));
            }
        }
    }

    /**
     * Runs 100% off-thread on Verdict-AntiXray worker: scans ChunkSnapshots with zero main-thread
     * Block allocations, then dispatches a single batched multi-block packet on the main thread.
     */
    private void computeAndDispatchChunkAsync(Player player, PlayerData data, World world,
                                              int cx, int cz, long chunkKey,
                                              ChunkSnapshot center, ChunkSnapshot north, ChunkSnapshot south,
                                              ChunkSnapshot west, ChunkSnapshot east,
                                              int minY, int maxScanY, int px, int py, int pz,
                                              int nearR, boolean isNether, boolean injectDecoys, int densityThreshold) {
        int baseX = cx << 4;
        int baseZ = cz << 4;
        int nearRSq = nearR * nearR;

        Map<Position, BlockData> changes = new HashMap<>(512);
        LongOpenHashSet tracked = new LongOpenHashSet(512);

        for (int lx = 0; lx < 16; lx++) {
            if ((lx == 0 && west == null) || (lx == 15 && east == null)) continue;
            int wx = baseX + lx;
            int dx = wx - px;
            int dxSq = dx * dx;

            for (int lz = 0; lz < 16; lz++) {
                if ((lz == 0 && north == null) || (lz == 15 && south == null)) continue;
                int wz = baseZ + lz;
                int dz = wz - pz;
                int dxzSq = dxSq + dz * dz;

                int topY = Math.min(maxScanY, center.getHighestBlockYAt(lx, lz) - 1);
                if (topY < minY) continue;

                for (int y = minY; y <= topY; y++) {
                    // Proximity safety: never put decoys close to the player
                    if (dxzSq <= nearRSq) {
                        int dy = y - py;
                        if (dxzSq + dy * dy <= nearRSq) continue;
                    }

                    Material m = center.getBlockType(lx, y, lz);
                    boolean isRealOre = ALL_ORES.contains(m);
                    boolean isHostRock = !isRealOre && injectDecoys && HOST_ROCKS.contains(m);
                    if (!isRealOre && !isHostRock) continue;

                    // All 6 cardinal neighbors must be solid occluding cubes (zero exposed faces!)
                    if (!isOpaqueCube(center.getBlockType(lx, y + 1, lz))) continue;
                    if (!isOpaqueCube(center.getBlockType(lx, y - 1, lz))) continue;
                    if (!isOpaqueCube(lx > 0 ? center.getBlockType(lx - 1, y, lz) : west.getBlockType(15, y, lz))) continue;
                    if (!isOpaqueCube(lx < 15 ? center.getBlockType(lx + 1, y, lz) : east.getBlockType(0, y, lz))) continue;
                    if (!isOpaqueCube(lz > 0 ? center.getBlockType(lx, y, lz - 1) : north.getBlockType(lx, y, 15))) continue;
                    if (!isOpaqueCube(lz < 15 ? center.getBlockType(lx, y, lz + 1) : south.getBlockType(lx, y, 0))) continue;

                    BlockData fakeData;
                    if (isRealOre) {
                        fakeData = isNether
                                ? cachedNetherrackData
                                : (y < 0 ? cachedDeepslateData : cachedStoneData);
                    } else {
                        long h = mix64(wx, y, wz);
                        if (((int) (h & 0xFFL)) >= densityThreshold) continue;
                        BlockData[] palette;
                        if (isNether) {
                            palette = netherDecoyPalette;
                        } else if (y < 0) {
                            palette = deepslateDecoyPalette;
                        } else if (y <= 16) {
                            palette = deepStoneDecoyPalette;
                        } else {
                            palette = upperStoneDecoyPalette;
                        }
                        int idx = (int) Long.remainderUnsigned(h >>> 8, palette.length);
                        fakeData = palette[idx];
                    }

                    tracked.add(PlayerData.packBlockKey(wx, y, wz));
                    changes.put(Position.block(wx, y, wz), fakeData);
                }
            }
        }

        if (changes.isEmpty()) return;

        // Dispatch packet & update player's tracked set safely on the main thread
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline() || player.getWorld() != world) return;
            if (!world.isChunkLoaded(cx, cz)) return;

            // Re-check player's CURRENT position in case they walked closer during async scan!
            Location cur = player.getLocation();
            int curX = cur.getBlockX();
            int curY = cur.getBlockY() + 1;
            int curZ = cur.getBlockZ();
            LongOpenHashSet chunkSet = data.obfuscatedXrayByChunk.computeIfAbsent(chunkKey, k -> new LongOpenHashSet(tracked.size()));

            LongIterator it = tracked.iterator();
            while (it.hasNext()) {
                long bKey = it.nextLong();
                int bx = PlayerData.unpackBlockX(bKey);
                int by = PlayerData.unpackBlockY(bKey);
                int bz = PlayerData.unpackBlockZ(bKey);
                int ddx = bx - curX;
                int ddy = by - curY;
                int ddz = bz - curZ;
                if (ddx * ddx + ddy * ddy + ddz * ddz <= nearRSq) {
                    changes.remove(Position.block(bx, by, bz));
                } else {
                    chunkSet.add(bKey);
                }
            }

            if (!changes.isEmpty()) {
                player.sendMultiBlockChange(changes);
            }
        });
    }

    /**
     * Reveals all previously obfuscated blocks within `nearRadius` of the player's body/eyes.
     */
    private void revealWithinNearRadius(Player player, PlayerData data, World world,
                                        int px, int py, int pz, int nearRadius) {
        if (data.obfuscatedXrayByChunk.isEmpty()) return;

        int rSq = nearRadius * nearRadius;
        int minY = Math.max(world.getMinHeight(), py - nearRadius);
        int maxY = Math.min(world.getMaxHeight() - 1, py + nearRadius);
        Map<Position, BlockData> reveals = null;

        int minCx = (px - nearRadius) >> 4;
        int maxCx = (px + nearRadius) >> 4;
        int minCz = (pz - nearRadius) >> 4;
        int maxCz = (pz + nearRadius) >> 4;

        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                LongOpenHashSet set = data.obfuscatedXrayByChunk.get(packChunkKey(cx, cz));
                if (set == null || set.isEmpty()) continue;

                int xStart = Math.max(cx << 4, px - nearRadius);
                int xEnd = Math.min((cx << 4) + 15, px + nearRadius);
                int zStart = Math.max(cz << 4, pz - nearRadius);
                int zEnd = Math.min((cz << 4) + 15, pz + nearRadius);

                for (int x = xStart; x <= xEnd; x++) {
                    int dx = x - px;
                    int dxSq = dx * dx;
                    for (int z = zStart; z <= zEnd; z++) {
                        int dz = z - pz;
                        int dxzSq = dxSq + dz * dz;
                        if (dxzSq > rSq) continue;
                        for (int y = minY; y <= maxY; y++) {
                            int dy = y - py;
                            if (dxzSq + dy * dy > rSq) continue;
                            long bKey = PlayerData.packBlockKey(x, y, z);
                            if (set.remove(bKey)) {
                                if (reveals == null) reveals = new HashMap<>(64);
                                reveals.put(Position.block(x, y, z), world.getBlockAt(x, y, z).getBlockData());
                            }
                        }
                    }
                }
            }
        }

        if (reveals != null && !reveals.isEmpty()) {
            player.sendMultiBlockChange(reveals);
        }
    }

    /**
     * Reveals authentic blocks immediately when a player starts damaging a block.
     */
    public void onBlockDamaged(Player player, Block block) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        if (!cfg.enabled || !cfg.antiXrayEnabled) return;
        revealAroundBlockToPlayers(block, List.of(player), Math.max(1, cfg.revealRadius));
    }

    /**
     * Reveals authentic blocks to nearby players on block break and analyzes Xray/CaveFinder ratios.
     */
    public void onBlockBroken(Player player, PlayerData data, Block broken) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        if (!cfg.enabled || !cfg.antiXrayEnabled) return;

        int radius = Math.max(1, cfg.revealRadius);
        List<Player> nearby = broken.getWorld().getPlayers().stream()
                .filter(p -> p.getLocation().distanceSquared(broken.getLocation()) <= 4096.0)
                .toList();
        revealAroundBlockToPlayers(broken, nearby, radius);

        // Behavioral Xray / CaveFinder ratio analysis
        if (data.isExempt(player, cfg.exemptCreativeAndSpectator, cfg.enableBypassPermission)) return;
        if (broken.getWorld().getEnvironment() == World.Environment.NORMAL && broken.getY() > 54) return;

        Material mat = broken.getType();
        if (RARE_TELEMETRY_ORES.contains(mat)) {
            data.undergroundRareOresMined++;
            int ores = data.undergroundRareOresMined;
            int stone = data.undergroundStoneMined;
            int total = ores + stone;

            if (ores >= 6 && total >= 14) {
                double ratio = (double) ores / total;
                if (ratio > cfg.suspiciousOreRatioThreshold) {
                    plugin.getAlertManager().flag(player, data, CheckRegistry.WORLD_XRAY_CAVEFINDER, null,
                            String.format("Mined %s at (%d,%d,%d) — %.0f%% rare ore ratio (%d ores / %d stone)",
                                    mat, broken.getX(), broken.getY(), broken.getZ(),
                                    ratio * 100.0, ores, stone),
                            1.5);
                }
            }
        } else if (HOST_ROCKS.contains(mat)) {
            data.undergroundStoneMined++;
        }
    }

    public void onExplosionBlocks(List<Block> explodedBlocks) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        if (!cfg.enabled || !cfg.antiXrayEnabled || explodedBlocks.isEmpty()) return;
        World world = explodedBlocks.getFirst().getWorld();
        List<Player> players = world.getPlayers();
        for (Block b : explodedBlocks) {
            revealAroundBlockToPlayers(b, players, 1);
        }
    }

    public void onPistonBlocks(List<Block> movedBlocks) {
        VerdictConfig cfg = plugin.getVerdictConfig();
        if (!cfg.enabled || !cfg.antiXrayEnabled || movedBlocks.isEmpty()) return;
        World world = movedBlocks.getFirst().getWorld();
        List<Player> players = world.getPlayers();
        for (Block b : movedBlocks) {
            revealAroundBlockToPlayers(b, players, 1);
        }
    }

    /**
     * Cleanly restores all obfuscated blocks for a player (called on plugin disable).
     */
    public void restoreAllObfuscatedBlocks(Player player, PlayerData data) {
        if (data.obfuscatedXrayByChunk.isEmpty()) return;
        World world = player.getWorld();
        Map<Position, BlockData> restore = new HashMap<>(256);
        for (LongOpenHashSet set : data.obfuscatedXrayByChunk.values()) {
            LongIterator it = set.iterator();
            while (it.hasNext()) {
                long k = it.nextLong();
                int x = PlayerData.unpackBlockX(k);
                int y = PlayerData.unpackBlockY(k);
                int z = PlayerData.unpackBlockZ(k);
                if (world.isChunkLoaded(x >> 4, z >> 4)) {
                    restore.put(Position.block(x, y, z), world.getBlockAt(x, y, z).getBlockData());
                }
            }
        }
        data.obfuscatedXrayByChunk.clear();
        data.pendingXrayChunks.clear();
        data.pendingXrayChunkSet.clear();
        if (!restore.isEmpty()) {
            player.sendMultiBlockChange(restore);
        }
    }

    private void revealAroundBlockToPlayers(Block center, List<Player> viewers, int radius) {
        World w = center.getWorld();
        int cx = center.getX();
        int cy = center.getY();
        int cz = center.getZ();

        for (Player viewer : viewers) {
            PlayerData vData = plugin.getDataManager().get(viewer.getUniqueId());
            if (vData == null || vData.obfuscatedXrayByChunk.isEmpty()) continue;
            Map<Position, BlockData> batch = null;
            for (int dx = -radius; dx <= radius; dx++) {
                int x = cx + dx;
                for (int dy = -radius; dy <= radius; dy++) {
                    int y = cy + dy;
                    if (y < w.getMinHeight() || y >= w.getMaxHeight()) continue;
                    for (int dz = -radius; dz <= radius; dz++) {
                        int z = cz + dz;
                        long bKey = PlayerData.packBlockKey(x, y, z);
                        LongOpenHashSet set = vData.obfuscatedXrayByChunk.get(packChunkKey(x >> 4, z >> 4));
                        if (set != null && set.remove(bKey)) {
                            if (batch == null) batch = new HashMap<>(32);
                            batch.put(Position.block(x, y, z), w.getBlockAt(x, y, z).getBlockData());
                        }
                    }
                }
            }
            if (batch != null && !batch.isEmpty()) {
                viewer.sendMultiBlockChange(batch);
            }
        }
    }

    private static boolean isOpaqueCube(Material mat) {
        return mat.isSolid() && mat.isOccluding();
    }

    /**
     * Fast deterministic 64-bit spatial hash (SplitMix64) for consistent decoy ore placement.
     */
    private static long mix64(int x, int y, int z) {
        long h = (x * 0x9E3779B97F4A7C15L) ^ (y * 0xBF58476D1CE4E5B9L) ^ (z * 0x94D049BB133111EBL);
        h = (h ^ (h >>> 30)) * 0xBF58476D1CE4E5B9L;
        h = (h ^ (h >>> 27)) * 0x94D049BB133111EBL;
        return h ^ (h >>> 31);
    }
}

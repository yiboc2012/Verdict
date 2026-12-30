package com.verdict.ac.data;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Manages per-player PlayerData profiles and 24-tick historical entity BoundingBox buffers
 * for ping-compensated Reach and Hitboxes raycast checks.
 */
public final class PlayerDataManager {

    private final Map<UUID, PlayerData> players = new ConcurrentHashMap<>();
    private final Map<Integer, PositionHistory> entityHistories = new ConcurrentHashMap<>();
    private final IntOpenHashSet snappedThisTick = new IntOpenHashSet(256);

    public PlayerData getOrCreate(Player player) {
        return players.computeIfAbsent(player.getUniqueId(), k -> new PlayerData(player));
    }

    public PlayerData get(UUID uuid) {
        return players.get(uuid);
    }

    public void remove(UUID uuid) {
        players.remove(uuid);
    }

    public Collection<PlayerData> getAll() {
        return players.values();
    }

    public PositionHistory getEntityHistory(int entityId) {
        return entityHistories.get(entityId);
    }

    /**
     * Snapshots bounding boxes of online players and nearby living entities once per server tick
     * with O(1) deduplication and O(N) stale-entry pruning.
     */
    public void snapshotEntityPositions() {
        long now = System.currentTimeMillis();
        snappedThisTick.clear();

        for (Player p : Bukkit.getOnlinePlayers()) {
            int pid = p.getEntityId();
            if (snappedThisTick.add(pid)) {
                entityHistories.computeIfAbsent(pid, id -> new PositionHistory())
                        .record(now, p.getBoundingBox());
            }

            // Snapshot nearby living entities for PvE Reach/Hitbox lag compensation (deduplicated across players)
            World w = p.getWorld();
            for (Entity e : w.getNearbyEntities(p.getLocation(), 8.5, 8.5, 8.5)) {
                if (e instanceof LivingEntity && !(e instanceof Player)) {
                    int eid = e.getEntityId();
                    if (snappedThisTick.add(eid)) {
                        entityHistories.computeIfAbsent(eid, id -> new PositionHistory())
                                .record(now, e.getBoundingBox());
                    }
                }
            }
        }

        // O(N) timestamp-based pruning (zero world entity scans!)
        if (entityHistories.size() > 1500) {
            long cutoff = now - 10_000L;
            entityHistories.entrySet().removeIf(entry -> entry.getValue().getLastUpdatedMs() < cutoff);
        }
    }
}

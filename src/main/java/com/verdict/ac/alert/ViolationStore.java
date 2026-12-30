package com.verdict.ac.alert;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import com.verdict.ac.check.CheckCategory;

import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * Thread-safe persistent store of violation flags per player.
 * Survives relogs and server restarts so cheaters cannot disconnect at 149 flags to evade the >150 flag perm-ban.
 */
public final class ViolationStore {

    public record ViolationRecord(
            long timestampEpochMs,
            String checkId,
            String checkName,
            String category,
            String details,
            double vl,
            int flagNumber,
            int pingMs,
            double tps
    ) {}

    public static final class PlayerViolationProfile {
        public String lastKnownName = "Unknown";
        public int totalFlags = 0;
        public boolean permanentlyBanned = false;
        public String banTimestamp = null;
        public Map<CheckCategory, Integer> categoryFlags = new EnumMap<>(CheckCategory.class);
        public Deque<ViolationRecord> recentRecords = new ArrayDeque<>();
    }

    private static final int MAX_RECENT_RECORDS = 40;
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Type MAP_TYPE = new TypeToken<Map<UUID, PlayerViolationProfile>>() {}.getType();

    private final File storageFile;
    private final Logger logger;
    private final Map<UUID, PlayerViolationProfile> profiles = new ConcurrentHashMap<>();
    private volatile boolean dirty = false;

    public ViolationStore(File dataFolder, Logger logger) {
        this.storageFile = new File(dataFolder, "violations.json");
        this.logger = logger;
        load();
    }

    public synchronized void load() {
        if (!storageFile.exists()) return;
        try (FileReader reader = new FileReader(storageFile, StandardCharsets.UTF_8)) {
            Map<UUID, PlayerViolationProfile> loaded = GSON.fromJson(reader, MAP_TYPE);
            if (loaded != null) {
                profiles.clear();
                for (Map.Entry<UUID, PlayerViolationProfile> e : loaded.entrySet()) {
                    PlayerViolationProfile p = e.getValue();
                    if (p.categoryFlags == null) p.categoryFlags = new EnumMap<>(CheckCategory.class);
                    if (p.recentRecords == null) p.recentRecords = new ArrayDeque<>();
                    profiles.put(e.getKey(), p);
                }
            }
        } catch (Exception ex) {
            if (logger != null) {
                logger.warning("[Verdict] Failed to read violations.json: " + ex.getMessage());
            }
        }
    }

    public synchronized void saveIfDirty() {
        if (!dirty) return;
        saveNow();
    }

    public synchronized void saveNow() {
        try {
            if (storageFile.getParentFile() != null && !storageFile.getParentFile().exists()) {
                storageFile.getParentFile().mkdirs();
            }
            File tmpFile = new File(storageFile.getParentFile(), storageFile.getName() + ".tmp");
            try (FileWriter writer = new FileWriter(tmpFile, StandardCharsets.UTF_8)) {
                GSON.toJson(profiles, MAP_TYPE, writer);
            }
            try {
                Files.move(tmpFile.toPath(), storageFile.toPath(),
                        StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (Exception atomicFallback) {
                Files.move(tmpFile.toPath(), storageFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            dirty = false;
        } catch (Exception ex) {
            if (logger != null) {
                logger.warning("[Verdict] Failed to save violations.json: " + ex.getMessage());
            }
        }
    }

    /**
     * Records a confirmed flag against the player and returns the new total flag count.
     */
    public synchronized int recordFlag(UUID uuid, String playerName, String checkId, String checkName,
                                       CheckCategory category, String details, double vl, int pingMs, double tps) {
        PlayerViolationProfile profile = profiles.computeIfAbsent(uuid, k -> new PlayerViolationProfile());
        profile.lastKnownName = playerName;
        profile.totalFlags += 1;
        profile.categoryFlags.merge(category, 1, Integer::sum);

        ViolationRecord rec = new ViolationRecord(
                System.currentTimeMillis(),
                checkId,
                checkName,
                category.getDisplayName(),
                details,
                vl,
                profile.totalFlags,
                pingMs,
                tps
        );
        profile.recentRecords.addFirst(rec);
        while (profile.recentRecords.size() > MAX_RECENT_RECORDS) {
            profile.recentRecords.removeLast();
        }
        dirty = true;
        return profile.totalFlags;
    }

    public synchronized void markPermanentlyBanned(UUID uuid, String playerName) {
        PlayerViolationProfile profile = profiles.computeIfAbsent(uuid, k -> new PlayerViolationProfile());
        profile.lastKnownName = playerName;
        profile.permanentlyBanned = true;
        profile.banTimestamp = Instant.now().toString();
        dirty = true;
        saveNow();
    }

    public synchronized int getTotalFlags(UUID uuid) {
        PlayerViolationProfile p = profiles.get(uuid);
        return p != null ? p.totalFlags : 0;
    }

    public synchronized int getCategoryFlags(UUID uuid, CheckCategory category) {
        PlayerViolationProfile p = profiles.get(uuid);
        if (p == null || p.categoryFlags == null) return 0;
        return p.categoryFlags.getOrDefault(category, 0);
    }

    public synchronized boolean isMarkedPermanentlyBanned(UUID uuid) {
        PlayerViolationProfile p = profiles.get(uuid);
        return p != null && p.permanentlyBanned;
    }

    public synchronized List<ViolationRecord> getRecentRecords(UUID uuid) {
        PlayerViolationProfile p = profiles.get(uuid);
        if (p == null || p.recentRecords == null) return List.of();
        return new ArrayList<>(p.recentRecords);
    }

    public synchronized void resetPlayer(UUID uuid) {
        profiles.remove(uuid);
        dirty = true;
        saveNow();
    }
}

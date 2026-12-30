package com.verdict.ac;

import com.verdict.ac.alert.ViolationStore;
import com.verdict.ac.check.CheckCategory;
import com.verdict.ac.check.CheckRegistry;
import com.verdict.ac.config.VerdictConfig;
import com.verdict.ac.data.PlayerData;
import com.verdict.ac.data.PositionHistory;
import com.verdict.ac.util.MathUtil;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class VerdictCoreTest {

    @Test
    void testAll66ChecksRegisteredAcrossAll5Categories() {
        CheckRegistry registry = new CheckRegistry();
        assertEquals(66, registry.getAll().size(), "Expected all 66 security checks registered");
        assertEquals(16, registry.getByCategory(CheckCategory.COMBAT).size());
        assertEquals(21, registry.getByCategory(CheckCategory.MOVEMENT).size());
        assertEquals(15, registry.getByCategory(CheckCategory.PLAYER_WORLD).size());
        assertEquals(8, registry.getByCategory(CheckCategory.RENDER_VISUAL).size());
        assertEquals(6, registry.getByCategory(CheckCategory.EXPLOIT).size());
    }

    @Test
    void testDefaultConfigLoadsAndSetsPermBanAbove150Flags() {
        CheckRegistry registry = new CheckRegistry();
        VerdictConfig cfg = new VerdictConfig();
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(new InputStreamReader(
                Objects.requireNonNull(getClass().getClassLoader().getResourceAsStream("config.yml")),
                StandardCharsets.UTF_8
        ));
        cfg.loadFromFileConfig(yaml, registry);

        assertTrue(cfg.enabled);
        assertTrue(cfg.permBanEnabled);
        assertEquals(150, cfg.maxFlags, "Perm-ban threshold must default to > 150 flags");
    }

    @Test
    void testViolationStorePersistenceAndOver150PermBanTriggerCondition(@TempDir Path tempDir) {
        ViolationStore store = new ViolationStore(tempDir.toFile(), null);
        UUID playerUuid = UUID.randomUUID();

        for (int i = 1; i <= 150; i++) {
            int count = store.recordFlag(playerUuid, "TestCheater", CheckRegistry.COMBAT_KILLAURA,
                    "KillAura", CheckCategory.COMBAT, "angle=145", 3.0, 40, 20.0);
            assertEquals(i, count);
            assertFalse(count > 150, "At 150 flags or fewer, player should not yet exceed > 150 threshold");
        }

        // Flag #151 -> MORE than 150 times -> triggers permanent ban!
        int flag151 = store.recordFlag(playerUuid, "TestCheater", CheckRegistry.MOVE_FLY,
                "Fly", CheckCategory.MOVEMENT, "Hover", 2.5, 40, 20.0);
        assertEquals(151, flag151);
        assertTrue(flag151 > 150);

        store.markPermanentlyBanned(playerUuid, "TestCheater");

        // Reload from disk to verify persistence across restarts/relogs
        ViolationStore reloaded = new ViolationStore(tempDir.toFile(), null);
        assertEquals(151, reloaded.getTotalFlags(playerUuid));
        assertEquals(150, reloaded.getCategoryFlags(playerUuid, CheckCategory.COMBAT));
        assertEquals(1, reloaded.getCategoryFlags(playerUuid, CheckCategory.MOVEMENT));
        assertTrue(reloaded.isMarkedPermanentlyBanned(playerUuid));
    }

    @Test
    void testRayIntersectAABBForReachAndHitboxes() {
        BoundingBox target = new BoundingBox(-0.3, 0.0, 2.7, 0.3, 1.8, 3.3);
        Vector eye = new Vector(0.0, 1.62, 0.0);

        // Looking straight at target (+Z)
        Vector forward = MathUtil.getDirectionFromRotation(0.0f, 0.0f);
        double hitDist = MathUtil.rayIntersectAABB(eye, forward, target, 4.0);
        assertTrue(hitDist >= 2.65 && hitDist <= 2.75, "Ray straight at target should hit at ~2.7b");

        // Aiming 25 degrees to the side (Hitbox expander miss!)
        Vector sideAim = MathUtil.getDirectionFromRotation(25.0f, 0.0f);
        double missDist = MathUtil.rayIntersectAABB(eye, sideAim, target, 4.0);
        assertEquals(-1.0, missDist, "Ray aiming off-box must return -1.0 to catch Hitboxes expansion");
    }

    @Test
    void testMouseRotationGcdAndClickerStatistics() {
        // Legitimate vanilla mouse step (e.g. step = 0.15 deg -> 3*0.15=0.45, 5*0.15=0.75 -> GCD = 0.15)
        double legitGcd = MathUtil.computeRotationGcd(0.45, 0.75);
        assertEquals(0.15, legitGcd, 0.001);

        // Robotic 50ms constant clicker -> stdDev == 0.0
        List<Long> robotic = List.of(50L, 50L, 50L, 50L, 50L, 50L, 50L, 50L);
        assertEquals(0.0, MathUtil.stdDev(robotic), 1.0e-6);
        assertEquals(1.0, MathUtil.duplicateBucketRatio(robotic, 5L), 1.0e-6);
    }

    @Test
    void testPositionHistoryPingWindowRewind() {
        PositionHistory history = new PositionHistory();
        for (int i = 0; i < 15; i++) {
            history.record(1000L + i * 50L, new BoundingBox(i, 0, 0, i + 0.6, 1.8, 0.6));
        }
        // Rewind by 200ms from t=1700 -> target t=1500 (index 10)
        List<BoundingBox> boxes = history.getBoxesInWindow(1500L, 60L);
        assertFalse(boxes.isEmpty());
        boolean foundIndex10 = boxes.stream().anyMatch(b -> Math.abs(b.getMinX() - 10.0) < 0.01);
        assertTrue(foundIndex10);
    }

    @Test
    void testBlockKeyPackingRoundTrip() {
        int[][] coords = {
                {-12345, -54, 98765},
                {29_999_999, 319, -29_999_999},
                {0, -64, 0},
                {-1, -1, -1}
        };
        for (int[] c : coords) {
            long packed = PlayerData.packBlockKey(c[0], c[1], c[2]);
            assertEquals(c[0], PlayerData.unpackBlockX(packed), "X unpack mismatch");
            assertEquals(c[1], PlayerData.unpackBlockY(packed), "Y unpack mismatch");
            assertEquals(c[2], PlayerData.unpackBlockZ(packed), "Z unpack mismatch");
        }
    }

    @Test
    void testPositionHistoryTracksLastUpdatedMs() {
        PositionHistory history = new PositionHistory();
        history.record(42_000L, new BoundingBox(0, 0, 0, 1, 2, 1));
        assertEquals(42_000L, history.getLastUpdatedMs());
    }
}

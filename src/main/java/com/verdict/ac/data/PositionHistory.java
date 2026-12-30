package com.verdict.ac.data;

import org.bukkit.util.BoundingBox;

import java.util.ArrayList;
import java.util.List;

/**
 * 24-tick circular ring buffer storing historical entity BoundingBoxes for lag-compensated
 * Reach and Hitboxes ray-intersection checks.
 */
public final class PositionHistory {

    public record Snapshot(long timestampMs, BoundingBox box) {}

    private static final int CAPACITY = 24;
    private final Snapshot[] ring = new Snapshot[CAPACITY];
    private int head = 0;
    private int count = 0;
    private volatile long lastUpdatedMs = 0L;

    public synchronized void record(long timestampMs, BoundingBox box) {
        ring[head] = new Snapshot(timestampMs, box.clone());
        head = (head + 1) % CAPACITY;
        if (count < CAPACITY) count++;
        lastUpdatedMs = timestampMs;
    }

    public long getLastUpdatedMs() {
        return lastUpdatedMs;
    }

    /**
     * Returns all snapshots within [targetTimeMs - windowMs, targetTimeMs + windowMs],
     * plus the closest snapshot if none strictly fall inside the window.
     */
    public synchronized List<BoundingBox> getBoxesInWindow(long targetTimeMs, long windowMs) {
        List<BoundingBox> matches = new ArrayList<>(6);
        if (count == 0) return matches;

        Snapshot closest = null;
        long closestDiff = Long.MAX_VALUE;

        for (int i = 0; i < count; i++) {
            int idx = (head - 1 - i + CAPACITY) % CAPACITY;
            Snapshot s = ring[idx];
            if (s == null) continue;
            long diff = Math.abs(s.timestampMs() - targetTimeMs);
            if (diff <= windowMs) {
                matches.add(s.box());
            }
            if (diff < closestDiff) {
                closestDiff = diff;
                closest = s;
            }
        }

        if (matches.isEmpty() && closest != null) {
            matches.add(closest.box());
        }
        return matches;
    }
}

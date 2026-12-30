package com.verdict.ac.util;

import org.bukkit.Bukkit;

/**
 * Monitors real-time server tick intervals and Paper TPS to prevent false flags during GC or chunk spikes.
 */
public final class ServerTpsMonitor {

    private volatile double currentTps = 20.0;
    private volatile double lastTickDurationMs = 50.0;
    private long lastTickNano = System.nanoTime();
    private volatile int lagCooldownTicks = 0;

    public void onServerTick() {
        long now = System.nanoTime();
        double dtMs = (now - lastTickNano) / 1_000_000.0;
        lastTickNano = now;
        lastTickDurationMs = dtMs;

        try {
            double[] paperTps = Bukkit.getTPS();
            if (paperTps != null && paperTps.length > 0) {
                currentTps = Math.min(20.0, paperTps[0]);
            }
        } catch (Throwable ignored) {
            // Fallback during standalone unit tests without live CraftServer
            currentTps = dtMs > 1.0 ? Math.min(20.0, 1000.0 / dtMs) : 20.0;
        }

        if (dtMs > 160.0 || currentTps < 17.0) {
            lagCooldownTicks = 25;
        } else if (lagCooldownTicks > 0) {
            lagCooldownTicks--;
        }
    }

    public double getCurrentTps() {
        return currentTps;
    }

    public double getLastTickDurationMs() {
        return lastTickDurationMs;
    }

    public boolean isServerLagging() {
        return lagCooldownTicks > 0 || currentTps < 17.5;
    }

    /**
     * Tolerance multiplier (>= 1.0) applied to movement/timer thresholds when TPS dips slightly.
     */
    public double getToleranceScale() {
        if (currentTps >= 19.5) return 1.0;
        if (currentTps >= 18.0) return 1.15;
        return 1.35;
    }
}

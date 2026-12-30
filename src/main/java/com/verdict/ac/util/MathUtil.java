package com.verdict.ac.util;

import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/**
 * High-precision mathematical utilities for anti-cheat kinematics, GCD mouse sensitivity
 * quantization, statistical click/macro entropy, and 3D Ray-AABB intersection.
 */
public final class MathUtil {

    private MathUtil() {}

    /**
     * Minimum GCD scale factor in vanilla Minecraft (corresponds to lowest mouse sensitivity).
     * Vanilla rotation step: f = sens * 0.6 + 0.2; step = f^3 * 8.0 * 0.15 = f^3 * 1.2.
     * At sens = 0.0 -> f = 0.2 -> step = 0.0096 degrees.
     */
    public static final double MIN_VANILLA_ROTATION_GCD = 0.0096;

    /**
     * Computes floating-point Greatest Common Divisor for mouse sensitivity GCD analysis.
     * Converts degree deltas to fixed-point integer units (2^24 scale) to avoid IEEE-754 drift.
     */
    public static double computeRotationGcd(double a, double b) {
        long scale = 16_777_216L; // 2^24
        long la = Math.abs(Math.round(a * scale));
        long lb = Math.abs(Math.round(b * scale));
        long limit = Math.round(0.0005 * scale);
        while (lb > limit) {
            long temp = la % lb;
            la = lb;
            lb = temp;
        }
        return (double) la / scale;
    }

    /**
     * Wraps an angle delta into [-180, 180) degrees.
     */
    public static float wrapDegrees(float value) {
        float wrapped = value % 360.0f;
        if (wrapped >= 180.0f) wrapped -= 360.0f;
        if (wrapped < -180.0f) wrapped += 360.0f;
        return wrapped;
    }

    public static double wrapDegrees(double value) {
        double wrapped = value % 360.0;
        if (wrapped >= 180.0) wrapped -= 360.0;
        if (wrapped < -180.0) wrapped += 360.0;
        return wrapped;
    }

    public static double mean(Collection<? extends Number> samples) {
        if (samples.isEmpty()) return 0.0;
        double sum = 0.0;
        for (Number n : samples) {
            sum += n.doubleValue();
        }
        return sum / samples.size();
    }

    public static double stdDev(Collection<? extends Number> samples) {
        int n = samples.size();
        if (n < 2) return 0.0;
        double avg = mean(samples);
        double sq = 0.0;
        for (Number num : samples) {
            double d = num.doubleValue() - avg;
            sq += d * d;
        }
        return Math.sqrt(sq / n);
    }

    /**
     * Computes excess kurtosis of a sample distribution.
     * Normal distribution = 0.0; flat uniform randomizer clicker ~= -1.2.
     */
    public static double excessKurtosis(Collection<? extends Number> samples) {
        int n = samples.size();
        if (n < 4) return 0.0;
        double avg = mean(samples);
        double m2 = 0.0;
        double m4 = 0.0;
        for (Number num : samples) {
            double d = num.doubleValue() - avg;
            double d2 = d * d;
            m2 += d2;
            m4 += d2 * d2;
        }
        m2 /= n;
        m4 /= n;
        if (m2 < 1.0e-9) return 10.0;
        return (m4 / (m2 * m2)) - 3.0;
    }

    /**
     * Fraction of samples sharing identical quantized millisecond buckets (5ms bucket).
     */
    public static double duplicateBucketRatio(Collection<Long> intervalsMs, long bucketSizeMs) {
        if (intervalsMs.isEmpty()) return 0.0;
        Map<Long, Integer> counts = new HashMap<>();
        int maxBucket = 0;
        for (long v : intervalsMs) {
            long bucket = v / Math.max(1L, bucketSizeMs);
            int c = counts.merge(bucket, 1, Integer::sum);
            if (c > maxBucket) maxBucket = c;
        }
        return (double) maxBucket / intervalsMs.size();
    }

    /**
     * Shortest 3D Euclidean distance from point (px, py, pz) to a BoundingBox.
     */
    public static double distanceToBox(double px, double py, double pz, BoundingBox box) {
        double cx = Math.max(box.getMinX(), Math.min(px, box.getMaxX()));
        double cy = Math.max(box.getMinY(), Math.min(py, box.getMaxY()));
        double cz = Math.max(box.getMinZ(), Math.min(pz, box.getMaxZ()));
        double dx = px - cx;
        double dy = py - cy;
        double dz = pz - cz;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /**
     * Exact 3D Slab-Method Ray-AABB intersection test.
     * Returns >= 0.0 (entry distance along normalized ray) if ray intersects box within [0, maxDist],
     * or -1.0 if the ray misses the box.
     */
    public static double rayIntersectAABB(Vector origin, Vector direction, BoundingBox box, double maxDist) {
        Vector dir = direction.clone();
        double len = dir.length();
        if (len < 1.0e-9) return -1.0;
        dir.multiply(1.0 / len);

        // If origin is already inside the box, intersection distance is 0
        if (origin.getX() >= box.getMinX() && origin.getX() <= box.getMaxX()
                && origin.getY() >= box.getMinY() && origin.getY() <= box.getMaxY()
                && origin.getZ() >= box.getMinZ() && origin.getZ() <= box.getMaxZ()) {
            return 0.0;
        }

        double tMin = 0.0;
        double tMax = maxDist;

        // X slab
        if (Math.abs(dir.getX()) < 1.0e-9) {
            if (origin.getX() < box.getMinX() || origin.getX() > box.getMaxX()) return -1.0;
        } else {
            double invD = 1.0 / dir.getX();
            double t1 = (box.getMinX() - origin.getX()) * invD;
            double t2 = (box.getMaxX() - origin.getX()) * invD;
            if (t1 > t2) { double tmp = t1; t1 = t2; t2 = tmp; }
            tMin = Math.max(tMin, t1);
            tMax = Math.min(tMax, t2);
            if (tMin > tMax) return -1.0;
        }

        // Y slab
        if (Math.abs(dir.getY()) < 1.0e-9) {
            if (origin.getY() < box.getMinY() || origin.getY() > box.getMaxY()) return -1.0;
        } else {
            double invD = 1.0 / dir.getY();
            double t1 = (box.getMinY() - origin.getY()) * invD;
            double t2 = (box.getMaxY() - origin.getY()) * invD;
            if (t1 > t2) { double tmp = t1; t1 = t2; t2 = tmp; }
            tMin = Math.max(tMin, t1);
            tMax = Math.min(tMax, t2);
            if (tMin > tMax) return -1.0;
        }

        // Z slab
        if (Math.abs(dir.getZ()) < 1.0e-9) {
            if (origin.getZ() < box.getMinZ() || origin.getZ() > box.getMaxZ()) return -1.0;
        } else {
            double invD = 1.0 / dir.getZ();
            double t1 = (box.getMinZ() - origin.getZ()) * invD;
            double t2 = (box.getMaxZ() - origin.getZ()) * invD;
            if (t1 > t2) { double tmp = t1; t1 = t2; t2 = tmp; }
            tMin = Math.max(tMin, t1);
            tMax = Math.min(tMax, t2);
            if (tMin > tMax) return -1.0;
        }

        return (tMin >= 0.0 && tMin <= maxDist) ? tMin : -1.0;
    }

    /**
     * Converts yaw and pitch (in Minecraft degrees) to a normalized unit look direction vector.
     */
    public static Vector getDirectionFromRotation(float yaw, float pitch) {
        double rotX = Math.toRadians(yaw);
        double rotY = Math.toRadians(pitch);
        double xz = Math.cos(rotY);
        return new Vector(-xz * Math.sin(rotX), -Math.sin(rotY), xz * Math.cos(rotX));
    }

    /**
     * Angle in degrees between two non-zero 3D vectors.
     */
    public static double angleDegrees(Vector a, Vector b) {
        double denom = a.length() * b.length();
        if (denom < 1.0e-9) return 0.0;
        double dot = Math.max(-1.0, Math.min(1.0, a.dot(b) / denom));
        return Math.toDegrees(Math.acos(dot));
    }
}
